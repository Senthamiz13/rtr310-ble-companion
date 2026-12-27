import Foundation
import Combine
import SwiftUI

/// One place for every user setting, mirroring the Android AppSettings keys and defaults
/// so both apps behave the same. Backed by UserDefaults; publishes changes for SwiftUI.
@MainActor
final class AppSettings: ObservableObject {
    static let shared = AppSettings()

    // Keys kept identical to the Android app so behaviour matches 1:1.
    enum Key {
        // Connection
        static let autoConnect = "auto_connect"
        static let startOnBoot = "start_on_boot"
        // Phone
        static let showCalls = "show_calls"
        static let showMusic = "show_music"
        static let showPlace = "show_place"
        // Alerts
        static let alertOverspeed = "alert_overspeed"
        static let overspeedLimit = "overspeed_limit"
        static let overspeedFromBike = "overspeed_from_bike"
        static let alertBike = "alert_bike"
        static let alertStand = "alert_stand"
        static let alertIndicator = "alert_indicator"
        static let alertBreak = "alert_break"
        static let alertTpms = "alert_tpms"
        static let tpmsLow = "tpms_low"
        static let tpmsHigh = "tpms_high"
        static let crashDetection = "crash_detection"
        // Voice and sound
        static let speakAlerts = "speak_alerts"
        static let alertBeep = "alert_beep"
        static let welcomeVoice = "welcome_voice"
        static let breakMinutes = "break_minutes"
        static let breakKm = "break_km"
        // Extras
        static let preRide = "pre_ride"
        static let recordFrames = "record_frames"
        // Navigation
        static let navEnabled = "pref_nav_enabled"
        static let googleMapsKey = "google_maps_key"
        // SOS / crash — one "name|number" per line, like Android CrashGuard.CONTACTS
        static let emergencyContacts = "emergency_contacts"
        // Service
        static let serviceIntervalKm = "service_interval_km"
        static let serviceIntervalMonths = "service_interval_months"
        static let warrantyEnd = "warranty_end"
        static let lastOdometer = "last_odometer"
        static let serviceLog = "service_log_json"
        // Vehicle info (typed in by the rider)
        static let vehicleRegistration = "vehicle_registration"
        static let vehicleEngineNumber = "vehicle_engine_number"
        static let vehicleColour = "vehicle_colour"
        static let vehicleInsurance = "vehicle_insurance"
        // Last parked
        static let parkedLat = "parked_lat"
        static let parkedLon = "parked_lon"
        static let parkedAt = "parked_at"
        static let parkedPlace = "parked_place"
    }

    // TVS Connect 8.14.3 support numbers, same as the Android app.
    static let roadsideNumber = "18002587111"
    static let tvsCareNumber = "18005721818"

    static let overspeedMin = 80
    static let overspeedMax = 160

    private let defaults = UserDefaults.standard

    /// Matches Android AppSettings.defaultOf: these keys default ON, everything else OFF.
    private static let defaultOnKeys: Set<String> = [
        Key.autoConnect, Key.showCalls, Key.showMusic, Key.showPlace,
        Key.alertBike, Key.alertStand, Key.alertIndicator, Key.alertBreak, Key.alertTpms,
        Key.recordFrames, Key.overspeedFromBike,
        Key.speakAlerts, Key.alertBeep, Key.welcomeVoice,
        Key.navEnabled // unlike Android: here a route only starts when the rider asks for one
    ]

    private init() {
        // Seed numeric defaults once, so the pickers start where Android's do.
        if defaults.object(forKey: Key.overspeedLimit) == nil { defaults.set(100, forKey: Key.overspeedLimit) }
        if defaults.object(forKey: Key.tpmsLow) == nil { defaults.set(18, forKey: Key.tpmsLow) }
        if defaults.object(forKey: Key.tpmsHigh) == nil { defaults.set(40, forKey: Key.tpmsHigh) }
        if defaults.object(forKey: Key.breakMinutes) == nil { defaults.set(90, forKey: Key.breakMinutes) }
        if defaults.object(forKey: Key.breakKm) == nil { defaults.set(100, forKey: Key.breakKm) }
    }

    static func defaultOf(_ key: String) -> Bool { defaultOnKeys.contains(key) }

    func on(_ key: String) -> Bool {
        defaults.object(forKey: key) == nil ? Self.defaultOf(key) : defaults.bool(forKey: key)
    }

    func set(_ key: String, _ value: Bool) {
        objectWillChange.send()
        defaults.set(value, forKey: key)
    }

    func number(_ key: String, _ fallback: Int) -> Int {
        defaults.object(forKey: key) == nil ? fallback : defaults.integer(forKey: key)
    }

    func set(_ key: String, _ value: Int) {
        objectWillChange.send()
        defaults.set(value, forKey: key)
    }

    func text(_ key: String, _ fallback: String) -> String {
        defaults.string(forKey: key) ?? fallback
    }

    func set(_ key: String, _ value: String) {
        objectWillChange.send()
        defaults.set(value, forKey: key)
    }

    /// SwiftUI binding helpers so a Toggle/Picker can edit a key directly.
    func boolBinding(_ key: String) -> Binding<Bool> {
        Binding(get: { self.on(key) }, set: { self.set(key, $0) })
    }
    func intBinding(_ key: String, fallback: Int) -> Binding<Int> {
        Binding(get: { self.number(key, fallback) }, set: { self.set(key, $0) })
    }
    func stringBinding(_ key: String, fallback: String = "") -> Binding<String> {
        Binding(get: { self.text(key, fallback) }, set: { self.set(key, $0) })
    }

    var overspeedLimit: Int {
        min(max(number(Key.overspeedLimit, 100), Self.overspeedMin), Self.overspeedMax)
    }

    func double(_ key: String, _ fallback: Double) -> Double {
        defaults.object(forKey: key) == nil ? fallback : defaults.double(forKey: key)
    }
    func set(_ key: String, _ value: Double) {
        objectWillChange.send()
        defaults.set(value, forKey: key)
    }

    func date(_ key: String) -> Date? { defaults.object(forKey: key) as? Date }
    func set(_ key: String, _ value: Date) {
        objectWillChange.send()
        defaults.set(value, forKey: key)
    }

    /// Emergency contacts, stored one "name|number" per line like Android CrashGuard.CONTACTS.
    struct Contact: Identifiable { let id = UUID(); var name: String; var number: String }

    func emergencyContacts() -> [Contact] {
        text(Key.emergencyContacts, "").split(separator: "\n").compactMap { line in
            let parts = line.split(separator: "|", maxSplits: 1, omittingEmptySubsequences: false)
            guard parts.count == 2 else { return nil }
            let number = parts[1].trimmingCharacters(in: .whitespaces)
            guard !number.isEmpty else { return nil }
            return Contact(name: parts[0].trimmingCharacters(in: .whitespaces), number: number)
        }
    }

    func setEmergencyContacts(_ contacts: [Contact]) {
        let joined = contacts
            .filter { !$0.number.trimmingCharacters(in: .whitespaces).isEmpty }
            .map { "\($0.name.replacingOccurrences(of: "|", with: " "))|\($0.number)" }
            .joined(separator: "\n")
        set(Key.emergencyContacts, joined)
    }
}
