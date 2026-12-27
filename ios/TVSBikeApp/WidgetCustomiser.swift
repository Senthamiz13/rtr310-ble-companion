import SwiftUI

/// Every value a rider can put on the custom dashboard, how to format it, and which ones are chosen.
/// Ported from the Android WidgetCustomiser. Values resolve from the confirmed BikeTelemetry fields;
/// metrics the iOS app does not yet decode read "—" until their data is confirmed.
enum WidgetCustomiser {
    static let slots = ["widget_hero", "widget_second", "widget_1", "widget_2", "widget_3"]
    static let slotNames = ["Main reading", "Second reading", "Column 1", "Column 2", "Column 3"]
    // iOS defaults use fields we actually decode, so no slot starts blank.
    private static let defaults = ["speedKph", "gear", "fuelPercent", "engineRPM", "odometerKm"]

    struct Metric: Identifiable { let key: String; let label: String; let unit: String; var id: String { key } }

    static let metrics: [Metric] = [
        .init(key: "speedKph", label: "Speed", unit: "km/h"),
        .init(key: "engineRPM", label: "Engine", unit: "rpm"),
        .init(key: "gear", label: "Gear", unit: ""),
        .init(key: "rideModeCode", label: "Riding mode", unit: ""),
        .init(key: "fuelPercent", label: "Fuel", unit: "%"),
        .init(key: "cruisingRangeKm", label: "Range", unit: "km"),
        .init(key: "odometerKm", label: "Odometer", unit: "km"),
        .init(key: "tripDistanceKm", label: "Trip A", unit: "km"),
        .init(key: "tripTime", label: "Trip time", unit: ""),
        .init(key: "tripMileageKmpl", label: "Trip mileage", unit: "km/l"),
        .init(key: "mileageKmpl", label: "Mileage now", unit: "km/l"),
        .init(key: "averageMileageKmpl", label: "Average mileage", unit: "km/l"),
        .init(key: "averageSpeedKph", label: "Average speed", unit: "km/h"),
        .init(key: "topSpeedKph", label: "Top speed", unit: "km/h"),
        .init(key: "throttlePercent", label: "Throttle", unit: "%"),
        .init(key: "engineTemperatureC", label: "Engine temp", unit: "°C"),
        .init(key: "batteryVoltage", label: "Battery", unit: "V"),
        .init(key: "leanAngleDeg", label: "Lean angle", unit: "°"),
        .init(key: "wheelieAngleDeg", label: "Wheelie angle", unit: "°"),
        .init(key: "torqueNm", label: "Torque", unit: "Nm"),
        .init(key: "accelerationG", label: "Acceleration", unit: "g"),
        .init(key: "maxAccelerationG", label: "Max acceleration", unit: "g"),
        .init(key: "maxDecelerationG", label: "Max braking", unit: "g"),
        .init(key: "zeroTo60Seconds", label: "Best 0–60", unit: "s"),
        .init(key: "sessionZeroTo60", label: "0–60 this ride", unit: "s"),
        .init(key: "sessionZeroTo100", label: "0–100 this ride", unit: "s"),
        .init(key: "lapTime", label: "Last lap", unit: ""),
        .init(key: "bestLapTime", label: "Best lap", unit: ""),
        .init(key: "lapNumber", label: "Lap", unit: ""),
        .init(key: "bestLapNumber", label: "Best lap no.", unit: ""),
        .init(key: "frontTyrePsi", label: "Front tyre", unit: "psi"),
        .init(key: "rearTyrePsi", label: "Rear tyre", unit: "psi"),
        .init(key: "turnSignalCode", label: "Indicators", unit: ""),
        .init(key: "bikeSpeedLimit", label: "Bike speed limit", unit: "km/h"),
        .init(key: "brakeOn", label: "Brake", unit: ""),
        .init(key: "engineStopSwitch", label: "Engine switch", unit: ""),
        .init(key: "displayBrightness", label: "Display brightness", unit: "%"),
        .init(key: "tripFuelL", label: "Trip fuel used", unit: "l"),
        .init(key: "sideStandStatus", label: "Side stand", unit: ""),
        .init(key: "altitudeM", label: "Altitude", unit: "m"),
        .init(key: "weatherText", label: "Weather", unit: ""),
        .init(key: "placeName", label: "Place", unit: "")
    ]

    static func metric(_ key: String) -> Metric? { metrics.first { $0.key == key } }

    @MainActor static func chosen(_ settings: AppSettings, _ slot: Int) -> String {
        let key = settings.text(slots[slot], defaults[slot])
        return metric(key) == nil ? defaults[slot] : key
    }

    @MainActor static func choose(_ settings: AppSettings, _ slot: Int, _ key: String) { settings.set(slots[slot], key) }
    @MainActor static func reset(_ settings: AppSettings) { for i in slots.indices { settings.set(slots[i], defaults[i]) } }

    /// The reading without its unit, from the decoded telemetry map — a port of the Android
    /// WidgetCustomiser.format(Map, key).
    static func format(_ data: [String: String], _ key: String) -> String {
        guard let value = data[key], !value.isEmpty else { return "—" }
        switch key {
        case "gear": return value == "0" ? "N" : value
        case "rideModeCode": return modeName(value)
        case "turnSignalCode":
            switch value { case "0": return "Off"; case "1": return "Right"; case "2": return "Left"; case "3": return "Hazard"; default: return value }
        case "sideStandStatus": return value == "true" ? "Down" : "Up"
        case "brakeOn": return value == "true" ? "On" : "Off"
        case "engineStopSwitch": return value == "true" ? "Stop" : "Run"
        default: return value
        }
    }

    static func withUnit(_ data: [String: String], _ key: String) -> String {
        let value = format(data, key)
        guard let m = metric(key), !m.unit.isEmpty, value != "—", value != "Off" else { return value }
        return "\(value) \(m.unit)"
    }

    static func modeName(_ code: String) -> String {
        switch code {
        case "0", "9": return "Urban"
        case "1", "10": return "Rain"
        case "2", "11": return "Sport"
        case "3", "12": return "Track"
        case "4": return "SuperMoto"
        default: return "Mode \(code)"
        }
    }
}

/// Picker to choose which value shows in each of the five dashboard slots.
struct CustomiseView: View {
    @ObservedObject private var settings = AppSettings.shared

    var body: some View {
        Form {
            ForEach(Array(WidgetCustomiser.slots.enumerated()), id: \.offset) { index, _ in
                Section(WidgetCustomiser.slotNames[index]) {
                    Picker(WidgetCustomiser.slotNames[index], selection: Binding(
                        get: { WidgetCustomiser.chosen(settings, index) },
                        set: { WidgetCustomiser.choose(settings, index, $0) }
                    )) {
                        ForEach(WidgetCustomiser.metrics) { m in
                            Text(m.label).tag(m.key)
                        }
                    }
                    .pickerStyle(.menu)
                }
            }
            Section {
                Button("Reset to defaults") { WidgetCustomiser.reset(settings) }
                    .foregroundStyle(RTRTheme.accent)
            }
        }
        .scrollContentBackground(.hidden)
        .background(RTRTheme.background)
        .navigationTitle("Customise dashboard")
        .navigationBarTitleDisplayMode(.inline)
        .tint(RTRTheme.accent)
    }
}
