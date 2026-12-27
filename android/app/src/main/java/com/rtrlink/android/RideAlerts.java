package com.rtrlink.android;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.util.List;
import java.util.Map;

/** Plays what AlertsEngine decides: sound, vibration, notification and history. */
final class RideAlerts {
    static final String CHANNEL = "ride_alerts";
    private static final int NOTIFICATION_BASE = 400;

    private final Context context;
    private final AppSettings settings;
    private final AlertsEngine engine = new AlertsEngine();
    private final Speaker speaker;
    private final Sounds sounds;
    private final Focus focus;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int lastLap = -1;
    private long signalLastOnMs;   // last time the turn signal was lit (to bridge lamp blinks)

    RideAlerts(Context context, AppSettings settings, Speaker speaker, Focus focus) {
        this.context = context;
        this.settings = settings;
        this.speaker = speaker;
        this.focus = focus;
        this.sounds = new Sounds(context, focus);
        NotificationChannel channel = new NotificationChannel(CHANNEL, "Ride alerts", NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("Speed, fuel, engine, tyre and safety alerts");
        channel.setSound(null, null); // RideAlerts plays its own tones
        manager().createNotificationChannel(channel);
    }

    void update(Map<String, String> telemetry) {
        AlertsEngine.Options o = new AlertsEngine.Options();
        o.overspeed = settings.on(AppSettings.ALERT_OVERSPEED);
        o.limitKph = settings.overspeedLimit();
        o.limitFromBike = settings.on(AppSettings.OVERSPEED_FROM_BIKE);
        o.bike = settings.on(AppSettings.ALERT_BIKE);
        o.stand = settings.on(AppSettings.ALERT_STAND);
        o.indicator = settings.on(AppSettings.ALERT_INDICATOR);
        o.breaks = settings.on(AppSettings.ALERT_BREAK);
        o.tyres = settings.on(AppSettings.ALERT_TPMS);
        o.tyreLow = settings.number(AppSettings.TPMS_LOW, 18);
        o.tyreHigh = settings.number(AppSettings.TPMS_HIGH, 40);
        o.breakMinutes = settings.number(AppSettings.BREAK_MINUTES, 90);
        o.breakKm = settings.number(AppSettings.BREAK_KM, 100);
        for (AlertsEngine.Alert alert : engine.update(telemetry, o, System.currentTimeMillis())) announce(alert);

        // The turn-signal byte blinks with the lamp (direction <-> 0). Hold the blinker sound on
        // through the brief off-phases and stop ~1.8 s after the indicator is actually cancelled, so
        // it loops steadily (and pauses music steadily) instead of chopping each blink - like TVS.
        int signal = AlertsEngine.number(telemetry, "turnSignalCode", 0);
        if (signal == 1 || signal == 2) signalLastOnMs = System.currentTimeMillis();
        boolean blinking = settings.on(AppSettings.ALERT_INDICATOR)
                && System.currentTimeMillis() - signalLastOnMs < 1800;
        sounds.loopBlinker(blinking);
        boolean standDown = false;
        for (AlertsEngine.Alert a : engine.active()) if (a.kind == AlertsEngine.Kind.SIDE_STAND) standDown = true;
        sounds.loopStand(standDown);

        int lap = AlertsEngine.number(telemetry, "lapNumber", 0);
        if (lastLap > 0 && lap == lastLap + 1) {
            announce(new AlertsEngine.Alert(null, "Lap " + lastLap + " done", "Best lap " + telemetry.get("bestLapTime"), false));
        }
        lastLap = lap;
    }

    List<AlertsEngine.Alert> active() { return engine.active(); }

    void shutdown() { sounds.release(); }

    void onDisconnected() {
        sounds.stopAll();
        engine.clear();
        lastLap = -1;
        for (AlertsEngine.Kind kind : AlertsEngine.Kind.values()) manager().cancel(NOTIFICATION_BASE + kind.ordinal());
    }

    private void announce(AlertsEngine.Alert alert) {
        if (alert.kind != AlertsEngine.Kind.SIDE_STAND) {   // the stand uses its own looping alarm
            if (settings.on(AppSettings.ALERT_BEEP)) beep(alert.urgent);
            if (speaker != null && settings.on(AppSettings.SPEAK_ALERTS))
                speaker.speak(alert.detail == null || alert.detail.isEmpty() ? alert.title : alert.title + ". " + alert.detail, alert.urgent);
            vibrate(alert.urgent);
        }
        int id = NOTIFICATION_BASE + (alert.kind == null ? 50 : alert.kind.ordinal());
        Notification notification = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle(alert.title)
                .setContentText(alert.detail)
                .setCategory(Notification.CATEGORY_STATUS)
                .setAutoCancel(true)
                .setTimeoutAfter(alert.urgent ? 15_000 : 60_000)
                .setContentIntent(openApp(context))
                .build();
        manager().notify(id, notification);
        AppDatabase.get(context).addAlert(alert.title, alert.detail);
    }

    static PendingIntent openApp(Context context) {
        Intent intent = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void beep(boolean urgent) {
        try {
            // The music stream reaches a helmet headset.
            ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_MUSIC, urgent ? 100 : 80);
            int length = urgent ? 700 : 250;
            if (focus != null) focus.acquire();
            tone.startTone(urgent ? ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK : ToneGenerator.TONE_PROP_BEEP2, length);
            main.postDelayed(() -> { tone.release(); if (focus != null) focus.release(); }, length + 200);
        } catch (RuntimeException ignored) { /* no free audio track */ }
    }

    private void vibrate(boolean urgent) {
        Vibrator vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        if (vibrator == null) return;
        long[] pattern = urgent ? new long[] {0, 400, 150, 400} : new long[] {0, 200};
        vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1));
    }

    private NotificationManager manager() { return (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE); }
}
