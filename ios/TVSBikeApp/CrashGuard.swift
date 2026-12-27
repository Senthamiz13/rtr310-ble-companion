import Foundation
import CoreMotion
import CoreLocation
import Combine
import UIKit
import AudioToolbox

/// Crash detection with the phone's accelerometer: a hard impact while riding, followed by the bike
/// stopping or going silent, starts a cancellable countdown and then prompts to text the emergency
/// contacts. A faithful port of the Android CrashGuard.
///
/// This is a helper, not a certified safety system. It is off until the rider turns it on. Unlike
/// Android, iOS cannot send an SMS silently — when the countdown ends the app opens a pre-filled
/// Messages composer that the rider (or a bystander) taps to send.
@MainActor
final class CrashGuard: ObservableObject {
    static let countdownSeconds = 30
    private static let impactG = 6.1          // ≈ 60 m/s², the Android IMPACT_MS2 threshold
    private static let minSpeed = 20
    private static let settleSeconds: TimeInterval = 8

    private let motion = CMMotionManager()
    private let settings = AppSettings.shared

    // Wired up by BikeBLEManager.
    var speedProvider: () -> Int = { 0 }
    var telemetryAgeMsProvider: () -> Double = { .greatestFiniteMagnitude }
    var locationProvider: () -> CLLocation? = { nil }

    @Published private(set) var secondsLeft = -1
    @Published private(set) var lastResult = ""
    @Published var pendingComposer = false
    @Published private(set) var composerRecipients: [String] = []
    @Published private(set) var composerBody = ""

    private var listening = false
    private var wanted = false
    private var checking = false
    private var isTest = false
    private var fastestRecently = 0
    private var fastestAt = Date.distantPast
    private var countdownTask: Task<Void, Never>?

    func refresh(bikeConnected: Bool) {
        let want = bikeConnected && settings.on(AppSettings.Key.crashDetection)
        wanted = want
        if want == listening { return }
        if want {
            guard motion.isAccelerometerAvailable else { return }
            motion.accelerometerUpdateInterval = 0.02
            motion.startAccelerometerUpdates(to: .main) { [weak self] data, _ in
                guard let self, let a = data?.acceleration else { return }
                self.onSample(x: a.x, y: a.y, z: a.z)
            }
            listening = true
        } else if !checking {
            motion.stopAccelerometerUpdates()
            listening = false
        }
    }

    func stop() {
        motion.stopAccelerometerUpdates()
        listening = false
        cancel()
    }

    func onSpeed(_ speed: Int) {
        let now = Date()
        if speed >= fastestRecently || now.timeIntervalSince(fastestAt) > 5 {
            fastestRecently = speed
            fastestAt = now
        }
    }

    private func onSample(x: Double, y: Double, z: Double) {
        let magnitude = (x * x + y * y + z * z).squareRoot()   // g, gravity included
        if magnitude < Self.impactG || checking || secondsLeft >= 0 { return }
        if fastestRecently < Self.minSpeed || Date().timeIntervalSince(fastestAt) > 6 { return }
        checking = true
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(Self.settleSeconds))
            self.checking = false
            let stopped = self.speedProvider() <= 3 || self.telemetryAgeMsProvider() > 4000
            if stopped { self.startCountdown(test: false) }
            if !self.wanted && self.listening { self.motion.stopAccelerometerUpdates(); self.listening = false }
        }
    }

    func startCountdown(test: Bool) {
        guard secondsLeft < 0 else { return }
        isTest = test
        lastResult = ""
        secondsLeft = Self.countdownSeconds
        countdownTask = Task { @MainActor in
            while secondsLeft > 0 {
                AudioServicesPlayAlertSound(SystemSoundID(1304)) // alarm-style tone
                UINotificationFeedbackGenerator().notificationOccurred(.warning)
                try? await Task.sleep(for: .seconds(1))
                if Task.isCancelled { return }
                secondsLeft -= 1
            }
            finish()
        }
    }

    func cancel() {
        countdownTask?.cancel()
        countdownTask = nil
        if secondsLeft >= 0 { lastResult = "Cancelled. No message was sent." }
        secondsLeft = -1
    }

    private func finish() {
        secondsLeft = -1
        countdownTask = nil
        let contacts = settings.emergencyContacts()
        if isTest {
            lastResult = "Test finished. No message was sent."
            return
        }
        guard !contacts.isEmpty else {
            lastResult = "No emergency contacts saved. Call for help from the SOS screen."
            return
        }
        composerRecipients = contacts.map { $0.number }
        composerBody = Self.message(locationProvider())
        pendingComposer = true
        lastResult = "Opening a message to \(contacts.count) contact\(contacts.count == 1 ? "" : "s")…"
    }

    static func message(_ location: CLLocation?) -> String {
        let base = "RTR Link: I may have had a motorcycle crash and did not respond. Please call me."
        guard let location else { return base + " Location not available." }
        return base + String(format: " Last location: https://maps.google.com/?q=%.5f,%.5f",
                             location.coordinate.latitude, location.coordinate.longitude)
    }
}
