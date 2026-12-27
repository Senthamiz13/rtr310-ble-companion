import Foundation
import CoreBluetooth
import Combine

struct ObdDevice: Identifiable {
    let id: UUID
    let name: String
    let peripheral: CBPeripheral
}

/// BLE link to an ELM327 adapter plus the manager the OBD screen drives. iOS can only reach
/// Bluetooth-LE ELM327 adapters — classic-Bluetooth (SPP) dongles are not accessible to apps on
/// iOS, unlike Android's ObdConnection which uses RFCOMM. All work is read-only diagnostics plus a
/// confirmed clear; nothing here programs the ECU or touches the cluster, ABS or TPMS.
@MainActor
final class ObdConnection: NSObject, ObservableObject, ObdLink {
    // Common BLE serial services used by ELM327 adapters (HM-10 FFE0, Vgate FFF0, and a vendor one).
    private static let knownServices = [
        CBUUID(string: "FFE0"), CBUUID(string: "FFF0"),
        CBUUID(string: "18F0"), CBUUID(string: "FFE5")
    ]

    @Published private(set) var isOpen = false
    @Published private(set) var scanning = false
    @Published private(set) var stateText = "Not connected"
    @Published private(set) var protocolName = ""
    @Published private(set) var devices: [ObdDevice] = []
    @Published private(set) var milLine = ""
    @Published private(set) var battLine = ""
    @Published private(set) var liveValues: [LiveValue] = []
    @Published private(set) var busy = false
    @Published var message = ""

    struct LiveValue: Identifiable { let id: String; let name: String; var value: String }

    private var central: CBCentralManager!
    private var peripheral: CBPeripheral?
    private var writeChar: CBCharacteristic?
    private var notifyChar: CBCharacteristic?
    private var writeType: CBCharacteristicWriteType = .withoutResponse
    private var rxBuffer = ""
    private var promptContinuation: CheckedContinuation<String, Error>?
    private var promptDeadline: Task<Void, Never>?
    private var connectContinuation: CheckedContinuation<Void, Error>?
    private var elm: ElmObd?
    private var supported: [String] = []
    private var pollTask: Task<Void, Never>?

    enum ObdError: LocalizedError {
        case notConnected, linkClosed, noSerialCharacteristic, bluetoothOff, connectFailed(String)
        var errorDescription: String? {
            switch self {
            case .notConnected: return "Not connected"
            case .linkClosed: return "The adapter link closed"
            case .noSerialCharacteristic: return "This adapter does not expose a usable serial service over BLE"
            case .bluetoothOff: return "Turn on Bluetooth first"
            case .connectFailed(let m): return m
            }
        }
    }

    override init() {
        super.init()
        central = CBCentralManager(delegate: self, queue: .main)
    }

    // MARK: - scan / connect

    func startScan() {
        guard central.state == .poweredOn else { message = "Turn on Bluetooth first"; return }
        devices.removeAll()
        scanning = true
        stateText = "Scanning for a BLE ELM327…"
        // ELM327 BLE adapters advertise varied services, so scan broadly and let the rider pick.
        central.scanForPeripherals(withServices: nil, options: [CBCentralManagerScanOptionAllowDuplicatesKey: false])
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(12))
            self.stopScan()
        }
    }

    func stopScan() {
        scanning = false
        central.stopScan()
    }

    func connect(_ device: ObdDevice) {
        stopScan()
        stateText = "Connecting to \(device.name)…"
        Task { @MainActor in
            do {
                try await openAndInit(device.peripheral)
            } catch {
                message = error.localizedDescription
                stateText = "Not connected"
                close()
            }
        }
    }

    private func openAndInit(_ p: CBPeripheral) async throws {
        peripheral = p
        p.delegate = self
        try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
            connectContinuation = cont
            central.connect(p)
        }
        // Services + characteristics are discovered in the delegate chain, which resumes the
        // continuation once a serial write/notify pair is found.
        let driver = ElmObd(self)
        elm = driver
        busy = true
        let ecu = try await driver.connect()
        busy = false
        isOpen = true
        protocolName = driver.protocolName
        stateText = "Connected" + (protocolName.isEmpty ? "" : "  ·  protocol \(protocolName)")
        if !ecu { message = "Adapter connected, but the engine ECU did not answer. Turn the ignition on." }
        startPolling()
    }

    func close() {
        stopPolling()
        isOpen = false
        if let peripheral { central.cancelPeripheralConnection(peripheral) }
        peripheral = nil
        writeChar = nil
        notifyChar = nil
        elm = nil
        supported = []
        liveValues = []
        milLine = ""
        battLine = ""
        protocolName = ""
        stateText = "Not connected"
    }

    // MARK: - OBD actions used by the view

    func readCodes() async -> String {
        guard let elm else { return "Not connected" }
        busy = true; defer { busy = false }
        do {
            var all: [ElmObd.Dtc] = []
            for d in try await elm.readDtcs(0) { all.append(d) }
            for d in try await elm.readDtcs(1) { all.append(ElmObd.Dtc(code: d.code + " (pending)", description: d.description)) }
            for d in try await elm.readDtcs(2) { all.append(ElmObd.Dtc(code: d.code + " (permanent)", description: d.description)) }
            return all.isEmpty ? "No fault codes." : all.map { "\($0.code) — \($0.description)" }.joined(separator: "\n")
        } catch { return error.localizedDescription }
    }

    func readFreeze() async -> String {
        guard let elm else { return "Not connected" }
        busy = true; defer { busy = false }
        do {
            let info = try await elm.readFreezeFrame()
            return info.isEmpty ? "No freeze frame stored." : info.map { "\($0.0): \($0.1)" }.joined(separator: "\n")
        } catch { return error.localizedDescription }
    }

    func clearCodes() async -> String {
        guard let elm else { return "Not connected" }
        busy = true; defer { busy = false }
        do {
            let ok = try await elm.clearDtcs()
            return ok ? "Cleared. Codes return if the fault remains." : "The ECU did not confirm the clear."
        } catch { return error.localizedDescription }
    }

    func readInfo() async -> String {
        guard let elm else { return "Not connected" }
        busy = true; defer { busy = false }
        do {
            let vin = try await elm.readVin()
            let cal = try await elm.readText("0904")
            let cvn = try await elm.readCvn()
            let ecu = try await elm.readText("090A")
            return [("VIN", vin), ("Calibration ID", cal), ("CVN", cvn), ("ECU name", ecu)]
                .map { "\($0.0): \($0.1.isEmpty ? "—" : $0.1)" }.joined(separator: "\n")
        } catch { return error.localizedDescription }
    }

    // MARK: - live polling

    func startPolling() {
        guard pollTask == nil, let elm else { return }
        let skip: Set<String> = ["0100", "0120", "0140", "0160", "0101", "0113"]
        pollTask = Task { @MainActor in
            supported = (try? await elm.scanSupported()) ?? []
            while !Task.isCancelled, isOpen {
                if let mil = try? await elm.readMonitorStatus() { milLine = mil }
                if let batt = try? await elm.readVoltage() { battLine = "Battery at the connector: \(batt)" }
                for key in supported where !skip.contains(key) {
                    if let v = try? await elm.readLive(key) {
                        if let idx = liveValues.firstIndex(where: { $0.id == key }) {
                            liveValues[idx].value = v
                        } else {
                            liveValues.append(LiveValue(id: key, name: ObdPids.name(key), value: v))
                        }
                    }
                    if Task.isCancelled { break }
                }
                try? await Task.sleep(for: .milliseconds(300))
            }
        }
    }

    func stopPolling() {
        pollTask?.cancel()
        pollTask = nil
    }

    // MARK: - ObdLink

    func writeLine(_ command: String) async throws {
        guard let peripheral, let writeChar else { throw ObdError.linkClosed }
        rxBuffer = ""
        guard let data = (command + "\r").data(using: .ascii) else { return }
        peripheral.writeValue(data, for: writeChar, type: writeType)
    }

    func readUntilPrompt(timeoutMs: Int) async throws -> String {
        if rxBuffer.contains(">") {
            let out = rxBuffer
            rxBuffer = ""
            return out
        }
        return try await withCheckedThrowingContinuation { (cont: CheckedContinuation<String, Error>) in
            self.promptContinuation = cont
            self.promptDeadline = Task { @MainActor in
                try? await Task.sleep(for: .milliseconds(timeoutMs))
                self.resumePrompt()
            }
        }
    }

    private func resumePrompt() {
        guard let cont = promptContinuation else { return }
        promptContinuation = nil
        promptDeadline?.cancel()
        promptDeadline = nil
        let out = rxBuffer
        rxBuffer = ""
        cont.resume(returning: out)
    }
}

extension ObdConnection: CBCentralManagerDelegate {
    nonisolated func centralManagerDidUpdateState(_ central: CBCentralManager) {
        Task { @MainActor in
            if central.state != .poweredOn { self.stateText = "Bluetooth is off" }
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didDiscover peripheral: CBPeripheral,
                                    advertisementData: [String: Any], rssi RSSI: NSNumber) {
        let name = peripheral.name ?? (advertisementData[CBAdvertisementDataLocalNameKey] as? String) ?? "Unnamed device"
        Task { @MainActor in
            guard !self.devices.contains(where: { $0.id == peripheral.identifier }) else { return }
            // Keep likely adapters first, but list everything so unusual names still work.
            self.devices.append(ObdDevice(id: peripheral.identifier, name: name, peripheral: peripheral))
            self.devices.sort { Self.looksLikeObd($0.name) && !Self.looksLikeObd($1.name) }
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didConnect peripheral: CBPeripheral) {
        Task { @MainActor in
            peripheral.delegate = self
            peripheral.discoverServices(nil)
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didFailToConnect peripheral: CBPeripheral, error: Error?) {
        Task { @MainActor in
            self.connectContinuation?.resume(throwing: ObdError.connectFailed(error?.localizedDescription ?? "Could not reach the adapter."))
            self.connectContinuation = nil
        }
    }

    nonisolated func centralManager(_ central: CBCentralManager, didDisconnectPeripheral peripheral: CBPeripheral, error: Error?) {
        Task { @MainActor in
            if self.isOpen { self.message = "The adapter disconnected." }
            self.close()
        }
    }

    private static func looksLikeObd(_ name: String) -> Bool {
        let n = name.lowercased()
        return ["obd", "elm", "vlink", "veepeak", "vgate", "icar", "viecar", "konnwei", "obdii"].contains { n.contains($0) }
    }
}

extension ObdConnection: CBPeripheralDelegate {
    nonisolated func peripheral(_ peripheral: CBPeripheral, didDiscoverServices error: Error?) {
        Task { @MainActor in
            guard error == nil else { self.failConnect(error!); return }
            for service in peripheral.services ?? [] {
                peripheral.discoverCharacteristics(nil, for: service)
            }
        }
    }

    nonisolated func peripheral(_ peripheral: CBPeripheral, didDiscoverCharacteristicsFor service: CBService, error: Error?) {
        Task { @MainActor in
            guard error == nil else { self.failConnect(error!); return }
            for ch in service.characteristics ?? [] {
                if ch.properties.contains(.notify) || ch.properties.contains(.indicate) {
                    self.notifyChar = ch
                    peripheral.setNotifyValue(true, for: ch)
                }
                if ch.properties.contains(.writeWithoutResponse) {
                    self.writeChar = ch
                    self.writeType = .withoutResponse
                } else if ch.properties.contains(.write), self.writeChar == nil {
                    self.writeChar = ch
                    self.writeType = .withResponse
                }
            }
            // Resume once we have both a write and a notify characteristic.
            if self.writeChar != nil, self.notifyChar != nil, let cont = self.connectContinuation {
                self.connectContinuation = nil
                cont.resume()
            }
        }
    }

    nonisolated func peripheral(_ peripheral: CBPeripheral, didUpdateValueFor characteristic: CBCharacteristic, error: Error?) {
        let value = characteristic.value
        Task { @MainActor in
            guard let value, let text = String(data: value, encoding: .ascii) else { return }
            self.rxBuffer += text
            if self.rxBuffer.contains(">") { self.resumePrompt() }
        }
    }

    private func failConnect(_ error: Error) {
        connectContinuation?.resume(throwing: error)
        connectContinuation = nil
    }
}
