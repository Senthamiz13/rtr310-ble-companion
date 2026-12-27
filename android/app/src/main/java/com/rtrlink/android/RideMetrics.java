package com.rtrlink.android;

/** Acceleration and sprint timing worked out from the bike's speed. No Android classes, so it can be unit tested. */
final class RideMetrics {
    private static final long WINDOW_MS = 700;

    private int anchorSpeed = -1;
    private long anchorTime;
    private long launchTime = -1;
    private boolean timed60, timed100;
    private int lastSpeed = -1;
    private long lastTime;

    double accelerationG, maxAccelerationG, maxDecelerationG;
    double zeroTo60 = -1, zeroTo100 = -1;

    synchronized void feed(int speed, long nowMs) {
        if (lastSpeed >= 0 && nowMs - lastTime > 3000) restartWindow(); // gap in data
        if (speed == 0) { launchTime = nowMs; timed60 = false; timed100 = false; }
        else if (launchTime >= 0 && lastSpeed >= 0) {
            if (!timed60 && speed >= 60) { timed60 = true; zeroTo60 = best(zeroTo60, crossing(60, speed, nowMs)); }
            if (!timed100 && speed >= 100) { timed100 = true; zeroTo100 = best(zeroTo100, crossing(100, speed, nowMs)); }
        }
        if (anchorSpeed < 0) { anchorSpeed = speed; anchorTime = nowMs; }
        else if (nowMs - anchorTime >= WINDOW_MS) {
            accelerationG = (speed - anchorSpeed) / 3.6 / ((nowMs - anchorTime) / 1000.0) / 9.81;
            maxAccelerationG = Math.max(maxAccelerationG, accelerationG);
            maxDecelerationG = Math.max(maxDecelerationG, -accelerationG);
            anchorSpeed = speed;
            anchorTime = nowMs;
        }
        lastSpeed = speed;
        lastTime = nowMs;
    }

    /** Seconds from launch to the target speed, interpolated between the last two readings. */
    private double crossing(int target, int speed, long nowMs) {
        double part = speed == lastSpeed ? 1 : (target - lastSpeed) / (double) (speed - lastSpeed);
        return (lastTime + part * (nowMs - lastTime) - launchTime) / 1000.0;
    }

    private static double best(double old, double value) { return old < 0 ? value : Math.min(old, value); }

    private void restartWindow() { anchorSpeed = -1; launchTime = -1; lastSpeed = -1; }

    synchronized void reset() {
        accelerationG = maxAccelerationG = maxDecelerationG = 0;
        zeroTo60 = zeroTo100 = -1;
        restartWindow();
    }
}
