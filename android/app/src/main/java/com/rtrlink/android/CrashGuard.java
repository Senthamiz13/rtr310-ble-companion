package com.rtrlink.android;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Crash detection with the phone's accelerometer: a hard impact while riding, followed by the bike stopping or
 * going silent. It starts a countdown the rider can cancel, then texts the emergency contacts.
 * This is a helper, not a certified safety system. It is off until the rider turns it on.
 */
final class CrashGuard implements SensorEventListener {
    interface Rider {
        int speedKph();
        long millisSinceTelemetry();
        Location lastLocation();
    }

    static final String CONTACTS = "emergency_contacts"; // one "name|number" per line
    static final int COUNTDOWN_SECONDS = 30;
    private static final int NOTIFICATION_ID = 390;
    private static final float IMPACT_MS2 = 60f;
    private static final int MIN_SPEED = 20;
    private static final long SETTLE_MS = 8_000;

    private static CrashGuard running;

    private final Context context;
    private final AppSettings settings;
    private final Rider rider;
    private final SensorManager sensors;
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean listening;
    private boolean wanted;
    private float threshold = IMPACT_MS2;
    private int fastestRecently;
    private long fastestAt;
    private boolean checking;
    private boolean test;
    private int secondsLeft = -1;
    private String result = "";

    CrashGuard(Context context, AppSettings settings, Rider rider) {
        this.context = context;
        this.settings = settings;
        this.rider = rider;
        sensors = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        running = this;
    }

    static CrashGuard current() { return running; }

    void refresh(boolean bikeConnected) {
        boolean want = bikeConnected && settings.on(AppSettings.CRASH_DETECTION);
        wanted = want;
        if (want == listening || sensors == null) return;
        if (want) {
            Sensor sensor = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (sensor == null) return;
            threshold = Math.min(IMPACT_MS2, sensor.getMaximumRange() * 0.9f);
            listening = sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
        } else if (!checking) { // an impact check must finish even if the bike link drops
            sensors.unregisterListener(this);
            listening = false;
        }
    }

    void stop() {
        if (listening) sensors.unregisterListener(this);
        listening = false;
        cancel();
        if (running == this) running = null;
    }

    void onSpeed(int speed) {
        long now = System.currentTimeMillis();
        if (speed >= fastestRecently || now - fastestAt > 5000) { fastestRecently = speed; fastestAt = now; }
    }

    @Override public void onSensorChanged(SensorEvent event) {
        float x = event.values[0], y = event.values[1], z = event.values[2];
        if (Math.sqrt(x * x + y * y + z * z) < threshold || checking || secondsLeft >= 0) return;
        if (fastestRecently < MIN_SPEED || System.currentTimeMillis() - fastestAt > 6000) return;
        checking = true;
        main.postDelayed(() -> {
            checking = false;
            boolean stopped = rider.speedKph() <= 3 || rider.millisSinceTelemetry() > 4000;
            if (stopped) startCountdown(false); // a dropped phone or a pothole does not stop the bike
            if (!wanted && listening) { sensors.unregisterListener(this); listening = false; }
        }, SETTLE_MS);
    }
    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    void startCountdown(boolean isTest) {
        if (secondsLeft >= 0) return;
        test = isTest;
        result = "";
        secondsLeft = COUNTDOWN_SECONDS;
        try { context.startActivity(CrashAlertActivity.intent(context)); } catch (RuntimeException ignored) { /* the notification still shows */ }
        tick();
    }

    private void tick() {
        if (secondsLeft < 0) return;
        if (secondsLeft == 0) { secondsLeft = -1; finish(); return; }
        notifyCountdown();
        try {
            ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_ALARM, 100);
            tone.startTone(ToneGenerator.TONE_CDMA_HIGH_L, 400);
            main.postDelayed(tone::release, 600);
        } catch (RuntimeException ignored) { }
        secondsLeft--;
        main.postDelayed(this::tick, 1000);
    }

    int secondsLeft() { return secondsLeft; }
    String result() { return result; }

    void cancel() {
        if (secondsLeft >= 0) result = "Cancelled. No message was sent.";
        secondsLeft = -1;
        manager().cancel(NOTIFICATION_ID);
    }

    private void finish() {
        manager().cancel(NOTIFICATION_ID);
        List<String[]> contacts = contacts(settings);
        if (test) { result = "Test finished. No message was sent."; return; }
        int sent = 0;
        String text = message(rider.lastLocation());
        for (String[] c : contacts) if (PhoneIntegration.sendSms(context, c[1], text)) sent++;
        result = sent > 0 ? "Message sent to " + sent + " of " + contacts.size() + " contacts." : "No message could be sent. Call for help below.";
        manager().notify(NOTIFICATION_ID, base("Crash alert", result).build());
    }

    static String message(Location l) {
        String text = "RTR Link: I may have had a motorcycle crash and did not respond. Please call me.";
        return l == null ? text + " Location not available."
                : text + String.format(Locale.US, " Last location: https://maps.google.com/?q=%.5f,%.5f", l.getLatitude(), l.getLongitude());
    }

    /** Returns {name, number} pairs. */
    static List<String[]> contacts(AppSettings settings) {
        List<String[]> out = new ArrayList<>();
        for (String line : settings.text(CONTACTS, "").split("\n")) {
            String[] parts = line.split("\\|", 2);
            if (parts.length == 2 && !parts[1].trim().isEmpty()) out.add(new String[] {parts[0].trim(), parts[1].trim()});
        }
        return out;
    }

    private void notifyCountdown() {
        Notification.Builder builder = base("Crash detected?", (test ? "Test: " : "") + "Texting your contacts in " + secondsLeft + " s");
        PendingIntent ok = PendingIntent.getActivity(context, 3, CrashAlertActivity.intent(context).putExtra(CrashAlertActivity.EXTRA_OK, true),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        builder.addAction(new Notification.Action.Builder(null, "I'm OK", ok).build()).setOngoing(true).setOnlyAlertOnce(true);
        manager().notify(NOTIFICATION_ID, builder.build());
    }

    private Notification.Builder base(String title, String text) {
        PendingIntent open = PendingIntent.getActivity(context, 2, CrashAlertActivity.intent(context), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(context, RideAlerts.CHANNEL).setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle(title).setContentText(text).setCategory(Notification.CATEGORY_ALARM)
                .setContentIntent(open).setFullScreenIntent(open, true);
    }

    private NotificationManager manager() { return (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE); }
}
