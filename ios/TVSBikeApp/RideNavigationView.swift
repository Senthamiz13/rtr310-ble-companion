import SwiftUI

/// Google Maps navigation, with the turns sent to the bike's display.
struct RideNavigationView: View {
    @EnvironmentObject var bike: BikeBLEManager

    var body: some View {
        content
            .background(RTRTheme.background.ignoresSafeArea())
            .navigationTitle("Navigate")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    NavigationLink { NavigationOptionsView() } label: { Image(systemName: "gearshape") }
                        .accessibilityLabel("Navigation options")
                }
            }
    }

    @ViewBuilder private var content: some View {
        #if canImport(GoogleNavigation)
        GoogleRideScreen(cluster: bike.navigation)
        #else
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                RTRCard {
                    Text("Add Google's package in Xcode").font(.headline).foregroundStyle(.white)
                    RTRNote("1. Target TVSBike, General, Minimum Deployments: iOS 17.0.")
                    RTRNote("2. File, Add Package Dependencies, then paste https://github.com/googlemaps/ios-navigation-sdk")
                    RTRNote("3. Choose Exact Version 11.4.0 and add GoogleNavigation to the TVSBike target.")
                    RTRNote("4. Build again and paste your Google API key here.")
                }
                RTRNote("You can already test the bike's arrows from the gear button above.")
            }
            .padding()
        }
        #endif
    }
}

/// Arrow set, on/off switch, key and arrow test. Same options as Android's navigation settings.
struct NavigationOptionsView: View {
    @EnvironmentObject var bike: BikeBLEManager
    @ObservedObject private var settings = AppSettings.shared
    @State private var result = ""

    var body: some View {
        FeatureScreen(title: "Navigation options") {
            RTRCard {
                Toggle("Send turns to the bike", isOn: settings.boolBinding(AppSettings.Key.navEnabled))
            }
            .tint(RTRTheme.accent)

            RTRSectionHeader("GOOGLE API KEY")
            RTRCard {
                SecureField("Paste your key", text: settings.stringBinding(AppSettings.Key.googleMapsKey))
                    .textFieldStyle(.roundedBorder)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                RTRNote("Kept on this iPhone, not in the source code. In Google Cloud, restrict it to the bundle ID \(Bundle.main.bundleIdentifier ?? "of this app").")
            }

            ArrowVideoTest(navigation: bike.navigation)

            RTRSectionHeader("TEST AN ARROW ON THE BIKE")
            RTRCard {
                if !result.isEmpty { RTRNote(result) }
                ForEach(ClusterManeuver.allCases) { maneuver in
                    Button(maneuver.label) {
                        result = bike.navigation.testArrow(maneuver) ? "Sent: \(maneuver.label)" : "Connect to the bike first."
                    }
                    .foregroundStyle(RTRTheme.accent)
                    .frame(maxWidth: .infinity, minHeight: 32, alignment: .leading)
                }
                RTRButton(title: "Clear the display") {
                    result = bike.navigation.clearTest() ? "Cleared." : "Connect to the bike first."
                }
            }
        }
    }
}

/// Steps the bike through the roundabout arrows so the display can be filmed.
struct ArrowVideoTest: View {
    @ObservedObject var navigation: ClusterNavigation
    @State private var problem = ""

    var body: some View {
        Group {
            RTRSectionHeader("FILM THE ROUNDABOUT ARROWS")
            RTRCard {
                if let code = navigation.sweepCode {
                    Text("ARROW \(code)")
                        .font(.system(size: 44, weight: .bold, design: .monospaced))
                        .foregroundStyle(RTRTheme.accent)
                        .frame(maxWidth: .infinity)
                    RTRButton(title: "Stop") { navigation.stopSweep() }
                } else {
                    RTRNote("Shows \(ClusterNavigation.sweepCodes.count) roundabout arrows for 3 seconds each. Film with another phone and keep this screen open.")
                    if !problem.isEmpty { RTRNote(problem) }
                    if !navigation.sweepMessage.isEmpty { RTRNote(navigation.sweepMessage) }
                    RTRButton(title: "Start the roundabout video test") {
                        problem = navigation.startSweep() ? "" : "Connect to the bike and end any route first."
                    }
                }
            }
        }
        .onChange(of: navigation.sweepCode != nil) { running in
            UIApplication.shared.isIdleTimerDisabled = running
        }
        .onDisappear {
            navigation.stopSweep()
            UIApplication.shared.isIdleTimerDisabled = false
        }
    }
}

/// Says plainly whether turns are reaching the bike.
struct BikeTurnStatus: View {
    @ObservedObject var navigation: ClusterNavigation
    @EnvironmentObject private var bike: BikeBLEManager
    @ObservedObject private var settings = AppSettings.shared

    private var state: (text: String, good: Bool) {
        if !settings.on(AppSettings.Key.navEnabled) { return ("Send turns to the bike is off", false) }
        if !bike.isConnected { return ("Bike not connected", false) }
        if !navigation.sendError.isEmpty { return ("Bike refused a turn: \(navigation.sendError)", false) }
        if navigation.turn == nil { return ("Waiting for Google's first turn…", false) }
        if navigation.accepted == 0 { return ("Sending turns to the bike…", false) }
        return ("Bike accepted \(navigation.accepted) turn updates", true)
    }

    var body: some View {
        Label(state.text, systemImage: state.good ? "checkmark.circle.fill" : "exclamationmark.circle")
            .font(.footnote)
            .foregroundStyle(state.good ? RTRTheme.status : RTRTheme.accent)
    }
}

/// The dashboard's navigation card. Hidden when no route is active.
struct NavigationCard: View {
    @ObservedObject var navigation: ClusterNavigation

    var body: some View {
        if let turn = navigation.turn {
            NavigationLink { RideNavigationView() } label: {
                RTRCard {
                    Text("\(turn.maneuver.label) in \(ClusterNavigation.distance(turn.distanceMeters))")
                        .font(.headline).foregroundStyle(.white)
                    if !turn.road.isEmpty {
                        Text(turn.road).font(.subheadline.weight(.semibold)).foregroundStyle(RTRTheme.status)
                    }
                    RTRNote("\(turn.state.rawValue) · \(ClusterNavigation.distance(turn.remainingMeters)) and \(turn.remainingMinutes) min left")
                }
            }
            .buttonStyle(.plain)
        }
    }
}

#if canImport(GoogleNavigation)
private struct GoogleRideScreen: View {
    let cluster: ClusterNavigation
    @ObservedObject private var google = GoogleNavController.shared
    @ObservedObject private var settings = AppSettings.shared
    @State private var query = ""
    @State private var hits: [GooglePlaceSearch.Hit] = []
    @State private var searching = false

    private var key: String { settings.text(AppSettings.Key.googleMapsKey, "") }

    var body: some View {
        Group {
            switch google.setup {
            case .needsKey:
                step("Paste your Google API key", "Open the options, paste the key, then come back.") {
                    NavigationLink("Open options") { NavigationOptionsView() }
                }
            case .needsTerms:
                step("Google's terms", "Google requires you to accept its navigation terms once.") {
                    Button("Read the terms") { google.showTerms() }
                }
            case .needsLocation:
                step("Allow location", "Choose Always so turns keep reaching the bike when the phone is locked.") {
                    Button("Allow location") { google.requestLocation() }
                }
            case .ready:
                ready
            }
        }
        .onAppear {
            google.cluster = cluster
            google.screenAppeared()
            google.configure(key: key)
        }
        .onDisappear { google.screenDisappeared() }
    }

    private var ready: some View {
        VStack(spacing: 0) {
            if !google.guiding { searchBar }
            GoogleRideMap(controller: google)
                .overlay(alignment: .top) { if !google.guiding, !hits.isEmpty { hitList } }
            controls
        }
    }

    private var searchBar: some View {
        HStack {
            TextField("Search Google Maps", text: $query)
                .textFieldStyle(.roundedBorder)
                .submitLabel(.search)
                .onSubmit { search() }
            if searching { ProgressView() }
        }
        .padding(10)
    }

    private var hitList: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(hits) { hit in
                    Button {
                        google.picked = RoutePick(title: hit.name, latitude: hit.latitude, longitude: hit.longitude, placeID: hit.id)
                        hits = []
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(hit.name).font(.subheadline.weight(.semibold)).foregroundStyle(.white)
                            Text(hit.address).font(.caption).foregroundStyle(.secondary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(12)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    Divider()
                }
            }
        }
        .frame(maxHeight: 280)
        .background(RTRTheme.panel)
    }

    private var controls: some View {
        VStack(alignment: .leading, spacing: 10) {
            if !google.message.isEmpty { RTRNote(google.message) }
            if google.guiding {
                BikeTurnStatus(navigation: cluster)
                Toggle("Voice guidance", isOn: $google.voiceOn).tint(RTRTheme.accent)
                RTRButton(title: "Stop navigation", destructive: true) { google.stop() }
            } else if google.routing {
                HStack { ProgressView(); Text("Finding a two-wheeler route…").foregroundStyle(.secondary) }
            } else if let picked = google.picked {
                RTRButton(title: "Start to \(picked.title)") { google.start() }
            } else {
                RTRNote("Search, tap a place, or hold on the map to choose a destination.")
            }
        }
        .padding(12)
    }

    private func step<Action: View>(_ title: String, _ detail: String, @ViewBuilder action: () -> Action) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(title).font(.title3.weight(.bold)).foregroundStyle(.white)
            RTRNote(detail)
            action().buttonStyle(.borderedProminent).tint(RTRTheme.accent)
            if !google.message.isEmpty { RTRNote(google.message) }
            Spacer()
        }
        .padding()
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func search() {
        let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, !searching else { return }
        searching = true
        google.message = ""
        Task {
            defer { searching = false }
            do {
                hits = try await GooglePlaceSearch.find(text, near: google.lastLocation, key: key)
                if hits.isEmpty { google.message = "Nothing found for “\(text)”." }
            } catch {
                hits = []
                google.message = error.localizedDescription
            }
        }
    }
}
#endif
