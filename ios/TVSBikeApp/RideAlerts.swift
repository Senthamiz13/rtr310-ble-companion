import Foundation
import AVFoundation
import UIKit
import UserNotifications
import AudioToolbox

/// Plays what AlertsEngine decides. The iOS counterpart of Android's RideAlerts + Sounds + Focus.
///
/// The looping blinker tick and side-stand alarm are the *same* recordings the Android app ships
/// (blinker.caf / stand_alarm.caf, converted from the Android res/raw .ogg files), so the sounds are
/// identical. They loop seamlessly and duck your music while they play — the iOS equivalent of TVS's
/// pauseMusic/playMusic transient audio focus.
@MainActor
final class RideAlerts {
    private let engine = AlertsEngine()
    private let synth = AVSpeechSynthesizer()

    private var blinkerPlayer: AVAudioPlayer?
    private var standPlayer: AVAudioPlayer?
    private var blinkerLooping = false
    private var standLooping = false
    private var audioHolders = 0
    /// One queue, so an activate and a later deactivate can never swap order.
    private static let sessionQueue = DispatchQueue(label: "rtrlink.audio-session", qos: .userInitiated)
    private var signalLastOnMs: TimeInterval = 0
    private var notificationsAuthorized = false

    init() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { [weak self] granted, _ in
            Task { @MainActor in self?.notificationsAuthorized = granted }
        }
        loadPlayers()
    }

    private func loadPlayers() {
        if let url = Bundle.main.url(forResource: "blinker", withExtension: "caf") {
            blinkerPlayer = try? AVAudioPlayer(contentsOf: url)
            blinkerPlayer?.numberOfLoops = -1
            blinkerPlayer?.volume = 0.9
            blinkerPlayer?.prepareToPlay()
        }
        if let url = Bundle.main.url(forResource: "stand_alarm", withExtension: "caf") {
            standPlayer = try? AVAudioPlayer(contentsOf: url)
            standPlayer?.numberOfLoops = -1
            standPlayer?.volume = 0.9
            standPlayer?.prepareToPlay()
        }
    }

    // MARK: - Public API, mirroring Android RideAlerts.update / onDisconnected

    func update(_ inputs: AlertsEngine.Inputs, options: AlertsEngine.Options,
                speakAlerts: Bool, beepEnabled: Bool) {
        let now = Date().timeIntervalSince1970 * 1000
        for alert in engine.update(inputs, options, now: now) {
            announce(alert, speakAlerts: speakAlerts, beepEnabled: beepEnabled)
        }

        let signal = inputs.turnSignalCode ?? 0
        if signal == 1 || signal == 2 { signalLastOnMs = now }
        let blinking = options.indicator && (now - signalLastOnMs < 1800)
        loopBlinker(blinking)

        loopStand(engine.isActive(.sideStand))
    }

    func activeAlerts() -> [AlertsEngine.Alert] { engine.activeAlerts() }

    func onDisconnected() {
        stopAllSounds()
        engine.clear()
        signalLastOnMs = 0
    }

    // MARK: - Announce one alert

    private func announce(_ alert: AlertsEngine.Alert, speakAlerts: Bool, beepEnabled: Bool) {
        if alert.kind != .sideStand {   // the stand uses its own looping alarm
            if beepEnabled { beep(urgent: alert.urgent) }
            if speakAlerts {
                let text = alert.detail.isEmpty ? alert.title : "\(alert.title). \(alert.detail)"
                speak(text, urgent: alert.urgent)
            }
            vibrate(urgent: alert.urgent)
        }
        postNotification(alert)
    }

    private func speak(_ text: String, urgent: Bool) {
        acquireAudio()
        let utterance = AVSpeechUtterance(string: text)
        utterance.rate = AVSpeechUtteranceDefaultSpeechRate
        utterance.volume = urgent ? 1.0 : 0.9
        synth.speak(utterance)
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(urgent ? 4 : 3))
            self.releaseAudio()
        }
    }

    private func vibrate(urgent: Bool) {
        if urgent {
            UINotificationFeedbackGenerator().notificationOccurred(.warning)
        } else {
            UIImpactFeedbackGenerator(style: .medium).impactOccurred()
        }
    }

    private func beep(urgent: Bool) {
        acquireAudio()
        // A short system alert tone, like Android's ToneGenerator beep.
        AudioServicesPlayAlertSound(SystemSoundID(urgent ? 1304 : 1057))
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(urgent ? 900 : 450))
            self.releaseAudio()
        }
    }

    private func postNotification(_ alert: AlertsEngine.Alert) {
        guard notificationsAuthorized else { return }
        let content = UNMutableNotificationContent()
        content.title = alert.title
        content.body = alert.detail
        content.sound = nil // RideAlerts plays its own tones
        let request = UNNotificationRequest(identifier: "ride_alert_\(alert.kind?.rawValue ?? 50)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request)
    }

    // MARK: - Looping recordings

    private func loopBlinker(_ on: Bool) {
        if on {
            guard !blinkerLooping, let player = blinkerPlayer else { return }
            blinkerLooping = true
            acquireAudio()
            player.currentTime = 0
            player.play()
        } else {
            guard blinkerLooping else { return }
            blinkerLooping = false
            blinkerPlayer?.stop()
            releaseAudio()
        }
    }

    private func loopStand(_ on: Bool) {
        if on {
            guard !standLooping, let player = standPlayer else { return }
            standLooping = true
            acquireAudio()
            player.currentTime = 0
            player.play()
        } else {
            guard standLooping else { return }
            standLooping = false
            standPlayer?.stop()
            releaseAudio()
        }
    }

    private func stopAllSounds() {
        loopBlinker(false)
        loopStand(false)
        audioHolders = 0
        deactivateSession()
    }

    // MARK: - Audio session ducking (reference counted, like Android Focus)

    private func acquireAudio() {
        audioHolders += 1
        if audioHolders == 1 {
            // AVAudioSession activate/deactivate can block, so keep it off the main thread.
            Self.sessionQueue.async {
                let session = AVAudioSession.sharedInstance()
                try? session.setCategory(.playback, mode: .default, options: [.duckOthers])
                try? session.setActive(true)
            }
        }
    }

    private func releaseAudio() {
        guard audioHolders > 0 else { return }
        audioHolders -= 1
        if audioHolders == 0 { deactivateSession() }
    }

    private func deactivateSession() {
        Self.sessionQueue.async {
            try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        }
    }
}
