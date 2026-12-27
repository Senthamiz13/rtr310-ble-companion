import Foundation

/// Standard OBD-II (SAE J1979) decoding for the RTR 310's engine ECU over an ELM327.
/// A direct port of the Android ObdPids; formulas are the canonical SAE ones. Read-only.
enum ObdPids {
    struct Pid {
        let key: String
        let name: String
        let unit: String
        let bytes: Int
        let num: (([Int]) -> Double)?
        let txt: (([Int]) -> String)?
    }

    private static func n(_ k: String, _ name: String, _ unit: String, _ bytes: Int, _ num: @escaping ([Int]) -> Double) -> Pid {
        Pid(key: k, name: name, unit: unit, bytes: bytes, num: num, txt: nil)
    }
    private static func t(_ k: String, _ name: String, _ bytes: Int, _ txt: @escaping ([Int]) -> String) -> Pid {
        Pid(key: k, name: name, unit: "", bytes: bytes, num: nil, txt: txt)
    }

    static let live: [Pid] = [
        t("0103", "Fuel system status", 2, { fuelSystem($0[0]) }),
        n("0104", "Engine load", "%", 1, { Double($0[0]) * 100.0 / 255 }),
        n("0105", "Coolant temp", "°C", 1, { Double($0[0]) - 40.0 }),
        n("0106", "Short fuel trim", "%", 1, { (Double($0[0]) - 128) * 100.0 / 128 }),
        n("0107", "Long fuel trim", "%", 1, { (Double($0[0]) - 128) * 100.0 / 128 }),
        n("010A", "Fuel pressure", "kPa", 1, { Double($0[0]) * 3.0 }),
        n("010B", "Manifold pressure", "kPa", 1, { Double($0[0]) }),
        n("010C", "Engine RPM", "rpm", 2, { Double($0[0] * 256 + $0[1]) / 4.0 }),
        n("010D", "Vehicle speed", "km/h", 1, { Double($0[0]) }),
        n("010E", "Timing advance", "°", 1, { Double($0[0]) / 2.0 - 64 }),
        n("010F", "Intake air temp", "°C", 1, { Double($0[0]) - 40.0 }),
        n("0110", "MAF air flow", "g/s", 2, { Double($0[0] * 256 + $0[1]) / 100.0 }),
        n("0111", "Throttle", "%", 1, { Double($0[0]) * 100.0 / 255 }),
        t("0114", "O2 sensor 1", 2, { o2($0) }),
        t("0115", "O2 sensor 2", 2, { o2($0) }),
        t("011C", "OBD standard", 1, { obdStandard($0[0]) }),
        n("011F", "Run time since start", "s", 2, { Double($0[0] * 256 + $0[1]) }),
        n("0121", "Distance with light on", "km", 2, { Double($0[0] * 256 + $0[1]) }),
        n("0122", "Fuel rail pressure", "kPa", 2, { Double($0[0] * 256 + $0[1]) * 0.079 }),
        n("0123", "Fuel rail gauge pressure", "kPa", 2, { Double($0[0] * 256 + $0[1]) * 10.0 }),
        n("012C", "Commanded EGR", "%", 1, { Double($0[0]) * 100.0 / 255 }),
        n("012E", "Commanded evap purge", "%", 1, { Double($0[0]) * 100.0 / 255 }),
        n("012F", "Fuel tank level", "%", 1, { Double($0[0]) * 100.0 / 255 }),
        n("0130", "Warm-ups since clear", "", 1, { Double($0[0]) }),
        n("0131", "Distance since clear", "km", 2, { Double($0[0] * 256 + $0[1]) }),
        n("0133", "Barometric pressure", "kPa", 1, { Double($0[0]) }),
        n("013C", "Catalyst temp", "°C", 2, { Double($0[0] * 256 + $0[1]) / 10.0 - 40 }),
        n("0142", "Control module voltage", "V", 2, { Double($0[0] * 256 + $0[1]) / 1000.0 }),
        n("0143", "Absolute load", "%", 2, { Double($0[0] * 256 + $0[1]) * 100.0 / 255 }),
        n("0144", "Commanded lambda", "", 2, { Double($0[0] * 256 + $0[1]) / 32768.0 }),
        n("0145", "Relative throttle", "%", 1, { Double($0[0]) * 100.0 / 255 }),
        n("0146", "Ambient air temp", "°C", 1, { Double($0[0]) - 40.0 }),
        n("0147", "Absolute throttle B", "%", 1, { Double($0[0]) * 100.0 / 255 }),
        n("0149", "Accelerator pedal D", "%", 1, { Double($0[0]) * 100.0 / 255 }),
        n("014A", "Accelerator pedal E", "%", 1, { Double($0[0]) * 100.0 / 255 }),
        n("014C", "Commanded throttle", "%", 1, { Double($0[0]) * 100.0 / 255 }),
        n("014D", "Run time with light on", "min", 2, { Double($0[0] * 256 + $0[1]) }),
        n("014E", "Time since codes cleared", "min", 2, { Double($0[0] * 256 + $0[1]) }),
        t("0151", "Fuel type", 1, { fuelType($0[0]) }),
        n("015C", "Engine oil temp", "°C", 1, { Double($0[0]) - 40.0 }),
        n("015E", "Engine fuel rate", "L/h", 2, { Double($0[0] * 256 + $0[1]) / 20.0 })
    ]

    static let supportPids = ["0100", "0120", "0140", "0160"]

    static func pid(_ key: String) -> Pid? { live.first { $0.key == key } }

    static func display(_ key: String, _ data: [Int]) -> String {
        guard let p = pid(key) else { return "0x" + hex(data) }
        if let txt = p.txt, data.count >= p.bytes { return txt(data) }
        if let num = p.num, data.count >= p.bytes {
            let v = num(data)
            let s = abs(v - v.rounded()) < 0.05 ? String(Int(v.rounded())) : String(format: "%.2f", v)
            return p.unit.isEmpty ? s : "\(s) \(p.unit)"
        }
        return "0x" + hex(data)
    }

    static func name(_ key: String) -> String {
        pid(key)?.name ?? "PID \(key.dropFirst(2))"
    }

    static func decodeSupported(_ baseKey: String, _ data: [Int]) -> [String] {
        guard data.count >= 4, let base = Int(baseKey.dropFirst(2), radix: 16) else { return [] }
        var out: [String] = []
        let bits = (UInt64(data[0]) << 24) | (UInt64(data[1]) << 16) | (UInt64(data[2]) << 8) | UInt64(data[3])
        for i in 0..<32 where (bits & (UInt64(1) << (31 - i))) != 0 {
            out.append(String(format: "01%02X", base + i + 1))
        }
        return out
    }

    static func decodeDtcs(_ b: [Int]) -> [String] {
        var out: [String] = []
        let sys: [Character] = ["P", "C", "B", "U"]
        var i = 0
        while i + 1 < b.count {
            let hi = b[i], lo = b[i + 1]
            if hi == 0 && lo == 0 { i += 2; continue }
            let code = "\(sys[(hi >> 6) & 3])\((hi >> 4) & 3)"
                + String(hi & 0x0F, radix: 16).uppercased()
                + String(format: "%02X", lo)
            if !out.contains(code) { out.append(code) }
            i += 2
        }
        return out
    }

    static func monitorStatus(_ b: [Int]) -> String {
        guard b.count >= 4 else { return "—" }
        let mil = (b[0] & 0x80) != 0
        let count = b[0] & 0x7F
        var text = (mil ? "Engine light ON" : "Engine light off") + " · \(count)" + (count == 1 ? " code" : " codes")
        var notReady: [String] = []
        let names = ["Misfire", "Fuel system", "Components"]
        for i in 0..<3 where (b[1] & (1 << i)) != 0 && (b[1] & (1 << (i + 4))) != 0 { notReady.append(names[i]) }
        if !notReady.isEmpty { text += " · not ready: " + notReady.joined(separator: ", ") }
        return text
    }

    private static func o2(_ b: [Int]) -> String {
        let volts = Double(b[0]) / 200.0
        let trim = b.count > 1 && b[1] != 0xFF ? String(format: ", trim %+.0f%%", (Double(b[1]) - 128) * 100.0 / 128) : ""
        return String(format: "%.3f V%@", volts, trim)
    }

    private static func fuelSystem(_ a: Int) -> String {
        switch a {
        case 1: return "Open loop (cold)"; case 2: return "Closed loop"; case 4: return "Open loop (load)"
        case 8: return "Open loop (fault)"; case 16: return "Closed loop (fault)"
        default: return a == 0 ? "—" : "0x" + String(a, radix: 16)
        }
    }

    private static func obdStandard(_ a: Int) -> String {
        switch a {
        case 1: return "OBD-II (California)"; case 3: return "OBD and OBD-II"; case 6: return "EOBD"
        case 7: return "EOBD and OBD-II"; case 11: return "JOBD"; default: return "Type \(a)"
        }
    }

    private static func fuelType(_ a: Int) -> String {
        switch a {
        case 0: return "Not available"; case 1: return "Petrol"; case 4: return "Diesel"; case 8: return "Electric"
        case 18: return "Hybrid petrol"; default: return "Type \(a)"
        }
    }

    static func describe(_ code: String) -> String {
        if let d = dtcMap[code] { return d }
        if code.count >= 2, Array(code)[1] == "1" { return "Manufacturer-specific code — check a TVS/Bosch list" }
        return "See an OBD-II code reference"
    }

    static func hex(_ b: [Int]) -> String {
        let s = b.map { String(format: "%02X", $0) }.joined()
        return s.isEmpty ? "—" : s
    }

    static let dtcMap: [String: String] = [
        "P0030": "O2 sensor heater control circuit", "P0031": "O2 sensor heater circuit low",
        "P0032": "O2 sensor heater circuit high", "P0106": "Manifold pressure sensor range/performance",
        "P0107": "Manifold pressure sensor low", "P0108": "Manifold pressure sensor high",
        "P0112": "Intake air temp sensor low", "P0113": "Intake air temp sensor high",
        "P0117": "Coolant temp sensor low", "P0118": "Coolant temp sensor high",
        "P0122": "Throttle position sensor low", "P0123": "Throttle position sensor high",
        "P0130": "O2 sensor circuit", "P0134": "O2 sensor no activity",
        "P0201": "Injector circuit, cylinder 1", "P0230": "Fuel pump primary circuit",
        "P0261": "Injector circuit low", "P0262": "Injector circuit high",
        "P0300": "Random/multiple misfire", "P0301": "Cylinder 1 misfire",
        "P0335": "Crankshaft position sensor circuit", "P0336": "Crankshaft position sensor range/performance",
        "P0340": "Camshaft position sensor circuit", "P0351": "Ignition coil primary/secondary circuit",
        "P0444": "Evap purge valve circuit open", "P0445": "Evap purge valve circuit shorted",
        "P0500": "Vehicle speed sensor", "P0505": "Idle air control system",
        "P0560": "System voltage", "P0562": "System voltage low", "P0563": "System voltage high",
        "P0601": "ECU memory checksum error", "P0603": "ECU KAM error", "P0605": "ECU ROM error",
        "P0650": "Malfunction indicator lamp circuit", "P0654": "Engine RPM output circuit"
    ]
}
