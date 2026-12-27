import Foundation
import CoreLocation
import Combine

/// Tracks location for the "last parked" spot and to attach a position to a crash SOS.
/// The iOS counterpart of the Android LocationLink. The position stays on the phone.
@MainActor
final class LocationLink: NSObject, ObservableObject, CLLocationManagerDelegate {
    private let manager = CLLocationManager()
    private let settings = AppSettings.shared
    private let geocoder = CLGeocoder()

    @Published private(set) var lastLocation: CLLocation?
    @Published private(set) var placeName = ""
    private var running = false
    private var wanted = false // start() was called before the rider answered the permission prompt
    private var lastGeocodeAt: Date?

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyHundredMeters
        manager.distanceFilter = 20
    }

    var authorized: Bool {
        switch manager.authorizationStatus {
        case .authorizedWhenInUse, .authorizedAlways: return true
        default: return false
        }
    }

    func requestAccess() { manager.requestWhenInUseAuthorization() }

    func start() {
        wanted = true
        guard !running else { return }
        if manager.authorizationStatus == .notDetermined { manager.requestWhenInUseAuthorization() }
        guard authorized else { return }
        running = true
        manager.startUpdatingLocation()
    }

    func stop() {
        wanted = false
        guard running else { return }
        running = false
        manager.stopUpdatingLocation()
    }

    /// Called when the bike disconnects / ignition goes off. Saves the freshest fix we have.
    func saveParked() {
        let fix = lastLocation ?? manager.location
        guard let fix else { return }
        settings.set(AppSettings.Key.parkedLat, fix.coordinate.latitude)
        settings.set(AppSettings.Key.parkedLon, fix.coordinate.longitude)
        settings.set(AppSettings.Key.parkedPlace, placeName)
        settings.set(AppSettings.Key.parkedAt, Date())
    }

    // MARK: - CLLocationManagerDelegate

    nonisolated func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let location = locations.last, location.horizontalAccuracy <= 200 else { return }
        Task { @MainActor in
            self.lastLocation = location
            let now = Date()
            if self.lastGeocodeAt == nil || now.timeIntervalSince(self.lastGeocodeAt!) > 60 {
                self.lastGeocodeAt = now
                self.geocoder.reverseGeocodeLocation(location) { placemarks, _ in
                    Task { @MainActor in
                        if let p = placemarks?.first {
                            self.placeName = p.subLocality ?? p.locality ?? p.subAdministrativeArea ?? self.placeName
                        }
                    }
                }
            }
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didChangeAuthorization status: CLAuthorizationStatus) {
        Task { @MainActor in
            if self.wanted { self.start() }
        }
    }

    nonisolated func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) { }
}
