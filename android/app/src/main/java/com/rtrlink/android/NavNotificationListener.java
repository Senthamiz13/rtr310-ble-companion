package com.rtrlink.android;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.text.TextUtils;
import android.util.Log;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class NavNotificationListener extends NotificationListenerService {
    private static final String TAG = "RTR Link NavListener";
    private static final String GMAPS_PACKAGE = "com.google.android.apps.maps";

    // Maneuver type codes from capture analysis (frame 0x4E byte 2)
    private static final int MANEUVER_START = 0x21;
    private static final int MANEUVER_TURN = 0x28;
    private static final int MANEUVER_MODIFIED = 0x29;
    private static final int MANEUVER_END = 0x00;

    // Google Maps maneuver IDs (matching APK GOOGLE_MANEUVER_TO_PICTOGRAM array indices 0-90)
    // These are the indices into the 91-entry array in BikeProtocol
    private static final int GOOGLE_MANEUVER_STRAIGHT = 1;       // Google ID 1 → pictogram 0 (OFF)
    private static final int GOOGLE_MANEUVER_SLIGHT_LEFT = 2;    // Google ID 2 → pictogram 255 (special)
    private static final int GOOGLE_MANEUVER_TURN_LEFT = 4;      // Google ID 4 → pictogram 0 (OFF)
    private static final int GOOGLE_MANEUVER_SHARP_LEFT = 3;     // Google ID 3 → pictogram 10 (ROUNDABOUT) - NOT USED
    private static final int GOOGLE_MANEUVER_SLIGHT_RIGHT = 5;   // Google ID 5 → pictogram 11 (ROUNDABOUT_LEFT)
    private static final int GOOGLE_MANEUVER_SHARP_RIGHT = 6;    // Google ID 6 → pictogram 12 (KEEP_RIGHT)
    private static final int GOOGLE_MANEUVER_TURN_RIGHT = 7;     // Google ID 7 → pictogram 9 (U_TURN_LEFT)
    private static final int GOOGLE_MANEUVER_U_TURN = 8;         // Google ID 8 → pictogram 57 (extended)
    private static final int GOOGLE_MANEUVER_U_TURN_LEFT = 9;    // Google ID 9 → pictogram 0 (OFF)
    private static final int GOOGLE_MANEUVER_ROUNDABOUT = 10;    // Google ID 10 → pictogram 0 (OFF)
    private static final int GOOGLE_MANEUVER_ROUNDABOUT_LEFT = 11; // Google ID 11 → pictogram 0 (OFF)
    private static final int GOOGLE_MANEUVER_KEEP_RIGHT = 12;    // Google ID 12 → pictogram 0 (OFF)
    private static final int GOOGLE_MANEUVER_KEEP_LEFT = 13;     // Google ID 13 → pictogram 0 (OFF)
    private static final int GOOGLE_MANEUVER_ARRIVED = 14;       // Google ID 14 → pictogram 0 (OFF)
    private static final int GOOGLE_MANEUVER_MERGE = 15;         // Google ID 15 → pictogram 0 (OFF)
    private static final int GOOGLE_MANEUVER_FORK_LEFT = 16;     // Google ID 16 → pictogram 255 (special)
    private static final int GOOGLE_MANEUVER_FORK_RIGHT = 17;    // Google ID 17 → pictogram 12 (KEEP_RIGHT)
    private static final int GOOGLE_MANEUVER_RAMP_LEFT = 18;     // Google ID 18 → pictogram 0 (OFF)
    private static final int GOOGLE_MANEUVER_RAMP_RIGHT = 19;    // Google ID 19 → pictogram 0 (OFF)
    private static final int GOOGLE_MANEUVER_START = 20;         // Google ID 20 → pictogram 255 (special)
    private static final int GOOGLE_MANEUVER_CONTINUE = 21;      // Google ID 21 → pictogram 12 (KEEP_RIGHT)
    private static final int GOOGLE_MANEUVER_ENTER_HIGHWAY = 22; // Google ID 22 → pictogram 57 (extended)
    private static final int GOOGLE_MANEUVER_EXIT_HIGHWAY = 23;  // Google ID 23 → pictogram 0 (OFF)
    private static final int GOOGLE_MANEUVER_TAKE_FERRY = 24;    // Google ID 24 → pictogram 62 (extended)
    private static final int GOOGLE_MANEUVER_UNNAMED_ROAD = 25;  // Google ID 25 → pictogram 0 (OFF)
    private static final int GOOGLE_MANEUVER_STAY_ON = 26;       // Google ID 26 → pictogram 63 (extended)
    // Google IDs 27-34 → 0
    private static final int GOOGLE_MANEUVER_ARRIVED_DEST = 35;  // Google ID 35 → pictogram 14 (ARRIVED)
    private static final int GOOGLE_MANEUVER_DEST_LEFT = 36;     // Google ID 36 → pictogram 23 (extended)
    // Google IDs 37-40 → 0
    private static final int GOOGLE_MANEUVER_DEST_RIGHT = 41;    // Google ID 41 → pictogram 19 (extended)
    // Google IDs 42-67 → 0
    private static final int GOOGLE_MANEUVER_UNKNOWN_68 = 68;    // Google ID 68 → pictogram 57 (extended)
    // Google IDs 69-80 → 0
    private static final int GOOGLE_MANEUVER_KEEP_LEFT_81 = 81;  // Google ID 81 → pictogram 27 (extended)
    private static final int GOOGLE_MANEUVER_KEEP_RIGHT_82 = 82; // Google ID 82 → pictogram 28 (extended)
    private static final int GOOGLE_MANEUVER_TURN_LEFT_83 = 83;  // Google ID 83 → pictogram 29 (extended)
    private static final int GOOGLE_MANEUVER_TURN_RIGHT_84 = 84; // Google ID 84 → pictogram 48 (extended)
    private static final int GOOGLE_MANEUVER_SLIGHT_LEFT_85 = 85; // Google ID 85 → pictogram 31 (extended)
    private static final int GOOGLE_MANEUVER_SLIGHT_RIGHT_86 = 86; // Google ID 86 → pictogram 32 (extended)
    private static final int GOOGLE_MANEUVER_SHARP_LEFT_87 = 87;  // Google ID 87 → pictogram 33 (extended)
    // Google IDs 88-90 → 0

    // Apache bike detection: vehicleModelRaw from frame 0x11 byte 9
    // Value 0x00 = Apache RTR 310 (per BLE captures)
    private static final int VEHICLE_MODEL_APACHE = 0x00;

    // Regex patterns for Google Maps notification text
    private static final Pattern DISTANCE_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(km|m|mi|ft)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TURN_PATTERN = Pattern.compile("(?i)(turn|left|right|straight|roundabout|exit|uturn|merge|fork|keep|continue|slight|sharp)");
    private static final Pattern DESTINATION_PATTERN = Pattern.compile("(?i)(arrive|destination|reached|arrived)");
    private static final Pattern ETA_HOURS_PATTERN = Pattern.compile("(\\d+)\\s*(?:hr|hour|hours)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ETA_MINUTES_PATTERN = Pattern.compile("(\\d+)\\s*(?:min|mins|minute|minutes)", Pattern.CASE_INSENSITIVE);

    private BikeBleService bleService;
    private boolean navigationActive = false;

    // The official app resends the navigation frame about every 0.4 s and clears it only once, when
    // navigation ends (verified in an HCI capture). Match that cadence.
    private static final long HEARTBEAT_MS = 400;

    // Google Maps often removes and re-posts its navigation notification while navigating.
    // Ending navigation at once made the cluster clear and redraw, so a removal now waits for a
    // grace period and is cancelled by any new Google Maps notification.
    private static final long END_DEBOUNCE_MS = 5000;
    private final Handler endHandler = new Handler(Looper.getMainLooper());
    private final Runnable endRunnable = new Runnable() {
        @Override
        public void run() {
            endNavigation();
        }
    };

    private void scheduleEndNavigation() {
        endHandler.removeCallbacks(endRunnable);
        endHandler.postDelayed(endRunnable, END_DEBOUNCE_MS);
    }

    private void cancelPendingEnd() {
        endHandler.removeCallbacks(endRunnable);
    }
    private int currentManeuverType = GOOGLE_MANEUVER_START;
    // Retain last detected maneuver type during distance updates
    private int lastDetectedManeuverType = GOOGLE_MANEUVER_START;
    private String currentDestination = "";
    private long lastInstructionAt = 0;
    private int lastRemainingM = 0; // Store last known remaining distance for destination frame
    private int lastRemainingTimeSec = 0;
    private int lastDistanceM = 0; // Store last known remaining time for heartbeat
    private boolean isApacheBike = false; // Track if connected bike is Apache RTR 310

    // Heartbeat handler to re-transmit navigation frames every 1s
    private Handler heartbeatHandler;
    private Runnable heartbeatRunnable;

    @Override
    public void onCreate() {
        super.onCreate();
        Log.i(TAG, "=== Navigation notification listener CREATED ===");
        Log.i(TAG, "Package: " + getPackageName());
        Log.i(TAG, "UID: " + android.os.Process.myUid());
        // Check if we have notification access
        String enabled = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        Log.i(TAG, "Enabled listeners: " + enabled);
        boolean hasAccess = enabled != null && enabled.contains("com.rtrlink.android.NavNotificationListener");
        Log.i(TAG, "Has notification access: " + hasAccess);
        // Register with BikeBleService so it can send frames
        BikeBleService.setNavListener(this);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        BikeBleService.setNavListener(null);
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        Log.i(TAG, "=== Listener CONNECTED to notification manager ===");
        // Re-register with BikeBleService in case it was cleared during disconnect
        // BikeBleService.setNavListener() will automatically call setBleService() if bike is already connected
        BikeBleService.setNavListener(this);
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        Log.w(TAG, "=== Listener DISCONNECTED from notification manager ===");
        // Clear the reference so BikeBleService doesn't try to use a dead listener
        BikeBleService.setNavListener(null);
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getPackageName() == null) return;

        // Check if navigation feature is enabled in app settings
        SharedPreferences prefs = getSharedPreferences("rtr_link_settings", MODE_PRIVATE);
        boolean navEnabled = prefs.getBoolean("pref_nav_enabled", false);
        if (!navEnabled) {
            Log.d(TAG, "Navigation disabled in settings, ignoring notification");
            return;
        }

        // Check if bike is connected via BLE
        if (bleService == null || !bleService.isConnected()) {
            Log.d(TAG, "Bike not connected, ignoring navigation notification");
            return;
        }

        // Log ALL notifications for debugging
        Log.d(TAG, "Notification posted: pkg=" + sbn.getPackageName() + " tag=" + sbn.getTag() + " id=" + sbn.getId());

        // Only process Google Maps notifications
        if (!GMAPS_PACKAGE.equals(sbn.getPackageName())) return;

        Bundle extras = sbn.getNotification().extras;
        if (extras == null) {
            Log.w(TAG, "GMaps notification has no extras");
            return;
        }

        // Dump all extras for debugging
        Log.d(TAG, "GMaps extras keys: " + extras.keySet().toString());

        CharSequence title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE);
        CharSequence text = extras.getCharSequence(android.app.Notification.EXTRA_TEXT);
        CharSequence bigText = extras.getCharSequence(android.app.Notification.EXTRA_BIG_TEXT);
        CharSequence subText = extras.getCharSequence(android.app.Notification.EXTRA_SUB_TEXT);
        CharSequence summaryText = extras.getCharSequence(android.app.Notification.EXTRA_SUMMARY_TEXT);

        Log.d(TAG, "GMaps parsed - title: " + title + " text: " + text + " bigText: " + bigText + " subText: " + subText + " summary: " + summaryText);

        // Combine all text fields for parsing
        StringBuilder combined = new StringBuilder();
        if (title != null) combined.append(title).append(" ");
        if (text != null) combined.append(text).append(" ");
        if (bigText != null) combined.append(bigText).append(" ");
        if (subText != null) combined.append(subText).append(" ");
        if (summaryText != null) combined.append(summaryText).append(" ");

        String fullText = combined.toString().trim();

        if (TextUtils.isEmpty(fullText)) {
            Log.w(TAG, "GMaps notification has no readable text");
            return;
        }

        Log.d(TAG, "GMaps notification combined: " + fullText);

        // Parse the notification
        cancelPendingEnd();
        parseNavigationText(fullText, title, text, subText);
    }

    private void parseNavigationText(String combinedText, CharSequence title, CharSequence text, CharSequence subText) {
        // Check for destination arrival
        if (DESTINATION_PATTERN.matcher(combinedText).find()) {
            if (navigationActive) {
                Log.i(TAG, "Destination reached detected");
                endNavigation();
            }
            return;
        }

        // Extract distance to upcoming maneuver - try title first (Google Maps puts "X m" or "X km" in title)
        int distanceM = -1;
        if (title != null) {
            distanceM = extractDistanceMeters(title.toString());
        }
        // Fallback to combined text
        if (distanceM < 0) {
            distanceM = extractDistanceMeters(combinedText);
        }
        if (distanceM < 0) distanceM = navigationActive ? lastDistanceM : 0; // keep the last known distance

        // Determine maneuver type from text (instruction text)
        // If no new maneuver detected, retain the last detected maneuver type for distance updates
        int detectedManeuver = MANEUVER_START;
        if (text != null) {
            detectedManeuver = classifyManeuver(text.toString());
        }
        if (detectedManeuver == MANEUVER_START) {
            // Fallback to combined text
            detectedManeuver = classifyManeuver(combinedText);
        }

        // Retain last detected maneuver if current detection is just default (no new maneuver instruction)
        // This handles distance countdown updates (500m -> 400m -> 300m) for the same maneuver
        int maneuverType;
        if (detectedManeuver != MANEUVER_START || !navigationActive) {
            maneuverType = detectedManeuver;
            lastDetectedManeuverType = maneuverType;
        } else {
            // No new maneuver instruction - keep the last detected one for ongoing distance updates
            maneuverType = lastDetectedManeuverType;
        }

        // Extract remaining distance and ETA from subText (e.g., "2 hr 55 min · 124 km · 9:10 pm ETA")
        int remainingM = distanceM;
        int remainingTimeSec = 0;
        if (subText != null) {
            String sub = subText.toString();
            // First try to find "X km" pattern for remaining distance
            Matcher kmMatcher = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*km", Pattern.CASE_INSENSITIVE).matcher(sub);
            if (kmMatcher.find()) {
                double val = Double.parseDouble(kmMatcher.group(1));
                remainingM = (int) (val * 1000);
                Log.d(TAG, "Remaining from km: " + remainingM + "m");
            } else {
                // Fallback to generic distance extraction
                int rem = extractDistanceMeters(sub);
                if (rem > 0) remainingM = rem;
            }

            // Parse ETA - hours and minutes
            Matcher hrMatcher = ETA_HOURS_PATTERN.matcher(sub);
            if (hrMatcher.find()) {
                remainingTimeSec += Integer.parseInt(hrMatcher.group(1)) * 3600;
            }
            Matcher minMatcher = ETA_MINUTES_PATTERN.matcher(sub);
            if (minMatcher.find()) {
                remainingTimeSec += Integer.parseInt(minMatcher.group(1)) * 60;
            }
        }

        Log.d(TAG, "Parsed: distanceM=" + distanceM + " remainingM=" + remainingM + " remainingTimeSec=" + remainingTimeSec + " maneuver=0x" + String.format("%02X", maneuverType));

        if (!navigationActive) {
            // Navigation just started
            startNavigation(combinedText, distanceM, remainingM, maneuverType, remainingTimeSec);
        } else {
            // Navigation ongoing - update instruction
            updateNavigation(distanceM, remainingM, maneuverType, remainingTimeSec);
        }
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null || sbn.getPackageName() == null) return;
        if (!GMAPS_PACKAGE.equals(sbn.getPackageName())) return;

        // Check if navigation feature is enabled
        SharedPreferences prefs = getSharedPreferences("rtr_link_settings", MODE_PRIVATE);
        boolean navEnabled = prefs.getBoolean("pref_nav_enabled", false);
        if (!navEnabled) return;

        // Google Maps removes notifications when navigation ends
        if (navigationActive) {
            Log.i(TAG, "Navigation notification removed - ending in " + END_DEBOUNCE_MS + " ms unless it is re-posted");
            scheduleEndNavigation();
        }
    }

    private void startNavigation(String text, int distanceM, int remainingM, int googleManeuverId, int remainingTimeSec) {
        navigationActive = true;
        currentManeuverType = googleManeuverId;
        lastDistanceM = distanceM;
        currentDestination = extractDestination(text);
        lastInstructionAt = System.currentTimeMillis();
        lastRemainingM = remainingM;
        lastRemainingTimeSec = remainingTimeSec;

        Log.i(TAG, "Navigation STARTED: destination=" + currentDestination
                + " googleManeuverId=" + googleManeuverId + " (" + maneuverName(googleManeuverId) + ")"
                + " distance=" + distanceM + "m remaining=" + remainingM + "m time=" + remainingTimeSec + "s");

        // Apache RTR 310 AND regular bikes: Use Frame 0x4E with XOR encryption
        // This is what TVS Connect app actually sends for Apache RTR 310 (verified in HCI capture)
        sendDestinationFrame(currentDestination, remainingM, remainingTimeSec);

        // Start heartbeat to keep cluster display active (400ms cadence matching official app)
        startHeartbeat();
    }

    private void updateNavigation(int distanceM, int remainingM, int googleManeuverId, int remainingTimeSec) {
        // Don't spam - throttle to every 2 seconds
        long now = System.currentTimeMillis();
        if (now - lastInstructionAt < 2000) return;
        lastInstructionAt = now;

        currentManeuverType = googleManeuverId;
        lastRemainingM = remainingM;
        lastRemainingTimeSec = remainingTimeSec;

        sendInstructionFrame(googleManeuverId, distanceM, remainingM, remainingTimeSec);

        Log.d(TAG, "Navigation UPDATE: googleManeuverId=" + googleManeuverId + " (" + maneuverName(googleManeuverId) + ")"
                + " distance=" + distanceM + "m remaining=" + remainingM + "m time=" + remainingTimeSec + "s");
    }

    private void endNavigation() {
        if (!navigationActive) return;

        navigationActive = false;
        cancelPendingEnd();
        currentDestination = "";
        currentManeuverType = GOOGLE_MANEUVER_START; // Reset to default

        Log.i(TAG, "Navigation ENDED");

        // Stop heartbeat
        stopHeartbeat();

        // Send clear frame
        sendClearFrame();
    }

    // Heartbeat to keep cluster navigation display active
    // TVS official app uses Frame 0x4E for Apache RTR 310 (verified in HCI capture: 50 frames 0x4E, 0 frames 0x6D)
    // Apache RTR 310 uses IQubeClusterDataReceiver which only handles Frame 0x4E format
    // Re-transmit every 400ms to match official app cadence
    private void startHeartbeat() {
        stopHeartbeat(); // Ensure no duplicate
        heartbeatHandler = new Handler(Looper.getMainLooper());
        heartbeatRunnable = new Runnable() {
            @Override
            public void run() {
                if (navigationActive && bleService != null && bleService.isConnected()) {
                    // Apache RTR 310 AND regular bikes: Use Frame 0x4E with XOR encryption
                    // This is what TVS Connect app actually sends for Apache RTR 310
                    // Frame 0x4E byte 2 = 0x28 (MANEUVER_TURN) for ongoing navigation, byte 9 = pictogram from Google mapping
                    int pictogram = BikeProtocol.mapGoogleManeuverToPictogram(currentManeuverType);
                    byte[] navFrame = BikeProtocol.navigationInstructionFrameGoogle(currentManeuverType, lastDistanceM, lastRemainingM, lastRemainingTimeSec);

                    // DEBUG: Log heartbeat frame
                    StringBuilder frameHex = new StringBuilder();
                    for (byte b : navFrame) {
                        if (frameHex.length() > 0) frameHex.append(' ');
                        frameHex.append(String.format(Locale.US, "%02X", b & 0xFF));
                    }
                    Log.i(TAG, String.format(Locale.US, "HEARTBEAT: googleId=%d (%s) frameByte2=0x28 pictogram=%d (%s) frame=[%s]",
                            currentManeuverType, maneuverName(currentManeuverType), pictogram, pictogramName(pictogram), frameHex.toString()));

                    bleService.sendFrameDirect(navFrame, "nav_instr_0x4E_heartbeat");

                    // Also send street name frame (0x5C) for all bikes
                    if (currentDestination != null && !currentDestination.isEmpty()) {
                        byte[] destFrame = BikeProtocol.navigationDestinationFrame(currentDestination);
                        bleService.sendFrameDirect(destFrame, "nav_dest_0x5C_heartbeat");
                    }
                }
                if (navigationActive) {
                    heartbeatHandler.postDelayed(this, HEARTBEAT_MS); // 400ms interval matches official app
                }
            }
        };
        // Start immediately, not after 1.5s delay
        heartbeatHandler.post(heartbeatRunnable);
    }

    private void stopHeartbeat() {
        if (heartbeatHandler != null && heartbeatRunnable != null) {
            heartbeatHandler.removeCallbacks(heartbeatRunnable);
            heartbeatHandler = null;
            heartbeatRunnable = null;
        }
    }

    private int extractDistanceMeters(String text) {
        Matcher m = DISTANCE_PATTERN.matcher(text);
        if (m.find()) {
            double value = Double.parseDouble(m.group(1));
            String unit = m.group(2).toLowerCase();
            switch (unit) {
                case "km": return (int) (value * 1000);
                case "m": return (int) value;
                case "mi": return (int) (value * 1609);
                case "ft": return (int) (value * 0.3048);
                default: return (int) value;
            }
        }
        return -1;
    }

    private int classifyManeuver(String text) {
        String lower = text.toLowerCase();
        int googleManeuverId = GOOGLE_MANEUVER_STRAIGHT; // Default to straight

        // Arrival/end - highest priority
        if (lower.contains("arrive") || lower.contains("destination") || lower.contains("reached")) {
            googleManeuverId = GOOGLE_MANEUVER_ARRIVED_DEST; // Google ID 35 → ARRIVED
        }
        // Roundabout - check first before "turn" keywords
        else if (lower.contains("roundabout")) {
            googleManeuverId = GOOGLE_MANEUVER_ROUNDABOUT; // Google ID 10
        }
        // U-turn
        else if (lower.contains("uturn") || lower.contains("u-turn")) {
            googleManeuverId = GOOGLE_MANEUVER_U_TURN; // Google ID 8
        }
        // Exit (highway)
        else if (lower.contains("exit")) {
            googleManeuverId = GOOGLE_MANEUVER_EXIT_HIGHWAY; // Google ID 23
        }
        // Merge
        else if (lower.contains("merge")) {
            googleManeuverId = GOOGLE_MANEUVER_MERGE; // Google ID 15
        }
        // Fork
        else if (lower.contains("fork left")) {
            googleManeuverId = GOOGLE_MANEUVER_FORK_LEFT; // Google ID 16
        }
        else if (lower.contains("fork right")) {
            googleManeuverId = GOOGLE_MANEUVER_FORK_RIGHT; // Google ID 17
        }
        else if (lower.contains("fork")) {
            googleManeuverId = GOOGLE_MANEUVER_FORK_LEFT; // Google ID 16
        }
        // Keep left/right
        else if (lower.contains("keep left")) {
            googleManeuverId = GOOGLE_MANEUVER_KEEP_LEFT; // Google ID 13
        }
        else if (lower.contains("keep right")) {
            googleManeuverId = GOOGLE_MANEUVER_KEEP_RIGHT; // Google ID 12
        }
        // Ramp / highway entry
        else if (lower.contains("ramp left")) {
            googleManeuverId = GOOGLE_MANEUVER_RAMP_LEFT; // Google ID 18
        }
        else if (lower.contains("ramp right")) {
            googleManeuverId = GOOGLE_MANEUVER_RAMP_RIGHT; // Google ID 19
        }
        // Continue / straight / towards
        else if (lower.contains("continue")) {
            googleManeuverId = GOOGLE_MANEUVER_CONTINUE; // Google ID 21
        }
        else if (lower.contains("towards") || lower.contains("toward")) {
            googleManeuverId = GOOGLE_MANEUVER_STRAIGHT; // Google ID 1
        }
        else if (lower.contains("straight")) {
            googleManeuverId = GOOGLE_MANEUVER_STRAIGHT; // Google ID 1
        }
        // Slight turns (check before generic "turn left/right")
        else if (lower.contains("slight left")) {
            googleManeuverId = GOOGLE_MANEUVER_SLIGHT_LEFT; // Google ID 2
        }
        else if (lower.contains("slight right")) {
            googleManeuverId = GOOGLE_MANEUVER_SLIGHT_RIGHT; // Google ID 5
        }
        // Sharp turns
        else if (lower.contains("sharp left")) {
            googleManeuverId = GOOGLE_MANEUVER_SHARP_LEFT_87; // Google ID 87 → pictogram 33
        }
        else if (lower.contains("sharp right")) {
            googleManeuverId = GOOGLE_MANEUVER_SHARP_RIGHT; // Google ID 6
        }
        // Generic turn left/right (check "turn left" before "left" alone)
        else if (lower.contains("turn left")) {
            googleManeuverId = GOOGLE_MANEUVER_TURN_LEFT; // Google ID 4
        }
        else if (lower.contains("turn right")) {
            googleManeuverId = GOOGLE_MANEUVER_TURN_RIGHT; // Google ID 7
        }
        // Bare "left" / "right" - could be street names, so lower priority
        else if (lower.matches(".*\\bleft\\b.*") && !lower.contains("keep left") && !lower.contains("slight left") && !lower.contains("sharp left") && !lower.contains("turn left")) {
            if (lower.contains("turn") || lower.contains("onto") || lower.contains("towards") || lower.contains("toward")) {
                googleManeuverId = GOOGLE_MANEUVER_TURN_LEFT; // Google ID 4
            }
        }
        else if (lower.matches(".*\\bright\\b.*") && !lower.contains("keep right") && !lower.contains("slight right") && !lower.contains("sharp right") && !lower.contains("turn right")) {
            if (lower.contains("turn") || lower.contains("onto") || lower.contains("towards") || lower.contains("toward")) {
                googleManeuverId = GOOGLE_MANEUVER_TURN_RIGHT; // Google ID 7
            }
        }

        // DEBUG: Log the classification result using Google maneuver ID
        int pictogram = BikeProtocol.mapGoogleManeuverToPictogram(googleManeuverId);
        Log.i(TAG, String.format(Locale.US, "CLASSIFY: text=\"%s\" → googleId=%d → pictogram=%d (%s)",
                text, googleManeuverId, pictogram, pictogramName(pictogram)));

        return googleManeuverId;
    }

    private String maneuverName(int googleId) {
        switch (googleId) {
            case GOOGLE_MANEUVER_STRAIGHT: return "STRAIGHT (Google ID 1)";
            case GOOGLE_MANEUVER_SLIGHT_LEFT: return "SLIGHT_LEFT (Google ID 2)";
            case GOOGLE_MANEUVER_SHARP_LEFT: return "SHARP_LEFT (Google ID 3)";
            case GOOGLE_MANEUVER_TURN_LEFT: return "TURN_LEFT (Google ID 4)";
            case GOOGLE_MANEUVER_SLIGHT_RIGHT: return "SLIGHT_RIGHT (Google ID 5)";
            case GOOGLE_MANEUVER_SHARP_RIGHT: return "SHARP_RIGHT (Google ID 6)";
            case GOOGLE_MANEUVER_TURN_RIGHT: return "TURN_RIGHT (Google ID 7)";
            case GOOGLE_MANEUVER_U_TURN: return "U_TURN (Google ID 8)";
            case GOOGLE_MANEUVER_U_TURN_LEFT: return "U_TURN_LEFT (Google ID 9)";
            case GOOGLE_MANEUVER_ROUNDABOUT: return "ROUNDABOUT (Google ID 10)";
            case GOOGLE_MANEUVER_ROUNDABOUT_LEFT: return "ROUNDABOUT_LEFT (Google ID 11)";
            case GOOGLE_MANEUVER_KEEP_RIGHT: return "KEEP_RIGHT (Google ID 12)";
            case GOOGLE_MANEUVER_KEEP_LEFT: return "KEEP_LEFT (Google ID 13)";
            case GOOGLE_MANEUVER_ARRIVED: return "ARRIVED (Google ID 14)";
            case GOOGLE_MANEUVER_MERGE: return "MERGE (Google ID 15)";
            case GOOGLE_MANEUVER_FORK_LEFT: return "FORK_LEFT (Google ID 16)";
            case GOOGLE_MANEUVER_FORK_RIGHT: return "FORK_RIGHT (Google ID 17)";
            case GOOGLE_MANEUVER_RAMP_LEFT: return "RAMP_LEFT (Google ID 18)";
            case GOOGLE_MANEUVER_RAMP_RIGHT: return "RAMP_RIGHT (Google ID 19)";
            case GOOGLE_MANEUVER_START: return "START (Google ID 20)";
            case GOOGLE_MANEUVER_CONTINUE: return "CONTINUE (Google ID 21)";
            case GOOGLE_MANEUVER_ENTER_HIGHWAY: return "ENTER_HIGHWAY (Google ID 22)";
            case GOOGLE_MANEUVER_EXIT_HIGHWAY: return "EXIT_HIGHWAY (Google ID 23)";
            case GOOGLE_MANEUVER_TAKE_FERRY: return "TAKE_FERRY (Google ID 24)";
            case GOOGLE_MANEUVER_UNNAMED_ROAD: return "UNNAMED_ROAD (Google ID 25)";
            case GOOGLE_MANEUVER_STAY_ON: return "STAY_ON (Google ID 26)";
            case GOOGLE_MANEUVER_ARRIVED_DEST: return "ARRIVED_DEST (Google ID 35)";
            case GOOGLE_MANEUVER_DEST_LEFT: return "DEST_LEFT (Google ID 36)";
            case GOOGLE_MANEUVER_DEST_RIGHT: return "DEST_RIGHT (Google ID 41)";
            case GOOGLE_MANEUVER_UNKNOWN_68: return "UNKNOWN_68 (Google ID 68)";
            case GOOGLE_MANEUVER_KEEP_LEFT_81: return "KEEP_LEFT_81 (Google ID 81)";
            case GOOGLE_MANEUVER_KEEP_RIGHT_82: return "KEEP_RIGHT_82 (Google ID 82)";
            case GOOGLE_MANEUVER_TURN_LEFT_83: return "TURN_LEFT_83 (Google ID 83)";
            case GOOGLE_MANEUVER_TURN_RIGHT_84: return "TURN_RIGHT_84 (Google ID 84)";
            case GOOGLE_MANEUVER_SLIGHT_LEFT_85: return "SLIGHT_LEFT_85 (Google ID 85)";
            case GOOGLE_MANEUVER_SLIGHT_RIGHT_86: return "SLIGHT_RIGHT_86 (Google ID 86)";
            case GOOGLE_MANEUVER_SHARP_LEFT_87: return "SHARP_LEFT_87 (Google ID 87)";
            case MANEUVER_END: return "END(0x00)";
            default: return "GOOGLE_ID_" + googleId;
        }
    }

    private String pictogramName(int p) {
        switch (p) {
            case 0: return "OFF";
            case 1: return "STRAIGHT(hook↙)";
            case 2: return "SLIGHT_RIGHT(shows←)";
            case 3: return "TURN_RIGHT(↘)";
            case 4: return "SHARP_RIGHT(↘)";
            case 5: return "SLIGHT_LEFT(shows→)";
            case 6: return "TURN_LEFT(↙)";
            case 7: return "SHARP_LEFT(shows↑STRAIGHT)";
            case 8: return "U_TURN";
            case 9: return "U_TURN_LEFT";
            case 10: return "ROUNDABOUT";
            case 11: return "ROUNDABOUT_LEFT";
            case 12: return "KEEP_RIGHT";
            case 13: return "KEEP_LEFT";
            case 14: return "ARRIVED";
            default: return "CODE_" + p;
        }
    }

    private String extractDestination(String text) {
        // Try to extract street name from "onto X", "towards X", "toward X", "on X"
        String[] streetPrefixes = {"onto ", "towards ", "toward ", "on "};
        for (String prefix : streetPrefixes) {
            int index = text.toLowerCase().indexOf(prefix);
            if (index != -1 && index + prefix.length() < text.length()) {
                String street = text.substring(index + prefix.length()).trim();
                if (!street.isEmpty() && !street.toLowerCase().contains("min")) {
                    return sanitizeStreetName(street);
                }
            }
        }

        // Try to extract destination from "Navigate to X" or "Directions to X"
        String[] patterns = {
            "navigate to\\s+(.+)",
            "directions to\\s+(.+)",
            "to\\s+([A-Z][a-zA-Z\\s]+?)\\s+(?:in|via|\\d)",
            "arrive at\\s+(.+)"
        };
        for (String pat : patterns) {
            Pattern p = Pattern.compile(pat, Pattern.CASE_INSENSITIVE);
            Matcher m = p.matcher(text);
            if (m.find() && m.groupCount() > 0) {
                return sanitizeStreetName(m.group(1).trim());
            }
        }
        // Fallback: use the notification text (cleaned)
        return sanitizeStreetName(text);
    }

    private String sanitizeStreetName(String raw) {
        // Remove "In X meters, " prefix if present
        String cleaned = raw.replaceAll("(?i)^In\\s+\\d+.*?(?:meters?|feet)\\s*", "")
                .replaceAll("(?i)^In\\s+\\d+.*?(?:min|minute)s?\\s*", "")
                .trim();
        // Cap at 14 chars for cluster display
        return cleaned.length() > 14 ? cleaned.substring(0, 14).trim() : cleaned;
    }

    // Called by BikeBleService when connected to inject itself
    public void setBleService(BikeBleService service) {
        this.bleService = service;
        // Check if connected bike is Apache
        checkAndUpdateBikeModel();
    }

    // Check bike model from BLE telemetry (vehicleModelRaw from frame 0x11)
    private void checkAndUpdateBikeModel() {
        if (bleService != null) {
            // Get vehicleModelRaw from telemetry (frame 0x11 byte 9)
            // Value 0x00 = Apache RTR 310
            String vehicleModel = bleService.getTelemetryValue("vehicleModelRaw");
            if (vehicleModel != null) {
                try {
                    int model = Integer.parseInt(vehicleModel);
                    isApacheBike = (model == VEHICLE_MODEL_APACHE);
                    Log.i(TAG, "Bike model detected: vehicleModelRaw=0x" + String.format("%02X", model) + " isApache=" + isApacheBike);
                } catch (NumberFormatException e) {
                    Log.w(TAG, "Failed to parse vehicleModelRaw: " + vehicleModel);
                }
            } else {
                Log.d(TAG, "vehicleModelRaw not yet available in telemetry");
            }
        }
    }

    private void sendDestinationFrame(String destination, int remainingM, int remainingTimeSec) {
        if (bleService == null || !bleService.isConnected()) return;
        try {
            // Use provided remainingTimeSec or estimate from distance (40 km/h average)
            if (remainingTimeSec <= 0 && remainingM > 0) {
                remainingTimeSec = remainingM * 3600 / 40000;
            }

            // Apache RTR 310 AND regular bikes: Use Frame 0x4E with XOR encryption
            // This is what TVS Connect app actually sends for Apache RTR 310 (verified in HCI capture)
            // Use GOOGLE_MANEUVER_START (Google ID 20) for navigation start
            int pictogram = BikeProtocol.mapGoogleManeuverToPictogram(GOOGLE_MANEUVER_START);
            // Frame 0x4E byte 2 = 0x21 (MANEUVER_START), byte 9 = pictogram from Google mapping
            byte[] navFrame = BikeProtocol.navigationInstructionFrameGoogle(GOOGLE_MANEUVER_START, lastDistanceM, remainingM, remainingTimeSec);

            // DEBUG: Log start frame
            StringBuilder frameHex = new StringBuilder();
            for (byte b : navFrame) {
                if (frameHex.length() > 0) frameHex.append(' ');
                frameHex.append(String.format(Locale.US, "%02X", b & 0xFF));
            }
            Log.i(TAG, String.format(Locale.US, "SEND START: maneuver=START(0x21) googleId=%d pictogram=%d (%s) frame=[%s]",
                    GOOGLE_MANEUVER_START, pictogram, pictogramName(pictogram), frameHex.toString()));

            bleService.sendFrameDirect(navFrame, "nav_instr_0x4E_start");

            byte[] destFrame = BikeProtocol.navigationDestinationFrame(destination);
            bleService.sendFrameDirect(destFrame, "nav_dest_0x5C");

            Log.i(TAG, "Sent navigation start (0x4E): dest=" + destination
                    + " remaining=" + remainingM + "m time=" + remainingTimeSec + "s");
        } catch (Exception e) {
            Log.w(TAG, "Failed to send destination frame", e);
        }
    }

    private void sendInstructionFrame(int googleManeuverId, int distanceM, int remainingM, int remainingTimeSec) {
        if (bleService == null || !bleService.isConnected()) return;
        try {
            // Use provided remainingTimeSec or estimate from distance (40 km/h average)
            if (remainingTimeSec <= 0 && remainingM > 0) {
                remainingTimeSec = remainingM * 3600 / 40000;
            }
            lastDistanceM = distanceM;

            // Apache RTR 310 AND regular bikes: Use Frame 0x4E with XOR encryption
            // This is what TVS Connect app actually sends for Apache RTR 310 (verified in HCI capture)
            // Frame 0x4E byte 2 = 0x28 (MANEUVER_TURN) for ongoing navigation, byte 9 = pictogram from Google mapping
            int pictogram = BikeProtocol.mapGoogleManeuverToPictogram(googleManeuverId);
            byte[] navFrame = BikeProtocol.navigationInstructionFrameGoogle(googleManeuverId, distanceM, remainingM, remainingTimeSec);

            // DEBUG: Log instruction frame
            StringBuilder frameHex = new StringBuilder();
            for (byte b : navFrame) {
                if (frameHex.length() > 0) frameHex.append(' ');
                frameHex.append(String.format(Locale.US, "%02X", b & 0xFF));
            }
            Log.i(TAG, String.format(Locale.US, "SEND UPDATE: googleId=%d (%s) frameByte2=0x28 pictogram=%d (%s) frame=[%s]",
                    googleManeuverId, maneuverName(googleManeuverId), pictogram, pictogramName(pictogram), frameHex.toString()));

            bleService.sendFrameDirect(navFrame, "nav_instr_0x4E");

            Log.d(TAG, "Sent navigation update (0x4E): googleId=" + googleManeuverId
                    + " distance=" + distanceM + "m remaining=" + remainingM + "m time=" + remainingTimeSec + "s");
        } catch (Exception e) {
            Log.w(TAG, "Failed to send instruction frame", e);
        }
    }

    private void sendClearFrame() {
        if (bleService == null || !bleService.isConnected()) return;
        try {
            // Apache RTR 310 AND regular bikes: Use Frame 0x4E clear frame
            // This is what TVS Connect app actually sends for Apache RTR 310 (verified in HCI capture)
            byte[] navFrame = BikeProtocol.navigationInstructionFrame(MANEUVER_END, 0, 0);
            bleService.sendFrameDirect(navFrame, "nav_clear_0x4E");

            byte[] endFrame = BikeProtocol.navigationClearFrame();
            bleService.sendFrameDirect(endFrame, "nav_clear_0x5D");

            Log.i(TAG, "Sent navigation clear frame (0x4E/0x5D)");
        } catch (Exception e) {
            Log.w(TAG, "Failed to send clear frame", e);
        }
    }

    // Called from BikeBleService to expose navigation data for display in MainActivity
    Map<String, String> getNavigationDataForDisplay() {
        Map<String, String> data = new HashMap<>();
        if (!navigationActive) {
            data.put("navigationStatus", "Inactive");
            return data;
        }

        data.put("navigationStatus", "Active");
        data.put("googleManeuverId", String.valueOf(currentManeuverType));
        data.put("maneuverName", maneuverName(currentManeuverType));
        int pictogram = BikeProtocol.mapGoogleManeuverToPictogram(currentManeuverType);
        data.put("pictogramCode", String.valueOf(pictogram));
        data.put("pictogramName", pictogramName(pictogram));
        data.put("distanceToManeuver", lastDistanceM + " m");
        data.put("remainingDistance", lastRemainingM + " m");
        data.put("remainingTime", formatDuration(lastRemainingTimeSec));
        data.put("destination", currentDestination != null && !currentDestination.isEmpty() ? currentDestination : "—");
        data.put("rawNotificationText", "Last parsed from Google Maps notification");

        // Build frame preview for the current navigation state
        try {
            // Frame 0x4E uses byte 2 = 0x28 (MANEUVER_TURN) for ongoing nav, pictogram from Google mapping
            byte[] frame = BikeProtocol.navigationInstructionFrameGoogle(currentManeuverType, lastDistanceM, lastRemainingM, lastRemainingTimeSec);
            StringBuilder frameHex = new StringBuilder();
            for (int i = 0; i < frame.length; i++) {
                if (i > 0) frameHex.append(' ');
                frameHex.append(String.format(Locale.US, "%02X", frame[i] & 0xFF));
            }
            data.put("lastFrameHex", frameHex.toString());
        } catch (Exception e) {
            data.put("lastFrameHex", "Error building frame: " + e.getMessage());
        }

        return data;
    }

    private String formatDuration(int seconds) {
        if (seconds <= 0) return "—";
        int hours = seconds / 3600;
        int minutes = (seconds % 3600) / 60;
        if (hours > 0) {
            return String.format(Locale.US, "%dh %02dmin", hours, minutes);
        } else {
            return String.format(Locale.US, "%d min", minutes);
        }
    }
}