import Foundation

/// Decodes bike→phone BLE frames into the same named string values as the Android
/// BikeProtocol.decodeNotification — byte-for-byte the same formulas, so the iOS dashboard shows
/// exactly what the Android app shows. Read-only.
enum BikeDecoder {
    /// Returns a map of telemetry keys to display strings for one notification frame.
    static func decode(_ raw: [UInt8]) -> [String: String] {
        var out: [String: String] = [:]
        guard raw.count >= 3, raw[0] == 0x5A else { return out }
        let id = Int(raw[1])

        if id == 0x6B { out["musicCommand"] = String(Int(raw[2])); return out }
        if id == 0x71 || id == 0x72 {
            out[id == 0x71 ? "connectStep" : "connectReady"] = String(Int(raw[2]))
            return out
        }

        let f = unmask(raw)
        if id == 0x54, raw.count >= 10 {
            out["ackSlot"] = String(u8(f, 2))
            out["ackFrame"] = String(u16(f, 5))
            out["ackStatus"] = String(u8(f, 7))
            out["ackRequest"] = String(u8(f, 8))
            return out
        }
        guard raw.count == 20, raw[19] == 0xFF else { return out }
        if id == 0x7D { return out } // VIN frame — never stored or surfaced (redacted)
        guard hasValidChecksum(f) else { return out }

        switch id {
        case 0x10: decode10(f, &out)
        case 0x11: decode11(f, &out)
        case 0x12: decode12(f, &out)
        case 0x16: decode16(f, &out)
        case 0x18: decode18(f, &out)
        case 0x5F: decode5F(f, &out)
        default: break
        }
        return out
    }

    // MARK: - frame decoders (ports of BikeProtocol.decodeNN)

    private static func decode10(_ f: [UInt8], _ out: inout [String: String]) {
        let speed = u8(f, 2)
        out["speedKph"] = String(speed)
        out["odometerKm"] = tenths((u8(f, 3) << 16) | u16(f, 4))
        out["fuelPercent"] = String(u8(f, 6))
        out["averageSpeedKph"] = String(u8(f, 7))
        if speed > 0, u8(f, 8) != 0xA5 { out["mileageKmpl"] = String(u8(f, 8)) }
        out["topSpeedKph"] = String(u8(f, 9))
        out["throttlePercent"] = String(u8(f, 10))
        let code = u8(f, 11)
        out["handlebarCode"] = String(code)
        out["ignitionOff"] = String(code & 0x80 != 0)
        out[speed == 0 ? "zeroTo60Seconds" : "moveOffTimer"] = tenths(u8(f, 12))
        if u8(f, 13) > 0 { out["averageMileageKmpl"] = String(u8(f, 13)) }
        out["engineRPM"] = String(u16(f, 16))
    }

    private static func decode11(_ f: [UInt8], _ out: inout [String: String]) {
        out["sideStandSensorStatus"] = String(f[2] & 0x10 != 0)
        out["sideStandStatus"] = String(f[3] & 0x40 != 0)
        out["vehicleState1Raw"] = String(u8(f, 3))
        out["clutchPulled"] = String(f[3] & 0x01 != 0)
        out["brakeOn"] = String(f[3] & 0x02 != 0)
        out["engineStopSwitch"] = String(f[3] & 0x80 != 0)
        out["fuelSensorFault"] = String(f[2] & 0xEF != 0)
        out["serviceDue"] = String(u8(f, 4) != 0)
        out["serviceReminderRaw"] = String(u8(f, 4))
        let gear = u8(f, 5)
        if gear < 7 { out["gear"] = String(gear) }
        else if gear == 8 { out["gear"] = "0" }
        out["batteryVoltage"] = String(u8(f, 6))
        out["softwareVersion"] = String(u8(f, 7))
        out["milBlinkCode"] = String(u8(f, 8))
        out["vehicleModelRaw"] = String(u8(f, 9))
        out["engineWarning"] = String(u8(f, 10) == 0x20)
        out["turnSignalCode"] = String(u8(f, 12))
        out["engineTemperatureC"] = String(max(0, u8(f, 13) - 25))
        out["warmUpCodeRaw"] = String(u8(f, 14))
        out["absBlinkCode"] = String(u8(f, 16))
        out["rideModeCode"] = String(u8(f, 17) & 0x0F)
        out["displayBrightness"] = String((u8(f, 17) >> 4) * 10)
    }

    private static func decode12(_ f: [UInt8], _ out: inout [String: String]) {
        out["leanAngleDeg"] = String(s8(f, 2))
        let range = u16(f, 3)
        out["cruisingRangeKm"] = range == 0xFFFF ? "" : String(range)
        out["wheelieAngleDeg"] = String(s8(f, 5))
        out["slowingCodeRaw"] = String(u8(f, 6))
        out["torqueNm"] = String(u8(f, 7))
        out["tripDistanceKm"] = tenths(u16(f, 8))
        out["tripTime"] = String(format: "%d h %02d min", u8(f, 10), u8(f, 11))
        out["tripMileageKmpl"] = String(u8(f, 12))
        out["bikeOverspeedLimitKph"] = String(u8(f, 15))
        let limitOn = f[16] & 1 != 0
        out["bikeOverspeedOn"] = String(limitOn)
        out["bikeSpeedLimit"] = limitOn ? String(u8(f, 15)) : "Off"
        if u8(f, 12) > 0 {
            out["tripFuelL"] = String(format: "%.1f", Double(u16(f, 8)) / 10.0 / Double(u8(f, 12)))
        }
    }

    private static func decode16(_ f: [UInt8], _ out: inout [String: String]) {
        out["lapTime"] = lap(f, 2)
        out["lapNumber"] = String(u8(f, 5))
        out["bestLapTime"] = lap(f, 6)
        out["bestLapNumber"] = String(u8(f, 9))
        out["lapTrigger"] = String(u8(f, 10))
    }

    private static func decode18(_ f: [UInt8], _ out: inout [String: String]) {
        out["engineLoadPercent"] = String(u8(f, 2))
        out["accumulatedInjectionRaw"] = String(u16(f, 3))
        out["manifoldPressureKpa"] = String(u8(f, 5))
        out["barometricPressureKpa"] = String(u8(f, 6))
        out["intakeAirTemperatureC"] = String(u8(f, 7))
        out["engineTemperatureC"] = String(max(0, u8(f, 8) - 25))
        out["injectionTimeRaw"] = String(u16(f, 9))
        out["batteryVoltage"] = tenths(u8(f, 11))
        out["engineRunSeconds"] = String(u16(f, 12))
        out["distanceSinceStart"] = String(u16(f, 14))
        out["injectionVolumeRaw"] = String(u16(f, 16))
    }

    private static func decode5F(_ f: [UInt8], _ out: inout [String: String]) {
        let side = f[12] & 0x20 != 0 ? "rear" : "front"
        let pressure = (Int(f[12] & 0x0F) << 8) | u8(f, 13)
        var hasSensor = pressure > 0
        var i = 4
        while i <= 9, !hasSensor { if f[i] != 0 { hasSensor = true }; i += 1 }
        guard hasSensor else { return }
        out[side + "TyrePsi"] = tenths(pressure)
        out[side + "TyreTempC"] = String(u8(f, 11) - 40)
        out[side + "TyreBatteryV"] = tenths(u8(f, 10))
    }

    // MARK: - helpers

    static func unmask(_ raw: [UInt8]) -> [UInt8] {
        var f = raw
        let end = min(18, f.count - 1)
        if end >= 2 { for i in 2...end { f[i] ^= 0xEA } }
        return f
    }

    static func hasValidChecksum(_ f: [UInt8]) -> Bool {
        guard f.count >= 19 else { return false }
        var sum = 0
        for i in 0...18 { sum += Int(f[i]) }
        return (sum & 0xFF) == 0xFF
    }

    private static func lap(_ f: [UInt8], _ at: Int) -> String {
        String(format: "%02d:%02d:%02d", u8(f, at), u8(f, at + 1), u8(f, at + 2))
    }

    private static func u8(_ f: [UInt8], _ i: Int) -> Int { Int(f[i]) }
    private static func u16(_ f: [UInt8], _ i: Int) -> Int { (Int(f[i]) << 8) | Int(f[i + 1]) }
    private static func s8(_ f: [UInt8], _ i: Int) -> Int { Int(Int8(bitPattern: f[i])) }
    private static func tenths(_ value: Int) -> String { String(format: "%.1f", Double(value) / 10.0) }
}
