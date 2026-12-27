import SwiftUI
import MessageUI
import CoreLocation

// MARK: - Shared building blocks

struct RTRCard<Content: View>: View {
    @ViewBuilder var content: Content
    var body: some View {
        VStack(alignment: .leading, spacing: 10) { content }
            .padding()
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RTRTheme.panel, in: RoundedRectangle(cornerRadius: 16))
            .overlay { RoundedRectangle(cornerRadius: 16).stroke(RTRTheme.border, lineWidth: 1) }
    }
}

struct RTRSectionHeader: View {
    let title: String
    init(_ title: String) { self.title = title }
    var body: some View {
        Text(title).font(.caption.weight(.semibold)).foregroundStyle(.secondary)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct RTRRow: View {
    let label: String
    let value: String
    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            Text(label).font(.subheadline).foregroundStyle(.secondary)
            Spacer()
            Text(value).font(.subheadline.weight(.medium)).foregroundStyle(.white)
                .multilineTextAlignment(.trailing)
        }
    }
}

struct RTRNote: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View {
        Text(text).font(.footnote).foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// A full feature screen with the app's dark background and inline title.
struct FeatureScreen<Content: View>: View {
    let title: String
    @ViewBuilder var content: Content
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) { content }.padding()
        }
        .background(RTRTheme.background.ignoresSafeArea())
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(RTRTheme.background, for: .navigationBar)
        .toolbarBackground(.visible, for: .navigationBar)
    }
}

/// A menu link row that pushes a destination.
struct FeatureLink<Destination: View>: View {
    let title: String
    let subtitle: String
    let systemImage: String
    @ViewBuilder var destination: () -> Destination

    var body: some View {
        NavigationLink {
            destination()
        } label: {
            HStack(spacing: 12) {
                Image(systemName: systemImage)
                    .font(.title3)
                    .foregroundStyle(RTRTheme.accent)
                    .frame(width: 40, height: 40)
                    .background(RTRTheme.accent.opacity(0.12), in: RoundedRectangle(cornerRadius: 11))
                VStack(alignment: .leading, spacing: 3) {
                    Text(title).font(.subheadline.weight(.semibold)).foregroundStyle(.white)
                    Text(subtitle).font(.caption).foregroundStyle(.secondary)
                }
                Spacer()
                Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(.tertiary)
            }
            .padding()
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(RTRTheme.panel, in: RoundedRectangle(cornerRadius: 14))
            .overlay { RoundedRectangle(cornerRadius: 14).stroke(RTRTheme.border, lineWidth: 1) }
        }
        .buttonStyle(.plain)
    }
}

/// A full-width action button styled like the app.
struct RTRButton: View {
    let title: String
    var destructive = false
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .frame(maxWidth: .infinity)
                .padding(.vertical, 12)
                .foregroundStyle(destructive ? .white : .black)
                .background(destructive ? RTRTheme.danger : RTRTheme.status, in: RoundedRectangle(cornerRadius: 12))
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Advanced menu (mirrors the Android Advanced tab)

struct AdvancedMenuView: View {
    @EnvironmentObject var bike: BikeBLEManager
    @EnvironmentObject var digiDocs: DigiDocsStore
    @ObservedObject private var settings = AppSettings.shared

    var body: some View {
        FeatureScreen(title: "Advanced") {
            RTRSectionHeader("ENGINE AND DIAGNOSTICS")
            FeatureLink(title: "Engine OBD", subtitle: "Live engine data over an ELM327", systemImage: "waveform.path.ecg") { ObdView() }
            FeatureLink(title: "All bike data", subtitle: "Every value the bike sends, live", systemImage: "list.bullet.rectangle") { BikeDataView() }
            FeatureLink(title: "Bike data log", subtitle: settings.on(AppSettings.Key.recordFrames) ? "Records while connected" : "Frame counts and session log", systemImage: "doc.text.magnifyingglass") { BikeLogView() }

            RTRSectionHeader("BIKE")
            FeatureLink(title: "Tyre pressure", subtitle: "Live values and alert limits", systemImage: "gauge.with.dots.needle.bottom.50percent") { TyreView() }
            FeatureLink(title: "Service", subtitle: "Due date, history and mileage", systemImage: "wrench.and.screwdriver") { ServiceReminderView() }
            FeatureLink(title: "Vehicle information", subtitle: "Chassis and registration", systemImage: "info.circle") { VehicleInfoView() }

            RTRSectionHeader("SAFETY")
            FeatureLink(title: "Alerts", subtitle: "Overspeed, fuel, side stand, breaks", systemImage: "bell.badge") { AlertsView() }
            FeatureLink(title: "Crash detection", subtitle: settings.on(AppSettings.Key.crashDetection) ? "On" : "Off", systemImage: "sos.circle") { CrashConfigView() }

            RTRSectionHeader("DOCUMENTS AND HELP")
            FeatureLink(title: "Digi Docs", subtitle: "\(digiDocs.documents.count) saved on this iPhone", systemImage: "doc.text.image") { DigiDocsView(store: digiDocs, bike: bike) }
            FeatureLink(title: "Help", subtitle: "Riding tips and how the app works", systemImage: "questionmark.circle") { HelpView() }
        }
    }
}

// MARK: - Alerts config

struct AlertsView: View {
    @EnvironmentObject var bike: BikeBLEManager
    @ObservedObject private var settings = AppSettings.shared

    var body: some View {
        FeatureScreen(title: "Alerts") {
            let active = bike.rideAlerts.activeAlerts()
            if !active.isEmpty {
                RTRSectionHeader("ACTIVE NOW")
                RTRCard {
                    ForEach(Array(active.enumerated()), id: \.offset) { _, a in
                        RTRRow(label: a.title, value: a.detail.isEmpty ? "—" : a.detail)
                    }
                }
            }

            RTRSectionHeader("RIDE ALERTS")
            RTRCard {
                Toggle("Side stand down", isOn: settings.boolBinding(AppSettings.Key.alertStand))
                Toggle("Indicator left on", isOn: settings.boolBinding(AppSettings.Key.alertIndicator))
                Toggle("Bike warnings", isOn: settings.boolBinding(AppSettings.Key.alertBike))
                Toggle("Tyre pressure", isOn: settings.boolBinding(AppSettings.Key.alertTpms))
                Toggle("Take a break reminder", isOn: settings.boolBinding(AppSettings.Key.alertBreak))
                Toggle("Overspeed", isOn: settings.boolBinding(AppSettings.Key.alertOverspeed))
                if settings.on(AppSettings.Key.alertOverspeed) {
                    Toggle("Use the limit set on the bike", isOn: settings.boolBinding(AppSettings.Key.overspeedFromBike))
                    if !settings.on(AppSettings.Key.overspeedFromBike) {
                        Stepper("App limit: \(settings.overspeedLimit) km/h",
                                value: settings.intBinding(AppSettings.Key.overspeedLimit, fallback: 100),
                                in: AppSettings.overspeedMin...AppSettings.overspeedMax, step: 5)
                    }
                }
            }
            .tint(RTRTheme.accent)

            RTRSectionHeader("OUTPUT")
            RTRCard {
                Toggle("Beep", isOn: settings.boolBinding(AppSettings.Key.alertBeep))
                Toggle("Speak alerts aloud", isOn: settings.boolBinding(AppSettings.Key.speakAlerts))
            }
            .tint(RTRTheme.accent)

            RTRNote("“Bike warnings” covers low fuel, low battery, a hot engine, engine faults and service due. Sounds lower your music while they play.")
        }
    }
}

// MARK: - Pre-ride check

struct PreRideView: View {
    @EnvironmentObject var bike: BikeBLEManager

    var body: some View {
        FeatureScreen(title: "Ready to roll?") {
            let t = bike.telemetry
            RTRCard {
                Text(headline).font(.title3.weight(.bold)).foregroundStyle(.white)
                RTRNote(problems)
            }
            RTRSectionHeader("YOUR BIKE")
            RTRCard {
                RTRRow(label: "Fuel", value: t.fuelPercent.map { "\($0)%" } ?? "—")
                RTRRow(label: "Side stand", value: t.sideStandStatus.map { $0 ? "Down" : "Up" } ?? "—")
                RTRRow(label: "Riding mode", value: t.rideModeName ?? "—")
                RTRRow(label: "Odometer", value: t.odometerKm.map { String(format: "%.1f km", $0) } ?? "—")
            }
            RTRSectionHeader("BEFORE YOU GO")
            RTRCard {
                RTRNote("Helmet on and strapped. Gloves and jacket. Mirrors, lights, brakes and tyres checked. Phone put away.")
            }
        }
    }

    private var headline: String {
        guard bike.isConnected else { return "Bike not connected" }
        return problemLines.isEmpty ? "All good, \(bike.riderName)" : "Check before you ride"
    }
    private var problems: String {
        guard bike.isConnected else { return "Turn the ignition on and keep the phone near the bike." }
        return problemLines.isEmpty ? "The bike reports no problems." : problemLines.joined(separator: "\n")
    }
    private var problemLines: [String] {
        var lines: [String] = []
        if let fuel = bike.telemetry.fuelPercent, fuel <= 15 { lines.append("Fuel is low (\(fuel)%).") }
        for a in bike.rideAlerts.activeAlerts() where a.kind != .fuel {
            lines.append("\(a.title). \(a.detail).")
        }
        return lines
    }
}

// MARK: - Last parked

struct ParkedView: View {
    @EnvironmentObject var bike: BikeBLEManager
    @ObservedObject private var settings = AppSettings.shared
    @Environment(\.openURL) private var openURL

    var body: some View {
        FeatureScreen(title: "Last parked") {
            if let lat = savedLat, let lon = savedLon {
                RTRCard {
                    let place = settings.text(AppSettings.Key.parkedPlace, "")
                    RTRRow(label: "Near", value: place.isEmpty ? "—" : place)
                    if let at = settings.date(AppSettings.Key.parkedAt) {
                        RTRRow(label: "Saved", value: at.formatted(date: .abbreviated, time: .shortened))
                    }
                    RTRButton(title: "Show on map") {
                        openURL(URL(string: "http://maps.apple.com/?q=My%20bike@\(lat),\(lon)")!)
                    }
                    RTRButton(title: "Walk there") {
                        openURL(URL(string: "http://maps.apple.com/?daddr=\(lat),\(lon)&dirflg=w")!)
                    }
                }
            } else {
                RTRCard {
                    RTRNote("No location saved yet. It is saved when the bike disconnects or the ignition goes off.")
                }
            }
            if !bike.location.authorized {
                RTRCard {
                    RTRNote("Location is not allowed for RTR Link, so new spots cannot be saved.")
                    RTRButton(title: "Allow location") { bike.location.requestAccess() }
                }
            }
            RTRNote("The location stays on this phone.")
        }
    }

    private var savedLat: Double? {
        settings.double(AppSettings.Key.parkedLat, .nan).isNaN ? nil : settings.double(AppSettings.Key.parkedLat, 0)
    }
    private var savedLon: Double? {
        settings.double(AppSettings.Key.parkedLon, .nan).isNaN ? nil : settings.double(AppSettings.Key.parkedLon, 0)
    }
}

// MARK: - Vehicle information

struct VehicleInfoView: View {
    @EnvironmentObject var bike: BikeBLEManager
    @ObservedObject private var settings = AppSettings.shared

    var body: some View {
        FeatureScreen(title: "Vehicle information") {
            RTRSectionHeader("FROM THE BIKE")
            RTRCard {
                RTRRow(label: "Chassis number", value: "Hidden for privacy")
                RTRRow(label: "Display software", value: bike.telemetry.softwareVersionRaw.map { String($0) } ?? "—")
                RTRRow(label: "Bluetooth name", value: bike.preferredBikeName ?? "—")
            }
            RTRNote("The chassis (VIN) frame is read but kept hidden and never logged.")

            RTRSectionHeader("ADDED BY YOU")
            RTRCard {
                TextField("Registration number", text: settings.stringBinding(AppSettings.Key.vehicleRegistration))
                    .textFieldStyle(.roundedBorder)
                TextField("Engine number", text: settings.stringBinding(AppSettings.Key.vehicleEngineNumber))
                    .textFieldStyle(.roundedBorder)
                TextField("Colour", text: settings.stringBinding(AppSettings.Key.vehicleColour))
                    .textFieldStyle(.roundedBorder)
                TextField("Insurance policy and expiry", text: settings.stringBinding(AppSettings.Key.vehicleInsurance))
                    .textFieldStyle(.roundedBorder)
            }
            RTRNote("Saved on this phone.")
        }
    }
}

// MARK: - Tyre pressure

struct TyreView: View {
    @EnvironmentObject var bike: BikeBLEManager
    @ObservedObject private var settings = AppSettings.shared

    var body: some View {
        FeatureScreen(title: "Tyre pressure") {
            ForEach(["front", "rear"], id: \.self) { side in
                RTRSectionHeader(side.uppercased())
                RTRCard {
                    RTRRow(label: "Pressure", value: reading(side + "TyrePsi", "psi"))
                    RTRRow(label: "Temperature", value: reading(side + "TyreTempC", "°C"))
                    RTRRow(label: "Sensor battery", value: reading(side + "TyreBatteryV", "V"))
                }
            }
            RTRNote("Values appear only when the bike has tyre-pressure sensors fitted and they send a reading.")

            RTRSectionHeader("ALERT LIMITS (PSI)")
            RTRCard {
                Stepper("Low: \(settings.number(AppSettings.Key.tpmsLow, 18)) psi",
                        value: settings.intBinding(AppSettings.Key.tpmsLow, fallback: 18), in: 10...40)
                Stepper("High: \(settings.number(AppSettings.Key.tpmsHigh, 40)) psi",
                        value: settings.intBinding(AppSettings.Key.tpmsHigh, fallback: 40), in: 30...60)
                RTRNote("TVS Connect warns at 18 psi or less and above 40 psi. Use the pressure on your bike's tyre label as the target.")
            }
            .tint(RTRTheme.accent)
        }
    }
}

private extension TyreView {
    func reading(_ key: String, _ unit: String) -> String { bike.bikeData[key].map { "\($0) \(unit)" } ?? "—" }
}

// MARK: - Service reminder

struct ServiceReminderView: View {
    @EnvironmentObject var bike: BikeBLEManager
    @ObservedObject private var settings = AppSettings.shared

    var body: some View {
        FeatureScreen(title: "Service") {
            RTRSectionHeader("STATUS")
            RTRCard {
                RTRRow(label: "Odometer", value: odometer.map { "\($0) km" } ?? "—")
                let km = settings.number(AppSettings.Key.serviceIntervalKm, 0)
                if km > 0, let odo = odometer {
                    let next = lastServiceKm + km
                    let left = next - odo
                    RTRRow(label: "Next by distance", value: "\(next) km " + (left >= 0 ? "(\(left) left)" : "(overdue)"))
                }
                Stepper("Interval: \(settings.number(AppSettings.Key.serviceIntervalKm, 0)) km",
                        value: settings.intBinding(AppSettings.Key.serviceIntervalKm, fallback: 0), in: 0...20000, step: 500)
                Stepper("Interval: \(settings.number(AppSettings.Key.serviceIntervalMonths, 0)) months",
                        value: settings.intBinding(AppSettings.Key.serviceIntervalMonths, fallback: 0), in: 0...36)
                RTRNote("Enter the interval from your owner's manual.")
            }
            .tint(RTRTheme.accent)

            RTRSectionHeader("BOOK OR FIND")
            RTRCard {
                CallButton(title: "Find a TVS service centre", search: "TVS motorcycle service centre")
                CallButton(title: "Call TVS to book", number: AppSettings.tvsCareNumber)
            }
        }
    }

    private var odometer: Int? {
        if let odo = bike.telemetry.odometerKm { return Int(odo) }
        let saved = settings.number(AppSettings.Key.lastOdometer, 0)
        return saved > 0 ? saved : nil
    }
    private var lastServiceKm: Int { settings.number("service_last_km", 0) }
}

// MARK: - Help

struct HelpView: View {
    private let bike: [(String, String)] = [
        ("Riding modes", "Urban, Rain, Tour, Rally and SuperMoto. Change them on the bike; RTR Link only shows the mode."),
        ("Handlebar music buttons", "Double-press Enter, Back or Down. Choose what each does in Settings."),
        ("Calls & music on iOS", "Pair the cluster as a Bluetooth device and turn on Share System Notifications — iOS sends caller ID and now-playing itself."),
        ("Digi Docs", "Keep licence and registration images on the bike's display. Always carry what the law requires.")
    ]
    private let tips: [(String, String)] = [
        ("Look where you want to go", "The bike follows your eyes, most of all in a corner."),
        ("Brake before the corner", "Slow down while upright. Use both brakes and squeeze smoothly."),
        ("Leave space", "Keep at least three seconds behind the vehicle ahead, more in rain."),
        ("Ride gently at first", "Cold tyres and a cold engine need a few kilometres."),
        ("In the rain", "Use Rain mode. Avoid painted lines, metal covers and sudden throttle."),
        ("On long rides", "Stop at least every 90 minutes. Drink water and stretch.")
    ]

    var body: some View {
        FeatureScreen(title: "Help") {
            RTRSectionHeader("KNOW YOUR BIKE")
            RTRCard { ForEach(bike, id: \.0) { item in tipRow(item) } }
            RTRSectionHeader("RIDING TIPS")
            RTRCard { ForEach(tips, id: \.0) { item in tipRow(item) } }
        }
    }

    private func tipRow(_ item: (String, String)) -> some View {
        VStack(alignment: .leading, spacing: 3) {
            Text(item.0).font(.subheadline.weight(.semibold)).foregroundStyle(.white)
            Text(item.1).font(.caption).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.vertical, 3)
    }
}

// MARK: - All bike data (live)

struct BikeDataView: View {
    @EnvironmentObject var bike: BikeBLEManager

    var body: some View {
        FeatureScreen(title: "All bike data") {
            let t = bike.telemetry
            group("RIDE", [
                ("Speed", t.speedKph.map { "\($0) km/h" }),
                ("Engine", t.engineRPM.map { "\($0) rpm" }),
                ("Gear", t.gear.map(String.init)),
                ("Throttle", t.throttlePercent.map { "\($0)%" }),
                ("Average speed", t.averageSpeedKph.map { "\($0) km/h" }),
                ("Top speed", t.recordedTopSpeedKph.map { "\($0) km/h" }),
                ("0–60", t.zeroTo60Seconds.map { String(format: "%.1f s", $0) }),
                ("Odometer", t.odometerKm.map { String(format: "%.1f km", $0) }),
                ("Fuel", t.fuelPercent.map { "\($0)%" })
            ])
            group("CONTROLS", [
                ("Riding mode", t.rideModeName),
                ("Indicators", t.turnSignalName),
                ("Side stand", t.sideStandStatus.map { $0 ? "Down" : "Up" })
            ])
            group("TRIP A", [
                ("Distance", t.tripDistanceRaw.map { String(format: "%.1f km", Double($0) / 10) }),
                ("Time", tripTime(t)),
                ("Overspeed limit", t.overspeedThresholdRaw.map { "\($0) km/h" })
            ])
            RTRNote("Raw and provisional fields are under “Other bike data” on the dashboard’s Advanced view.")
        }
    }

    private func tripTime(_ t: BikeTelemetry) -> String? {
        guard let h = t.tripTimeHoursRaw, let m = t.tripTimeMinutesRaw else { return nil }
        return "\(h) h \(m) min"
    }

    @ViewBuilder private func group(_ title: String, _ rows: [(String, String?)]) -> some View {
        RTRSectionHeader(title)
        RTRCard { ForEach(Array(rows.enumerated()), id: \.offset) { _, r in RTRRow(label: r.0, value: r.1 ?? "—") } }
    }
}

// MARK: - Bike data log

struct BikeLogView: View {
    @EnvironmentObject var bike: BikeBLEManager

    var body: some View {
        FeatureScreen(title: "Bike data log") {
            RTRSectionHeader("THIS SESSION")
            RTRCard {
                RTRRow(label: "Notifications received", value: "\(bike.notificationCount)")
                RTRRow(label: "Malformed frames", value: "\(bike.malformedFrameCount)")
                if let last = bike.lastFrameTime {
                    RTRRow(label: "Last frame", value: last.formatted(date: .omitted, time: .standard))
                }
            }
            RTRSectionHeader("FRAMES BY TYPE")
            RTRCard {
                if bike.frameCounts.isEmpty {
                    RTRNote("No frames yet.")
                } else {
                    ForEach(bike.frameCounts.sorted(by: { $0.key < $1.key }), id: \.key) { id, count in
                        RTRRow(label: String(format: "0x%02X", id), value: "\(count)")
                    }
                }
            }
            RTRSectionHeader("LAST WIRE FRAME")
            RTRCard {
                Text(bike.lastWireFrameHex).font(.caption.monospaced()).foregroundStyle(.white)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            RTRNote("Full session logs are written as JSONL in the app’s storage. Identity frames (VIN, 0x42) are redacted in every log.")
        }
    }
}

// MARK: - SOS

struct SosView: View {
    @EnvironmentObject var bike: BikeBLEManager
    @ObservedObject private var settings = AppSettings.shared

    var body: some View {
        FeatureScreen(title: "SOS and help") {
            RTRSectionHeader("EMERGENCY")
            RTRCard {
                CallButton(title: "Call 112 (emergency, India)", number: "112")
                CallButton(title: "Call 108 (ambulance)", number: "108")
                CallButton(title: "Find a hospital nearby", search: "hospital")
            }
            RTRSectionHeader("MY CONTACTS")
            RTRCard {
                let contacts = settings.emergencyContacts()
                if contacts.isEmpty {
                    RTRNote("No contacts saved yet.")
                } else {
                    ForEach(contacts) { c in
                        CallButton(title: "Call \(c.name.isEmpty ? c.number : c.name)", number: c.number)
                    }
                }
                NavigationLink { CrashConfigView() } label: {
                    Text("Edit contacts and crash detection")
                        .font(.subheadline).foregroundStyle(RTRTheme.accent)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            RTRSectionHeader("ROADSIDE AND SUPPORT")
            RTRCard {
                RTRNote("These are the numbers in TVS Connect 8.14.3. TVS may change them.")
                CallButton(title: "Roadside assistance 1800 258 7111", number: AppSettings.roadsideNumber)
                CallButton(title: "TVS customer care 1800 572 1818", number: AppSettings.tvsCareNumber)
            }
        }
    }
}

/// A button that dials a number or opens a maps search. Dialling opens the dialler, so nothing is
/// called by accident — matching the Android SOS screen.
struct CallButton: View {
    let title: String
    var number: String? = nil
    var search: String? = nil
    @Environment(\.openURL) private var openURL

    var body: some View {
        RTRButton(title: title) {
            if let number, let url = URL(string: "tel://\(number)") {
                openURL(url)
            } else if let search,
                      let encoded = search.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed),
                      let url = URL(string: "http://maps.apple.com/?q=\(encoded)") {
                openURL(url)
            }
        }
    }
}

// MARK: - Crash detection config

struct CrashConfigView: View {
    @EnvironmentObject var bike: BikeBLEManager
    @ObservedObject private var settings = AppSettings.shared
    @State private var contacts: [AppSettings.Contact] = []
    @State private var loaded = false

    var body: some View {
        FeatureScreen(title: "Crash detection") {
            RTRCard {
                Text("Read this first").font(.subheadline.weight(.semibold)).foregroundStyle(RTRTheme.accent)
                RTRNote("Crash detection is a helper, not a safety system. It can miss a crash or raise a false alarm, and it needs a charged phone with signal. Do not rely on it.")
            }

            RTRSectionHeader("EMERGENCY CONTACTS")
            RTRCard {
                ForEach($contacts) { $c in
                    TextField("Name", text: $c.name).textFieldStyle(.roundedBorder)
                    TextField("Phone number", text: $c.number)
                        .textFieldStyle(.roundedBorder).keyboardType(.phonePad)
                }
                RTRButton(title: "Save contacts") { saveContacts() }
            }

            RTRSectionHeader("DETECTION")
            RTRCard {
                Toggle("Detect a crash", isOn: Binding(
                    get: { settings.on(AppSettings.Key.crashDetection) },
                    set: { setDetection($0) }
                )).tint(RTRTheme.accent)
                RTRNote("After a hard impact above 20 km/h, if the bike stops or goes silent, a \(CrashGuard.countdownSeconds)-second countdown starts. If you don’t cancel, a message to your contacts with your location opens, ready to send. iOS can’t send it silently.")
                RTRButton(title: "Test the countdown (sends nothing)") { bike.crash.startCountdown(test: true) }
            }
            if !bike.crash.lastResult.isEmpty {
                RTRNote(bike.crash.lastResult)
            }
        }
        .onAppear {
            guard !loaded else { return }
            loaded = true
            var existing = settings.emergencyContacts()
            while existing.count < 3 { existing.append(AppSettings.Contact(name: "", number: "")) }
            contacts = Array(existing.prefix(3))
        }
    }

    private func saveContacts() {
        settings.setEmergencyContacts(contacts)
        if settings.emergencyContacts().isEmpty { settings.set(AppSettings.Key.crashDetection, false) }
        bike.crash.refresh(bikeConnected: bike.isConnected)
    }

    private func setDetection(_ on: Bool) {
        if on && settings.emergencyContacts().isEmpty {
            // Need a contact first; keep it off.
            settings.set(AppSettings.Key.crashDetection, false)
            return
        }
        settings.set(AppSettings.Key.crashDetection, on)
        if on { bike.location.requestAccess() }
        bike.crash.refresh(bikeConnected: bike.isConnected)
    }
}

// MARK: - Crash countdown overlay + message composer host

struct CrashUIHost: View {
    @ObservedObject var crash: CrashGuard

    var body: some View {
        ZStack {
            if crash.secondsLeft >= 0 {
                Color.black.opacity(0.9).ignoresSafeArea()
                VStack(spacing: 18) {
                    Image(systemName: "exclamationmark.triangle.fill")
                        .font(.system(size: 54)).foregroundStyle(RTRTheme.danger)
                    Text("Crash detected?").font(.title.weight(.bold)).foregroundStyle(.white)
                    Text("Texting your contacts in \(crash.secondsLeft) s")
                        .font(.title3).foregroundStyle(.white.opacity(0.8))
                    Button {
                        crash.cancel()
                    } label: {
                        Text("I'm OK — cancel")
                            .font(.title3.weight(.bold)).foregroundStyle(.black)
                            .frame(maxWidth: .infinity).padding(.vertical, 16)
                            .background(RTRTheme.status, in: RoundedRectangle(cornerRadius: 14))
                    }
                    .buttonStyle(.plain)
                    .padding(.horizontal, 32)
                }
                .padding()
            }
        }
        .animation(.default, value: crash.secondsLeft)
        .sheet(isPresented: $crash.pendingComposer) {
            MessageComposerView(recipients: crash.composerRecipients, body: crash.composerBody)
        }
    }
}

/// Wraps MFMessageComposeViewController so the crash SOS can open a pre-filled message. iOS requires
/// the rider (or a bystander) to tap Send; it can never be sent silently.
struct MessageComposerView: UIViewControllerRepresentable {
    let recipients: [String]
    let body: String
    @Environment(\.dismiss) private var dismiss

    func makeUIViewController(context: Context) -> UIViewController {
        guard MFMessageComposeViewController.canSendText() else {
            // No SMS on this device (e.g. simulator); present an empty controller that dismisses.
            let vc = UIViewController()
            DispatchQueue.main.async { self.dismiss() }
            return vc
        }
        let composer = MFMessageComposeViewController()
        composer.recipients = recipients
        composer.body = body
        composer.messageComposeDelegate = context.coordinator
        return composer
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(dismiss: dismiss) }

    final class Coordinator: NSObject, MFMessageComposeViewControllerDelegate {
        let dismiss: DismissAction
        init(dismiss: DismissAction) { self.dismiss = dismiss }
        func messageComposeViewController(_ controller: MFMessageComposeViewController,
                                          didFinishWith result: MessageComposeResult) {
            dismiss()
        }
    }
}
