import AVFoundation
import CoreBluetooth
import Combine
import Foundation
import MediaPlayer
import UIKit

enum BikeMusicAction: String, CaseIterable, Identifiable {
    case none
    case nextTrack
    case previousTrack
    case play
    case pause
    case toggle

    var id: String { rawValue }

    var title: String {
        switch self {
        case .none: return "No action"
        case .nextTrack: return "Next track"
        case .previousTrack: return "Previous track"
        case .play: return "Play"
        case .pause: return "Pause"
        case .toggle: return "Play / pause"
        }
    }
}

struct BikeDevice: Identifiable {
    let id: UUID
    let name: String
    let rssi: Int
    let peripheral: CBPeripheral
}

struct BikeTelemetry {
    var speedKph: Int?
    var engineRPM: Int?
    var odometerKm: Double?
    var fuelPercent: Int?
    var averageSpeedKph: Int?
    var recordedTopSpeedKph: Int?
    var throttlePercent: Int?
    var zeroTo60Seconds: Double?
    var gear: Int?
    var turnSignalCode: Int?
    var rideModeCode: Int?

    // Additional Apache 0x10 values. These are kept in wire units until
    // their display scaling has been verified against a controlled ride.
    var mileageRaw: Int?
    var switchStatusRaw: Int?
    var locationTagRaw: Int?
    var averageMileageRaw: Int?
    var tripFMeterRaw: Int?

    // Apache 0x11 vehicle state and diagnostics.
    var vehicleDirectionRaw: Int?
    var vehicleState1Raw: Int?
    var serviceReminderRaw: Int?
    var vehicleState2Raw: Int?
    var batteryVoltageRaw: Int?
    var softwareVersionRaw: Int?
    var milBlinkCodeRaw: Int?
    var vehicleModelRaw: Int?
    var vehicleDiagnosticsRaw: Int?
    var reserve3Raw: Int?
    var reserve14Raw: Int?
    var engineTemperatureRaw: Int?
    var tellTaleStatusRaw: Int?
    var screenMatrixRaw: Int?
    var vehicleState3Raw: Int?
    var absMilBlinkCodeRaw: Int?
    var vehicleModeRaw: Int?
    var sideStandStatus: Bool?
    var sideStandSensorStatus: Bool?

    // Apache 0x12 ride data. Raw values are shown because unit/scaling
    // confirmation is incomplete.
    var leanAngleRaw: Int?
    var cruisingRangeRaw: Int?
    var wheelAngleOffsetRaw: Int?
    var accelerationRaw: Int?
    var torqueRaw: Int?
    var tripDistanceRaw: Int?
    var tripTimeHoursRaw: Int?
    var tripTimeMinutesRaw: Int?
    var tripMileageRaw: Int?
    var tripFuelRaw: Int?
    var overspeedThresholdRaw: Int?
    var overspeedSettingRaw: Int?

    // No field map is known for 0x5F yet; retain its decoded payload for
    // investigation instead of assigning speculative names.
    var unknown5FPayloadHex: String?

    var rideModeName: String? {
        guard let rideModeCode else { return nil }
        switch rideModeCode {
        case 0, 9: return "Urban"
        case 1, 10: return "Rain"
        case 2, 11: return "Tour"
        case 3, 12: return "Rally"
        case 4: return "Supermoto"
        default: return "Mode \(rideModeCode)"
        }
    }

    var turnSignalName: String? {
        guard let turnSignalCode else { return nil }
        switch turnSignalCode {
        case 0: return "Off"
        case 1: return "Right"
        case 2: return "Left"
        case 3: return "Hazard"
        default: return "Unknown"
        }
    }
}

@MainActor
final class BikeBLEManager: NSObject, ObservableObject {
    nonisolated static var serviceUUID: CBUUID { CBUUID(string: "5456534d-5647-5341-5342-454e544f5251") }
    nonisolated static var notifyUUID: CBUUID { CBUUID(string: "00005354-0000-1000-8000-00805f9b34fb") }
    nonisolated static var writeUUID: CBUUID { CBUUID(string: "00005352-0000-1000-8000-00805f9b34fb") }

    @Published private(set) var bluetoothState: CBManagerState = .unknown
    @Published private(set) var devices: [BikeDevice] = []
    @Published private(set) var connectionMessage = "Bluetooth is starting…"
    @Published private(set) var telemetry = BikeTelemetry()
    /// Full decoded telemetry as named display strings, matching the Android BikeProtocol output.
    /// The dashboard reads from this so every tile shows what the Android app shows.
    @Published private(set) var bikeData: [String: String] = [:]
    @Published private(set) var frameCounts: [UInt8: Int] = [:]
    @Published private(set) var notificationCount = 0
    @Published private(set) var malformedFrameCount = 0
    @Published private(set) var discoveredServiceUUIDs: [String] = []
    @Published private(set) var lastFrameTime: Date?
    @Published private(set) var lastFrameSummary = "No telemetry received yet"
    @Published private(set) var lastWireFrameHex = "—"
    @Published var riderName: String {
        didSet { UserDefaults.standard.set(riderName, forKey: Self.riderNameDefaultsKey) }
    }
    @Published private(set) var enterDoublePressAction: BikeMusicAction
    @Published private(set) var backDoublePressAction: BikeMusicAction
    @Published private(set) var downDoublePressAction: BikeMusicAction
    @Published private(set) var preferredBikeID: UUID?
    @Published private(set) var preferredBikeName: String?
    @Published private(set) var documentTransferMessage = ""
    @Published private(set) var documentTransferProgress = 0.0
    @Published private(set) var documentTransferActive = false

    private static let riderNameDefaultsKey = "tvsBike.riderName"
    private static let musicEnterActionDefaultsKey = "tvsBike.music.enterDoubleAction"
    private static let musicBackActionDefaultsKey = "tvsBike.music.backDoubleAction"
    private static let musicDownActionDefaultsKey = "tvsBike.music.downDoubleAction"
    private static let bikeIDDefaultsKey = "tvsBike.preferredBikeID"
    private static let bikeNameDefaultsKey = "tvsBike.preferredBikeName"

    private var central: CBCentralManager!
    private var connectedPeripheral: CBPeripheral?
    private var notifyCharacteristic: CBCharacteristic?
    private var writeCharacteristic: CBCharacteristic?
    private var wantsConnection = true
    private var sessionLogURL: URL?
    private var sessionLogHandle: FileHandle?
    private let logTimestampFormatter = ISO8601DateFormatter()
    private struct PendingWrite {
        let label: String
        let data: Data
        var continuation: CheckedContinuation<Void, Error>? = nil
    }
    private var writeQueue: [PendingWrite] = []
    private var writeInFlight: PendingWrite?
    private var didStartPhoneStatus = false
    private var lastMobileStatusQueuedAt: Date?
    private var latestDocumentAck = 0
    private var latestDocumentAckStatus: UInt8?
    private var latestDocumentAckFlag: UInt8 = 0
    private var docAckPending = false
    private var lastMusicCommand: UInt8?
    private var lastMusicCommandAt: TimeInterval = 0
    private let musicPlayer = MPMusicPlayerController.systemMusicPlayer
    private var musicObserversStarted = false
    private var lastPushedTrackKey: String?
    private let settings = AppSettings.shared
    let rideAlerts = RideAlerts()
    let location = LocationLink()
    let crash = CrashGuard()
    let rideMetrics = RideMetrics()
    let navigation = ClusterNavigation()
    private var safetyWired = false
    private var documentBackgroundTask: UIBackgroundTaskIdentifier = .invalid
    private var welcomeClearTask: Task<Void, Never>?
    private enum ScanPurpose: Equatable { case automatic, deviceSelection }
    private var scanPurpose: ScanPurpose = .automatic

    override init() {
        riderName = UserDefaults.standard.string(forKey: Self.riderNameDefaultsKey) ?? "Rider"
        enterDoublePressAction = BikeMusicAction(rawValue: UserDefaults.standard.string(forKey: Self.musicEnterActionDefaultsKey) ?? "nextTrack") ?? .nextTrack
        backDoublePressAction = BikeMusicAction(rawValue: UserDefaults.standard.string(forKey: Self.musicBackActionDefaultsKey) ?? "previousTrack") ?? .previousTrack
        downDoublePressAction = BikeMusicAction(rawValue: UserDefaults.standard.string(forKey: Self.musicDownActionDefaultsKey) ?? "pause") ?? .pause
        if let storedID = UserDefaults.standard.string(forKey: Self.bikeIDDefaultsKey) {
            preferredBikeID = UUID(uuidString: storedID)
        } else {
            preferredBikeID = nil
        }
        preferredBikeName = UserDefaults.standard.string(forKey: Self.bikeNameDefaultsKey)
        super.init()
        navigation.send = { [weak self] data, label in self?.sendNavigationFrame(data, label: label) ?? false }
        navigation.placeAfterNavigation = { [weak self] in self?.location.placeName ?? "" }
        central = CBCentralManager(
            delegate: self,
            queue: .main,
            options: [CBCentralManagerOptionRestoreIdentifierKey: "com.example.TVSBike.central"]
        )
    }

    var isConnected: Bool {
        connectedPeripheral?.state == .connected
    }

    func markUserAction(_ action: String) {
        let note = action.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !note.isEmpty else { return }
        logEvent("user_action_marker", details: ["action": note])
    }

    func scan() {
        guard bluetoothState == .poweredOn else {
            connectionMessage = "Turn on Bluetooth and allow access to nearby devices."
            logEvent("scan_not_started", details: ["reason": "Bluetooth is not powered on"])
            return
        }
        scanPurpose = .automatic
        startSessionLog()
        wantsConnection = true
        devices.removeAll()
        connectionMessage = "Searching for the TVS bike…"
        logEvent("scan_started", details: ["service_filter": Self.serviceUUID.uuidString, "auto_connect": true])
        if let preferredBikeID,
           let peripheral = central.retrievePeripherals(withIdentifiers: [preferredBikeID]).first {
            logEvent("configured_bike_retrieved", details: ["name": peripheral.name ?? preferredBikeName ?? "TVS bike"])
            connectionMessage = "Connecting to your configured bike…"
            connect(to: BikeDevice(
                id: peripheral.identifier,
                name: peripheral.name ?? preferredBikeName ?? "TVS bike",
                rssi: 0,
                peripheral: peripheral
            ))
            return
        }
        let connected = central.retrieveConnectedPeripherals(withServices: [Self.serviceUUID])
        if let peripheral = connected.first(where: { preferredBikeID == nil || $0.identifier == preferredBikeID }) {
            logEvent("connected_peripheral_retrieved", details: ["name": peripheral.name ?? "TVS bike", "state": peripheral.state.rawValue])
            connectionMessage = "Found an existing TVS BLE connection. Opening telemetry…"
            connect(to: BikeDevice(
                id: peripheral.identifier,
                name: peripheral.name ?? "TVS bike",
                rssi: 0,
                peripheral: peripheral
            ))
            return
        }
        central.scanForPeripherals(withServices: [Self.serviceUUID], options: [CBCentralManagerScanOptionAllowDuplicatesKey: false])
    }

    func scanForDeviceSelection() {
        guard bluetoothState == .poweredOn else {
            connectionMessage = "Turn on Bluetooth and allow access to nearby devices."
            return
        }
        scanPurpose = .deviceSelection
        devices.removeAll()
        connectionMessage = "Scanning for bikes to configure…"
        logEvent("bike_selection_scan_started")
        central.stopScan()
        central.scanForPeripherals(
            withServices: [Self.serviceUUID],
            options: [CBCentralManagerScanOptionAllowDuplicatesKey: false]
        )
    }

    func selectBike(_ device: BikeDevice) {
        preferredBikeID = device.id
        preferredBikeName = device.name
        UserDefaults.standard.set(device.id.uuidString, forKey: Self.bikeIDDefaultsKey)
        UserDefaults.standard.set(device.name, forKey: Self.bikeNameDefaultsKey)
        logEvent("preferred_bike_saved", details: ["name": device.name])
        scanPurpose = .automatic
        connect(to: device)
    }

    func forgetPreferredBike() {
        preferredBikeID = nil
        preferredBikeName = nil
        UserDefaults.standard.removeObject(forKey: Self.bikeIDDefaultsKey)
        UserDefaults.standard.removeObject(forKey: Self.bikeNameDefaultsKey)
        logEvent("preferred_bike_cleared")
        connectionMessage = "Bike preference cleared. Searching for a TVS bike…"
        if bluetoothState == .poweredOn, wantsConnection, connectedPeripheral == nil { scan() }
    }

    func setRiderName(_ value: String) {
        riderName = String(value.prefix(17))
    }

    func setMusicControlActions(enter: BikeMusicAction, back: BikeMusicAction, down: BikeMusicAction) {
        enterDoublePressAction = enter
        backDoublePressAction = back
        downDoublePressAction = down
        UserDefaults.standard.set(enter.rawValue, forKey: Self.musicEnterActionDefaultsKey)
        UserDefaults.standard.set(back.rawValue, forKey: Self.musicBackActionDefaultsKey)
        UserDefaults.standard.set(down.rawValue, forKey: Self.musicDownActionDefaultsKey)
        logEvent("dpad_mappings_saved", details: [
            "enter_command_3": enter.rawValue,
            "back_command_4": back.rawValue,
            "down_command_2": down.rawValue
        ])
    }

    func connect(to device: BikeDevice) {
        central.stopScan()
        scanPurpose = .automatic
        wantsConnection = true
        if sessionLogURL == nil { startSessionLog() }
        logEvent("connect_requested", details: ["name": device.name, "rssi_dbm": device.rssi, "peripheral_state": device.peripheral.state.rawValue])
        connectionMessage = "Connecting to \(device.name)…"
        telemetry = BikeTelemetry()
        bikeData.removeAll()
        frameCounts.removeAll()
        notificationCount = 0
        malformedFrameCount = 0
        discoveredServiceUUIDs.removeAll()
        lastFrameTime = nil
        lastFrameSummary = "Waiting for the first bike notification…"
        lastWireFrameHex = "—"
        didStartPhoneStatus = false
        lastMobileStatusQueuedAt = nil
        writeQueue.removeAll()
        writeInFlight = nil
        if let previous = connectedPeripheral,
           previous.identifier != device.peripheral.identifier,
           previous.state != .disconnected {
            central.cancelPeripheralConnection(previous)
        }
        connectedPeripheral = device.peripheral
        device.peripheral.delegate = self
        if device.peripheral.state == .connected {
            connectionMessage = "Already connected. Discovering TVS bike service…"
            logEvent("gatt_link_already_connected", details: ["name": device.name])
            device.peripheral.discoverServices(nil)
        } else {
            central.connect(device.peripheral)
        }
    }

    func disconnect() {
        guard let connectedPeripheral else { return }
        wantsConnection = false
        connectionMessage = "Disconnecting…"
        logEvent("disconnect_requested", details: ["reason": "user action"])
        central.cancelPeripheralConnection(connectedPeripheral)
    }

    private func beginTVSPhoneSession() {
        guard !didStartPhoneStatus else { return }
        didStartPhoneStatus = true
        logEvent("phone_status_cycle_started", details: ["rider_name_frame": "5B 52", "status_frame": "5B 4A", "interval_seconds": 2])
        enqueueWrite(label: "rider_name_0x52", data: makeTextFrame(id: 0x52, text: riderName))
        let welcomeName = riderName.trimmingCharacters(in: .whitespacesAndNewlines)
        if !welcomeName.isEmpty {
            enqueueWrite(label: "personalized_welcome_0x4C", data: makeCustomTextFrame(text: welcomeName, marker: 0x01))
            logEvent("welcome_message_queued", details: ["frame_id": "4C", "trigger": "bike_connected", "rider_name_length": welcomeName.count])
            welcomeClearTask?.cancel()
            welcomeClearTask = Task { [weak self] in
                try? await Task.sleep(for: .seconds(5))
                guard !Task.isCancelled, let self, self.isConnected else { return }
                self.enqueueWrite(label: "welcome_display_clear_0x4C", data: self.makeCustomTextFrame(text: "", marker: 0x00))
                self.logEvent("welcome_message_cleared", details: ["frame_id": "4C", "after_seconds": 5])
            }
        } else {
            logEvent("welcome_message_skipped", details: ["reason": "rider name is empty"])
        }
        enqueueWrite(label: "mobile_status_0x4A_initial", data: makeMobileStatusFrame())
        lastMobileStatusQueuedAt = Date()
        startMusicObservers()
        pushNowPlaying()
        wireSafetyIfNeeded()
        location.start()
        crash.refresh(bikeConnected: true)
    }

    private func wireSafetyIfNeeded() {
        guard !safetyWired else { return }
        safetyWired = true
        crash.speedProvider = { [weak self] in self?.telemetry.speedKph ?? 0 }
        crash.telemetryAgeMsProvider = { [weak self] in
            guard let time = self?.lastFrameTime else { return .greatestFiniteMagnitude }
            return Date().timeIntervalSince(time) * 1000
        }
        crash.locationProvider = { [weak self] in self?.location.lastLocation }
    }

    // MARK: - Music now-playing on the cluster

    /// Begins watching the system music player (Apple Music / local library) and pushes
    /// title/artist/album/state to the cluster, matching the Android MusicLink behaviour.
    /// Third-party apps (Spotify etc.) are not exposed by this public API.
    private func startMusicObservers() {
        guard !musicObserversStarted else { return }
        musicObserversStarted = true
        MPMediaLibrary.requestAuthorization { _ in } // needs NSAppleMusicUsageDescription in Info.plist
        musicPlayer.beginGeneratingPlaybackNotifications()
        NotificationCenter.default.addObserver(self, selector: #selector(musicPlaybackChanged),
            name: .MPMusicPlayerControllerNowPlayingItemDidChange, object: musicPlayer)
        NotificationCenter.default.addObserver(self, selector: #selector(musicPlaybackChanged),
            name: .MPMusicPlayerControllerPlaybackStateDidChange, object: musicPlayer)
        logEvent("music_observers_started")
    }

    @objc nonisolated private func musicPlaybackChanged() {
        Task { @MainActor in self.pushNowPlaying() }
    }

    /// Sends the current song to the cluster: title (0x62), artist (0x63), album (0x61) on a
    /// track change, and the state frame (0x60) with position, length and volume each time.
    private func pushNowPlaying() {
        guard isConnected, !documentTransferActive else { return }
        let item = musicPlayer.nowPlayingItem
        let title = item?.title ?? ""
        let artist = item?.artist ?? ""
        let album = item?.albumTitle ?? ""
        let playing = musicPlayer.playbackState == .playing
        let position = musicPlayer.currentPlaybackTime
        let current = Int(position.isFinite && position > 0 ? position : 0)
        let duration = Int(item?.playbackDuration ?? 0)
        let volumePct = Int((AVAudioSession.sharedInstance().outputVolume * 100).rounded())

        let trackKey = "\(title)|\(artist)|\(album)"
        if trackKey != lastPushedTrackKey {
            lastPushedTrackKey = trackKey
            enqueueWrite(label: "music_title_0x62", data: makeTextFrame(id: 0x62, text: title))
            enqueueWrite(label: "music_artist_0x63", data: makeTextFrame(id: 0x63, text: artist))
            enqueueWrite(label: "music_album_0x61", data: makeTextFrame(id: 0x61, text: album))
        }
        enqueueWrite(label: "music_state_0x60", data: makeMusicStateFrame(
            playing: playing,
            curMin: current / 60, curSec: current % 60,
            totMin: duration / 60, totSec: duration % 60,
            volumePct: volumePct))
    }

    /// Music state frame, byte-for-byte like Android musicStateFrame / TVS returnPlayPauseStateApache:
    /// body[1]&[12]=state (0 playing, 1 paused), body[2]=1, body[3]=curMin, body[4]=curSec,
    /// body[5]=volume%, body[10]=totMin, body[11]=totSec.  (body index k = frame index k+2.)
    private func makeMusicStateFrame(playing: Bool, curMin: Int, curSec: Int, totMin: Int, totSec: Int, volumePct: Int) -> Data {
        let state: UInt8 = playing ? 0 : 1
        var body = [UInt8](repeating: 0, count: 17)
        body[1] = state
        body[2] = 1
        body[3] = UInt8(clamping: curMin)
        body[4] = UInt8(clamping: curSec)
        body[5] = UInt8(clamping: volumePct)
        body[10] = UInt8(clamping: totMin)
        body[11] = UInt8(clamping: totSec)
        body[12] = state
        return makeAppFrame(id: 0x60, body: body)
    }

    private func makeCustomTextFrame(text: String, marker: UInt8) -> Data {
        let bytes = text.unicodeScalars.prefix(15).map { scalar -> UInt8 in
            scalar.isASCII ? UInt8(scalar.value) : UInt8(ascii: "X")
        }
        return makeAppFrame(id: 0x4C, body: [0x00, marker] + bytes)
    }

    private func makeTextFrame(id: UInt8, text: String) -> Data {
        let bytes = text.unicodeScalars.prefix(17).map { scalar -> UInt8 in
            scalar.isASCII ? UInt8(scalar.value) : UInt8(ascii: "X")
        }
        return makeAppFrame(id: id, body: bytes)
    }

    private func makeMobileStatusFrame(now: Date = Date()) -> Data {
        UIDevice.current.isBatteryMonitoringEnabled = true
        let batteryPercent: Int
        if UIDevice.current.batteryLevel >= 0 {
            batteryPercent = Int((UIDevice.current.batteryLevel * 100).rounded())
        } else {
            batteryPercent = 80
        }
        let batteryBucket: UInt8
        switch batteryPercent {
        case ..<10: batteryBucket = 0
        case ..<20: batteryBucket = 1
        case ..<40: batteryBucket = 2
        case ..<60: batteryBucket = 3
        case ..<80: batteryBucket = 4
        default: batteryBucket = 5
        }

        let parts = Calendar.current.dateComponents([.hour, .minute, .second, .day, .month, .year], from: now)
        let hour24 = parts.hour ?? 0
        let mockSignalLevel: UInt8 = 3
        var body = [UInt8](repeating: 0, count: 17)
        body[0] = (mockSignalLevel << 4) | batteryBucket
        body[1] = 0x78
        body[4] = UInt8(hour24 % 12 == 0 ? 12 : hour24 % 12)
        body[5] = UInt8(parts.minute ?? 0)
        body[6] = UInt8(parts.second ?? 0)
        body[7] = hour24 >= 12 ? 1 : 0
        body[9] = 0 // Android network type has no direct iOS equivalent here.
        body[10] = UInt8(parts.day ?? 1)
        body[11] = UInt8(parts.month ?? 1)
        body[12] = UInt8((parts.year ?? 2000) % 100)

        logEvent("mobile_status_frame_built", details: [
            "frame_id": "4A",
            "battery_percent": batteryPercent,
            "battery_bucket": batteryBucket,
            "signal_level": mockSignalLevel,
            "signal_is_mock": true,
            "network_type": 0,
            "network_type_is_unknown": true
        ])
        return makeAppFrame(id: 0x4A, body: body)
    }

    private func makeAppFrame(id: UInt8, body: [UInt8]) -> Data {
        var padded = Array(body.prefix(17))
        if padded.count < 17 { padded.append(contentsOf: repeatElement(0, count: 17 - padded.count)) }
        var frame: [UInt8] = [0x5B, id]
        frame.append(contentsOf: padded.map { $0 ^ 0xEA })
        frame.append(0xFF)
        return Data(frame)
    }

    private func enqueueWrite(label: String, data: Data) {
        writeQueue.append(PendingWrite(label: label, data: data))
        logEvent("write_queued", details: ["label": label, "length": data.count, "wire_hex": data.map { String(format: "%02X", $0) }.joined(separator: " ")])
        writeNextIfPossible()
    }

    private func writeNextIfPossible() {
        guard writeInFlight == nil, let pending = writeQueue.first else { return }
        guard let connectedPeripheral, connectedPeripheral.state == .connected,
              let writeCharacteristic else {
            logEvent("write_not_sent", details: ["label": pending.label, "reason": "GATT write characteristic or connection unavailable"])
            return
        }
        writeQueue.removeFirst()
        writeInFlight = pending
        let wireBytes = [UInt8](pending.data)
        if !pending.label.hasPrefix("nav_") { logEvent("write_tx", details: [
            "label": pending.label,
            "characteristic": writeCharacteristic.uuid.uuidString,
            "length": wireBytes.count,
            "wire_hex": wireBytes.map { String(format: "%02X", $0) }.joined(separator: " "),
            "decoded_hex": decodedWriteBytes(pending.data).map { String(format: "%02X", $0) }.joined(separator: " "),
            "mapping_note": writeMappingNote(pending.data)
        ]) } // turns repeat every 0.4 s and hold road names
        connectedPeripheral.writeValue(pending.data, for: writeCharacteristic, type: .withResponse)
    }

    private func startSessionLog() {
        try? sessionLogHandle?.close()
        sessionLogHandle = nil
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = .current
        formatter.dateFormat = "yyyyMMdd_HHmmss_SSS"
        let filename = "ble_session_\(formatter.string(from: Date())).jsonl"
        let root = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("TVSBikeLogs", isDirectory: true)
        do {
            try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
            let url = root.appendingPathComponent(filename)
            FileManager.default.createFile(atPath: url.path, contents: nil)
            sessionLogURL = url
            sessionLogHandle = try FileHandle(forWritingTo: url)
            logEvent("session_started", details: ["app": "TVSBike iOS", "read_only": false, "phone_to_bike_writes_enabled": true])
        } catch {
            sessionLogURL = nil
            print("[TVSBike BLE] Could not create session log: \(error.localizedDescription)")
        }
    }

    private func logEvent(_ event: String, details: [String: Any] = [:]) {
        var record: [String: Any] = ["timestamp": logTimestampFormatter.string(from: Date()), "event": event]
        details.forEach { record[$0.key] = $0.value }
        guard let data = try? JSONSerialization.data(withJSONObject: record, options: [.sortedKeys]),
              let json = String(data: data, encoding: .utf8) else { return }
        // Also mirror every event to Xcode's debug console for live debugging.
        print("[TVSBike BLE] \(json)")
        guard let line = (json + "\n").data(using: .utf8) else { return }
        try? sessionLogHandle?.write(contentsOf: line)
    }

    private func logNotification(_ raw: [UInt8]) {
        guard raw.count >= 2 else {
            logEvent("bike_notification_rx", details: [
                "length": raw.count,
                "wire_hex": raw.map { String(format: "%02X", $0) }.joined(separator: " "),
                "decoded_hex": raw.map { String(format: "%02X", $0) }.joined(separator: " "),
                "mapping_note": "Short malformed notification; no frame ID available."
            ])
            return
        }
        let frameID = raw[1]
        let isMusicCommand = raw[0] == 0x5A && frameID == 0x6B
        var decoded = raw
        if !isMusicCommand, raw.count > 3 {
            for index in 2..<(raw.count - 1) { decoded[index] ^= 0xEA }
        }
        let sensitive = (raw[0] == 0x5A && frameID == 0x7D) || (raw[0] == 0x5B && frameID == 0x42)
        let payloadBytes = Array(decoded.dropFirst(2).dropLast())
        let byteMap: [[String: Any]] = payloadBytes.enumerated().map { offset, value in
            let byteIndex = offset + 2
            return [
                "byte_index": byteIndex,
                "value": String(format: "%02X", value),
                "mapping": bikeByteMapping(frameID: frameID, byteIndex: byteIndex)
            ]
        }
        logEvent("bike_notification_rx", details: [
            "frame_id": String(format: "0x%02X", frameID),
            "length": raw.count,
            "wire_hex": sensitive ? "REDACTED_IDENTIFIER_FRAME" : raw.map { String(format: "%02X", $0) }.joined(separator: " "),
            "decoded_hex": sensitive ? "REDACTED_IDENTIFIER_FRAME" : decoded.map { String(format: "%02X", $0) }.joined(separator: " "),
            "payload_bytes_with_mappings": sensitive ? [] : byteMap,
            "mapping_note": "Every received notification is logged. Byte indexes are zero-based offsets in the decoded frame; unknown bytes are marked as unmapped."
        ])
    }

    private func decodedWriteBytes(_ data: Data) -> [UInt8] {
        var bytes = [UInt8](data)
        guard bytes.count > 3 else { return bytes }
        let isAppFrame = bytes[0] == 0x5B && [0x4A, 0x4C, 0x52, 0x60, 0x61, 0x62, 0x63].contains(bytes[1])
        let isDocumentFrame = bytes[0] == 0x5A && (bytes[1] == 0x53 || bytes[1] == 0x55)
        if isAppFrame || isDocumentFrame {
            for index in 2..<(bytes.count - 1) { bytes[index] ^= 0xEA }
        }
        return bytes
    }

    private func writeMappingNote(_ data: Data) -> String {
        let bytes = [UInt8](data)
        guard bytes.count >= 2 else { return "unframed data" }
        switch (bytes[0], bytes[1]) {
        case (0x5B, 0x4A): return "Phone status: signal/battery, overspeed, time/date, call and network fields; see protocol docs section 2.1."
        case (0x5B, 0x4C): return "Custom display line 1: decoded payload starts 00 01, then up to 15 ASCII characters; empty marked text clears the line."
        case (0x5B, 0x52): return "Rider name text frame; ASCII name in decoded payload."
        case (0x5A, 0x53): return "Digi Docs transfer initialization/completion metadata."
        case (0x5A, 0x55): return "Digi Docs chunk: sequence number, image bytes, checksum."
        default: return "Frame layout not mapped in the iOS write logger."
        }
    }

    private func bikeByteMapping(frameID: UInt8, byteIndex: Int) -> String {
        switch (frameID, byteIndex) {
        case (0x10, 2): return "speedKph"
        case (0x10, 3...5): return "odometerKm, tenths of km"
        case (0x10, 6): return "fuelPercent"
        case (0x10, 7): return "averageSpeedKph"
        case (0x10, 8): return "mileageRaw, scale unconfirmed"
        case (0x10, 9): return "topSpeedKph"
        case (0x10, 10): return "throttlePercent"
        case (0x10, 11): return "switchStatusRaw and locationTagRaw alias"
        case (0x10, 12): return "zeroTo60Seconds, tenths"
        case (0x10, 13): return "averageMileageRaw, scale unconfirmed"
        case (0x10, 14...15): return "tripFMeterRaw"
        case (0x10, 16...17): return "engineRPM"
        case (0x10, 18): return "frame checksum"
        case (0x11, 2): return "vehicleDirectionRaw; bit 0x10 is sideStandSensorStatus"
        case (0x11, 3): return "vehicleState1Raw; bit 0x40 sideStandStatus, set=Down, clear=Up"
        case (0x11, 4): return "serviceReminderRaw"
        case (0x11, 5): return "gear"
        case (0x11, 6): return "vehicleState2Raw and batteryVoltageRaw alias"
        case (0x11, 7): return "softwareVersionRaw"
        case (0x11, 8): return "milBlinkCodeRaw"
        case (0x11, 9): return "vehicleModelRaw"
        case (0x11, 10): return "vehicleDiagnosticsRaw"
        case (0x11, 11): return "reserved"
        case (0x11, 12): return "turnSignalCode: 0 off, 1 right, 2 left, 3 hazard"
        case (0x11, 13): return "engineTemperatureRaw, tellTaleStatusRaw and reserve alias"
        case (0x11, 14): return "screenMatrixRaw"
        case (0x11, 15): return "vehicleState3Raw"
        case (0x11, 16): return "absMilBlinkCodeRaw"
        case (0x11, 17): return "rideModeCode is low nibble; full byte retained as vehicleModeRaw"
        case (0x11, 18): return "frame checksum"
        case (0x12, 2): return "leanAngleRaw"
        case (0x12, 3...4): return "cruisingRangeRaw, scale unconfirmed"
        case (0x12, 5): return "wheelAngleOffsetRaw"
        case (0x12, 6): return "accelerationRaw"
        case (0x12, 7): return "torqueRaw"
        case (0x12, 8...9): return "Trip A distance, tenths of km"
        case (0x12, 10): return "Trip A time hours"
        case (0x12, 11): return "Trip A time minutes"
        case (0x12, 12): return "tripMileageRaw, scale unconfirmed"
        case (0x12, 13...14): return "tripFuelRaw, scale unconfirmed"
        case (0x12, 15): return "overspeedThreshold, km/h"
        case (0x12, 16): return "overspeedSettingRaw"
        case (0x12, 17): return "reserved/unmapped; observed as 00"
        case (0x12, 18): return "frame checksum"
        case (0x5F, 18): return "frame checksum; payload layout remains unmapped"
        case (0x5F, _): return "unmapped payload; retained as raw hex"
        case (0x6B, 2): return "music command: 2 Down, 3 Enter, 4 Back"
        case (0x6B, 3...18): return "padding/reserved; zero-filled in observed commands"
        case (0x6B, _): return "unmapped music-command byte"
        default: return "not currently mapped by the app"
        }
    }

    private func handleNotification(_ data: Data) {
        let raw = [UInt8](data)
        logNotification(raw)
        notificationCount += 1
        lastFrameTime = Date()
        lastWireFrameHex = raw.map { String(format: "%02X", $0) }.joined(separator: " ")
        let now = Date()
        if didStartPhoneStatus, !documentTransferActive,
           let lastQueuedAt = lastMobileStatusQueuedAt,
           now.timeIntervalSince(lastQueuedAt) >= 2,
           isConnected {
            lastMobileStatusQueuedAt = now
            enqueueWrite(label: "mobile_status_0x4A_periodic", data: makeMobileStatusFrame(now: now))
        }
        // Apache document progress notifications are 23 bytes: the standard
        // 0x54 fields are followed by the bike's "Document N" label.
        if raw.count >= 9, raw[0] == 0x5A, raw[1] == 0x54, raw.last == 0xFF {
            var frame = raw
            for index in 2..<(frame.count - 1) { frame[index] ^= 0xEA }
            latestDocumentAck = (Int(frame[5]) << 8) | Int(frame[6])
            latestDocumentAckStatus = frame[7]
            latestDocumentAckFlag = frame.count > 8 ? frame[8] : 0
            docAckPending = true
            frameCounts[0x54, default: 0] += 1
            lastFrameSummary = "Document transfer: frame \(latestDocumentAck), status \(frame[7])"
            logEvent("document_ack_received", details: [
                "length": raw.count,
                "frame": latestDocumentAck,
                "status": Int(frame[7]),
                "label": frame.count > 9
                    ? String(bytes: frame[9..<min(19, frame.count - 1)], encoding: .ascii) ?? ""
                    : ""
            ])
            return
        }

        guard raw.count == 20, raw[19] == 0xFF else {
            malformedFrameCount += 1
            lastFrameSummary = "Unexpected frame format: \(raw.count) bytes, trailer \(raw.last.map { String(format: "%02X", $0) } ?? "none")"
            return
        }

        // The captured Apache 0x6B music-command notification is not XOR-obfuscated.
        if raw[0] == 0x5A, raw[1] == 0x6B {
            frameCounts[0x6B, default: 0] += 1
            lastFrameSummary = "Bike music command: \(raw[2])"
            handleBikeMusicCommand(raw[2])
            return
        }

        var frame = raw
        for index in 2..<19 {
            frame[index] ^= 0xEA
        }
        guard frame[0] == 0x5A else {
            malformedFrameCount += 1
            lastFrameSummary = String(format: "Unknown frame header 0x%02X (ID 0x%02X)", frame[0], frame[1])
            return
        }
        let frameID = frame[1]
        frameCounts[frameID, default: 0] += 1
        lastFrameSummary = String(format: "Received frame 0x%02X", frameID)

        // Full Android-parity decode into the named telemetry map that the dashboard reads.
        let decoded = BikeDecoder.decode(raw)
        if !decoded.isEmpty { bikeData.merge(decoded) { _, new in new } }

        switch frameID {
        case 0x10:
            telemetry.speedKph = Int(frame[2])
            telemetry.odometerKm = Double((Int(frame[3]) << 16) | (Int(frame[4]) << 8) | Int(frame[5])) / 10
            telemetry.fuelPercent = Int(frame[6])
            telemetry.averageSpeedKph = Int(frame[7])
            telemetry.recordedTopSpeedKph = Int(frame[9])
            telemetry.throttlePercent = Int(frame[10])
            telemetry.zeroTo60Seconds = Double(frame[12]) / 10
            telemetry.engineRPM = (Int(frame[16]) << 8) | Int(frame[17])
            telemetry.mileageRaw = Int(frame[8])
            telemetry.switchStatusRaw = Int(frame[11])
            telemetry.locationTagRaw = Int(frame[11])
            telemetry.averageMileageRaw = Int(frame[13])
            telemetry.tripFMeterRaw = (Int(frame[14]) << 8) | Int(frame[15])
        case 0x11:
            telemetry.gear = Int(frame[5])
            telemetry.turnSignalCode = Int(frame[12])
            // ApacheClusterDataReceiver reads DATA_ID_5A_11[17], then masks
            // its low nibble to obtain the ride mode code.
            telemetry.rideModeCode = Int(frame[17] & 0x0F)
            telemetry.vehicleDirectionRaw = Int(frame[2])
            telemetry.vehicleState1Raw = Int(frame[3])
            // APK ApacheClusterDataReceiver extracts State1 bit 7 (mask 0x40)
            // and VehicleDirection2 bit 5 (mask 0x10); positions are 1-based.
            telemetry.sideStandStatus = (frame[3] & 0x40) != 0
            telemetry.sideStandSensorStatus = (frame[2] & 0x10) != 0
            telemetry.serviceReminderRaw = Int(frame[4])
            telemetry.vehicleState2Raw = Int(frame[6])
            telemetry.batteryVoltageRaw = Int(frame[6])
            telemetry.softwareVersionRaw = Int(frame[7])
            telemetry.milBlinkCodeRaw = Int(frame[8])
            telemetry.vehicleModelRaw = Int(frame[9])
            telemetry.vehicleDiagnosticsRaw = Int(frame[10])
            telemetry.reserve3Raw = Int(frame[11])
            telemetry.reserve14Raw = Int(frame[13])
            telemetry.engineTemperatureRaw = Int(frame[13])
            telemetry.tellTaleStatusRaw = Int(frame[13])
            telemetry.screenMatrixRaw = Int(frame[14])
            telemetry.vehicleState3Raw = Int(frame[15])
            telemetry.absMilBlinkCodeRaw = Int(frame[16])
            telemetry.vehicleModeRaw = Int(frame[17])
        case 0x12:
            telemetry.leanAngleRaw = Int(frame[2])
            telemetry.cruisingRangeRaw = (Int(frame[3]) << 8) | Int(frame[4])
            telemetry.wheelAngleOffsetRaw = Int(frame[5])
            telemetry.accelerationRaw = Int(frame[6])
            telemetry.torqueRaw = Int(frame[7])
            telemetry.tripDistanceRaw = (Int(frame[8]) << 8) | Int(frame[9])
            telemetry.tripTimeHoursRaw = Int(frame[10])
            telemetry.tripTimeMinutesRaw = Int(frame[11])
            telemetry.tripMileageRaw = Int(frame[12])
            telemetry.tripFuelRaw = (Int(frame[13]) << 8) | Int(frame[14])
            telemetry.overspeedThresholdRaw = Int(frame[15])
            telemetry.overspeedSettingRaw = Int(frame[16])
        case 0x5F:
            telemetry.unknown5FPayloadHex = frame[2..<19]
                .map { String(format: "%02X", $0) }
                .joined(separator: " ")
        default:
            break
        }

        if frameID == 0x10, !decoded.isEmpty { feedSpeed() }
        if frameID == 0x10 || frameID == 0x11 || frameID == 0x12 {
            runRideAlerts()
        }
    }

    /// Feeds the decoded bike values and user settings into the ride-alerts engine, as Android does.
    private func runRideAlerts() {
        var options = AlertsEngine.Options()
        options.overspeed = settings.on(AppSettings.Key.alertOverspeed)
        options.limitKph = settings.overspeedLimit
        options.limitFromBike = settings.on(AppSettings.Key.overspeedFromBike)
        options.bike = settings.on(AppSettings.Key.alertBike)
        options.stand = settings.on(AppSettings.Key.alertStand)
        options.indicator = settings.on(AppSettings.Key.alertIndicator)
        options.breaks = settings.on(AppSettings.Key.alertBreak)
        options.tyres = settings.on(AppSettings.Key.alertTpms)
        options.tyreLow = settings.number(AppSettings.Key.tpmsLow, 18)
        options.tyreHigh = settings.number(AppSettings.Key.tpmsHigh, 40)
        options.breakMinutes = settings.number(AppSettings.Key.breakMinutes, 90)
        options.breakKm = settings.number(AppSettings.Key.breakKm, 100)

        var inputs = AlertsEngine.Inputs()
        inputs.speedKph = bikeInt("speedKph")
        inputs.engineRPM = bikeInt("engineRPM")
        inputs.fuelPercent = bikeInt("fuelPercent")
        inputs.batteryVoltage = bikeInt("batteryVoltage")
        inputs.engineTemperatureC = bikeInt("engineTemperatureC")
        inputs.engineWarning = bikeBool("engineWarning")
        inputs.serviceDue = bikeBool("serviceDue")
        inputs.frontTyrePsi = bikeData["frontTyrePsi"].flatMap { Double($0) }
        inputs.rearTyrePsi = bikeData["rearTyrePsi"].flatMap { Double($0) }
        inputs.sideStandStatus = bikeBool("sideStandStatus")
        inputs.engineStopSwitch = bikeBool("engineStopSwitch")
        inputs.turnSignalCode = bikeInt("turnSignalCode")
        inputs.odometerKm = bikeData["odometerKm"].flatMap { Double($0) }
        inputs.bikeOverspeedLimitKph = bikeInt("bikeOverspeedLimitKph")
        inputs.bikeOverspeedOn = bikeBool("bikeOverspeedOn")

        rideAlerts.update(inputs, options: options,
                          speakAlerts: settings.on(AppSettings.Key.speakAlerts),
                          beepEnabled: settings.on(AppSettings.Key.alertBeep))
    }

    private func bikeInt(_ key: String) -> Int? {
        bikeData[key].flatMap { Double($0) }.map { Int($0.rounded()) }
    }

    private func bikeBool(_ key: String) -> Bool? { bikeData[key].map { $0 == "true" } }

    /// Only frame 0x10 carries a new speed, so sprint timing is not fed stale repeats.
    private func feedSpeed() {
        guard let speed = bikeInt("speedKph") else { return }
        crash.onSpeed(speed)
        rideMetrics.feed(speed, Date().timeIntervalSince1970 * 1000)
        bikeData["accelerationG"] = String(format: "%.2f", rideMetrics.accelerationG)
        bikeData["maxAccelerationG"] = String(format: "%.2f", rideMetrics.maxAccelerationG)
        bikeData["maxDecelerationG"] = String(format: "%.2f", rideMetrics.maxDecelerationG)
        if rideMetrics.zeroTo60 >= 0 { bikeData["sessionZeroTo60"] = String(format: "%.1f", rideMetrics.zeroTo60) }
        if rideMetrics.zeroTo100 >= 0 { bikeData["sessionZeroTo100"] = String(format: "%.1f", rideMetrics.zeroTo100) }
    }

    /// Queues a navigation frame. Turns repeat every 0.4 s, so a frame that is still waiting is
    /// replaced instead of piling up behind a slow link.
    private func sendNavigationFrame(_ data: Data, label: String) -> Bool {
        guard isConnected, writeCharacteristic != nil, !documentTransferActive else { return false }
        if let waiting = writeQueue.firstIndex(where: { $0.label == label }) {
            writeQueue[waiting] = PendingWrite(label: label, data: data)
        } else {
            writeQueue.append(PendingWrite(label: label, data: data))
        }
        writeNextIfPossible()
        return true
    }

    func resetRideMetrics() {
        rideMetrics.reset()
        for key in ["accelerationG", "maxAccelerationG", "maxDecelerationG", "sessionZeroTo60", "sessionZeroTo100"] {
            bikeData[key] = nil
        }
    }

    private func handleBikeMusicCommand(_ command: UInt8) {
        let now = ProcessInfo.processInfo.systemUptime
        if lastMusicCommand == command, now - lastMusicCommandAt <= 0.1 {
            logEvent("music_command_duplicate_ignored", details: ["bike_command": Int(command)])
            return
        }
        lastMusicCommand = command
        lastMusicCommandAt = now

        let action: BikeMusicAction
        switch command {
        case 2: action = downDoublePressAction
        case 3: action = enterDoublePressAction
        case 4: action = backDoublePressAction
        default:
            logEvent("music_command_unmapped", details: ["bike_command": Int(command)])
            return
        }
        logEvent("music_command_action", details: ["bike_command": Int(command), "action": action.rawValue])
        let player = MPMusicPlayerController.systemMusicPlayer
        switch action {
        case .none: break
        case .nextTrack: player.skipToNextItem()
        case .previousTrack: player.skipToPreviousItem()
        case .play: player.play()
        case .pause: player.pause()
        case .toggle:
            if player.playbackState == .playing { player.pause() } else { player.play() }
        }
    }

    func sendDocument(image: UIImage, name: String, pictureNumber: Int) async throws {
        guard isConnected, let peripheral = connectedPeripheral, let characteristic = writeCharacteristic else {
            throw DocumentTransferError.notConnected
        }
        guard (1...3).contains(pictureNumber) else { throw DocumentTransferError.invalidPictureNumber }
        guard !documentTransferActive else { throw DocumentTransferError.alreadySending }
        let payload = try Self.makeDocumentPayload(from: image)
        let chunkSize = 128
        let totalFrames = (payload.count + chunkSize - 1) / chunkSize
        guard totalFrames > 0, totalFrames <= 6000 else { throw DocumentTransferError.imageTooLarge }
        documentBackgroundTask = UIApplication.shared.beginBackgroundTask(withName: "RTR Link Digi Docs transfer") { [weak self] in
            guard let self else { return }
            self.logEvent("document_background_time_expired", details: ["sent_frames": Int(self.documentTransferProgress * Double(totalFrames))])
            let expiredTask = self.documentBackgroundTask
            self.documentBackgroundTask = .invalid
            if expiredTask != .invalid { UIApplication.shared.endBackgroundTask(expiredTask) }
        }
        let safeName = String(name.unicodeScalars.prefix(10).map { $0.isASCII ? Character($0) : " " })
        documentTransferActive = true
        documentTransferProgress = 0
        documentTransferMessage = "Starting transfer…"
        latestDocumentAck = 0
        latestDocumentAckStatus = nil
        latestDocumentAckFlag = 0
        docAckPending = false
        logEvent("document_transfer_started", details: ["picture_number": pictureNumber, "frames": totalFrames, "payload_bytes": payload.count])
        defer {
            documentTransferActive = false
            if documentBackgroundTask != .invalid {
                UIApplication.shared.endBackgroundTask(documentBackgroundTask)
                documentBackgroundTask = .invalid
            }
        }
        do {
            // Init with frame number 0 — then the cluster drives the transfer.
            try await sendDocumentPacket(Self.documentInit(picture: pictureNumber, total: totalFrames, current: 0, status: 1, name: safeName), label: "document_init", peripheral: peripheral, characteristic: characteristic)
            docAckPending = false
            var confirmed = false
            var windows = 0
            let overallDeadline = Date().addingTimeInterval(180)
            // Cluster-driven window loop, matching TVS observeDocTransferFromCluster -> handleImageTransfer:
            // the cluster replies with frame 0x54 giving the next frame index (0-based), a status (byte 7),
            // and a flag (byte 8). We send the 20-frame window it asks for until it reports COMPLETE (3).
            while Date() < overallDeadline {
                guard let ack = try await waitForNextDocAck(timeout: 12) else { break } // cluster went silent
                if ack.status == 3 { confirmed = true; break }
                if ack.status == 0x20 { throw DocumentTransferError.slotFull }
                var from = ack.frame
                if ack.status == 1 && ack.flag == 2 && from > 0 { from -= 1 } // re-transmission
                let end = min(from + 20, totalFrames)
                var idx = from
                while idx < end {
                    guard isConnected else { throw DocumentTransferError.disconnected }
                    let seq = idx + 1 // chunk sequence is 1-based
                    let start = idx * chunkSize
                    if start < payload.count {
                        let stop = min(start + chunkSize, payload.count)
                        let chunk = payload.subdata(in: start..<stop)
                        try await sendDocumentPacket(Self.documentChunk(sequence: seq, chunk: chunk), label: "document_chunk_\(seq)", peripheral: peripheral, characteristic: characteristic)
                        try await Task.sleep(for: .milliseconds(50)) // TVS inter-frame delay
                    }
                    idx += 1
                }
                documentTransferProgress = min(1.0, Double(end) / Double(totalFrames))
                documentTransferMessage = "Sending… \(Int(documentTransferProgress * 100))%"
                windows += 1
            }
            if confirmed {
                documentTransferProgress = 1
                documentTransferMessage = "Bike confirmed the document."
                logEvent("document_transfer_completed", details: ["windows": windows])
                await sendDocumentDisplayMessage(name: name, peripheral: peripheral, characteristic: characteristic)
            } else {
                documentTransferMessage = "Sent the image data; the bike did not confirm. Check its display."
                logEvent("document_transfer_unconfirmed", details: ["windows": windows, "frames": totalFrames])
            }
        } catch {
            documentTransferMessage = "Transfer failed: \(error.localizedDescription)"
            logEvent("document_transfer_failed", details: ["error": error.localizedDescription])
            throw error
        }
    }

    /// Waits for the next cluster 0x54 response; returns nil on timeout.
    private func waitForNextDocAck(timeout: Int) async throws -> (status: UInt8, frame: Int, flag: UInt8)? {
        let deadline = Date().addingTimeInterval(TimeInterval(timeout))
        while Date() < deadline {
            if docAckPending {
                docAckPending = false
                return (latestDocumentAckStatus ?? 0, latestDocumentAck, latestDocumentAckFlag)
            }
            guard isConnected else { throw DocumentTransferError.disconnected }
            try await Task.sleep(for: .milliseconds(100))
        }
        return nil
    }

    private func sendDocumentDisplayMessage(name: String, peripheral: CBPeripheral, characteristic: CBCharacteristic) async {
        // Do not let a pending welcome clear erase a newer document message.
        welcomeClearTask?.cancel()
        let shortName = String(name.unicodeScalars.prefix(10).map { $0.isASCII ? String($0) : "X" }.joined())
        let displayText = "\(shortName) Done"
        do {
            try await sendDocumentPacket(
                // Marker 0x01 invokes the bike's personalized welcome line
                // ("Hi … have a nice ride"). Captured free-form text uses 0x41.
                makeCustomTextFrame(text: displayText, marker: 0x41),
                label: "document_uploaded_display_0x4C",
                peripheral: peripheral,
                characteristic: characteristic
            )
            logEvent("document_upload_displayed", details: ["text": String(displayText.unicodeScalars.prefix(15).map { $0.isASCII ? String($0) : "X" }.joined()), "frame_id": "4C"])
            try await Task.sleep(for: .seconds(2))
            guard isConnected else {
                logEvent("document_upload_display_clear_skipped", details: ["reason": "bike disconnected"])
                return
            }
            try await sendDocumentPacket(
                // The captured clear frame has an all-zero text body.
                makeCustomTextFrame(text: "", marker: 0x00),
                label: "document_uploaded_display_clear_0x4C",
                peripheral: peripheral,
                characteristic: characteristic
            )
            logEvent("document_upload_display_cleared", details: ["frame_id": "4C"])
        } catch {
            logEvent("document_upload_display_failed", details: ["error": error.localizedDescription])
        }
    }

    private func sendDocumentPacket(_ data: Data, label: String, peripheral: CBPeripheral, characteristic: CBCharacteristic) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            writeQueue.append(PendingWrite(label: label, data: data, continuation: continuation))
            writeNextIfPossible()
        }
        guard isConnected else { throw DocumentTransferError.disconnected }
    }

    private func waitForDocumentAck(atLeast frame: Int, timeout: Int = 8) async throws {
        let deadline = Date().addingTimeInterval(TimeInterval(timeout))
        while Date() < deadline {
            if latestDocumentAck >= frame {
                guard latestDocumentAckStatus == 1 else { throw DocumentTransferError.bikeRejected(latestDocumentAckStatus ?? 0) }
                return
            }
            guard isConnected else { throw DocumentTransferError.disconnected }
            try await Task.sleep(for: .milliseconds(100))
        }
        throw DocumentTransferError.acknowledgementTimeout(frame)
    }

    private func waitForDocumentCompletion(atLeast frame: Int, timeout: Int = 8) async throws {
        let deadline = Date().addingTimeInterval(TimeInterval(timeout))
        while Date() < deadline {
            if latestDocumentAck >= frame, latestDocumentAckStatus == 3 { return }
            guard isConnected else { throw DocumentTransferError.disconnected }
            try await Task.sleep(for: .milliseconds(100))
        }
        throw DocumentTransferError.acknowledgementTimeout(frame)
    }

    // 17-byte body → 20-byte frame, matching TVS byteArrayForInitImageTransfer:
    // [0x5A][0x53][picNo][total BE16][frameNo BE16][status][extra][name<=10][pad][0xFF].
    private static func documentInit(picture: Int, total: Int, current: Int, status: UInt8, name: String) -> Data {
        var body: [UInt8] = [UInt8(picture), UInt8((total >> 8) & 0xff), UInt8(total & 0xff), UInt8((current >> 8) & 0xff), UInt8(current & 0xff), status, picture == 4 ? 5 : (picture == 5 ? 10 : 0)]
        body.append(contentsOf: name.utf8.prefix(10))
        body += repeatElement(0, count: max(0, 17 - body.count))
        body = Array(body.prefix(17))
        return Data([0x5a, 0x53] + body.map { $0 ^ 0xea } + [0xff])
    }

    // One image data frame, matching TVS byteArrayForImageTransfer:
    // [0x5A][0x55][seq BE16][128 data, zero-padded][0x00][0xFF]. The byte before the
    // trailer is a constant 0x00 — TVS does NOT put a checksum there.
    private static func documentChunk(sequence: Int, chunk: Data) -> Data {
        var data = Array(chunk.prefix(128))
        data += repeatElement(0, count: 128 - data.count)
        let sequenceBytes = [UInt8((sequence >> 8) & 0xff), UInt8(sequence & 0xff)]
        let body = sequenceBytes + data + [0x00] // 0x00 before the 0xFF trailer
        return Data([0x5a, 0x55] + body.map { $0 ^ 0xea } + [0xff])
    }

    // The image payload for the cluster, matching TVS BLEImageTransferUtils.getTotalByteArray:
    // the 800×480 bitmap compressed to PNG. The cluster decodes the PNG — it is NOT raw RGB565.
    private static func makeDocumentPayload(from image: UIImage) throws -> Data {
        let width: CGFloat = 800, height: CGFloat = 480
        let format = UIGraphicsImageRendererFormat.default()
        format.scale = 1          // exactly 800×480 pixels, not ×deviceScale
        format.opaque = true
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: width, height: height), format: format)
        let rendered = renderer.image { ctx in
            // Black canvas, aspect-fit the cropped image (matches Android FIT_CENTER on an 800×480 canvas).
            UIColor.black.setFill()
            ctx.fill(CGRect(x: 0, y: 0, width: width, height: height))
            let fit = min(width / image.size.width, height / image.size.height)
            let drawWidth = image.size.width * fit
            let drawHeight = image.size.height * fit
            image.draw(in: CGRect(x: (width - drawWidth) / 2, y: (height - drawHeight) / 2, width: drawWidth, height: drawHeight))
        }
        guard let png = rendered.pngData() else { throw DocumentTransferError.invalidImage }
        return png
    }

    enum DocumentTransferError: LocalizedError {
        case notConnected, disconnected, invalidImage, invalidPictureNumber, alreadySending, imageTooLarge, slotFull
        case acknowledgementTimeout(Int), bikeRejected(UInt8)
        var errorDescription: String? {
            switch self {
            case .notConnected: return "Connect to the bike before sending a document."
            case .disconnected: return "The bike disconnected during the transfer."
            case .invalidImage: return "This image could not be prepared for the bike."
            case .invalidPictureNumber: return "Choose one of the three bike document slots."
            case .alreadySending: return "A document is already being sent."
            case .imageTooLarge: return "This image is larger than the bike transfer limit. Crop it more tightly and try again."
            case .slotFull: return "This slot is full on the bike. Delete it or choose another slot."
            case .acknowledgementTimeout(let frame): return "The bike did not acknowledge frame \(frame)."
            case .bikeRejected(let status): return "The bike reported transfer status \(status)."
            }
        }
    }
}

extension BikeBLEManager: CBCentralManagerDelegate {
    nonisolated func centralManager(_ central: CBCentralManager, willRestoreState dict: [String: Any]) {
        let peripherals = dict[CBCentralManagerRestoredStatePeripheralsKey] as? [CBPeripheral] ?? []
        Task { @MainActor in
            self.logEvent("bluetooth_state_restored", details: [
                "peripheral_count": peripherals.count,
                "scanning_restored": dict[CBCentralManagerRestoredStateScanServicesKey] != nil
            ])
            guard let peripheral = peripherals.first else { return }
            peripheral.delegate = self
            self.connectedPeripheral = peripheral
            self.connectionMessage = "Restoring the TVS bike connection…"
            self.logEvent("restored_peripheral", details: ["name": peripheral.name ?? "TVS bike", "state": peripheral.state.rawValue])
            switch peripheral.state {
            case .connected:
                peripheral.discoverServices(nil)
            case .disconnected:
                self.central.connect(peripheral)
            case .connecting, .disconnecting:
                break // Core Bluetooth is already completing the restored operation.
            @unknown default:
                self.central.connect(peripheral)
            }
        }
    }

    nonisolated func centralManagerDidUpdateState(_ central: CBCentralManager) {
        Task { @MainActor in
            self.bluetoothState = central.state
            switch central.state {
            case .poweredOn:
                self.logEvent("bluetooth_state", details: ["state": "powered_on"])
                self.connectionMessage = "Bluetooth ready. Searching for your TVS bike…"
                if self.wantsConnection { self.scan() }
            case .poweredOff:
                self.logEvent("bluetooth_state", details: ["state": "powered_off"])
                self.connectionMessage = "Bluetooth is turned off."
            case .unauthorized:
                self.logEvent("bluetooth_state", details: ["state": "unauthorized"])
                self.connectionMessage = "Bluetooth permission is not allowed for this app."
            case .unsupported:
                self.logEvent("bluetooth_state", details: ["state": "unsupported"])
                self.connectionMessage = "This device does not support Bluetooth LE."
            case .resetting:
                self.logEvent("bluetooth_state", details: ["state": "resetting"])
                self.connectionMessage = "Bluetooth is resetting…"
            case .unknown:
                self.logEvent("bluetooth_state", details: ["state": "unknown"])
                self.connectionMessage = "Bluetooth state is unknown."
            @unknown default:
                self.logEvent("bluetooth_state", details: ["state": "other"])
                self.connectionMessage = "Bluetooth is unavailable."
            }
        }
    }

    nonisolated func centralManager(
        _ central: CBCentralManager,
        didDiscover peripheral: CBPeripheral,
        advertisementData: [String: Any],
        rssi RSSI: NSNumber
    ) {
        let name = peripheral.name
            ?? advertisementData[CBAdvertisementDataLocalNameKey] as? String
            ?? "Unnamed BLE device"
        let advertisedServices = advertisementData[CBAdvertisementDataServiceUUIDsKey] as? [CBUUID] ?? []
        let isTVSBike = Self.looksLikeTVSBike(name) || advertisedServices.contains(Self.serviceUUID)
        Task { @MainActor in
            let existingIndex = self.devices.firstIndex(where: { $0.id == peripheral.identifier })
            let device = BikeDevice(id: peripheral.identifier, name: name, rssi: RSSI.intValue, peripheral: peripheral)
            if let index = existingIndex {
                self.devices[index] = device
            } else {
                self.devices.append(device)
                self.logEvent("device_discovered", details: ["name": name, "rssi_dbm": RSSI.intValue, "tvsmatch": isTVSBike, "advertised_services": advertisedServices.map(\.uuidString)])
            }
            self.devices.sort { $0.rssi > $1.rssi }
            guard self.scanPurpose == .automatic,
                  isTVSBike,
                  self.wantsConnection,
                  self.connectedPeripheral == nil,
                  self.preferredBikeID == nil || peripheral.identifier == self.preferredBikeID else { return }
            self.connectionMessage = "Found \(name). Connecting automatically…"
            self.connect(to: device)
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        Task { @MainActor in
            guard self.connectedPeripheral?.identifier == peripheral.identifier else {
                self.central.cancelPeripheralConnection(peripheral)
                return
            }
            peripheral.delegate = self
            self.connectionMessage = "Connected. Discovering TVS bike service…"
            self.logEvent("gatt_connected", details: ["name": peripheral.name ?? "Unknown peripheral"])
            peripheral.discoverServices(nil)
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        Task { @MainActor in
            guard self.connectedPeripheral?.identifier == peripheral.identifier else { return }
            self.connectionMessage = "Could not connect: \(error?.localizedDescription ?? "unknown error")"
            self.logEvent("gatt_connect_failed", details: ["error": error?.localizedDescription ?? "unknown error"])
            self.connectedPeripheral = nil
            if self.wantsConnection, self.bluetoothState == .poweredOn {
                self.connectionMessage = "Connection attempt failed. Searching for the bike again…"
                self.central.scanForPeripherals(withServices: [Self.serviceUUID], options: [CBCentralManagerScanOptionAllowDuplicatesKey: false])
            }
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        Task { @MainActor in
            guard self.connectedPeripheral?.identifier == peripheral.identifier else { return }
            self.connectionMessage = error.map { "Disconnected: \($0.localizedDescription)" } ?? "Disconnected from bike."
            self.logEvent("gatt_disconnected", details: ["error": error?.localizedDescription ?? "none", "auto_reconnect": self.wantsConnection])
            self.connectedPeripheral = nil
            self.notifyCharacteristic = nil
            self.writeCharacteristic = nil
            self.rideAlerts.onDisconnected()
            self.location.saveParked()
            self.location.stop()
            self.crash.refresh(bikeConnected: false)
            self.writeInFlight?.continuation?.resume(throwing: DocumentTransferError.disconnected)
            self.writeQueue.forEach { $0.continuation?.resume(throwing: DocumentTransferError.disconnected) }
            self.writeQueue.removeAll()
            self.writeInFlight = nil
            if self.wantsConnection, self.bluetoothState == .poweredOn {
                self.connectionMessage = "Bike disconnected. Searching to reconnect…"
                self.central.scanForPeripherals(withServices: [Self.serviceUUID], options: [CBCentralManagerScanOptionAllowDuplicatesKey: false])
            }
        }
    }
}

private extension BikeBLEManager {
    nonisolated static func looksLikeTVSBike(_ name: String) -> Bool {
        let normalized = name.lowercased().filter { $0.isLetter || $0.isNumber }
        return normalized.contains("tvsrtr310") || normalized.contains("rtr310") || normalized.contains("apache")
    }
}

extension BikeBLEManager: CBPeripheralDelegate {
    nonisolated func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        if let error {
            Task { @MainActor in
                self.connectionMessage = "Service discovery failed: \(error.localizedDescription)"
                self.logEvent("service_discovery_failed", details: ["error": error.localizedDescription])
            }
            return
        }
        let services = peripheral.services ?? []
        let serviceUUIDs = services.map { $0.uuid.uuidString }
        Task { @MainActor in
            self.discoveredServiceUUIDs = serviceUUIDs
            self.logEvent("services_discovered", details: ["services": serviceUUIDs])
        }
        guard let service = services.first(where: { $0.uuid == Self.serviceUUID }) else {
            let found = serviceUUIDs.isEmpty ? "none" : serviceUUIDs.joined(separator: ", ")
            Task { @MainActor in self.connectionMessage = "TVS service not found. Discovered services: \(found)" }
            return
        }
        peripheral.discoverCharacteristics([Self.notifyUUID, Self.writeUUID], for: service)
    }

    nonisolated func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        if let error {
            Task { @MainActor in
                self.connectionMessage = "Characteristic discovery failed: \(error.localizedDescription)"
                self.logEvent("characteristic_discovery_failed", details: ["error": error.localizedDescription])
            }
            return
        }
        let characteristics = (service.characteristics ?? []).map { characteristic in
            ["uuid": characteristic.uuid.uuidString, "properties_raw": characteristic.properties.rawValue] as [String: Any]
        }
        Task { @MainActor in self.logEvent("characteristics_discovered", details: ["service": service.uuid.uuidString, "characteristics": characteristics]) }
        if let write = service.characteristics?.first(where: { $0.uuid == Self.writeUUID }) {
            Task { @MainActor in self.writeCharacteristic = write }
        } else {
            Task { @MainActor in self.logEvent("write_characteristic_missing", details: ["expected_uuid": Self.writeUUID.uuidString]) }
        }
        guard let notify = service.characteristics?.first(where: { $0.uuid == Self.notifyUUID }) else {
            Task { @MainActor in self.connectionMessage = "The bike telemetry characteristic was not found." }
            return
        }
        Task { @MainActor in
            self.notifyCharacteristic = notify
            self.connectionMessage = "Enabling telemetry notifications…"
            self.logEvent("notification_subscription_requested", details: ["characteristic": notify.uuid.uuidString])
        }
        peripheral.setNotifyValue(true, for: notify)
    }

    nonisolated func peripheral(_ peripheral: CBPeripheral, didUpdateNotificationStateFor characteristic: CBCharacteristic, error: Error?) {
        Task { @MainActor in
            if let error {
                self.connectionMessage = "Could not subscribe to telemetry: \(error.localizedDescription)"
                self.logEvent("notification_subscription_failed", details: ["error": error.localizedDescription])
            } else if characteristic.isNotifying {
                self.connectionMessage = "Telemetry notifications active. Starting TVS phone-status exchange…"
                self.logEvent("notification_subscription_active", details: ["characteristic": characteristic.uuid.uuidString])
                self.beginTVSPhoneSession()
            } else {
                self.connectionMessage = "Telemetry notifications stopped."
                self.logEvent("notification_subscription_stopped", details: ["characteristic": characteristic.uuid.uuidString])
            }
        }
    }

    nonisolated func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        if let error {
            Task { @MainActor in
                self.connectionMessage = "Telemetry read/notify error: \(error.localizedDescription)"
                self.logEvent("notification_value_error", details: ["error": error.localizedDescription, "characteristic": characteristic.uuid.uuidString])
            }
            return
        }
        guard characteristic.uuid == Self.notifyUUID, let value = characteristic.value else { return }
        let data = Data(value)
        Task { @MainActor in self.handleNotification(data) }
    }

    nonisolated func peripheral(_ peripheral: CBPeripheral, didWriteValueFor characteristic: CBCharacteristic, error: Error?) {
        Task { @MainActor in
            let pending = self.writeInFlight
            self.writeInFlight = nil
            if let error {
                pending?.continuation?.resume(throwing: error)
            } else {
                pending?.continuation?.resume(returning: ())
            }
            if pending?.label == "nav_0x4E" { self.navigation.delivered(error) }
            if pending?.label.hasPrefix("nav_") != true || error != nil { self.logEvent(error == nil ? "write_response_success" : "write_response_error", details: [
                "label": pending?.label ?? "unknown",
                "characteristic": characteristic.uuid.uuidString,
                "error": error?.localizedDescription ?? "none",
                "att_success_means_bike_received_write": error == nil
            ]) }
            self.writeNextIfPossible()
        }
    }
}
