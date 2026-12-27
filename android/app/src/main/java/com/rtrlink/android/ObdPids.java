package com.rtrlink.android;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Standard OBD-II (SAE J1979) decoding for the RTR 310's engine ECU over an ELM327.
 * Pure Java, no Android, so it can be unit tested. Formulas are the canonical SAE ones.
 * Read-only diagnostics only — nothing here configures or reprograms the bike.
 */
final class ObdPids {
    interface Num { double v(int[] b); }
    interface Txt { String v(int[] b); }

    static final class Pid {
        final String key, name, unit;
        final int bytes;       // data bytes expected
        final Num num;         // numeric decoder, or null
        final Txt txt;         // text decoder, or null
        Pid(String key, String name, String unit, int bytes, Num num, Txt txt) {
            this.key = key; this.name = name; this.unit = unit; this.bytes = bytes; this.num = num; this.txt = txt;
        }
    }

    private static Pid n(String k, String name, String unit, int bytes, Num num) { return new Pid(k, name, unit, bytes, num, null); }
    private static Pid t(String k, String name, int bytes, Txt txt) { return new Pid(k, name, "", bytes, null, txt); }

    /** Mode 01 live values, canonical formulas. The live scan shows only the ones the ECU supports. */
    static final Pid[] LIVE = {
            t("0103", "Fuel system status", 2, b -> fuelSystem(b[0])),
            n("0104", "Engine load", "%", 1, b -> b[0] * 100.0 / 255),
            n("0105", "Coolant temp", "°C", 1, b -> b[0] - 40.0),
            n("0106", "Short fuel trim", "%", 1, b -> (b[0] - 128) * 100.0 / 128),
            n("0107", "Long fuel trim", "%", 1, b -> (b[0] - 128) * 100.0 / 128),
            n("010A", "Fuel pressure", "kPa", 1, b -> b[0] * 3.0),
            n("010B", "Manifold pressure", "kPa", 1, b -> (double) b[0]),
            n("010C", "Engine RPM", "rpm", 2, b -> (b[0] * 256 + b[1]) / 4.0),
            n("010D", "Vehicle speed", "km/h", 1, b -> (double) b[0]),
            n("010E", "Timing advance", "°", 1, b -> b[0] / 2.0 - 64),
            n("010F", "Intake air temp", "°C", 1, b -> b[0] - 40.0),
            n("0110", "MAF air flow", "g/s", 2, b -> (b[0] * 256 + b[1]) / 100.0),
            n("0111", "Throttle", "%", 1, b -> b[0] * 100.0 / 255),
            t("0114", "O2 sensor 1", 2, b -> o2(b)),
            t("0115", "O2 sensor 2", 2, b -> o2(b)),
            t("011C", "OBD standard", 1, b -> obdStandard(b[0])),
            n("011F", "Run time since start", "s", 2, b -> (double) (b[0] * 256 + b[1])),
            n("0121", "Distance with light on", "km", 2, b -> (double) (b[0] * 256 + b[1])),
            n("0122", "Fuel rail pressure", "kPa", 2, b -> (b[0] * 256 + b[1]) * 0.079),
            n("0123", "Fuel rail gauge pressure", "kPa", 2, b -> (b[0] * 256 + b[1]) * 10.0),
            n("012C", "Commanded EGR", "%", 1, b -> b[0] * 100.0 / 255),
            n("012E", "Commanded evap purge", "%", 1, b -> b[0] * 100.0 / 255),
            n("012F", "Fuel tank level", "%", 1, b -> b[0] * 100.0 / 255),
            n("0130", "Warm-ups since clear", "", 1, b -> (double) b[0]),
            n("0131", "Distance since clear", "km", 2, b -> (double) (b[0] * 256 + b[1])),
            n("0133", "Barometric pressure", "kPa", 1, b -> (double) b[0]),
            n("013C", "Catalyst temp", "°C", 2, b -> (b[0] * 256 + b[1]) / 10.0 - 40),
            n("0142", "Control module voltage", "V", 2, b -> (b[0] * 256 + b[1]) / 1000.0),
            n("0143", "Absolute load", "%", 2, b -> (b[0] * 256 + b[1]) * 100.0 / 255),
            n("0144", "Commanded lambda", "", 2, b -> (b[0] * 256 + b[1]) / 32768.0),
            n("0145", "Relative throttle", "%", 1, b -> b[0] * 100.0 / 255),
            n("0146", "Ambient air temp", "°C", 1, b -> b[0] - 40.0),
            n("0147", "Absolute throttle B", "%", 1, b -> b[0] * 100.0 / 255),
            n("0149", "Accelerator pedal D", "%", 1, b -> b[0] * 100.0 / 255),
            n("014A", "Accelerator pedal E", "%", 1, b -> b[0] * 100.0 / 255),
            n("014C", "Commanded throttle", "%", 1, b -> b[0] * 100.0 / 255),
            n("014D", "Run time with light on", "min", 2, b -> (double) (b[0] * 256 + b[1])),
            n("014E", "Time since codes cleared", "min", 2, b -> (double) (b[0] * 256 + b[1])),
            t("0151", "Fuel type", 1, b -> fuelType(b[0])),
            n("015C", "Engine oil temp", "°C", 1, b -> b[0] - 40.0),
            n("015E", "Engine fuel rate", "L/h", 2, b -> (b[0] * 256 + b[1]) / 20.0),
    };

    static final String[] SUPPORT_PIDS = {"0100", "0120", "0140", "0160"};

    private ObdPids() { }

    static Pid live(String key) {
        for (Pid p : LIVE) if (p.key.equals(key)) return p;
        return null;
    }

    /** Decoded value for a supported PID, or the raw hex when there is no formula for it. */
    static String display(String key, int[] data) {
        Pid p = live(key);
        if (p == null) return "0x" + hex(data);
        if (p.txt != null && data.length >= p.bytes) return p.txt.v(data);
        if (p.num != null && data.length >= p.bytes) {
            double v = p.num.v(data);
            String s = Math.abs(v - Math.rint(v)) < 0.05 ? Long.toString(Math.round(v)) : String.format(Locale.US, "%.2f", v);
            return p.unit.isEmpty() ? s : s + " " + p.unit;
        }
        return "0x" + hex(data);
    }

    static String name(String key) {
        Pid p = live(key);
        return p != null ? p.name : "PID " + key.substring(2);
    }

    // ---- support bitmap ----
    static List<String> decodeSupported(String baseKey, int[] data) {
        List<String> out = new ArrayList<>();
        if (data.length < 4) return out;
        int base = Integer.parseInt(baseKey.substring(2), 16);
        long bits = ((long) data[0] << 24) | (data[1] << 16) | (data[2] << 8) | data[3];
        for (int i = 0; i < 32; i++)
            if ((bits & (1L << (31 - i))) != 0) out.add(String.format(Locale.US, "01%02X", base + i + 1));
        return out;
    }

    // ---- fault codes ----
    static List<String> decodeDtcs(int[] b) {
        List<String> out = new ArrayList<>();
        char[] sys = {'P', 'C', 'B', 'U'};
        for (int i = 0; i + 1 < b.length; i += 2) {
            int hi = b[i], lo = b[i + 1];
            if (hi == 0 && lo == 0) continue;
            String code = "" + sys[(hi >> 6) & 3] + ((hi >> 4) & 3)
                    + Integer.toHexString(hi & 0x0F).toUpperCase(Locale.US)
                    + String.format(Locale.US, "%02X", lo);
            if (!out.contains(code)) out.add(code);
        }
        return out;
    }

    /** Decodes Mode 01 PID 01: MIL state, stored-code count, and which monitors have not finished. */
    static String monitorStatus(int[] b) {
        if (b.length < 4) return "—";
        boolean mil = (b[0] & 0x80) != 0;
        int count = b[0] & 0x7F;
        StringBuilder sb = new StringBuilder();
        sb.append(mil ? "Engine light ON" : "Engine light off").append(" · ").append(count).append(count == 1 ? " code" : " codes");
        List<String> notReady = new ArrayList<>();
        // B bit0-2 = continuous monitors (misfire/fuel/components); readiness in C/D by bit.
        String[] names = {"Misfire", "Fuel system", "Components"};
        for (int i = 0; i < 3; i++) if ((b[1] & (1 << i)) != 0 && (b[1] & (1 << (i + 4))) != 0) notReady.add(names[i]);
        if (!notReady.isEmpty()) sb.append(" · not ready: ").append(String.join(", ", notReady));
        return sb.toString();
    }

    private static String o2(int[] b) {
        double volts = b[0] / 200.0;
        String trim = b.length > 1 && b[1] != 0xFF ? String.format(Locale.US, ", trim %+.0f%%", (b[1] - 128) * 100.0 / 128) : "";
        return String.format(Locale.US, "%.3f V%s", volts, trim);
    }

    private static String fuelSystem(int a) {
        switch (a) { case 1: return "Open loop (cold)"; case 2: return "Closed loop"; case 4: return "Open loop (load)";
            case 8: return "Open loop (fault)"; case 16: return "Closed loop (fault)"; default: return a == 0 ? "—" : "0x" + Integer.toHexString(a); }
    }

    private static String obdStandard(int a) {
        switch (a) { case 1: return "OBD-II (California)"; case 3: return "OBD and OBD-II"; case 6: return "EOBD";
            case 7: return "EOBD and OBD-II"; case 11: return "JOBD"; default: return "Type " + a; }
    }

    private static String fuelType(int a) {
        switch (a) { case 0: return "Not available"; case 1: return "Petrol"; case 4: return "Diesel"; case 8: return "Electric";
            case 18: return "Hybrid petrol"; default: return "Type " + a; }
    }

    static String describe(String code) {
        String d = DTC.get(code);
        if (d != null) return d;
        if (code.length() >= 2 && code.charAt(1) == '1') return "Manufacturer-specific code — check a TVS/Bosch list";
        return "See an OBD-II code reference";
    }

    static String hex(int[] b) {
        StringBuilder sb = new StringBuilder();
        for (int x : b) sb.append(String.format(Locale.US, "%02X", x));
        return sb.length() == 0 ? "—" : sb.toString();
    }

    private static final Map<String, String> DTC = new LinkedHashMap<>();
    static {
        DTC.put("P0030", "O2 sensor heater control circuit");
        DTC.put("P0031", "O2 sensor heater circuit low");
        DTC.put("P0032", "O2 sensor heater circuit high");
        DTC.put("P0106", "Manifold pressure sensor range/performance");
        DTC.put("P0107", "Manifold pressure sensor low");
        DTC.put("P0108", "Manifold pressure sensor high");
        DTC.put("P0112", "Intake air temp sensor low");
        DTC.put("P0113", "Intake air temp sensor high");
        DTC.put("P0117", "Coolant temp sensor low");
        DTC.put("P0118", "Coolant temp sensor high");
        DTC.put("P0122", "Throttle position sensor low");
        DTC.put("P0123", "Throttle position sensor high");
        DTC.put("P0130", "O2 sensor circuit");
        DTC.put("P0134", "O2 sensor no activity");
        DTC.put("P0201", "Injector circuit, cylinder 1");
        DTC.put("P0230", "Fuel pump primary circuit");
        DTC.put("P0261", "Injector circuit low");
        DTC.put("P0262", "Injector circuit high");
        DTC.put("P0300", "Random/multiple misfire");
        DTC.put("P0301", "Cylinder 1 misfire");
        DTC.put("P0335", "Crankshaft position sensor circuit");
        DTC.put("P0336", "Crankshaft position sensor range/performance");
        DTC.put("P0340", "Camshaft position sensor circuit");
        DTC.put("P0351", "Ignition coil primary/secondary circuit");
        DTC.put("P0444", "Evap purge valve circuit open");
        DTC.put("P0445", "Evap purge valve circuit shorted");
        DTC.put("P0500", "Vehicle speed sensor");
        DTC.put("P0505", "Idle air control system");
        DTC.put("P0560", "System voltage");
        DTC.put("P0562", "System voltage low");
        DTC.put("P0563", "System voltage high");
        DTC.put("P0601", "ECU memory checksum error");
        DTC.put("P0603", "ECU KAM error");
        DTC.put("P0605", "ECU ROM error");
        DTC.put("P0650", "Malfunction indicator lamp circuit");
        DTC.put("P0654", "Engine RPM output circuit");
    }
}
