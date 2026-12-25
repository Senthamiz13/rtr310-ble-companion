package com.rtrlink.android;

/**
 * Widget configuration helper for Apache RTR 310 home screen widgets.
 * Stores and retrieves widget preferences via shared preferences.
 * In production this would be backed by a Room database per the P2 plan.
 */
public class WidgetCustomiser {

    // Preference keys for widget layout
    public static final String KEY_HERO_PRIMARY = "hero_primary";
    public static final String KEY_HERO_SECONDARY = "hero_secondary";
    public static final String KEY_BOTTOM_COLUMN = "bottom_3column"; // comma-separated
    public static final String KEY_RIGHT_CARD = "right_card";

    // Default values
    public static final String DEFAULT_HERO_PRIMARY = "battery";
    public static final String DEFAULT_HERO_SECONDARY = "speed";
    public static final String DEFAULT_BOTTOM_COLUMN = "fuel,odo,trip";
    public static final String DEFAULT_RIGHT_CARD = "time";

    private static android.content.SharedPreferences prefs;

    public static void init(android.content.SharedPreferences sharedPrefs) {
        prefs = sharedPrefs;
    }

    public static String getHeroPrimary() {
        return prefs.getString(KEY_HERO_PRIMARY, DEFAULT_HERO_PRIMARY);
    }

    public static void setHeroPrimary(String value) {
        prefs.edit().putString(KEY_HERO_PRIMARY, value).apply();
    }

    public static String getHeroSecondary() {
        return prefs.getString(KEY_HERO_SECONDARY, DEFAULT_HERO_SECONDARY);
    }

    public static void setHeroSecondary(String value) {
        prefs.edit().putString(KEY_HERO_SECONDARY, value).apply();
    }

    public static String getBottomColumn() {
        return prefs.getString(KEY_BOTTOM_COLUMN, DEFAULT_BOTTOM_COLUMN);
    }

    public static void setBottomColumn(String value) {
        prefs.edit().putString(KEY_BOTTOM_COLUMN, value).apply();
    }

    public static String getRightCard() {
        return prefs.getString(KEY_RIGHT_CARD, DEFAULT_RIGHT_CARD);
    }

    public static void setRightCard(String value) {
        prefs.edit().putString(KEY_RIGHT_CARD, value).apply();
    }
}
