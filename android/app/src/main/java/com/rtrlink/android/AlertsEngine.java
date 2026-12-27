package com.rtrlink.android;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Decides which rider alerts are active. No Android classes, so it can be unit tested; RideAlerts plays them.
 * Fuel, battery, temperature and tyre limits are the ones in TVS Connect.
 */
final class AlertsEngine {
    enum Kind { OVERSPEED, FUEL, BATTERY, ENGINE_TEMPERATURE, ENGINE_WARNING, TYRE, SIDE_STAND, INDICATOR, BREAK, SERVICE }

    static final class Alert {
        final Kind kind;
        final String title;
        final String detail;
        final boolean urgent;
        Alert(Kind kind, String title, String detail, boolean urgent) {
            this.kind = kind; this.title = title; this.detail = detail; this.urgent = urgent;
        }
    }

    static final class Options {
        boolean overspeed, bike = true, stand = true, indicator, breaks = true, tyres = true;
        boolean limitFromBike; // use the limit and switch set on the bike
        int limitKph = 100, tyreLow = 18, tyreHigh = 40;
        int breakMinutes = 90, breakKm = 100;
    }

    private static final int MOVING_KPH = 5;
    private static final long REPEAT_URGENT_MS = 10_000;
    private static final long INDICATOR_LEFT_ON_MS = 30_000;
    private static final long RIDE_ENDS_AFTER_MS = 15 * 60_000L;

    private final Map<Kind, Alert> active = new LinkedHashMap<>();
    private final Map<Kind, Long> lastSounded = new LinkedHashMap<>();
    private int fuelStage;
    private long indicatorSince;
    private int indicatorCode;
    private long ridingMs, lastFeed, stoppedSince;
    private double breakOdometer = -1;

    /** Returns the alerts that should be announced now. */
    synchronized List<Alert> update(Map<String, String> data, Options options, long now) {
        List<Alert> announce = new ArrayList<>();
        int speed = number(data, "speedKph", 0);
        int rpm = number(data, "engineRPM", 0);
        boolean moving = speed > MOVING_KPH;
        boolean running = rpm > 500;

        // Overspeed clears 3 km/h below the limit so it does not flicker at the edge.
        int limit = options.limitFromBike ? number(data, "bikeOverspeedLimitKph", 0) : options.limitKph;
        boolean limitOn = options.overspeed && limit > 0 && (!options.limitFromBike || "true".equals(data.get("bikeOverspeedOn")));
        boolean over = limitOn && (speed > limit || (active.containsKey(Kind.OVERSPEED) && speed > limit - 3));
        set(announce, Kind.OVERSPEED, over, "Slow down", "Speed limit " + limit + " km/h", true, now);

        int fuel = number(data, "fuelPercent", -1);
        int stage = fuel < 0 || fuel > 15 ? 0 : fuel > 10 ? 1 : fuel > 5 ? 2 : 3;
        if (!options.bike) stage = 0;
        if (stage > fuelStage && !moving) stage = fuelStage; // TVS starts fuel alerts only while riding
        if (stage != fuelStage) active.remove(Kind.FUEL);
        fuelStage = stage;
        set(announce, Kind.FUEL, stage > 0, stage == 3 ? "Fuel nearly empty" : "Low fuel", fuel + "% left", false, now);

        int volts = number(data, "batteryVoltage", 0);
        set(announce, Kind.BATTERY, options.bike && volts > 0 && volts <= 11 && running && (moving || active.containsKey(Kind.BATTERY)),
                "Low battery voltage", volts + " V with the engine running", false, now);

        int temperature = number(data, "engineTemperatureC", 0);
        set(announce, Kind.ENGINE_TEMPERATURE, options.bike && (temperature >= 120
                        || (temperature >= 115 && active.containsKey(Kind.ENGINE_TEMPERATURE))),
                "Engine is hot", temperature + " °C. Stop when it is safe and let it cool", true, now);

        boolean warning = "true".equals(data.get("engineWarning"));
        set(announce, Kind.ENGINE_WARNING, options.bike && warning && running && (moving || active.containsKey(Kind.ENGINE_WARNING)),
                "Engine warning", "The bike reports an engine fault. Have it checked", false, now);

        set(announce, Kind.SERVICE, options.bike && "true".equals(data.get("serviceDue")), "Service due", "The bike is asking for a service", false, now);

        String tyre = tyreProblem(data, options);
        if (tyre == null || (active.containsKey(Kind.TYRE) && !active.get(Kind.TYRE).detail.equals(tyre))) active.remove(Kind.TYRE);
        set(announce, Kind.TYRE, options.tyres && tyre != null, "Check tyre pressure", tyre, false, now);

        boolean stand = "true".equals(data.get("sideStandStatus"));
        // Like a car's door chime: the stand is down while the engine kill switch is in RUN (ignition on),
        // whether or not the engine is running. It clears when the kill switch goes to STOP.
        set(announce, Kind.SIDE_STAND, options.stand && stand && !"true".equals(data.get("engineStopSwitch")),
                "Side stand is down", "Raise the stand before you ride", true, now);

        // The indicator is handled as a continuous tick in RideAlerts, not as a spoken alert.

        updateBreak(announce, options, data, moving, now);
        return announce;
    }

    private void updateBreak(List<Alert> announce, Options options, Map<String, String> data, boolean moving, long now) {
        double odometer = decimal(data, "odometerKm", -1);
        if (moving) {
            if (stoppedSince > 0 && now - stoppedSince > RIDE_ENDS_AFTER_MS) restartBreak(odometer);
            if (lastFeed > 0 && now - lastFeed < 5000) ridingMs += now - lastFeed;
            stoppedSince = 0;
            if (breakOdometer < 0) breakOdometer = odometer;
        } else if (stoppedSince == 0) stoppedSince = now;
        lastFeed = now;
        boolean due = options.breaks && (ridingMs >= options.breakMinutes * 60_000L || (breakOdometer >= 0 && odometer - breakOdometer >= options.breakKm));
        if (due) {
            announce.add(new Alert(Kind.BREAK, "Time for a break", "You have been riding for a while", false));
            restartBreak(odometer);
        }
    }

    private void restartBreak(double odometer) { ridingMs = 0; breakOdometer = odometer; }

    private static String tyreProblem(Map<String, String> data, Options options) {
        StringBuilder text = new StringBuilder();
        for (String side : new String[] {"front", "rear"}) {
            double psi = decimal(data, side + "TyrePsi", -1);
            if (psi <= 0) continue;
            String word = psi <= options.tyreLow ? "low" : psi > options.tyreHigh ? "high" : null;
            if (word == null) continue;
            if (text.length() > 0) text.append(". ");
            text.append(side.equals("front") ? "Front " : "Rear ").append(word);
        }
        return text.length() == 0 ? null : text.toString();
    }

    private void set(List<Alert> announce, Kind kind, boolean on, String title, String detail, boolean urgent, long now) {
        if (!on) { active.remove(kind); return; }
        boolean isNew = !active.containsKey(kind);
        Alert alert = new Alert(kind, title, detail, urgent);
        active.put(kind, alert);
        Long last = lastSounded.get(kind);
        boolean quietPeriodOver = last == null || now - last >= (urgent ? REPEAT_URGENT_MS : 60_000);
        if (isNew ? (urgent || quietPeriodOver) : (urgent && quietPeriodOver)) {
            lastSounded.put(kind, now);
            announce.add(alert);
        }
    }

    synchronized List<Alert> active() { return new ArrayList<>(active.values()); }

    synchronized void clear() { active.clear(); fuelStage = 0; indicatorSince = 0; lastFeed = 0; }

    static int number(Map<String, String> data, String key, int fallback) { return (int) Math.round(decimal(data, key, fallback)); }

    static double decimal(Map<String, String> data, String key, double fallback) {
        String value = data.get(key);
        if (value == null || value.isEmpty()) return fallback;
        try { return Double.parseDouble(value); } catch (NumberFormatException e) { return fallback; }
    }
}
