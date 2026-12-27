import Foundation

/// Acceleration and sprint timing worked out from the bike's speed. A direct port of the Android
/// RideMetrics — pure logic, fed one speed sample per telemetry frame.
final class RideMetrics {
    private static let windowMs: Double = 700

    private var anchorSpeed = -1
    private var anchorTime: Double = 0
    private var launchTime: Double = -1
    private var timed60 = false
    private var timed100 = false
    private var lastSpeed = -1
    private var lastTime: Double = 0

    private(set) var accelerationG: Double = 0
    private(set) var maxAccelerationG: Double = 0
    private(set) var maxDecelerationG: Double = 0
    private(set) var zeroTo60: Double = -1
    private(set) var zeroTo100: Double = -1

    /// `nowMs` is Date().timeIntervalSince1970 * 1000.
    func feed(_ speed: Int, _ nowMs: Double) {
        if lastSpeed >= 0, nowMs - lastTime > 3000 { restartWindow() }
        if speed == 0 {
            launchTime = nowMs; timed60 = false; timed100 = false
        } else if launchTime >= 0, lastSpeed >= 0 {
            if !timed60, speed >= 60 { timed60 = true; zeroTo60 = best(zeroTo60, crossing(60, speed, nowMs)) }
            if !timed100, speed >= 100 { timed100 = true; zeroTo100 = best(zeroTo100, crossing(100, speed, nowMs)) }
        }
        if anchorSpeed < 0 {
            anchorSpeed = speed; anchorTime = nowMs
        } else if nowMs - anchorTime >= Self.windowMs {
            accelerationG = Double(speed - anchorSpeed) / 3.6 / ((nowMs - anchorTime) / 1000.0) / 9.81
            maxAccelerationG = max(maxAccelerationG, accelerationG)
            maxDecelerationG = max(maxDecelerationG, -accelerationG)
            anchorSpeed = speed; anchorTime = nowMs
        }
        lastSpeed = speed
        lastTime = nowMs
    }

    private func crossing(_ target: Int, _ speed: Int, _ nowMs: Double) -> Double {
        let part = speed == lastSpeed ? 1.0 : Double(target - lastSpeed) / Double(speed - lastSpeed)
        return (lastTime + part * (nowMs - lastTime) - launchTime) / 1000.0
    }

    private func best(_ old: Double, _ value: Double) -> Double { old < 0 ? value : Swift.min(old, value) }

    private func restartWindow() { anchorSpeed = -1; launchTime = -1; lastSpeed = -1 }

    func reset() {
        accelerationG = 0; maxAccelerationG = 0; maxDecelerationG = 0
        zeroTo60 = -1; zeroTo100 = -1
        restartWindow()
    }
}
