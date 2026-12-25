package com.rtrlink.android;

import android.util.Log;
import java.util.Map;

/**
 * Simplified Alerts Engine for Apache RTR 310.
 * Publishes alert messages via Log when thresholds are exceeded.
 * This is a placeholder; in production it would send events to the app UI or a service.
 */
public class AlertsEngine {
    public static final int ENGINE_TEMP_THRESHOLD = 100; // Celsius, placeholder
    public static final int LOW_BATTERY_THRESHOLD = 20; // percent
    public static final int LOW_FUEL_THRESHOLD = 10; // percent
    public static final int TPMS_PRESSURE_LOW_THRESHOLD = 20; // psi, placeholder

    public static void evaluateTelemetry(Map<String, String> telemetry) {
        try {
            // Engine MIL or ABS
            boolean mil = Boolean.parseBoolean(telemetry.get("telltaleMIL"));
            if (mil) {
                Log.d("AlertsEngine", "Engine MIL detected");
            }

            String tempStr = telemetry.get("engineTemperatureC");
            if (tempStr != null) {
                int temp = Integer.parseInt(tempStr);
                if (temp > ENGINE_TEMP_THRESHOLD) {
                    Log.d("AlertsEngine", "High engine temp: " + temp);
                }
            }

            String battStr = telemetry.get("fuelPercent");
            if (battStr != null) {
                int batt = Integer.parseInt(battStr);
                if (batt < LOW_BATTERY_THRESHOLD) {
                    Log.d("AlertsEngine", "Low battery: " + batt + "%");
                }
            }

            String fuelStr = telemetry.get("fuelPercent");
            if (fuelStr != null) {
                int fuel = Integer.parseInt(fuelStr);
                if (fuel < LOW_FUEL_THRESHOLD) {
                    Log.d("AlertsEngine", "Low fuel: " + fuel + "%");
                }
            }

            String pressureStr = telemetry.get("tpmsPressure");
            if (pressureStr != null) {
                // pressure string format: "xx psi"
                String[] parts = pressureStr.split(" ");
                if (parts.length > 0) {
                    double pressure = Double.parseDouble(parts[0]);
                    if (pressure < TPMS_PRESSURE_LOW_THRESHOLD) {
                        Log.d("AlertsEngine", "Low TPMS pressure: " + pressure + " psi");
                    }
                }
            }
        } catch (Exception e) {
            Log.w("AlertsEngine", "Failed to evaluate telemetry", e);
        }
    }
}
