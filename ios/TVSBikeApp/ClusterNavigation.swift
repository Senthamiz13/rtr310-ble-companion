import Combine
import Foundation

/// Turn types the cluster can draw. The numbers are Mappls maneuver IDs, which this cluster uses as they are.
/// All read off videos of the RTR 310's display on 27 Dec 2026. Full table: docs/cluster_arrow_mapping.md.
/// Keep the same as Android.
enum ClusterManeuver: String, CaseIterable, Identifiable {
    case straight, slightLeft, slightRight, left, right, sharpLeft, sharpRight, uTurnLeft, uTurnRight
    case keepLeft, keepRight, exitLeft, exitRight, mergeLeft, mergeRight
    case roundaboutSharpLeft, roundaboutLeft, roundaboutSlightLeft, roundaboutStraight
    case roundaboutSlightRight, roundaboutRight, roundaboutSharpRight, roundaboutExit
    case arrived

    var id: String { rawValue }

    private var entry: (String, UInt8) {
        switch self {
        case .straight: return ("Straight", 7)
        case .slightLeft: return ("Slight left", 2)
        case .slightRight: return ("Slight right", 5)
        case .left: return ("Left", 0)
        case .right: return ("Right", 3)
        case .sharpLeft: return ("Sharp left", 1)
        case .sharpRight: return ("Sharp right", 4)
        case .uTurnLeft: return ("U-turn left", 6)
        case .uTurnRight: return ("U-turn right", 41)
        case .keepLeft: return ("Keep left", 15)
        case .keepRight: return ("Keep right", 16)
        case .exitLeft: return ("Exit left", 34)
        case .exitRight: return ("Exit right", 9)
        case .mergeLeft: return ("Merge left", 10)
        case .mergeRight: return ("Merge right", 35)
        case .roundaboutSharpLeft: return ("Roundabout, sharp left", 65)
        case .roundaboutLeft: return ("Roundabout, left", 66)
        case .roundaboutSlightLeft: return ("Roundabout, slight left", 67)
        case .roundaboutStraight: return ("Roundabout, straight", 68)
        case .roundaboutSlightRight: return ("Roundabout, slight right", 69)
        case .roundaboutRight: return ("Roundabout, right", 70)
        case .roundaboutSharpRight: return ("Roundabout, sharp right", 71)
        case .roundaboutExit: return ("Leave the roundabout", 23)
        case .arrived: return ("Destination", 8)
        }
    }

    var label: String { entry.0 }
    var code: UInt8 { entry.1 }

    /// A number this cluster draws as an empty space.
    static let blank: UInt8 = 33
}

enum ClusterNavState: String {
    case active = "Active", rerouting = "Rerouting", arrived = "Arrived"
}

/// One reading from the navigation provider.
struct NavTurn {
    var state: ClusterNavState = .active
    var maneuver: ClusterManeuver = .straight
    var distanceMeters = 0
    var remainingMeters = 0
    var remainingMinutes = 0
    var road = ""
}

/// Builds the cluster's navigation frames the way TVS Connect does (BleNavigationSendData and
/// BluetoothUtil.addChecksum in its APK), checked against frames captured from TVS Connect.
enum ClusterNavFrames {
    /// 0x5A 0x4E: [2-3] metres to turn, [4-5] minutes left, [6-8] metres left, [9] arrow,
    /// [10] string count, [11] status, [12] unit (km), [13] alert, [14] prefix, [18] checksum.
    static func turn(_ turn: NavTurn) -> Data {
        let d = clamp(turn.distanceMeters, 0xFFFF)
        let t = clamp(turn.remainingMinutes, 0xFFFF)
        let r = clamp(turn.remainingMeters, 0xFFFFFF)
        let arrow: UInt8
        switch turn.state {
        case .active: arrow = turn.maneuver.code
        case .rerouting: arrow = ClusterManeuver.blank   // the old arrow may now be wrong
        case .arrived: arrow = ClusterManeuver.arrived.code
        }
        return raw(d: d, t: t, r: r, arrow: arrow,
                   status: turn.state == .arrived ? 0x00 : 0xFF,   // 0 only on arrival
                   prefix: prefix(turn, distance: d))
    }

    /// One arrow number for the video test. The kilometres left read 100 + the number.
    static func sweep(_ code: UInt8) -> Data {
        raw(d: 150, t: 30, r: (100 + Int(code)) * 1000, arrow: code, status: 0xFF, prefix: 1)
    }

    private static func raw(d: Int, t: Int, r: Int, arrow: UInt8, status: UInt8, prefix: UInt8) -> Data {
        let body: [UInt8] = [
            byte(d, 8), byte(d, 0),
            byte(t, 8), byte(t, 0),
            byte(r, 16), byte(r, 8), byte(r, 0),
            arrow,
            2,          // string count, as captured
            status,
            0, 0,       // kilometres, no alert
            prefix
        ]
        return frame(header: 0x5A, id: 0x4E, body: body, checksum: true)
    }

    /// TVS Connect's rule: 5 = go straight (1 km or more), 1 = upcoming turn, 3 / 4 = turn left / right now.
    private static func prefix(_ turn: NavTurn, distance: Int) -> UInt8 {
        guard turn.state == .active else { return 0 }
        if distance >= 1000 { return 5 }
        if distance >= 65 { return 1 }
        switch turn.maneuver {
        case .left, .slightLeft, .sharpLeft, .keepLeft, .exitLeft, .uTurnLeft: return 3
        case .right, .slightRight, .sharpRight, .keepRight, .exitRight, .uTurnRight: return 4
        default: return 0
        }
    }

    static func clear() -> Data { frame(header: 0x5A, id: 0x4E, body: [], checksum: true) }
    static func endText() -> Data { frame(header: 0x5B, id: 0x5D, body: [0x2D]) }

    /// The place line. While navigating it shows the next road.
    static func place(_ text: String) -> Data { frame(header: 0x5B, id: 0x5C, body: ascii(text)) }

    /// The cluster shows ASCII only: accents are removed, anything else becomes a space.
    static func ascii(_ text: String) -> [UInt8] {
        let plain = text.folding(options: .diacriticInsensitive, locale: Locale(identifier: "en_US_POSIX"))
        return plain.unicodeScalars.prefix(17).map { scalar -> UInt8 in
            (0x20...0x7E).contains(scalar.value) ? UInt8(scalar.value) : 0x20
        }
    }

    static func isReadable(_ text: String) -> Bool {
        ascii(text).contains { byte in
            (0x30...0x39).contains(byte) || (0x41...0x5A).contains(byte) || (0x61...0x7A).contains(byte)
        }
    }

    private static func clamp(_ value: Int, _ high: Int) -> Int { max(0, min(high, value)) }
    private static func byte(_ value: Int, _ shift: Int) -> UInt8 { UInt8((value >> shift) & 0xFF) }

    /// The cluster ignores a 0x5A frame whose bytes 0-18 do not add up to 0xFF.
    /// The 0x5B text frames carry no checksum.
    private static func frame(header: UInt8, id: UInt8, body: [UInt8], checksum: Bool = false) -> Data {
        var padded = Array(body.prefix(17))
        padded += [UInt8](repeating: 0, count: 17 - padded.count)
        if checksum {
            let sum = ([header, id] + padded.prefix(16)).reduce(0) { $0 + Int($1) }
            padded[16] = UInt8(0xFF - (sum & 0xFF))
        }
        return Data([header, id] + padded.map { $0 ^ 0xEA } + [0xFF])
    }
}

/// Keeps the cluster's turn display alive. Matches the timing of Android's NavNotificationListener:
/// the turn frame repeats every 0.4 s and the road name about every 10 s.
@MainActor
final class ClusterNavigation: ObservableObject {
    @Published private(set) var turn: NavTurn?
    /// Turn frames the bike's Bluetooth accepted on this route.
    @Published private(set) var accepted = 0
    @Published private(set) var sendError = ""
    /// The arrow number on the bike during the video test.
    @Published private(set) var sweepCode: UInt8?
    @Published private(set) var sweepMessage = ""

    // Wired up by BikeBLEManager. send returns false when the frame was not queued.
    var send: (Data, String) -> Bool = { _, _ in false }
    var placeAfterNavigation: () -> String = { "" }

    private let settings = AppSettings.shared
    private var heartbeat: Task<Void, Never>?
    private var ending: Task<Void, Never>?
    private var sweep: Task<Void, Never>?
    private var sentRoad = ""
    private var beats = 0

    func update(_ new: NavTurn) {
        stopSweep("Stopped: a route started.")
        ending?.cancel()
        ending = nil
        turn = new
        startHeartbeat()
    }

    func rerouting() {
        guard var current = turn, current.state != .arrived else { return }
        current.state = .rerouting
        turn = current
    }

    /// Shows the destination symbol for 6 seconds, then clears the cluster.
    func arrived() {
        var current = turn ?? NavTurn()
        current.state = .arrived
        current.maneuver = .arrived
        current.distanceMeters = 0
        current.remainingMeters = 0
        current.remainingMinutes = 0
        turn = current
        startHeartbeat()
        ending?.cancel()
        ending = Task { [weak self] in
            try? await Task.sleep(for: .seconds(6))
            guard !Task.isCancelled else { return }
            self?.stop()
        }
    }

    func stop() {
        ending?.cancel()
        ending = nil
        heartbeat?.cancel()
        heartbeat = nil
        guard turn != nil else { return }
        turn = nil
        sentRoad = ""
        beats = 0
        _ = send(ClusterNavFrames.clear(), "nav_clear_0x4E")
        _ = send(ClusterNavFrames.endText(), "nav_clear_0x5D")
        _ = send(ClusterNavFrames.place(placeAfterNavigation()), "nav_place_0x5C")
    }

    /// Sends one arrow so the rider can compare it with the cluster.
    func testArrow(_ maneuver: ClusterManeuver) -> Bool {
        let sample = NavTurn(maneuver: maneuver, distanceMeters: 150, remainingMeters: 5000, remainingMinutes: 30)
        return send(ClusterNavFrames.turn(sample), "nav_arrow_test_0x4E")
    }

    /// The roundabout arrows, from sharp left round to sharp right.
    static let sweepCodes: [UInt8] = [65, 66, 67, 68, 69, 70, 71]

    /// Shows each of sweepCodes for 3 seconds, for filming. Returns false if it cannot start.
    func startSweep() -> Bool {
        guard sweep == nil, turn == nil, send(ClusterNavFrames.clear(), "nav_clear_0x4E") else { return false }
        sweepMessage = ""
        sweep = Task { [weak self] in
            for code in Self.sweepCodes {
                guard let self, !Task.isCancelled else { return }
                self.sweepCode = code
                _ = self.send(ClusterNavFrames.place("ARROW \(code)"), "nav_road_0x5C")
                for _ in 0..<8 {
                    guard self.send(ClusterNavFrames.sweep(code), "nav_arrow_test_0x4E") else {
                        self.stopSweep("Stopped at \(code): the bike disconnected.")
                        return
                    }
                    try? await Task.sleep(for: .milliseconds(375))
                    if Task.isCancelled { return }
                }
            }
            self?.stopSweep("Finished. All \(Self.sweepCodes.count) arrows were sent.")
        }
        return true
    }

    func stopSweep(_ message: String = "Stopped.") {
        guard sweep != nil else { return }
        sweep?.cancel()
        sweep = nil
        sweepCode = nil
        sweepMessage = message
        _ = send(ClusterNavFrames.clear(), "nav_clear_0x4E")
        _ = send(ClusterNavFrames.endText(), "nav_clear_0x5D")
        _ = send(ClusterNavFrames.place(placeAfterNavigation()), "nav_place_0x5C")
    }

    func clearTest() -> Bool { send(ClusterNavFrames.clear(), "nav_clear_0x4E") }

    /// Called when the bike answers a turn frame.
    func delivered(_ error: Error?) {
        if let error {
            sendError = error.localizedDescription
        } else {
            accepted += 1
            sendError = ""
        }
    }

    private func startHeartbeat() {
        guard heartbeat == nil else { return }
        accepted = 0
        sendError = ""
        heartbeat = Task { [weak self] in
            while !Task.isCancelled {
                guard let self else { return }
                self.beat()
                try? await Task.sleep(for: .milliseconds(400))
            }
        }
    }

    private func beat() {
        guard let turn, settings.on(AppSettings.Key.navEnabled) else { return }
        let frame = ClusterNavFrames.turn(turn)
        let queued = send(frame, "nav_0x4E")
        if beats % 25 == 0 {
            let hex = frame.map { String(format: "%02X", $0) }.joined(separator: " ")
            print("[RTRLink nav] queued=\(queued) accepted=\(accepted) \(hex)")
        }
        if ClusterNavFrames.isReadable(turn.road), turn.road != sentRoad || beats % 25 == 0,
           send(ClusterNavFrames.place(turn.road), "nav_road_0x5C") {
            sentRoad = turn.road
        }
        beats += 1
    }

    static func distance(_ meters: Int) -> String {
        meters < 1000 ? "\(meters) m" : String(format: "%.1f km", Double(meters) / 1000)
    }
}
