package com.rtrlink.android;

import android.content.Context;
import android.content.SharedPreferences;

/** One place for every user setting. Keys used by older versions keep their names. */
final class AppSettings {
    static final String FILE = "rtr_link_settings";

    // Connection
    static final String AUTO_CONNECT = "auto_connect";
    static final String START_ON_BOOT = "start_on_boot";
    // Phone
    static final String SHOW_CALLS = "show_calls";
    static final String HANDLEBAR_CALLS = "handlebar_calls";
    static final String DND = "do_not_disturb";
    static final String AUTO_REPLY = "auto_reply";
    static final String AUTO_REPLY_TEXT = "auto_reply_text";
    static final String SHOW_SMS = "show_sms";
    static final String SHOW_MUSIC = "show_music";
    static final String SHOW_PLACE = "show_place";
    // Alerts
    static final String ALERT_OVERSPEED = "alert_overspeed";
    static final String OVERSPEED_LIMIT = "overspeed_limit";
    static final String OVERSPEED_FROM_BIKE = "overspeed_from_bike";
    static final String ALERT_BIKE = "alert_bike";
    static final String ALERT_STAND = "alert_stand";
    static final String ALERT_INDICATOR = "alert_indicator";
    static final String ALERT_BREAK = "alert_break";
    static final String ALERT_TPMS = "alert_tpms";
    static final String TPMS_LOW = "tpms_low";
    static final String TPMS_HIGH = "tpms_high";
    static final String CRASH_DETECTION = "crash_detection";
    // Voice and sound
    static final String SPEAK_ALERTS = "speak_alerts";
    static final String ALERT_BEEP = "alert_beep";
    static final String WELCOME_VOICE = "welcome_voice";
    static final String WELCOME_TEXT = "welcome_text";
    static final String BREAK_MINUTES = "break_minutes";
    static final String BREAK_KM = "break_km";
    // Extras
    static final String WEATHER = "weather";
    static final String RECORD_FRAMES = "record_frames";
    static final String PRE_RIDE = "pre_ride";
    static final String TUTORIAL_SEEN = "tutorial_seen";
    static final String NAV_ENABLED = "pref_nav_enabled";

    static final String DEFAULT_REPLY = "I'm riding right now. I'll call you back when I stop.";
    static final int OVERSPEED_MIN = 80;
    static final int OVERSPEED_MAX = 160;

    private final SharedPreferences prefs;

    AppSettings(Context context) { prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE); }

    static boolean defaultOf(String key) {
        switch (key) {
            case AUTO_CONNECT: case SHOW_CALLS: case HANDLEBAR_CALLS: case SHOW_MUSIC: case SHOW_PLACE:
            case ALERT_BIKE: case ALERT_STAND: case ALERT_INDICATOR: case ALERT_BREAK: case ALERT_TPMS:
            case RECORD_FRAMES: case OVERSPEED_FROM_BIKE:
            case SPEAK_ALERTS: case ALERT_BEEP: case WELCOME_VOICE:
                return true;
            default:
                return false;
        }
    }

    boolean on(String key) { return prefs.getBoolean(key, defaultOf(key)); }
    void set(String key, boolean value) { prefs.edit().putBoolean(key, value).apply(); }
    String text(String key, String fallback) { return prefs.getString(key, fallback); }
    void set(String key, String value) { prefs.edit().putString(key, value).apply(); }
    int number(String key, int fallback) { return prefs.getInt(key, fallback); }
    void set(String key, int value) { prefs.edit().putInt(key, value).apply(); }
    long longNumber(String key, long fallback) { return prefs.getLong(key, fallback); }
    void set(String key, long value) { prefs.edit().putLong(key, value).apply(); }

    int overspeedLimit() {
        return BikeProtocol.clamp(number(OVERSPEED_LIMIT, 100), OVERSPEED_MIN, OVERSPEED_MAX);
    }

    /** Sent as TVS Connect does. Captures show the bike keeps its own limit whatever is sent here. */
    int overspeedForBike() { return on(ALERT_OVERSPEED) ? overspeedLimit() : BikeProtocol.OVERSPEED_OFF_VALUE; }
}
