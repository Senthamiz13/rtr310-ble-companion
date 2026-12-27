package com.rtrlink.android;

import java.util.Map;

/** Names for everything BikeProtocol decodes. A test checks that no decoded value is missing here. */
final class BikeFields {
    private static final String RIDE = "RIDE", TRIP = "TRIP A", SETTINGS = "SET ON THE BIKE", CONTROLS = "CONTROLS", HEALTH = "HEALTH AND WARNINGS",
            LAP = "LAP TIMER", TYRES = "TYRES", ENGINE = "ENGINE DATA (NOT SEEN FROM AN RTR 310 YET)", RAW = "OTHER CODES";

    /** section, key, label */
    static final String[][] ALL = {
            {RIDE, "speedKph", "Speed"}, {RIDE, "engineRPM", "Engine"}, {RIDE, "gear", "Gear"}, {RIDE, "throttlePercent", "Throttle"},
            {RIDE, "leanAngleDeg", "Lean angle"}, {RIDE, "wheelieAngleDeg", "Wheelie angle"}, {RIDE, "torqueNm", "Torque"},
            {RIDE, "mileageKmpl", "Mileage now"}, {RIDE, "averageMileageKmpl", "Average mileage"}, {RIDE, "averageSpeedKph", "Average speed"},
            {RIDE, "topSpeedKph", "Top speed"}, {RIDE, "zeroTo60Seconds", "Best 0–60"}, {RIDE, "moveOffTimer", "Time since moving off"}, {RIDE, "odometerKm", "Odometer"},
            {TRIP, "tripDistanceKm", "Distance"}, {TRIP, "tripTime", "Time"}, {TRIP, "tripMileageKmpl", "Mileage"}, {TRIP, "tripFuelL", "Fuel used (worked out)"},
            {SETTINGS, "bikeSpeedLimit", "Speed limit alert"}, {SETTINGS, "bikeOverspeedLimitKph", "Speed limit stored"}, {SETTINGS, "bikeOverspeedOn", "Speed limit switch"},
            {SETTINGS, "rideModeCode", "Riding mode"}, {SETTINGS, "displayBrightness", "Display brightness"},
            {CONTROLS, "brakeOn", "Brake"}, {CONTROLS, "clutchPulled", "Clutch"}, {CONTROLS, "engineStopSwitch", "Engine switch"},
            {CONTROLS, "sideStandStatus", "Side stand"}, {CONTROLS, "sideStandSensorStatus", "Side stand sensor"}, {CONTROLS, "turnSignalCode", "Indicators"},
            {CONTROLS, "ignitionOff", "Ignition"}, {CONTROLS, "handlebarCode", "Handlebar button (raw)"}, {CONTROLS, "musicCommand", "Last music button (raw)"},
            {HEALTH, "engineWarning", "Engine warning"}, {HEALTH, "milBlinkCode", "Engine blink code"}, {HEALTH, "absBlinkCode", "ABS blink code"},
            {HEALTH, "fuelSensorFault", "Fuel sensor fault"}, {HEALTH, "engineTemperatureC", "Engine temperature"}, {HEALTH, "batteryVoltage", "Battery"},
            {HEALTH, "fuelPercent", "Fuel"}, {HEALTH, "cruisingRangeKm", "Range"}, {HEALTH, "serviceDue", "Service light"}, {HEALTH, "serviceReminderRaw", "Service (raw)"},
            {LAP, "lapNumber", "Lap"}, {LAP, "lapTime", "Last lap"}, {LAP, "bestLapNumber", "Best lap no."}, {LAP, "bestLapTime", "Best lap"}, {LAP, "lapTrigger", "Lap trigger (raw)"},
            {TYRES, "frontTyrePsi", "Front pressure"}, {TYRES, "frontTyreTempC", "Front temperature"}, {TYRES, "frontTyreBatteryV", "Front sensor battery"}, {TYRES, "frontTyreSensorId", "Front sensor"},
            {TYRES, "rearTyrePsi", "Rear pressure"}, {TYRES, "rearTyreTempC", "Rear temperature"}, {TYRES, "rearTyreBatteryV", "Rear sensor battery"}, {TYRES, "rearTyreSensorId", "Rear sensor"},
            {ENGINE, "engineLoadPercent", "Engine load"}, {ENGINE, "manifoldPressureKpa", "Manifold pressure"}, {ENGINE, "barometricPressureKpa", "Air pressure"},
            {ENGINE, "intakeAirTemperatureC", "Intake air"}, {ENGINE, "engineRunSeconds", "Engine running"}, {ENGINE, "distanceSinceStart", "Distance since start (raw)"},
            {ENGINE, "injectionTimeRaw", "Injection time (raw)"}, {ENGINE, "accumulatedInjectionRaw", "Total injection time (raw)"}, {ENGINE, "injectionVolumeRaw", "Injection volume (raw)"},
            {RAW, "softwareVersion", "Display software"}, {RAW, "vehicleModelRaw", "Model (raw)"}, {RAW, "vehicleState1Raw", "Switches (raw)"}, {RAW, "warmUpCodeRaw", "Warm-up code (raw)"}, {RAW, "slowingCodeRaw", "Slowing code (raw)"},
            {RAW, "connectStep", "Start-up step"}, {RAW, "connectReady", "Start-up finished"}
    };

    private BikeFields() { }

    static String value(Map<String, String> data, String key) {
        String v = data.get(key);
        if (v == null || v.isEmpty()) return "—";
        switch (key) {
            case "bikeOverspeedOn": case "serviceDue": return "true".equals(v) ? "On" : "Off";
            case "bikeOverspeedLimitKph": return v + " km/h";
            case "moveOffTimer": return v + " s";
            case "clutchPulled": return "true".equals(v) ? "Pulled" : "Released";
            case "sideStandSensorStatus": return "true".equals(v) ? "Set" : "Clear";
            case "ignitionOff": return "true".equals(v) ? "Off" : "On";
            case "fuelSensorFault": return "true".equals(v) ? "Yes" : "No";
            case "milBlinkCode": case "absBlinkCode": return v.equals("0") ? "0 (none)" : v;
            case "engineWarning":
                if (!"true".equals(v)) return "Off";
                return AlertsEngine.number(data, "engineRPM", 0) > 500 ? "ON" : "On (normal, engine off)";
            default: return WidgetCustomiser.withUnit(data, key);
        }
    }
}
