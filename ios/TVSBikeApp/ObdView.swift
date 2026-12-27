import SwiftUI

/// Engine OBD-II over a BLE ELM327 adapter — live values, engine-light/readiness status, battery
/// voltage, fault codes (read/clear with confirmation), freeze frame and vehicle info. Ported from
/// the Android ObdFragment. Everything is read-only diagnostics except a confirmed clear; it never
/// reprograms the ECU or touches ABS, the cluster or TPMS.
///
/// iOS can only reach BLE ELM327 adapters — classic-Bluetooth (SPP) dongles are not accessible to
/// apps on iOS. Pair/choose a BLE adapter (Vgate iCar Pro BLE, Veepeak BLE, vLinker BLE, etc.).
struct ObdView: View {
    @StateObject private var obd = ObdConnection()
    @State private var resultTitle = ""
    @State private var resultText = ""
    @State private var showResult = false
    @State private var confirmClear = false

    var body: some View {
        FeatureScreen(title: "Engine OBD") {
            RTRCard {
                Text("Before you connect").font(.subheadline.weight(.semibold)).foregroundStyle(RTRTheme.accent)
                RTRNote("Use a proper RTR 310 diagnostic-adapter cable and a trusted BLE ELM327. Park the bike, ignition on. Reading is safe; it changes nothing on the bike. iOS cannot use classic-Bluetooth ELM327 dongles — the adapter must be Bluetooth LE.")
            }

            RTRCard {
                RTRRow(label: "State", value: obd.stateText)
                if obd.isOpen {
                    RTRButton(title: "Disconnect", destructive: true) { obd.close() }
                } else if obd.scanning {
                    ProgressView().tint(RTRTheme.accent)
                    RTRButton(title: "Stop scan") { obd.stopScan() }
                } else {
                    RTRButton(title: "Scan for a BLE ELM327") { obd.startScan() }
                }
                if !obd.message.isEmpty { RTRNote(obd.message) }
            }

            if !obd.isOpen, !obd.devices.isEmpty {
                RTRSectionHeader("ADAPTERS FOUND")
                RTRCard {
                    ForEach(obd.devices) { device in
                        Button { obd.connect(device) } label: {
                            HStack {
                                Text(device.name).foregroundStyle(.white)
                                Spacer()
                                Image(systemName: "chevron.right").font(.footnote).foregroundStyle(.tertiary)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }

            if obd.isOpen {
                RTRSectionHeader("STATUS")
                RTRCard {
                    Text(obd.milLine.isEmpty ? "Reading…" : obd.milLine)
                        .font(.subheadline.weight(.semibold)).foregroundStyle(.white)
                    if !obd.battLine.isEmpty { RTRNote(obd.battLine) }
                }

                RTRSectionHeader("LIVE ENGINE DATA")
                RTRCard {
                    if obd.liveValues.isEmpty {
                        RTRNote("Start the engine to see values change. These come straight from the engine ECU.")
                    } else {
                        ForEach(obd.liveValues) { v in RTRRow(label: v.name, value: v.value) }
                    }
                }

                RTRSectionHeader("FAULT CODES")
                RTRCard {
                    RTRButton(title: "Read fault codes") { run("Fault codes") { await obd.readCodes() } }
                    RTRButton(title: "Read freeze frame") { run("Freeze frame") { await obd.readFreeze() } }
                    RTRButton(title: "Clear fault codes…", destructive: true) { confirmClear = true }
                }

                RTRSectionHeader("VEHICLE INFO")
                RTRCard {
                    RTRButton(title: "Read VIN, calibration ID, CVN, ECU name") { run("Vehicle information") { await obd.readInfo() } }
                }
                RTRNote("Fault-code clearing is the only write — and only after you confirm. Everything else is read-only.")
            }
        }
        .alert(resultTitle, isPresented: $showResult) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(resultText)
        }
        .alert("Clear fault codes?", isPresented: $confirmClear) {
            Button("Cancel", role: .cancel) {}
            Button("Clear", role: .destructive) { run("Clear fault codes") { await obd.clearCodes() } }
        } message: {
            Text("This clears stored codes and the freeze frame, and turns the engine light off. If the fault is still there, the code and light return. Read and note the codes first.")
        }
        .onDisappear { obd.close() }
    }

    private func run(_ title: String, _ work: @escaping () async -> String) {
        Task {
            let text = await work()
            resultTitle = title
            resultText = text
            showResult = true
        }
    }
}
