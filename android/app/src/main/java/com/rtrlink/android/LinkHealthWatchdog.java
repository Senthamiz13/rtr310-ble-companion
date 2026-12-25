package com.rtrlink.android;

/** Simple link health watchdog for Apache RTR 310 BLE.
 *  In production this would be a foreground service or AlarmManager receiver
 *  that checks for missing 0x5A frames and triggers reconnect / notification.
 */
public class LinkHealthWatchdog {

    private static final int HEALTH_CHECK_INTERVAL_MS = 5000; // 5 seconds
    private static final int MAX_MISSED_FRAMES = 3;

    private int missedFrames;
    private long lastFrameTimeMs;

    public LinkHealthWatchdog() {
        this.missedFrames = 0;
        this.lastFrameTimeMs = System.currentTimeMillis();
    }

    public synchronized void onFrameReceived() {
        missedFrames = 0;
        lastFrameTimeMs = System.currentTimeMillis();
    }

    public synchronized boolean isLinkHealthy() {
        if (System.currentTimeMillis() - lastFrameTimeMs > HEALTH_CHECK_INTERVAL_MS) {
            missedFrames++;
            if (missedFrames >= MAX_MISSED_FRAMES) {
                // Trigger alert / reconnect
                missedFrames = 0; // reset after alert
                return false;
            }
        } else {
            missedFrames = 0;
        }
        return true;
    }

    public synchronized long getLastFrameAgeMs() {
        return System.currentTimeMillis() - lastFrameTimeMs;
    }
}