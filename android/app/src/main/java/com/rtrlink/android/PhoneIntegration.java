package com.rtrlink.android;

import android.content.Context;
import android.telephony.TelephonyManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;

/** Phone integration helper for Apache RTR 310. */
public class PhoneIntegration {

    private static TelephonyManager tm;
    private static ConnectivityManager cm;

    public static void init(Context context) {
        tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
        cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
    }

    /** Return current call state: IDLE, OFFHOOK, RINGING, etc. */
    public static int getCallState() {
        if (tm == null) return 0;
        return tm.getCallState();
    }

    /** Return missed call count (requires system permission). */
    public static int getMissedCallCount() {
        if (tm == null) return 0;
        // TelephonyManager does not directly expose missed call count;
        // this is a placeholder; production may query content providers or logs.
        return 0;
    }

    /** Return network type: 0=unknown, 1=2G, 2=3G, 3=4G, 4=5G, 5=WiFi */
    public static int getNetworkType() {
        if (cm == null) return 0;
        NetworkInfo net = cm.getActiveNetworkInfo();
        if (net == null) return 0;
        String type = net.getTypeName();
        if (type == null) return 0;
        if (type.contains("WIFI")) return 5;
        if (type.contains("LTE") || type.contains("5G")) return 4;
        if (type.contains("UMTS") || type.contains("HSPA")) return 3;
        if (type.contains("GSM") || type.contains("EDGE")) return 2;
        return 1;
    }

    /** Return signal strength in dBm as a rough integer. */
    public static int getSignalStrength() {
        if (tm == null) return 0;
        try {
            android.telephony.SignalStrength ss = tm.getSignalStrength();
            if (ss != null) {
                return ss.getGsmSignalStrength();
            }
        } catch (Exception e) {
            // ignore
        }
        return 0;
    }

    /** Return whether Do Not Disturb is active. */
    public static boolean isDoNotDisturb(Context context) {
        // Placeholder; production may use AlarmManager or SettingsObserver.
        return false;
    }
}