package com.rtrlink.android;

import android.app.Notification;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.ConnectivityManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Turns Google Maps navigation notifications into turn-by-turn frames for the cluster. */
public final class NavNotificationListener extends NotificationListenerService {
    private static final String GMAPS_PACKAGE = "com.google.android.apps.maps";
    /** The official app resends the navigation frame about every 0.4 s. */
    private static final long HEARTBEAT_MS = 400;
    /** Google Maps removes and reposts its notification while navigating, so a removal waits before it counts. */
    private static final long END_DELAY_MS = 5000;
    private static final long ARRIVED_SHOW_MS = 6000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable end = this::endNavigation;
    private AppSettings settings;
    private BikeBleService bike;
    private boolean navigating;
    private BikeProtocol.NavState state = BikeProtocol.NavState.ACTIVE;
    private BikeProtocol.Maneuver maneuver = BikeProtocol.Maneuver.STRAIGHT;
    private int distanceMeters, remainingMeters, remainingMinutes;
    private String road = "", sentRoad = "";
    private int beats;
    // --- diagnostics (read by the Navigation diagnostics dialog) ---
    private long lastPostedAt, lastSentAt;
    private int postedCount, mapsCount, framesSent;
    private String lastIcon = "none yet";
    /** Arrow pictures we could not read on this run, with the text they came with. */
    private final Map<String, String> unknownIcons = new LinkedHashMap<>();
    private String lastPosted = "", lastSkip = "no Google Maps notification seen yet";

    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            if (!navigating) return;
            sendTurn();
            main.postDelayed(this, HEARTBEAT_MS);
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        settings = new AppSettings(this);
        BikeBleService.setNavListener(this);
    }

    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        BikeBleService.setNavListener(null);
        super.onDestroy();
    }

    @Override public void onListenerConnected() { BikeBleService.setNavListener(this); }
    @Override public void onListenerDisconnected() { BikeBleService.setNavListener(null); }

    public void setBleService(BikeBleService service) {
        bike = service;
        if (service != null) service.onNotificationAccess();
    }

    boolean isNavigating() { return navigating; }

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        postedCount++;
        if (!GMAPS_PACKAGE.equals(sbn.getPackageName())) return;      // not Google Maps; ignored quietly
        mapsCount++;
        lastPostedAt = System.currentTimeMillis();
        if (!settings.on(AppSettings.NAV_ENABLED)) { lastSkip = "the \"Send turns to the bike\" toggle is off"; return; }
        if (bike == null) { lastSkip = "the bike service is not linked yet"; return; }
        if (!bike.isConnected()) { lastSkip = "the bike is not connected over Bluetooth"; return; }
        Bundle extras = sbn.getNotification().extras;
        if (extras == null || !isNavigation(sbn.getNotification())) { lastSkip = "Maps posted a non-navigation notification"; return; }
        String title = text(extras, Notification.EXTRA_TITLE), body = text(extras, Notification.EXTRA_TEXT);
        String big = text(extras, Notification.EXTRA_BIG_TEXT), sub = text(extras, Notification.EXTRA_SUB_TEXT);
        if ((title + body + big).trim().isEmpty()) { lastSkip = "the navigation notification had no readable text"; return; }
        lastSkip = "";
        lastPosted = (title + " | " + body).trim();
        BikeProtocol.Maneuver drawn = readIcon(sbn.getNotification());
        android.util.Log.i("RTRLinkNav", "maps posted: " + lastPosted + " | arrow: " + lastIcon);
        main.post(() -> update(drawn, title, body, big, sub));
    }

    /** The turn from Google Maps' arrow picture, or null when there is none or it is not one we know. */
    private BikeProtocol.Maneuver readIcon(Notification n) {
        try {
            Icon icon = n.getLargeIcon();
            Drawable d = icon == null ? null : icon.loadDrawable(this);
            if (d == null || d.getIntrinsicWidth() <= 0 || d.getIntrinsicHeight() <= 0) { lastIcon = "no picture in the notification"; return null; }
            int w = Math.min(256, d.getIntrinsicWidth()), h = Math.min(256, d.getIntrinsicHeight());
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, w, h);
            d.draw(new Canvas(b));
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            b.recycle();
            for (int i = 0; i < px.length; i++) px[i] = px[i] >>> 24;
            int[] grid = ManeuverIcon.grid(px, w, h);
            if (grid == null) { lastIcon = "picture too small"; return null; }
            BikeProtocol.Maneuver found = ManeuverIcon.match(grid);
            if (found != null) { lastIcon = "read as " + found.label; return found; }
            lastIcon = "not recognised";
            if (unknownIcons.size() < 20) unknownIcons.put(ManeuverIcon.describe(grid), lastPosted);
        } catch (RuntimeException e) {
            lastIcon = "could not be read: " + e;
        }
        return null;
    }

    /** Google Maps also posts traffic and review notifications; those are not ongoing. */
    private static boolean isNavigation(Notification n) {
        return Notification.CATEGORY_NAVIGATION.equals(n.category) || (n.flags & Notification.FLAG_ONGOING_EVENT) != 0;
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null || !GMAPS_PACKAGE.equals(sbn.getPackageName())) return;
        main.post(() -> {
            if (!navigating) return;
            main.removeCallbacks(end);
            main.postDelayed(end, END_DELAY_MS);
        });
    }

    private void update(BikeProtocol.Maneuver drawn, String title, String body, String big, String sub) {
        String all = title + "\n" + body + "\n" + big;
        main.removeCallbacks(end);

        // The picture first: the text is often just the distance and the road.
        BikeProtocol.Maneuver written = NavText.maneuver(body.isEmpty() ? all : title + "\n" + body);
        if (written == null) written = NavText.maneuver(all);
        // Never keep the previous arrow: it belongs to a turn that may already be behind the rider.
        maneuver = drawn != null ? drawn : written != null ? written : BikeProtocol.Maneuver.UNKNOWN;

        int distance = NavText.distanceMeters(title);
        if (distance < 0) distance = NavText.distanceMeters(all);
        if (distance >= 0) distanceMeters = distance;
        int remaining = NavText.distanceMeters(sub);
        if (remaining >= 0) remainingMeters = remaining;
        else if (!navigating) remainingMeters = distanceMeters;
        int minutes = NavText.minutes(sub);
        if (minutes >= 0) remainingMinutes = minutes;
        String nextRoad = NavText.road(body);
        if (nextRoad.isEmpty()) nextRoad = NavText.road(title);
        if (nextRoad.isEmpty() && written == null && NavText.distanceMeters(title) >= 0) nextRoad = NavText.plainRoad(body);
        if (!nextRoad.isEmpty()) road = nextRoad;

        boolean arrived = NavText.arrived(title) || NavText.arrived(body);
        if (arrived) state = BikeProtocol.NavState.ARRIVED;
        else if (NavText.rerouting(all)) state = BikeProtocol.NavState.REROUTING;
        else if (NavText.searchingGps(all) || !bike.location().isGpsOn()) state = BikeProtocol.NavState.NO_GPS;
        else if (!hasNetwork()) state = BikeProtocol.NavState.NO_NETWORK;
        else state = BikeProtocol.NavState.ACTIVE;

        if (!navigating) {
            navigating = true;
            sentRoad = "";
            beats = 0;
            main.removeCallbacks(heartbeat);
            main.post(heartbeat);
        }
        if (arrived) main.postDelayed(end, ARRIVED_SHOW_MS);
    }

    private void sendTurn() {
        BikeBleService b = bike;
        if (b == null || !b.isConnected()) return;
        b.sendFrameDirect(BikeProtocol.navigationFrame(state, maneuver, distanceMeters, remainingMeters, remainingMinutes), "nav_0x4E");
        framesSent++; lastSentAt = System.currentTimeMillis();
        // The road name only needs repeating now and then.
        if (!road.isEmpty() && BikeProtocol.isReadable(road) && (!road.equals(sentRoad) || beats % 25 == 0)) {
            sentRoad = road;
            b.sendFrameDirect(BikeProtocol.placeNameFrame(road), "nav_road_0x5C");
        }
        beats++;
    }

    private void endNavigation() {
        if (!navigating) return;
        navigating = false;
        road = "";
        main.removeCallbacks(heartbeat);
        BikeBleService b = bike;
        if (b == null || !b.isConnected()) return;
        b.sendFrameDirect(BikeProtocol.navigationFrame(BikeProtocol.NavState.CLEAR, null, 0, 0, 0), "nav_clear_0x4E");
        b.sendFrameDirect(BikeProtocol.navigationEndTextFrame(), "nav_clear_0x5D");
        b.resendPlace();
    }

    @SuppressWarnings("deprecation")
    private boolean hasNetwork() {
        ConnectivityManager m = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        return m == null || m.getActiveNetworkInfo() != null;
    }

    private static String text(Bundle extras, String key) {
        CharSequence value = extras.getCharSequence(key);
        return value == null ? "" : value.toString();
    }

    /** Human-readable state for the Navigation diagnostics dialog. */
    String debugSnapshot() {
        StringBuilder s = new StringBuilder();
        s.append("Toggle (send turns): ").append(settings.on(AppSettings.NAV_ENABLED) ? "ON" : "OFF").append("\n");
        s.append("Bike linked: ").append(bike != null ? "yes" : "no")
         .append(" | connected: ").append(bike != null && bike.isConnected() ? "yes" : "no").append("\n");
        s.append("Notifications seen: ").append(postedCount)
         .append(" (from Maps: ").append(mapsCount).append(")\n");
        s.append("Last Maps notification: ").append(lastPostedAt == 0 ? "none" : ago(lastPostedAt) + " ago").append("\n");
        if (!lastPosted.isEmpty()) s.append("  text: ").append(lastPosted.length() > 60 ? lastPosted.substring(0, 60) : lastPosted).append("\n");
        s.append("Arrow picture: ").append(lastIcon).append("\n");
        if (!lastSkip.isEmpty()) s.append("Not forwarding because: ").append(lastSkip).append("\n");
        s.append("Navigating now: ").append(navigating ? "yes" : "no").append("\n");
        if (navigating) s.append("  parsed: ").append(maneuver.label).append(", ").append(distance(distanceMeters))
                         .append(" | state ").append(stateName()).append(" | road ").append(road.isEmpty() ? "-" : road).append("\n");
        s.append("Frames sent to bike: ").append(framesSent)
         .append(lastSentAt == 0 ? "" : " (last " + ago(lastSentAt) + " ago)");
        if (!unknownIcons.isEmpty()) {
            s.append("\n\nArrow pictures not recognised: ").append(unknownIcons.size()).append(". Tap Copy and send these to be added.\n");
            for (Map.Entry<String, String> e : unknownIcons.entrySet()) s.append("\n").append(e.getValue()).append("\n").append(e.getKey()).append("\n");
        }
        return s.toString();
    }

    private static String ago(long when) {
        long sec = (System.currentTimeMillis() - when) / 1000;
        return sec < 60 ? sec + "s" : (sec / 60) + "m " + (sec % 60) + "s";
    }

    /** For the navigation card on the home page. */
    Map<String, String> getNavigationDataForDisplay() {
        Map<String, String> data = new HashMap<>();
        if (!navigating) return data;
        data.put("navTurn", maneuver.label);
        data.put("navState", stateName());
        data.put("navDistance", distance(distanceMeters));
        data.put("navRemaining", distance(remainingMeters));
        data.put("navMinutes", Integer.toString(remainingMinutes));
        data.put("navRoad", road);
        return data;
    }

    private String stateName() {
        switch (state) {
            case REROUTING: return "Rerouting";
            case ARRIVED: return "Arrived";
            case NO_GPS: return "No GPS";
            case NO_NETWORK: return "No mobile data";
            default: return "Active";
        }
    }

    static String distance(int meters) {
        return meters < 1000 ? meters + " m" : String.format(java.util.Locale.US, "%.1f km", meters / 1000.0);
    }
}
