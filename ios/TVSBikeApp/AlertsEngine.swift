import Foundation

/// Decides which rider alerts are active. Pure logic (no UIKit/AVFoundation), a direct port of the
/// Android AlertsEngine so both apps make the same decisions. RideAlerts plays what this returns.
///
/// Inputs are passed as an `Inputs` struct rather than Android's stringly-typed Map. A field left nil
/// means "not available / not confirmed on this platform" and its alert stays dormant — matching the
/// project rule not to fire alerts off unverified telemetry scaling.
final class AlertsEngine {
    enum Kind: Int, CaseIterable {
        case overspeed, fuel, battery, engineTemperature, engineWarning, tyre, sideStand, indicator, breakTime, service
    }

    struct Alert {
        let kind: Kind?
        let title: String
        let detail: String
        let urgent: Bool
    }

    struct Options {
        var overspeed = false
        var bike = true
        var stand = true
        var indicator = false
        var breaks = true
        var tyres = true
        var limitFromBike = false   // use the limit and switch set on the bike
        var limitKph = 100
        var tyreLow = 18
        var tyreHigh = 40
        var breakMinutes = 90
        var breakKm = 100
    }

    /// Decoded telemetry the engine reads. nil = unknown/unconfirmed on this platform.
    struct Inputs {
        var speedKph: Int?
        var engineRPM: Int?
        var fuelPercent: Int?
        var batteryVoltage: Int?
        var engineTemperatureC: Int?
        var engineWarning: Bool?
        var serviceDue: Bool?
        var frontTyrePsi: Double?
        var rearTyrePsi: Double?
        var sideStandStatus: Bool?
        var engineStopSwitch: Bool?
        var turnSignalCode: Int?
        var odometerKm: Double?
        var bikeOverspeedLimitKph: Int?
        var bikeOverspeedOn: Bool?
    }

    private static let movingKph = 5
    private static let repeatUrgentMs: TimeInterval = 10_000
    private static let rideEndsAfterMs: TimeInterval = 15 * 60_000

    private var active: [Kind: Alert] = [:]
    private var activeOrder: [Kind] = []        // preserve LinkedHashMap ordering
    private var lastSounded: [Kind: TimeInterval] = [:]
    private var fuelStage = 0
    private var ridingMs: TimeInterval = 0
    private var lastFeed: TimeInterval = 0
    private var stoppedSince: TimeInterval = 0
    private var breakOdometer: Double = -1

    /// `now` is in milliseconds (Date().timeIntervalSince1970 * 1000), as Android uses currentTimeMillis.
    func update(_ data: Inputs, _ options: Options, now: TimeInterval) -> [Alert] {
        var announce: [Alert] = []
        let speed = data.speedKph ?? 0
        let rpm = data.engineRPM ?? 0
        let moving = speed > Self.movingKph
        let running = rpm > 500

        // Overspeed clears 3 km/h below the limit so it does not flicker at the edge.
        let limit = options.limitFromBike ? (data.bikeOverspeedLimitKph ?? 0) : options.limitKph
        let limitOn = options.overspeed && limit > 0 && (!options.limitFromBike || (data.bikeOverspeedOn ?? false))
        let over = limitOn && (speed > limit || (active[.overspeed] != nil && speed > limit - 3))
        set(&announce, .overspeed, over, "Slow down", "Speed limit \(limit) km/h", urgent: true, now: now)

        let fuel = data.fuelPercent ?? -1
        var stage = (fuel < 0 || fuel > 15) ? 0 : (fuel > 10 ? 1 : (fuel > 5 ? 2 : 3))
        if !options.bike { stage = 0 }
        if stage > fuelStage && !moving { stage = fuelStage }  // TVS starts fuel alerts only while riding
        if stage != fuelStage { remove(.fuel) }
        fuelStage = stage
        set(&announce, .fuel, stage > 0, stage == 3 ? "Fuel nearly empty" : "Low fuel", "\(fuel)% left", urgent: false, now: now)

        let volts = data.batteryVoltage ?? 0
        set(&announce, .battery, options.bike && volts > 0 && volts <= 11 && running && (moving || active[.battery] != nil),
            "Low battery voltage", "\(volts) V with the engine running", urgent: false, now: now)

        let temperature = data.engineTemperatureC ?? 0
        set(&announce, .engineTemperature, options.bike && (temperature >= 120 || (temperature >= 115 && active[.engineTemperature] != nil)),
            "Engine is hot", "\(temperature) °C. Stop when it is safe and let it cool", urgent: true, now: now)

        let warning = data.engineWarning ?? false
        set(&announce, .engineWarning, options.bike && warning && running && (moving || active[.engineWarning] != nil),
            "Engine warning", "The bike reports an engine fault. Have it checked", urgent: false, now: now)

        set(&announce, .service, options.bike && (data.serviceDue ?? false),
            "Service due", "The bike is asking for a service", urgent: false, now: now)

        let tyre = Self.tyreProblem(data, options)
        if tyre == nil || (active[.tyre] != nil && active[.tyre]!.detail != tyre) { remove(.tyre) }
        set(&announce, .tyre, options.tyres && tyre != nil, "Check tyre pressure", tyre ?? "", urgent: false, now: now)

        let stand = data.sideStandStatus ?? false
        // Like a car's door chime: the stand is down while the kill switch is in RUN.
        set(&announce, .sideStand, options.stand && stand && !(data.engineStopSwitch ?? false),
            "Side stand is down", "Raise the stand before you ride", urgent: true, now: now)

        // The indicator is handled as a continuous tick in RideAlerts, not as a spoken alert.

        updateBreak(&announce, options, data, moving: moving, now: now)
        return announce
    }

    private func updateBreak(_ announce: inout [Alert], _ options: Options, _ data: Inputs, moving: Bool, now: TimeInterval) {
        let odometer = data.odometerKm ?? -1
        if moving {
            if stoppedSince > 0 && now - stoppedSince > Self.rideEndsAfterMs { restartBreak(odometer) }
            if lastFeed > 0 && now - lastFeed < 5000 { ridingMs += now - lastFeed }
            stoppedSince = 0
            if breakOdometer < 0 { breakOdometer = odometer }
        } else if stoppedSince == 0 {
            stoppedSince = now
        }
        lastFeed = now
        let due = options.breaks && (ridingMs >= Double(options.breakMinutes) * 60_000
            || (breakOdometer >= 0 && odometer - breakOdometer >= Double(options.breakKm)))
        if due {
            announce.append(Alert(kind: .breakTime, title: "Time for a break", detail: "You have been riding for a while", urgent: false))
            restartBreak(odometer)
        }
    }

    private func restartBreak(_ odometer: Double) { ridingMs = 0; breakOdometer = odometer }

    private static func tyreProblem(_ data: Inputs, _ options: Options) -> String? {
        var text = ""
        let sides: [(String, Double?)] = [("Front", data.frontTyrePsi), ("Rear", data.rearTyrePsi)]
        for (label, value) in sides {
            guard let psi = value, psi > 0 else { continue }
            let word: String? = psi <= Double(options.tyreLow) ? "low" : (psi > Double(options.tyreHigh) ? "high" : nil)
            guard let word else { continue }
            if !text.isEmpty { text += ". " }
            text += "\(label) \(word)"
        }
        return text.isEmpty ? nil : text
    }

    private func set(_ announce: inout [Alert], _ kind: Kind, _ on: Bool, _ title: String, _ detail: String, urgent: Bool, now: TimeInterval) {
        if !on { remove(kind); return }
        let isNew = active[kind] == nil
        let alert = Alert(kind: kind, title: title, detail: detail, urgent: urgent)
        if isNew { activeOrder.append(kind) }
        active[kind] = alert
        let last = lastSounded[kind]
        let quietPeriodOver = last == nil || now - last! >= (urgent ? Self.repeatUrgentMs : 60_000)
        if isNew ? (urgent || quietPeriodOver) : (urgent && quietPeriodOver) {
            lastSounded[kind] = now
            announce.append(alert)
        }
    }

    private func remove(_ kind: Kind) {
        active[kind] = nil
        activeOrder.removeAll { $0 == kind }
    }

    func activeAlerts() -> [Alert] { activeOrder.compactMap { active[$0] } }

    func isActive(_ kind: Kind) -> Bool { active[kind] != nil }

    func clear() {
        active.removeAll()
        activeOrder.removeAll()
        fuelStage = 0
        lastFeed = 0
        stoppedSince = 0
    }
}
