package com.rtrlink.android;

/**
 * Simplified Room database placeholder for Apache RTR 310.
 * In production this would be the Room-annotated abstract class
 * with entities: VehicleProfile, VehicleSettings, WidgetConfig, TPMSHistory,
 * AlertEvents, DigiDocs, SavedPlaces, Rides, RideModeSegments,
 * RideGearBuckets, and Tours.
 *
 * This file is kept as a compile-time placeholder so the P2 plan
 * can reference these tables without requiring the full Room library
 * to be wired in this session.
 */
public class AppDatabase {

    // Singleton holder
    private static class Holder {
        static final AppDatabase INSTANCE = new AppDatabase();
    }

    public static AppDatabase getInstance() {
        return Holder.INSTANCE;
    }

    // --- Entity placeholders (no Room annotations; fields only) ---
    public static class VehicleProfile {
        public String vin;
        public String modelName;
        public int year;
        public int displacementCc;
        public int maxPowerPs;
        public int maxTorqueNm;
        public String color;
        public String variant;
    }

    public static class VehicleSettings {
        public int rideMode; // 0=Rain, 1=Urban, 2=Sport, 3=Track, 4=SuperMoto
        public boolean superMotoAdded; // flag per P1 fix
        public int overspeedLimitKmh; // 80-160, default 120
    }

    public static class WidgetConfig {
        public String heroPrimary = "battery";
        public String heroSecondary = "speed";
        public String bottomColumn = "fuel,odo,trip";
        public String rightCard = "time";
    }

    public static class TPMSHistory { }

    public static class AlertEvents { }

    public static class SavedPlace { }

    public static class Ride { }

    public static class RideModeSegment { }

    public static class RideGearBucket { }

    public static class Tour { }
}
