package com.rtrlink.android;

/** Notices when the bike stops sending data although Bluetooth still says "connected". */
final class LinkHealthWatchdog {
    private static final long STALE_AFTER_MS = 5000;
    private volatile long lastFrameTimeMs = System.currentTimeMillis();

    void onFrameReceived() { lastFrameTimeMs = System.currentTimeMillis(); }
    boolean isStale() { return getLastFrameAgeMs() > STALE_AFTER_MS; }
    boolean isLinkHealthy() { return !isStale(); }
    long getLastFrameAgeMs() { return System.currentTimeMillis() - lastFrameTimeMs; }
}
