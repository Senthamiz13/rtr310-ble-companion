package com.rtrlink.android;

import java.util.Map;

/** Every value a rider can show, how to format it, and which ones are on the custom dashboard. */
final class WidgetCustomiser {
    static final String[] SLOTS = {"widget_hero", "widget_second", "widget_1", "widget_2", "widget_3"};
    static final String[] SLOT_NAMES = {"Main reading", "Second reading", "Column 1", "Column 2", "Column 3"};
    private static final String[] DEFAULTS = {"speedKph", "gear", "cruisingRangeKm", "engineTemperatureC", "tripDistanceKm"};

    /** key, label, unit */
    static final String[][] METRICS = {
            {"speedKph", "Speed", "km/h"}, {"engineRPM", "Engine", "rpm"}, {"gear", "Gear", ""}, {"rideModeCode", "Riding mode", ""},
            {"fuelPercent", "Fuel", "%"}, {"cruisingRangeKm", "Range", "km"}, {"odometerKm", "Odometer", "km"},
            {"tripDistanceKm", "Trip A", "km"}, {"tripTime", "Trip time", ""}, {"tripMileageKmpl", "Trip mileage", "km/l"},
            {"mileageKmpl", "Mileage now", "km/l"}, {"averageMileageKmpl", "Average mileage", "km/l"},
            {"averageSpeedKph", "Average speed", "km/h"}, {"topSpeedKph", "Top speed", "km/h"}, {"throttlePercent", "Throttle", "%"},
            {"engineTemperatureC", "Engine temp", "°C"}, {"batteryVoltage", "Battery", "V"},
            {"leanAngleDeg", "Lean angle", "°"}, {"torqueNm", "Torque", "Nm"}, {"accelerationG", "Acceleration", "g"},
            {"maxAccelerationG", "Max acceleration", "g"}, {"maxDecelerationG", "Max braking", "g"},
            {"zeroTo60Seconds", "Best 0–60", "s"}, {"sessionZeroTo60", "0–60 this ride", "s"}, {"sessionZeroTo100", "0–100 this ride", "s"},
            {"lapTime", "Last lap", ""}, {"bestLapTime", "Best lap", ""}, {"lapNumber", "Lap", ""}, {"bestLapNumber", "Best lap no.", ""},
            {"frontTyrePsi", "Front tyre", "psi"}, {"rearTyrePsi", "Rear tyre", "psi"},
            {"frontTyreTempC", "Front tyre temp", "°C"}, {"rearTyreTempC", "Rear tyre temp", "°C"},
            {"turnSignalCode", "Indicators", ""}, {"bikeSpeedLimit", "Bike speed limit", "km/h"}, {"brakeOn", "Brake", ""}, {"engineStopSwitch", "Engine switch", ""},
            {"displayBrightness", "Display brightness", "%"}, {"wheelieAngleDeg", "Wheelie angle", "°"}, {"tripFuelL", "Trip fuel used", "l"},
            {"sideStandStatus", "Side stand", ""},
            {"engineLoadPercent", "Engine load", "%"}, {"manifoldPressureKpa", "Manifold pressure", "kPa"},
            {"barometricPressureKpa", "Air pressure", "kPa"}, {"intakeAirTemperatureC", "Intake air", "°C"}, {"engineRunSeconds", "Engine running", "s"},
            {"altitudeM", "Altitude", "m"}, {"weatherText", "Weather", ""}, {"placeName", "Place", ""}
    };

    private WidgetCustomiser() { }

    static String chosen(AppSettings settings, int slot) {
        String key = settings.text(SLOTS[slot], DEFAULTS[slot]);
        return metric(key) == null ? DEFAULTS[slot] : key;
    }

    static void choose(AppSettings settings, int slot, String key) { settings.set(SLOTS[slot], key); }
    static void reset(AppSettings settings) { for (int i = 0; i < SLOTS.length; i++) settings.set(SLOTS[i], DEFAULTS[i]); }

    static String[] metric(String key) {
        for (String[] m : METRICS) if (m[0].equals(key)) return m;
        return null;
    }

    /** The value as the rider should read it, without its unit. */
    static String format(Map<String, String> data, String key) {
        String value = data.get(key);
        if (value == null || value.isEmpty()) return "—";
        switch (key) {
            case "gear": return value.equals("0") ? "N" : value;
            case "rideModeCode": return modeName(value);
            case "turnSignalCode":
                switch (value) { case "0": return "Off"; case "1": return "Right"; case "2": return "Left"; case "3": return "Hazard"; default: return value; }
            case "sideStandStatus": return "true".equals(value) ? "Down" : "Up";
            case "brakeOn": return "true".equals(value) ? "On" : "Off";
            case "engineStopSwitch": return "true".equals(value) ? "Stop" : "Run";
            default: return value;
        }
    }

    static String withUnit(Map<String, String> data, String key) {
        String value = format(data, key);
        String[] m = metric(key);
        return value.equals("—") || value.equals("Off") || m == null || m[2].isEmpty() ? value : value + " " + m[2];
    }

    static String modeName(String code) {
        switch (code) {
            case "0": case "9": return "Urban";
            case "1": case "10": return "Rain";
            case "2": case "11": return "Sport";
            case "3": case "12": return "Track";
            case "4": return "SuperMoto";
            default: return "Mode " + code;
        }
    }
}
