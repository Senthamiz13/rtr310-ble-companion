package com.rtrlink.android;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads Google Maps' English navigation notification. No Android classes, so it can be unit tested. */
final class NavText {
    // \b keeps "5 min" from being read as 5 m.
    private static final Pattern DISTANCE = Pattern.compile("(\\d[\\d,]*(?:\\.\\d+)?)\\s*(km|mi|ft|m)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern HOURS = Pattern.compile("(\\d+)\\s*(?:hours|hour|hr|h)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MINUTES = Pattern.compile("(\\d+)\\s*(?:minutes|minute|mins|min)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ROAD = Pattern.compile("\\b(?:onto|toward|towards|on)\\s+(.+)", Pattern.CASE_INSENSITIVE);

    private NavText() { }

    static int distanceMeters(String text) {
        Matcher m = DISTANCE.matcher(text == null ? "" : text);
        if (!m.find()) return -1;
        double value = Double.parseDouble(m.group(1).replace(",", ""));
        switch (m.group(2).toLowerCase(Locale.US)) {
            case "km": return (int) Math.round(value * 1000);
            case "mi": return (int) Math.round(value * 1609.34);
            case "ft": return (int) Math.round(value * 0.3048);
            default: return (int) Math.round(value);
        }
    }

    static int minutes(String text) {
        int total = 0;
        boolean found = false;
        Matcher h = HOURS.matcher(text == null ? "" : text);
        if (h.find()) { total += Integer.parseInt(h.group(1)) * 60; found = true; }
        Matcher m = MINUTES.matcher(text == null ? "" : text);
        if (m.find()) { total += Integer.parseInt(m.group(1)); found = true; }
        return found ? total : -1;
    }

    static boolean arrived(String text) {
        String t = lower(text);
        return t.contains("you have arrived") || t.contains("you've arrived") || t.contains("reached your destination") || t.startsWith("arrived");
    }

    static boolean rerouting(String text) { return lower(text).contains("rerouting") || lower(text).contains("re-routing"); }

    static boolean searchingGps(String text) {
        String t = lower(text);
        return t.contains("searching for gps") || t.contains("gps signal lost") || t.contains("waiting for gps");
    }

    /** Null when the text names no turn, so the caller keeps the last one. */
    static BikeProtocol.Maneuver maneuver(String text) {
        String t = lower(text);
        boolean left = t.matches("(?s).*\\bleft\\b.*"), right = t.matches("(?s).*\\bright\\b.*");
        if (t.contains("destination")) return BikeProtocol.Maneuver.ARRIVED;
        if (t.contains("roundabout") || t.contains("rotary")) return roundabout(t);
        if (t.contains("u-turn") || t.contains("uturn") || t.contains("u turn")) return left ? BikeProtocol.Maneuver.U_TURN_LEFT : BikeProtocol.Maneuver.U_TURN_RIGHT;
        if (t.contains("slight left")) return BikeProtocol.Maneuver.SLIGHT_LEFT;
        if (t.contains("slight right")) return BikeProtocol.Maneuver.SLIGHT_RIGHT;
        if (t.contains("sharp left")) return BikeProtocol.Maneuver.SHARP_LEFT;
        if (t.contains("sharp right")) return BikeProtocol.Maneuver.SHARP_RIGHT;
        if (t.contains("turn left")) return BikeProtocol.Maneuver.LEFT;
        if (t.contains("turn right")) return BikeProtocol.Maneuver.RIGHT;
        if (t.contains("keep") || t.contains("fork") || t.contains("stay")) {
            if (left) return BikeProtocol.Maneuver.KEEP_LEFT;
            if (right) return BikeProtocol.Maneuver.KEEP_RIGHT;
        }
        if (t.contains("exit") || t.contains("ramp")) return left ? BikeProtocol.Maneuver.EXIT_LEFT : right ? BikeProtocol.Maneuver.EXIT_RIGHT : BikeProtocol.Maneuver.STRAIGHT;
        if (t.contains("merge")) return left ? BikeProtocol.Maneuver.MERGE_LEFT : right ? BikeProtocol.Maneuver.MERGE_RIGHT : BikeProtocol.Maneuver.STRAIGHT;
        if (t.contains("straight") || t.contains("continue") || t.matches("(?s).*\\bhead\\b.*")) return BikeProtocol.Maneuver.STRAIGHT;
        if (t.matches("(?s).*\\bleft (?:onto|toward|on)\\b.*")) return BikeProtocol.Maneuver.LEFT;
        if (t.matches("(?s).*\\bright (?:onto|toward|on)\\b.*")) return BikeProtocol.Maneuver.RIGHT;
        return null;
    }

    /**
     * "Take the 2nd exit" does not say which way that exit points, so it gets the straight-on arrow,
     * the one Mappls uses when it has no exit angle.
     */
    private static BikeProtocol.Maneuver roundabout(String t) {
        if (t.contains("sharp left")) return BikeProtocol.Maneuver.ROUNDABOUT_SHARP_LEFT;
        if (t.contains("slight left")) return BikeProtocol.Maneuver.ROUNDABOUT_SLIGHT_LEFT;
        if (t.contains("turn left")) return BikeProtocol.Maneuver.ROUNDABOUT_LEFT;
        if (t.contains("sharp right") || t.contains("u-turn")) return BikeProtocol.Maneuver.ROUNDABOUT_SHARP_RIGHT;
        if (t.contains("slight right")) return BikeProtocol.Maneuver.ROUNDABOUT_SLIGHT_RIGHT;
        if (t.contains("turn right")) return BikeProtocol.Maneuver.ROUNDABOUT_RIGHT;
        if (t.contains("exit the roundabout") || t.contains("leave the roundabout")) return BikeProtocol.Maneuver.ROUNDABOUT_EXIT;
        return BikeProtocol.Maneuver.ROUNDABOUT_STRAIGHT;
    }

    /** The road when the notification's text is only a road name, such as "MG Road" or "toward MG Road". */
    static String plainRoad(String body) {
        String road = (body == null ? "" : body).trim().replaceFirst("(?i)^(?:toward|towards|onto)\\s+", "");
        return road.length() > 17 ? road.substring(0, 17).trim() : road;
    }

    static String road(String text) {
        Matcher m = ROAD.matcher(text == null ? "" : text);
        if (!m.find()) return "";
        String road = m.group(1).trim();
        return road.length() > 17 ? road.substring(0, 17).trim() : road;
    }

    private static String lower(String text) { return text == null ? "" : text.toLowerCase(Locale.US); }
}
