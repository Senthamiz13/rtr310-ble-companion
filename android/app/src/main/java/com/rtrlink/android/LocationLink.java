package com.rtrlink.android;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Place name for the cluster, altitude, last parked spot and optional weather. */
final class LocationLink implements LocationListener {
    interface Listener {
        void onPlace(String place);
        void onExtra(String key, String value);
    }

    static final String PARKED_LAT = "parked_lat", PARKED_LON = "parked_lon", PARKED_AT = "parked_at", PARKED_PLACE = "parked_place";
    private static final long FRESH_MS = 5 * 60_000L;
    private static final long WEATHER_GAP_MS = 30 * 60_000L;

    private final Context context;
    private final AppSettings settings;
    private final Listener listener;
    private final LocationManager manager;
    private final ExecutorService work = Executors.newSingleThreadExecutor();
    private volatile Location last;
    private volatile String place = "";
    private Location placeAt;
    private long weatherAt;
    private boolean running;

    LocationLink(Context context, AppSettings settings, Listener listener) {
        this.context = context;
        this.settings = settings;
        this.listener = listener;
        manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
    }

    static boolean allowed(Context context) { return PhoneIntegration.has(context, Manifest.permission.ACCESS_FINE_LOCATION); }

    @SuppressLint("MissingPermission")
    void start() {
        if (running || manager == null || !allowed(context)) return;
        try {
            for (String provider : new String[] {LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                if (manager.getAllProviders().contains(provider)) {
                    manager.requestLocationUpdates(provider, 10_000, 20, this, Looper.getMainLooper());
                    running = true;
                }
            }
        } catch (SecurityException ignored) { running = false; }
    }

    void stop() {
        if (running) manager.removeUpdates(this);
        running = false;
        placeAt = null;
    }

    void shutdown() { stop(); work.shutdownNow(); }

    boolean isGpsOn() {
        try { return manager != null && manager.isProviderEnabled(LocationManager.GPS_PROVIDER); } catch (RuntimeException e) { return true; }
    }

    Location recent() {
        Location l = last;
        return l != null && System.currentTimeMillis() - l.getTime() < FRESH_MS ? l : null;
    }

    String place() { return place; }

    @Override public void onLocationChanged(Location location) {
        if (location.hasAccuracy() && location.getAccuracy() > 200) return;
        last = location;
        if (location.hasAltitude()) listener.onExtra("altitudeM", Integer.toString((int) Math.round(location.getAltitude())));
        if (placeAt == null || placeAt.distanceTo(location) > 400) { placeAt = location; submit(() -> lookUpPlace(location)); }
        long now = System.currentTimeMillis();
        if (settings.on(AppSettings.WEATHER) && now - weatherAt > WEATHER_GAP_MS) { weatherAt = now; submit(() -> fetchWeather(location)); }
    }
    @Override public void onProviderEnabled(String provider) { }
    @Override public void onProviderDisabled(String provider) { }
    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }

    private void submit(Runnable job) { if (!work.isShutdown()) work.execute(job); }

    @SuppressWarnings("deprecation")
    private void lookUpPlace(Location l) {
        if (!Geocoder.isPresent()) return;
        try {
            List<Address> found = new Geocoder(context, Locale.ENGLISH).getFromLocation(l.getLatitude(), l.getLongitude(), 1);
            if (found == null || found.isEmpty()) return;
            Address a = found.get(0);
            String name = a.getSubLocality() != null ? a.getSubLocality() : a.getLocality() != null ? a.getLocality() : a.getSubAdminArea();
            if (name == null || !BikeProtocol.isReadable(name)) return;
            place = name;
            listener.onPlace(name);
        } catch (Exception ignored) { /* no network: the last name stays */ }
    }

    /** Open-Meteo needs no account. Only a position rounded to about 1 km is sent. */
    private void fetchWeather(Location l) {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(String.format(Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&current=temperature_2m,weather_code", l.getLatitude(), l.getLongitude()));
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(10_000);
            if (connection.getResponseCode() != 200) throw new java.io.IOException("HTTP " + connection.getResponseCode());
            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null; ) body.append(line);
            }
            JSONObject current = new JSONObject(body.toString()).getJSONObject("current");
            listener.onExtra("weatherText", Math.round(current.getDouble("temperature_2m")) + "° " + weatherName(current.getInt("weather_code")));
        } catch (Exception e) {
            weatherAt = System.currentTimeMillis() - WEATHER_GAP_MS + 5 * 60_000L; // try again in 5 minutes
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    static String weatherName(int code) {
        if (code == 0) return "Clear";
        if (code <= 2) return "Partly cloudy";
        if (code == 3) return "Cloudy";
        if (code <= 48) return "Fog";
        if (code <= 57) return "Drizzle";
        if (code <= 67) return "Rain";
        if (code <= 77) return "Snow";
        if (code <= 82) return "Showers";
        if (code <= 86) return "Snow";
        return "Thunderstorm";
    }

    /** Freshest last known fix across providers, so parked location works without continuous GPS. */
    @SuppressLint("MissingPermission")
    Location lastKnown() {
        if (manager == null || !allowed(context)) return null;
        Location best = null;
        try {
            for (String p : manager.getAllProviders()) {
                Location l = manager.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
        } catch (SecurityException ignored) { }
        return best;
    }

    /** Called when the ignition goes off or the bike disconnects. Uses a last known fix if GPS was not running. */
    void saveParked() {
        Location l = recent();
        if (l == null) l = lastKnown();
        if (l == null) return;
        settings.set(PARKED_LAT, Double.toString(l.getLatitude()));
        settings.set(PARKED_LON, Double.toString(l.getLongitude()));
        settings.set(PARKED_PLACE, place);
        settings.set(PARKED_AT, System.currentTimeMillis());
    }
}
