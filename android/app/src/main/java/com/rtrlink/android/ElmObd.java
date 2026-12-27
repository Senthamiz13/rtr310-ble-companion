package com.rtrlink.android;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Talks standard OBD-II to an ELM327 adapter. Pure Java: it drives a {@link Link} (bytes in and out)
 * and does no Android work, so the parsing can be unit tested. The init sequence and the compact
 * response parsing match the dashboard that was validated against the real RTR 310.
 *
 * Everything here is read-only diagnostics, plus a clear-codes action the caller must confirm.
 * There is no ECU programming, odometer writing, security access, or any proprietary-VCI command.
 */
final class ElmObd {
    /** A byte pipe to the adapter. writeLine adds the carriage return; read returns up to the '>' prompt. */
    interface Link {
        void writeLine(String command) throws IOException;
        String readUntilPrompt(long timeoutMs) throws IOException;
    }

    static final class Dtc {
        final String code, description;
        Dtc(String code, String description) { this.code = code; this.description = description; }
    }

    private final Link link;
    private String protocol = "";

    ElmObd(Link link) { this.link = link; }

    String protocol() { return protocol; }

    /** Resets the adapter and selects automatic protocol. Returns true if the engine ECU answered 0100. */
    boolean connect() throws IOException {
        for (String at : new String[] {"ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0"}) {
            send(at, at.equals("ATZ") ? 1200 : 500);
        }
        String supported = send("0100", 5000); // also forces the adapter to find the protocol
        protocol = clean(send("ATDPN", 1200));
        return frame(supported, 0x41, "00") != null;
    }

    /** The PIDs the ECU reports it supports, scanning the four bitmaps. */
    List<String> scanSupported() throws IOException {
        List<String> all = new ArrayList<>();
        for (String base : ObdPids.SUPPORT_PIDS) {
            int[] data = frame(send(base, 2500), 0x41, base.substring(2));
            if (data == null) break; // ECU stops answering the next bitmap when it is unsupported
            all.addAll(ObdPids.decodeSupported(base, data));
            if (!all.contains(base)) break;
        }
        return all;
    }

    /** One live value for any supported PID (decoded, or raw hex), or null when the ECU gave no data. */
    String readLive(String key) throws IOException {
        int[] data = frame(send(key, 1500), 0x41, key.substring(2));
        return data == null ? null : ObdPids.display(key, data);
    }

    /** Mode 01 PID 01: engine-light state, stored-code count and readiness. */
    String readMonitorStatus() throws IOException {
        int[] data = frame(send("0101", 1500), 0x41, "01");
        return data == null ? "—" : ObdPids.monitorStatus(data);
    }

    /** Vehicle voltage the adapter measures at the connector, e.g. "12.4 V". */
    String readVoltage() throws IOException {
        String v = clean(send("ATRV", 1200)).replace(" ", "");
        return v.isEmpty() ? "—" : v;
    }

    /** 0=stored (Mode 03), 1=pending (Mode 07), 2=permanent (Mode 0A). */
    List<Dtc> readDtcs(int kind) throws IOException {
        String cmd = kind == 1 ? "07" : kind == 2 ? "0A" : "03";
        int reply = kind == 1 ? 0x47 : kind == 2 ? 0x4A : 0x43;
        String resp = send(cmd, 2500);
        List<Dtc> out = new ArrayList<>();
        if (noData(resp)) return out;
        int[] payload = collect(resp, reply);
        if (payload == null) return out;
        // CAN replies prefix a DTC count byte. If the first byte equals the number of code pairs
        // that follow, drop it; otherwise treat the whole payload as codes (non-CAN convention).
        int[] codesBytes = payload;
        if (payload.length >= 1 && payload[0] == (payload.length - 1) / 2 && payload[0] > 0) {
            codesBytes = new int[payload.length - 1];
            System.arraycopy(payload, 1, codesBytes, 0, codesBytes.length);
        }
        for (String code : ObdPids.decodeDtcs(codesBytes)) out.add(new Dtc(code, ObdPids.describe(code)));
        return out;
    }

    /** Freeze frame (Mode 02): the DTC that captured it, plus a snapshot of key values at that moment. */
    Map<String, String> readFreezeFrame() throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        int[] dtc = freeze(send("0202", 2000), "02");
        List<String> codes = dtc == null ? java.util.Collections.emptyList() : ObdPids.decodeDtcs(dtc);
        out.put("Code that set it", codes.isEmpty() ? "none stored" : codes.get(0));
        if (codes.isEmpty()) return out; // no freeze frame captured
        for (String key : new String[] {"0104", "0105", "010C", "010D", "0111", "010F"}) {
            int[] d = freeze(send("02" + key.substring(2) + "00", 1500), key.substring(2));
            if (d != null) out.put(ObdPids.name(key), ObdPids.display(key, d));
        }
        return out;
    }

    /** Calibration verification number (Mode 09 PID 06), shown as hex. */
    String readCvn() throws IOException {
        int[] data = collect(send("0906", 3000), 0x49);
        if (data == null) return "";
        // skip the leading PID (06) and count bytes, show the rest as hex
        int from = data.length > 2 ? 2 : 0;
        int[] slice = new int[data.length - from];
        System.arraycopy(data, from, slice, 0, slice.length);
        return ObdPids.hex(slice);
    }

    /** A Mode 02 reply is "42 <pid> <frame#> <data…>"; return the data, skipping the frame-number byte. */
    static int[] freeze(String resp, String pid) {
        if (noData(resp)) return null;
        for (String line : splitLines(resp)) {
            int[] b = hexBytes(line);
            if (b.length >= 4 && b[0] == 0x42 && b[1] == Integer.parseInt(pid, 16)) {
                int[] data = new int[b.length - 3];
                System.arraycopy(b, 3, data, 0, data.length);
                return data.length == 0 ? null : data;
            }
        }
        return null;
    }

    String readVin() throws IOException {
        return ascii(collect(send("0902", 3000), 0x49), 17);
    }

    String readText(String pid) throws IOException {
        return ascii(collect(send(pid, 3000), 0x49), 0);
    }

    /** Mode 04: clears stored codes and turns the engine light off if the fault is gone. Caller confirms first. */
    boolean clearDtcs() throws IOException {
        String resp = clean(send("04", 2500));
        return resp.contains("44");
    }

    // ---------------------------------------------------------------- parsing

    private String send(String command, long timeoutMs) throws IOException {
        link.writeLine(command);
        return link.readUntilPrompt(timeoutMs);
    }

    /** Whole response as one uppercase string, prompt removed, for status checks. */
    static String clean(String raw) {
        if (raw == null) return "";
        return raw.replace(">", " ").replace("\r", " ").replace("\n", " ").trim().toUpperCase(Locale.US);
    }

    /** Response split into real lines (the adapter separates frames with CR), trimmed and uppercased. */
    static String[] splitLines(String raw) {
        if (raw == null) return new String[0];
        String[] parts = raw.replace(">", "\n").toUpperCase(Locale.US).split("[\r\n]+");
        List<String> keep = new ArrayList<>();
        for (String p : parts) { String t = p.trim(); if (!t.isEmpty() && !t.startsWith("SEARCHING")) keep.add(t); }
        return keep.toArray(new String[0]);
    }

    static boolean noData(String resp) {
        String c = clean(resp);
        return c.contains("NO DATA") || c.contains("UNABLE") || c.contains("CAN ERROR")
                || c.contains("BUS INIT") || c.contains("STOPPED") || c.contains("ERROR") || c.contains("?");
    }

    /** Hex bytes from one response line that begins with the expected reply byte and (for mode 01/09) PID. */
    static int[] frame(String resp, int replyByte, String pid) {
        for (String line : splitLines(resp)) {
            int[] b = hexBytes(line);
            if (b.length >= 2 && b[0] == replyByte) {
                int pidVal = Integer.parseInt(pid, 16);
                if (b[1] == pidVal) {
                    int[] data = new int[b.length - 2];
                    System.arraycopy(b, 2, data, 0, data.length);
                    return data.length == 0 ? null : data;
                }
            }
        }
        return null;
    }

    /** Payload bytes after the reply byte, joined across ISO-TP frames (used for DTC and text modes). */
    static int[] collect(String resp, int replyByte) {
        if (noData(resp)) return null;
        // Reassemble an ISO-TP multi-frame reply: the adapter numbers continuation lines "0:" "1:" …
        List<Integer> stream = new ArrayList<>();
        for (String line : splitLines(resp)) {
            for (int b : hexBytes(stripIsoTpPrefix(line))) stream.add(b);
        }
        // Everything from the first reply byte onward, skipping any length header before it.
        int start = -1;
        for (int i = 0; i < stream.size(); i++) if (stream.get(i) == replyByte) { start = i + 1; break; }
        if (start < 0) return null;
        int[] a = new int[stream.size() - start];
        for (int i = 0; i < a.length; i++) a[i] = stream.get(start + i);
        return a.length == 0 ? null : a;
    }

    /** A multi-line CAN reply numbers its lines "0:", "1:" … — drop that index. */
    private static String stripIsoTpPrefix(String line) {
        String t = line.trim();
        int colon = t.indexOf(':');
        return colon == 1 ? t.substring(colon + 1) : t;
    }

    private static int[] hexBytes(String line) {
        String hex = line.replaceAll("[^0-9A-Fa-f]", "");
        if (hex.length() % 2 != 0) return new int[0];
        int[] b = new int[hex.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** Printable ASCII from a mode-09 payload, skipping the PID and count bytes. keepLast>0 keeps only the final N chars (VIN). */
    static String ascii(int[] data, int keepLast) {
        if (data == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < data.length; i++) {
            int c = data[i];
            // skip the leading PID echo and NODI count (first two non-printable/low bytes)
            if (c >= 0x20 && c < 0x7F) sb.append((char) c);
        }
        String s = sb.toString().trim();
        return keepLast > 0 && s.length() > keepLast ? s.substring(s.length() - keepLast) : s;
    }
}
