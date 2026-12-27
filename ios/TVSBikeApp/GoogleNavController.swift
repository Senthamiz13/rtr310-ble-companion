// Everything that touches Google's SDK is in this file. It compiles to nothing until the
// GoogleNavigation package is added, so the app still builds without it.
// Written against GoogleNavigation 11.4.0 (iOS 17, Xcode 26).
#if canImport(GoogleNavigation)
import CoreLocation
import GoogleMaps
import GoogleNavigation
import SwiftUI

struct RoutePick: Equatable {
    var title: String
    var latitude: Double
    var longitude: Double
    var placeID: String?
    var coordinate: CLLocationCoordinate2D { CLLocationCoordinate2D(latitude: latitude, longitude: longitude) }
}

/// Owns the Google navigation session. It lives outside the map screen, so guidance and the
/// cluster's arrows continue when the rider leaves the screen or locks the phone.
@MainActor
final class GoogleNavController: NSObject, ObservableObject {
    static let shared = GoogleNavController()

    enum Setup { case needsKey, needsTerms, needsLocation, ready }

    @Published private(set) var setup: Setup = .needsKey
    @Published private(set) var guiding = false
    @Published private(set) var routing = false
    @Published private(set) var session: GMSNavigationSession?
    @Published var picked: RoutePick?
    @Published var message = ""
    @Published var voiceOn = true { didSet { applyVoice() } }

    weak var cluster: ClusterNavigation?
    private let locationManager = CLLocationManager()
    private var suppliedKey: String?
    private var screenVisible = false
    private var lastFix: Date?          // last position Google's SDK reported
    private var waitingForFix = false   // a route was asked for before the first position
    private var attempt = 0

    private override init() {
        super.init()
        locationManager.delegate = self
    }

    var lastLocation: CLLocation? { locationManager.location }

    /// Google needs a position before it can route, so updates run while the map is open.
    func screenAppeared() {
        screenVisible = true
        startLocation()
    }

    func screenDisappeared() {
        screenVisible = false
        if !guiding, !routing { stopLocation() }
    }

    private func startLocation() { session?.roadSnappedLocationProvider?.startUpdatingLocation() }

    private func stopLocation() {
        session?.roadSnappedLocationProvider?.stopUpdatingLocation()
        lastFix = nil
    }

    /// Google accepts one key per app launch.
    func configure(key: String) {
        let key = key.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else { setup = .needsKey; return }
        if suppliedKey == nil {
            guard GMSServices.provideAPIKey(key) else { message = "Google did not accept this key."; return }
            suppliedKey = key
        } else if suppliedKey != key {
            message = "Close and reopen RTR Link to use the new key."
        }
        refresh()
    }

    func showTerms() {
        let options = GMSNavigationTermsAndConditionsOptions(companyName: "RTR Link")
        GMSNavigationServices.showTermsAndConditionsDialogIfNeeded(with: options) { [weak self] _ in
            Task { @MainActor in self?.refresh() }
        }
    }

    func requestLocation() {
        if locationManager.authorizationStatus == .denied {
            message = "Allow location for RTR Link in the iPhone's Settings app."
        } else {
            locationManager.requestAlwaysAuthorization()
        }
    }

    func refresh() {
        guard suppliedKey != nil else { setup = .needsKey; return }
        guard GMSNavigationServices.areTermsAndConditionsAccepted() else { setup = .needsTerms; return }
        let status = locationManager.authorizationStatus
        guard status == .authorizedAlways || status == .authorizedWhenInUse else { setup = .needsLocation; return }
        if session == nil {
            guard let new = GMSNavigationServices.createNavigationSession() else {
                message = "Google could not start a navigation session."
                return
            }
            new.isStarted = true
            new.travelMode = .twoWheeler
            new.navigator?.add(self)
            new.roadSnappedLocationProvider?.add(self)
            session = new
            applyVoice()
            if screenVisible { startLocation() }
        }
        setup = .ready
    }

    func start() {
        guard picked != nil, session != nil, !routing else { return }
        routing = true
        message = ""
        attempt = 0
        startLocation()
        if let lastFix, Date().timeIntervalSince(lastFix) < 60 {
            requestRoute()
            return
        }
        waitingForFix = true
        message = "Waiting for GPS…"
        Task { [weak self] in
            try? await Task.sleep(for: .seconds(25))
            guard let self, self.waitingForFix else { return }
            self.waitingForFix = false
            self.routing = false
            self.message = "No GPS position yet. Go outdoors, check that location is allowed with Precise Location on, and try again."
        }
    }

    private func requestRoute() {
        waitingForFix = false
        guard routing, let picked, let navigator = session?.navigator else { routing = false; return }
        attempt += 1
        message = ""
        let waypoint: GMSNavigationWaypoint?
        if let id = picked.placeID {
            waypoint = GMSNavigationWaypoint(placeID: id, title: picked.title)
        } else {
            waypoint = GMSNavigationWaypoint(location: picked.coordinate, title: picked.title)
        }
        guard let waypoint else {
            routing = false
            message = "Google cannot route to this place."
            return
        }
        navigator.setDestinations([waypoint], completionHandler: { [weak self] route, error in
            let status = route?.routeStatus
            let detail = error.map { problem -> String in
                let e = problem as NSError
                return "\(e.localizedDescription) [\(e.domain) \(e.code)]"
            }
            Task { @MainActor in self?.routeFinished(status, detail) }
        })
    }

    private func routeFinished(_ status: GMSRouteStatus?, _ detail: String?) {
        guard routing else { return } // the rider pressed Stop meanwhile
        if status == .internalError || status == .locationUnavailable, attempt == 1 {
            Task { [weak self] in
                try? await Task.sleep(for: .seconds(2))
                self?.requestRoute()
            }
            return
        }
        routing = false
        guard status == .OK else {
            message = Self.explain(status, detail)
            print("[RTRLink nav] route failed: status \(status.map { String($0.rawValue) } ?? "none"), \(detail ?? "no detail")")
            if !screenVisible { stopLocation() }
            return
        }
        guiding = true
        session?.navigator?.isGuidanceActive = true
        session?.roadSnappedLocationProvider?.allowsBackgroundLocationUpdates = true
    }

    fileprivate func positionReceived() {
        lastFix = Date()
        if waitingForFix { requestRoute() }
    }

    func stop() {
        release()
        cluster?.stop()
    }

    private func release() {
        routing = false
        waitingForFix = false
        guiding = false
        session?.navigator?.isGuidanceActive = false
        session?.navigator?.clearDestinations()
        session?.roadSnappedLocationProvider?.allowsBackgroundLocationUpdates = false
        if !screenVisible { stopLocation() }
        picked = nil
    }

    private func applyVoice() {
        session?.navigator?.voiceGuidance = voiceOn ? .alertsAndGuidance : .silent
    }

    private static func explain(_ status: GMSRouteStatus?, _ detail: String?) -> String {
        guard let status else { return detail ?? "Google returned no route." }
        switch status {
        case .internalError:
            return "Google refused the route without a reason (status 0). Check billing, that Navigation SDK for iOS is enabled, and that the key allows it." + (detail.map { "\n\($0)" } ?? "")
        case .noRouteFound: return "Google found no two-wheeler route to this place."
        case .networkError: return "No internet connection."
        case .quotaExceeded: return "The Google project's quota is used up."
        case .apiKeyNotAuthorized: return "This key is not allowed to use the Navigation SDK. Check that the API is enabled and the bundle ID matches."
        case .locationUnavailable: return "Waiting for GPS. Try again outdoors."
        case .travelModeUnsupported: return "Google does not offer two-wheeler routes here."
        default: return detail ?? "Google could not make a route (status \(status.rawValue))."
        }
    }

    // MARK: - turn feed

    fileprivate func receive(_ turn: NavTurn) { if guiding { cluster?.update(turn) } }
    fileprivate func receiveRerouting() { if guiding { cluster?.rerouting() } }
    fileprivate func receiveArrival() {
        guard guiding else { return }
        cluster?.arrived() // clears itself after a few seconds
        message = "You have arrived."
        release()
    }

    nonisolated static func clusterManeuver(_ m: GMSNavigationManeuver) -> ClusterManeuver {
        switch m {
        case .destination, .destinationLeft, .destinationRight: return .arrived
        case .turnLeft: return .left
        case .turnRight: return .right
        case .turnSlightLeft: return .slightLeft
        case .turnSlightRight: return .slightRight
        case .turnSharpLeft: return .sharpLeft
        case .turnSharpRight: return .sharpRight
        case .turnKeepLeft, .forkLeft, .onRampKeepLeft, .offRampKeepLeft: return .keepLeft
        case .turnKeepRight, .forkRight, .onRampKeepRight, .offRampKeepRight: return .keepRight
        case .turnUTurnClockwise, .onRampUTurnClockwise, .offRampUTurnClockwise: return .uTurnRight
        case .turnUTurnCounterClockwise, .onRampUTurnCounterClockwise, .offRampUTurnCounterClockwise: return .uTurnLeft
        case .mergeLeft: return .mergeLeft
        case .mergeRight: return .mergeRight
        case .onRampLeft: return .left
        case .onRampRight: return .right
        case .onRampSlightLeft, .offRampSlightLeft: return .slightLeft
        case .onRampSlightRight, .offRampSlightRight: return .slightRight
        case .onRampSharpLeft, .offRampSharpLeft: return .sharpLeft
        case .onRampSharpRight, .offRampSharpRight: return .sharpRight
        case .offRampLeft: return .exitLeft
        case .offRampRight: return .exitRight
        case .roundaboutSharpLeftClockwise, .roundaboutSharpLeftCounterClockwise: return .roundaboutSharpLeft
        case .roundaboutLeftClockwise, .roundaboutLeftCounterClockwise: return .roundaboutLeft
        case .roundaboutSlightLeftClockwise, .roundaboutSlightLeftCounterClockwise: return .roundaboutSlightLeft
        case .roundaboutStraightClockwise, .roundaboutStraightCounterClockwise,
             .roundaboutClockwise, .roundaboutCounterClockwise: return .roundaboutStraight
        case .roundaboutSlightRightClockwise, .roundaboutSlightRightCounterClockwise: return .roundaboutSlightRight
        case .roundaboutRightClockwise, .roundaboutRightCounterClockwise: return .roundaboutRight
        // Mappls uses the same arrow for a sharp right and for going all the way round.
        case .roundaboutSharpRightClockwise, .roundaboutSharpRightCounterClockwise,
             .roundaboutUTurnClockwise, .roundaboutUTurnCounterClockwise: return .roundaboutSharpRight
        case .roundaboutExitClockwise, .roundaboutExitCounterClockwise: return .roundaboutExit
        default: return .straight // straight, depart, name change, unspecified ramps, ferries
        }
    }

    nonisolated static func whole(_ value: Double) -> Int { value.isFinite ? Int(max(0, value).rounded()) : 0 }
}

extension GoogleNavController: GMSNavigatorListener {
    nonisolated func navigator(_ navigator: GMSNavigator, didUpdate navInfo: GMSNavigationNavInfo) {
        switch navInfo.navState {
        case .enroute:
            guard let step = navInfo.currentStep else { return }
            let turn = NavTurn(
                state: .active,
                maneuver: Self.clusterManeuver(step.maneuver),
                distanceMeters: Self.whole(navInfo.distanceToCurrentStepMeters),
                remainingMeters: Self.whole(navInfo.distanceToFinalDestinationMeters),
                remainingMinutes: Self.whole(navInfo.timeToFinalDestinationSeconds / 60),
                road: step.simpleRoadName)
            Task { @MainActor in self.receive(turn) }
        case .rerouting:
            Task { @MainActor in self.receiveRerouting() }
        default:
            break // stopping and arriving are handled by stop() and didArriveAt
        }
    }

    nonisolated func navigator(_ navigator: GMSNavigator, didArriveAt waypoint: GMSNavigationWaypoint) {
        Task { @MainActor in self.receiveArrival() }
    }
}

extension GoogleNavController: GMSRoadSnappedLocationProviderListener {
    nonisolated func locationProvider(_ locationProvider: GMSRoadSnappedLocationProvider, didUpdate location: CLLocation) {
        Task { @MainActor in self.positionReceived() }
    }
}

extension GoogleNavController: CLLocationManagerDelegate {
    nonisolated func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        Task { @MainActor in self.refresh() }
    }
}

/// Google's own map. Tap a named place or hold anywhere to choose a destination.
struct GoogleRideMap: UIViewRepresentable {
    @ObservedObject var controller: GoogleNavController

    func makeCoordinator() -> Coordinator { Coordinator(controller) }

    func makeUIView(context: Context) -> GMSMapView {
        let map = GMSMapView()
        map.delegate = context.coordinator
        map.settings.compassButton = true
        map.settings.myLocationButton = true
        if let here = controller.lastLocation {
            map.camera = GMSCameraPosition(target: here.coordinate, zoom: 15)
        }
        return map
    }

    func updateUIView(_ map: GMSMapView, context: Context) {
        let state = context.coordinator
        if let session = controller.session, !state.attached {
            state.attached = map.enableNavigation(with: session)
        }
        if state.guiding != controller.guiding {
            state.guiding = controller.guiding
            if controller.guiding { map.cameraMode = .following }
        }
        if state.shown != controller.picked {
            state.shown = controller.picked
            state.marker?.map = nil
            state.marker = nil
            if let pick = controller.picked {
                let marker = GMSMarker(position: pick.coordinate)
                marker.title = pick.title
                marker.map = map
                state.marker = marker
                map.animate(to: GMSCameraPosition(target: pick.coordinate, zoom: 15))
            }
        }
    }

    @MainActor
    final class Coordinator: NSObject, GMSMapViewDelegate {
        let controller: GoogleNavController
        var attached = false
        var guiding = false
        var shown: RoutePick?
        var marker: GMSMarker?

        init(_ controller: GoogleNavController) { self.controller = controller }

        nonisolated func mapView(_ mapView: GMSMapView, didLongPressAt coordinate: CLLocationCoordinate2D) {
            choose(RoutePick(title: "Dropped pin", latitude: coordinate.latitude, longitude: coordinate.longitude, placeID: nil))
        }

        nonisolated func mapView(_ mapView: GMSMapView, didTapPOIWithPlaceID placeID: String, name: String,
                                 location: CLLocationCoordinate2D) {
            choose(RoutePick(title: name, latitude: location.latitude, longitude: location.longitude, placeID: placeID))
        }

        nonisolated private func choose(_ pick: RoutePick) {
            Task { @MainActor in
                if !self.controller.guiding, !self.controller.routing { self.controller.picked = pick }
            }
        }
    }
}

/// Destination search through Google's Places API (New).
enum GooglePlaceSearch {
    struct Failure: LocalizedError { let errorDescription: String? }

    private struct Reply: Decodable {
        struct Place: Decodable {
            struct Name: Decodable { let text: String }
            struct Point: Decodable { let latitude: Double; let longitude: Double }
            let id: String
            let displayName: Name?
            let formattedAddress: String?
            let location: Point?
        }
        let places: [Place]?
    }
    private struct Problem: Decodable {
        struct Detail: Decodable { let message: String }
        let error: Detail
    }

    struct Hit: Identifiable {
        let id: String
        let name: String
        let address: String
        let latitude: Double
        let longitude: Double
    }

    static func find(_ text: String, near: CLLocation?, key: String) async throws -> [Hit] {
        guard let url = URL(string: "https://places.googleapis.com/v1/places:searchText") else { return [] }
        var body: [String: Any] = ["textQuery": text, "pageSize": 8]
        if let near {
            body["locationBias"] = ["circle": [
                "center": ["latitude": near.coordinate.latitude, "longitude": near.coordinate.longitude],
                "radius": 30_000.0
            ] as [String: Any]]
        }
        var request = URLRequest(url: url, timeoutInterval: 15)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.setValue(key, forHTTPHeaderField: "X-Goog-Api-Key")
        request.setValue("places.id,places.displayName,places.formattedAddress,places.location", forHTTPHeaderField: "X-Goog-FieldMask")
        // Lets a key restricted to this app's bundle ID work for this web request too.
        request.setValue(Bundle.main.bundleIdentifier, forHTTPHeaderField: "X-Ios-Bundle-Identifier")
        request.httpBody = try JSONSerialization.data(withJSONObject: body)

        let (data, response) = try await URLSession.shared.data(for: request)
        guard (response as? HTTPURLResponse)?.statusCode == 200 else {
            let reason = (try? JSONDecoder().decode(Problem.self, from: data))?.error.message
            throw Failure(errorDescription: reason ?? "Google search failed.")
        }
        return (try JSONDecoder().decode(Reply.self, from: data).places ?? []).compactMap { place in
            guard let point = place.location else { return nil }
            return Hit(id: place.id, name: place.displayName?.text ?? "Place", address: place.formattedAddress ?? "",
                       latitude: point.latitude, longitude: point.longitude)
        }
    }
}
#endif
