import Foundation

/// A byte pipe to the ELM327 adapter. writeLine adds the carriage return; readUntilPrompt returns up
/// to the '>' prompt. On iOS this is implemented over BLE by ObdConnection.
protocol ObdLink: AnyObject {
    func writeLine(_ command: String) async throws
    func readUntilPrompt(timeoutMs: Int) async throws -> String
}

/// Talks standard OBD-II to an ELM327 adapter — a direct port of the Android ElmObd. Pure logic over
/// an ObdLink, so the parsing matches the validated Android dashboard. Read-only diagnostics plus a
/// clear-codes action the caller must confirm; no ECU programming or proprietary commands.
final class ElmObd {
    struct Dtc { let code: String; let description: String }

    private let link: ObdLink
    private(set) var protocolName = ""

    init(_ link: ObdLink) { self.link = link }

    private func send(_ command: String, _ timeoutMs: Int) async throws -> String {
        try await link.writeLine(command)
        return try await link.readUntilPrompt(timeoutMs: timeoutMs)
    }

    /// Resets the adapter and selects automatic protocol. Returns true if the engine ECU answered 0100.
    func connect() async throws -> Bool {
        for at in ["ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0"] {
            _ = try await send(at, at == "ATZ" ? 1200 : 500)
        }
        let supported = try await send("0100", 5000)
        protocolName = Self.clean(try await send("ATDPN", 1200))
        return Self.frame(supported, 0x41, "00") != nil
    }

    func scanSupported() async throws -> [String] {
        var all: [String] = []
        for base in ObdPids.supportPids {
            guard let data = Self.frame(try await send(base, 2500), 0x41, String(base.dropFirst(2))) else { break }
            all.append(contentsOf: ObdPids.decodeSupported(base, data))
            if !all.contains(base) { break }
        }
        return all
    }

    func readLive(_ key: String) async throws -> String? {
        guard let data = Self.frame(try await send(key, 1500), 0x41, String(key.dropFirst(2))) else { return nil }
        return ObdPids.display(key, data)
    }

    func readMonitorStatus() async throws -> String {
        guard let data = Self.frame(try await send("0101", 1500), 0x41, "01") else { return "—" }
        return ObdPids.monitorStatus(data)
    }

    func readVoltage() async throws -> String {
        let v = Self.clean(try await send("ATRV", 1200)).replacingOccurrences(of: " ", with: "")
        return v.isEmpty ? "—" : v
    }

    /// 0=stored (Mode 03), 1=pending (Mode 07), 2=permanent (Mode 0A).
    func readDtcs(_ kind: Int) async throws -> [Dtc] {
        let cmd = kind == 1 ? "07" : (kind == 2 ? "0A" : "03")
        let reply = kind == 1 ? 0x47 : (kind == 2 ? 0x4A : 0x43)
        let resp = try await send(cmd, 2500)
        var out: [Dtc] = []
        if Self.noData(resp) { return out }
        guard let payload = Self.collect(resp, reply) else { return out }
        var codesBytes = payload
        if payload.count >= 1, payload[0] == (payload.count - 1) / 2, payload[0] > 0 {
            codesBytes = Array(payload[1...])
        }
        for code in ObdPids.decodeDtcs(codesBytes) { out.append(Dtc(code: code, description: ObdPids.describe(code))) }
        return out
    }

    func readFreezeFrame() async throws -> [(String, String)] {
        var out: [(String, String)] = []
        let dtc = Self.freeze(try await send("0202", 2000), "02")
        let codes = dtc == nil ? [] : ObdPids.decodeDtcs(dtc!)
        out.append(("Code that set it", codes.isEmpty ? "none stored" : codes[0]))
        if codes.isEmpty { return out }
        for key in ["0104", "0105", "010C", "010D", "0111", "010F"] {
            if let d = Self.freeze(try await send("02" + key.dropFirst(2) + "00", 1500), String(key.dropFirst(2))) {
                out.append((ObdPids.name(key), ObdPids.display(key, d)))
            }
        }
        return out
    }

    func readCvn() async throws -> String {
        guard let data = Self.collect(try await send("0906", 3000), 0x49) else { return "" }
        let from = data.count > 2 ? 2 : 0
        return ObdPids.hex(Array(data[from...]))
    }

    func readVin() async throws -> String {
        Self.ascii(Self.collect(try await send("0902", 3000), 0x49), 17)
    }

    func readText(_ pid: String) async throws -> String {
        Self.ascii(Self.collect(try await send(pid, 3000), 0x49), 0)
    }

    /// Mode 04: clears stored codes and turns the engine light off if the fault is gone.
    func clearDtcs() async throws -> Bool {
        Self.clean(try await send("04", 2500)).contains("44")
    }

    // MARK: - parsing (ports of the Android statics)

    static func clean(_ raw: String?) -> String {
        guard let raw else { return "" }
        return raw.replacingOccurrences(of: ">", with: " ")
            .replacingOccurrences(of: "\r", with: " ")
            .replacingOccurrences(of: "\n", with: " ")
            .trimmingCharacters(in: .whitespaces).uppercased()
    }

    static func splitLines(_ raw: String?) -> [String] {
        guard let raw else { return [] }
        let normalized = raw.replacingOccurrences(of: ">", with: "\n").uppercased()
        return normalized.split(whereSeparator: { $0 == "\r" || $0 == "\n" })
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty && !$0.hasPrefix("SEARCHING") }
    }

    static func noData(_ resp: String?) -> Bool {
        let c = clean(resp)
        return c.contains("NO DATA") || c.contains("UNABLE") || c.contains("CAN ERROR")
            || c.contains("BUS INIT") || c.contains("STOPPED") || c.contains("ERROR") || c.contains("?")
    }

    static func frame(_ resp: String?, _ replyByte: Int, _ pid: String) -> [Int]? {
        guard let pidVal = Int(pid, radix: 16) else { return nil }
        for line in splitLines(resp) {
            let b = hexBytes(line)
            if b.count >= 2, b[0] == replyByte, b[1] == pidVal {
                let data = Array(b[2...])
                return data.isEmpty ? nil : data
            }
        }
        return nil
    }

    static func collect(_ resp: String?, _ replyByte: Int) -> [Int]? {
        if noData(resp) { return nil }
        var stream: [Int] = []
        for line in splitLines(resp) { stream.append(contentsOf: hexBytes(stripIsoTpPrefix(line))) }
        guard let first = stream.firstIndex(of: replyByte) else { return nil }
        let a = Array(stream[(first + 1)...])
        return a.isEmpty ? nil : a
    }

    static func freeze(_ resp: String?, _ pid: String) -> [Int]? {
        if noData(resp) { return nil }
        guard let pidVal = Int(pid, radix: 16) else { return nil }
        for line in splitLines(resp) {
            let b = hexBytes(line)
            if b.count >= 4, b[0] == 0x42, b[1] == pidVal {
                let data = Array(b[3...])
                return data.isEmpty ? nil : data
            }
        }
        return nil
    }

    private static func stripIsoTpPrefix(_ line: String) -> String {
        let t = line.trimmingCharacters(in: .whitespaces)
        if let colon = t.firstIndex(of: ":"), t.distance(from: t.startIndex, to: colon) == 1 {
            return String(t[t.index(after: colon)...])
        }
        return t
    }

    static func hexBytes(_ line: String) -> [Int] {
        let hex = line.filter { $0.isHexDigit }
        guard hex.count % 2 == 0 else { return [] }
        var out: [Int] = []
        var idx = hex.startIndex
        while idx < hex.endIndex {
            let next = hex.index(idx, offsetBy: 2)
            if let value = Int(hex[idx..<next], radix: 16) { out.append(value) }
            idx = next
        }
        return out
    }

    /// Printable ASCII from a mode-09 payload (VIN, ECU name, …), optionally capped at `limit` chars.
    static func ascii(_ data: [Int]?, _ limit: Int) -> String {
        guard let data else { return "" }
        var s = ""
        for x in data {
            if x >= 0x20, x < 0x7F, let scalar = UnicodeScalar(x) { s.append(Character(scalar)) }
            if limit > 0, s.count >= limit { break }
        }
        return s.trimmingCharacters(in: .whitespaces)
    }
}
