package com.rtrlink.android;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * BLE frames for the Apache RTR 310 (TVS project code U400).
 *
 * Layouts come from TVS Connect 8.14.3 (U400DataParser, U400SenderDataToCluster, ApacheMobileToCluster,
 * BlePacketsProvider) and were checked against HCI captures from an RTR 310 where a capture exists.
 * Only frames that the official app sends to this bike belong here. Do not add guessed frame IDs.
 */
final class BikeProtocol {
    static final String SERVICE_UUID = "5456534d-5647-5341-5342-454e544f5251";
    static final String NOTIFY_UUID = "00005354-0000-1000-8000-00805f9b34fb";
    static final String WRITE_UUID = "00005352-0000-1000-8000-00805f9b34fb";
    static final String CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb";

    /** Handlebar event codes in frame 0x10 byte 11. */
    static final int HANDLEBAR_ACCEPT_CALL = 1;
    static final int HANDLEBAR_REJECT_CALL = 2;
    static final int HANDLEBAR_IGNITION_OFF = 0x80;

    /** Call states in frame 0x4A byte 15. */
    static final int CALL_IDLE = 0;
    static final int CALL_ACTIVE = 1;
    static final int CALL_ENDED = 2;

    /** Value the official app sends as the speed limit when the overspeed alert is off. */
    static final int OVERSPEED_OFF_VALUE = 120;

    // Cluster doc-transfer status bytes (frame 0x54, byte 7), matching TVS observeDocTransferFromCluster.
    static final int DOC_START = 1;       // cluster requests / continue
    static final int DOC_COMPLETE = 3;    // cluster confirms the whole image
    static final int DOC_DELETE = 0x10;   // slot had an image / deleted
    static final int DOC_SLOT_FULL = 0x20;// slot already occupied
    static final int DOC_RESEND_REQUEST = 2; // flag (byte 8) value: re-transmit from one frame earlier

    private BikeProtocol() { }

    // ---------------------------------------------------------------- phone -> bike

    static byte[] appFrame(int id, byte[] body) {
        return U399EncryptDecryptUtils.createEncryptedAppFrame(id, body);
    }

    static byte[] textFrame(int id, String text, int maxBytes) {
        return appFrame(id, ascii(text, Math.min(17, maxBytes)));
    }

    static byte[] welcomeFrame(String riderName) { return customTextFrame(riderName.trim(), 1); }

    static byte[] customTextFrame(String text, int marker) {
        byte[] textBytes = ascii(text, 15);
        byte[] body = new byte[2 + textBytes.length];
        body[1] = (byte) marker;
        System.arraycopy(textBytes, 0, body, 2, textBytes.length);
        return appFrame(0x4C, body);
    }

    /** Everything the 0x4A status frame carries. */
    static final class PhoneStatus {
        int batteryPercent = 80;
        int signalLevel;          // 0-4
        int networkType;          // 0 unknown, 3 = 3G or older, 4 = 4G, 5 = 5G
        int missedCalls;          // 0-99
        int callState;            // CALL_*
        int overspeedLimitKph = OVERSPEED_OFF_VALUE;
    }

    static byte[] mobileStatusFrame(PhoneStatus status, Calendar now) {
        int percent = clamp(status.batteryPercent, 0, 100);
        int bucket = percent < 10 ? 0 : percent < 20 ? 1 : percent < 40 ? 2 : percent < 60 ? 3 : percent < 80 ? 4 : 5;
        byte[] body = new byte[17];
        body[0] = (byte) ((clamp(status.signalLevel, 0, 4) << 4) | bucket);
        body[1] = (byte) clamp(status.overspeedLimitKph, 0, 255);
        int hour = now.get(Calendar.HOUR_OF_DAY);
        body[4] = (byte) (hour % 12 == 0 ? 12 : hour % 12);
        body[5] = (byte) now.get(Calendar.MINUTE);
        body[6] = (byte) now.get(Calendar.SECOND);
        body[7] = (byte) (hour >= 12 ? 1 : 0);
        body[8] = (byte) clamp(status.missedCalls, 0, 99);
        body[9] = (byte) status.networkType;
        body[10] = (byte) now.get(Calendar.DAY_OF_MONTH);
        body[11] = (byte) (now.get(Calendar.MONTH) + 1);
        body[12] = (byte) (now.get(Calendar.YEAR) % 100);
        body[13] = (byte) status.callState;
        return appFrame(0x4A, body);
    }

    // Apache call state lives in the 0x4A status frame (body[13]), matching TVS ApacheMobileToCluster:
    // TelephonyManager OFFHOOK -> 1 (active), everything else (idle/ringing/ended) -> 0. The incoming
    // call is signalled by the 0x43 caller-name frame arriving, not by a state byte.
    /**
     * Apache caller-name frame, byte-for-byte like TVS Connect's writeApacheCallerInformationToCluster,
     * which calls BluetoothUtil.createMobileToClusterArray(name, 0x43):
     *   [0]=0x5B, [1]=0x43, [2..]=sanitised name (up to 17 chars), zero-padded, [19]=0xFF.
     * There is NO call-state byte in this frame; call state travels in the 0x4A status frame (body[13]).
     * An empty name clears the caller popup.
     */
    static byte[] callerNameFrame(String name) {
        return appFrame(0x43, clusterName(name));
    }

    /**
     * TVS createMobileToClusterArray name rule: keep A-Z, a-z, 0-9 and space; replace anything else
     * (symbols, emoji, non-Latin) with 'X'; truncate to 17 chars; trim. US-ASCII bytes.
     */
    static byte[] clusterName(String name) {
        String s = name == null ? "" : name;
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length() && out.length() < 17; i++) {
            char c = s.charAt(i);
            boolean keep = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == ' ';
            out.append(keep ? c : 'X');
        }
        return out.toString().trim().getBytes(StandardCharsets.US_ASCII);
    }
    static byte[] smsSenderFrame(String name) { return textFrame(0x53, name, 16); }
    /** Current place name. While navigating, RTR Link shows the next road here. */
    static byte[] placeNameFrame(String place) { return textFrame(0x5C, place, 17); }

    static byte[] musicTitleFrame(String title) { return textFrame(0x62, title, 17); }
    static byte[] musicArtistFrame(String artist) { return textFrame(0x63, artist, 17); }
    static byte[] musicAlbumFrame(String album) { return textFrame(0x61, album, 17); }
    /**
     * Music state for the cluster, byte-for-byte like TVS Connect's returnPlayPauseStateApache:
     * frame[3]/[14] = state (0 playing, 1 paused), frame[4] = 1, frame[5]/[6] = current position
     * (minutes, seconds), frame[7] = media volume %, frame[12]/[13] = track length (minutes, seconds).
     */
    static byte[] musicStateFrame(boolean playing, int curMin, int curSec, int totMin, int totSec, int volumePct) {
        int state = playing ? 0 : 1;
        byte[] body = new byte[17];
        body[1] = (byte) state;                    // frame index 3
        body[2] = 1;                               // frame index 4 (constant)
        body[3] = (byte) clamp(curMin, 0, 255);    // frame index 5  - current minutes
        body[4] = (byte) clamp(curSec, 0, 255);    // frame index 6  - current seconds
        body[5] = (byte) clamp(volumePct, 0, 255); // frame index 7  - media volume %
        body[10] = (byte) clamp(totMin, 0, 255);   // frame index 12 - total minutes
        body[11] = (byte) clamp(totSec, 0, 255);   // frame index 13 - total seconds
        body[12] = (byte) state;                   // frame index 14
        return appFrame(0x60, body);
    }

    // ---------------------------------------------------------------- Digi Docs

    static byte[] documentInit(int picture, int total, int current, int status, String name) {
        // 17-byte body → 20-byte frame, matching TVS byteArrayForInitImageTransfer:
        // [0x5A][0x53][picNo][total BE16][frameNo BE16][status][extra][name<=10][pad][0xFF].
        byte[] body = new byte[17];
        body[0] = (byte) picture;
        body[1] = (byte) (total >> 8);
        body[2] = (byte) total;
        body[3] = (byte) (current >> 8);
        body[4] = (byte) current;
        body[5] = (byte) status;
        body[6] = (byte) (picture == 4 ? 5 : picture == 5 ? 10 : 0);
        byte[] nameBytes = ascii(name, 10);
        System.arraycopy(nameBytes, 0, body, 7, nameBytes.length);
        return U399EncryptDecryptUtils.createEncryptedDocFrame(0x53, body);
    }

    /** Asks the cluster to drop the image in a slot. Same frame as a transfer start, with status 0x10. */
    static byte[] documentDelete(int picture, String name) {
        return documentInit(picture, 6000, 1, DOC_DELETE, name);
    }

    /**
     * One image data frame, byte-for-byte like TVS BLEImageTransferUtils.byteArrayForImageTransfer:
     * [0x5A][0x55][seq BE16][128 data, zero-padded][0x00][0xFF]. The byte before the trailer is a
     * constant 0x00 — TVS does NOT put a checksum there. Every chunk (the last included) is padded to 128.
     */
    static byte[] documentChunk(int sequence, byte[] chunk) {
        byte[] decoded = new byte[131];
        decoded[0] = (byte) (sequence >> 8);
        decoded[1] = (byte) sequence;
        System.arraycopy(chunk, 0, decoded, 2, Math.min(128, chunk.length));
        // decoded[130] stays 0x00 — the constant byte before the 0xFF trailer.
        return U399EncryptDecryptUtils.createEncryptedDocFrame(0x55, decoded);
    }

    /**
     * The image payload for the cluster, byte-for-byte like TVS Connect's
     * BLEImageTransferUtils.getTotalByteArray: the 800x480 bitmap compressed to PNG (quality 50).
     * The cluster decodes the PNG itself — it is NOT raw RGB565.
     */
    static byte[] documentPixels(Bitmap source) {
        final int width = 800, height = 480;
        Bitmap canvasBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(canvasBitmap);
        canvas.drawColor(Color.BLACK);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        float targetRatio = (float) width / height;
        int cropWidth = source.getWidth();
        int cropHeight = source.getHeight();
        if ((float) cropWidth / cropHeight > targetRatio) {
            cropWidth = Math.round(cropHeight * targetRatio);
        } else {
            cropHeight = Math.round(cropWidth / targetRatio);
        }
        int left = (source.getWidth() - cropWidth) / 2;
        int top = (source.getHeight() - cropHeight) / 2;
        RectF dest = new RectF(0, 0, width, height);
        canvas.drawBitmap(source,
                new android.graphics.Rect(left, top, left + cropWidth, top + cropHeight), dest, paint);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        canvasBitmap.compress(Bitmap.CompressFormat.PNG, 50, out);
        canvasBitmap.recycle();
        return out.toByteArray();
    }

    // ---------------------------------------------------------------- navigation

    /** Cluster navigation states. */
    enum NavState { ACTIVE, REROUTING, ARRIVED, NO_GPS, NO_NETWORK, CLEAR }

    /**
     * Turn types the cluster can draw. The numbers are Mappls maneuver IDs, which this cluster uses as they are.
     * All read off videos of the RTR 310's display on 27 Dec 2026. Full table: docs/cluster_arrow_mapping.md.
     * Keep the same as iOS.
     */
    enum Maneuver {
        STRAIGHT("Straight", 7), SLIGHT_LEFT("Slight left", 2), SLIGHT_RIGHT("Slight right", 5),
        LEFT("Left", 0), RIGHT("Right", 3), SHARP_LEFT("Sharp left", 1), SHARP_RIGHT("Sharp right", 4),
        U_TURN_LEFT("U-turn left", 6), U_TURN_RIGHT("U-turn right", 41),
        KEEP_LEFT("Keep left", 15), KEEP_RIGHT("Keep right", 16),
        EXIT_LEFT("Exit left", 34), EXIT_RIGHT("Exit right", 9),
        MERGE_LEFT("Merge left", 10), MERGE_RIGHT("Merge right", 35),
        ROUNDABOUT_SHARP_LEFT("Roundabout, sharp left", 65), ROUNDABOUT_LEFT("Roundabout, left", 66),
        ROUNDABOUT_SLIGHT_LEFT("Roundabout, slight left", 67), ROUNDABOUT_STRAIGHT("Roundabout, straight", 68),
        ROUNDABOUT_SLIGHT_RIGHT("Roundabout, slight right", 69), ROUNDABOUT_RIGHT("Roundabout, right", 70),
        ROUNDABOUT_SHARP_RIGHT("Roundabout, sharp right", 71), ROUNDABOUT_EXIT("Leave the roundabout", 23),
        ARRIVED("Destination", 8),
        /** Drawn as an empty space, so the rider looks at the phone instead of following a wrong arrow. */
        UNKNOWN("Turn not recognised", 33);

        /** A number this cluster draws as an empty space. */
        static final int BLANK = 33;

        final String label;
        final int code;
        Maneuver(String label, int code) { this.label = label; this.code = code; }

        /** TVS Connect's text prefix once the turn is under 65 m away: 3 = left now, 4 = right now. */
        int nowPrefix() {
            switch (this) {
                case LEFT: case SLIGHT_LEFT: case SHARP_LEFT: case KEEP_LEFT: case EXIT_LEFT: case U_TURN_LEFT: return 3;
                case RIGHT: case SLIGHT_RIGHT: case SHARP_RIGHT: case KEEP_RIGHT: case EXIT_RIGHT: case U_TURN_RIGHT: return 4;
                default: return 0;
            }
        }
    }

    /**
     * 0x5A 0x4E, as TVS Connect builds it (BleNavigationSendData, BluetoothUtil.addChecksum):
     * [2-3] metres to turn, [4-5] minutes left, [6-8] metres left, [9] arrow, [10] string count, [11] status,
     * [12] unit (km), [13] alert, [14] prefix, [18] checksum, [19] 0xFF. The cluster ignores it without the checksum.
     */
    static byte[] navigationFrame(NavState state, Maneuver maneuver, int distanceMeters, int remainingMeters, int remainingMinutes) {
        byte[] f = new byte[20];
        f[0] = 0x5A;
        f[1] = 0x4E;
        if (state != NavState.CLEAR) {
            int d = clamp(distanceMeters, 0, 0xFFFF), t = clamp(remainingMinutes, 0, 0xFFFF), r = clamp(remainingMeters, 0, 0xFFFFFF);
            f[2] = (byte) (d >> 8); f[3] = (byte) d;
            f[4] = (byte) (t >> 8); f[5] = (byte) t;
            f[6] = (byte) (r >> 16); f[7] = (byte) (r >> 8); f[8] = (byte) r;
            f[9] = (byte) (state == NavState.REROUTING ? Maneuver.BLANK   // the old arrow may now be wrong
                    : state == NavState.ARRIVED ? Maneuver.ARRIVED.code : maneuver.code);
            f[10] = 2;                                                     // as captured
            f[11] = (byte) (state == NavState.ARRIVED ? 0x00 : 0xFF);
            f[13] = (byte) (state == NavState.NO_GPS || state == NavState.NO_NETWORK ? 1 : 0);
            if (state == NavState.NO_GPS) f[14] = 6;
            else if (state == NavState.ACTIVE) f[14] = (byte) (d >= 1000 ? 5 : d >= 65 ? 1 : maneuver.nowPrefix());
        }
        int sum = 0;
        for (int i = 0; i < 18; i++) sum += f[i] & 0xFF;
        f[18] = (byte) (0xFF - (sum & 0xFF));
        f[19] = (byte) 0xFF;
        return U399EncryptDecryptUtils.encryptData(f);
    }

    /** Sent once when navigation ends, as in the capture. */
    static byte[] navigationEndTextFrame() { return appFrame(0x5D, new byte[] {0x2D}); }

    // ---------------------------------------------------------------- bike -> phone

    static Map<String, String> decodeNotification(byte[] raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null || raw.length < 3 || raw[0] != 0x5A) return out;
        int id = raw[1] & 0xFF;
        if (id == 0x6B) { // music button, not masked
            out.put("musicCommand", Integer.toString(raw[2] & 0xFF));
            return out;
        }
        if (id == 0x71 || id == 0x72) { // start-up steps 1 to 5, then ready. Not masked, no ride data
            out.put(id == 0x71 ? "connectStep" : "connectReady", Integer.toString(raw[2] & 0xFF));
            return out;
        }
        byte[] f = unmask(raw);
        if (id == 0x54 && raw.length >= 10) {
            out.put("ackSlot", Integer.toString(f[2] & 0xFF));
            out.put("ackFrame", Integer.toString(u16(f, 5)));
            out.put("ackStatus", Integer.toString(f[7] & 0xFF));
            out.put("ackRequest", Integer.toString(f[8] & 0xFF));
            return out;
        }
        if (raw.length != 20 || (raw[19] & 0xFF) != 0xFF) return out;
        if (id == 0x7D) {
            String vin = new String(f, 2, 17, StandardCharsets.US_ASCII);
            if (vin.matches("[A-Z0-9]{17}")) out.put("vin", vin);
            return out;
        }
        if (!hasValidChecksum(f)) return out;
        switch (id) {
            case 0x10: decode10(f, out); break;
            case 0x11: decode11(f, out); break;
            case 0x12: decode12(f, out); break;
            case 0x16: decode16(f, out); break;
            case 0x18: decode18(f, out); break;
            case 0x5F: decode5F(f, out); break;
            default: break;
        }
        return out;
    }

    /** Byte 18 makes the plain bytes 0-18 add up to 0xFF. */
    static boolean hasValidChecksum(byte[] f) {
        int sum = 0;
        for (int i = 0; i <= 18; i++) sum += f[i] & 0xFF;
        return (sum & 0xFF) == 0xFF;
    }

    private static void decode10(byte[] f, Map<String, String> out) {
        int speed = u8(f, 2);
        put(out, "speedKph", speed);
        out.put("odometerKm", tenths((u8(f, 3) << 16) | u16(f, 4)));
        put(out, "fuelPercent", u8(f, 6));
        put(out, "averageSpeedKph", u8(f, 7));
        if (speed > 0 && u8(f, 8) != 0xA5) put(out, "mileageKmpl", u8(f, 8)); // 0xA5 = no reading yet
        put(out, "topSpeedKph", u8(f, 9));
        put(out, "throttlePercent", u8(f, 10));
        int code = u8(f, 11);
        put(out, "handlebarCode", code);
        out.put("ignitionOff", Boolean.toString((code & HANDLEBAR_IGNITION_OFF) != 0));
        // Standing still this is the bike's best 0-60. While moving it is a stopwatch that starts from rest.
        out.put(speed == 0 ? "zeroTo60Seconds" : "moveOffTimer", tenths(u8(f, 12)));
        if (u8(f, 13) > 0) put(out, "averageMileageKmpl", u8(f, 13));
        put(out, "engineRPM", u16(f, 16));
    }

    private static void decode11(byte[] f, Map<String, String> out) {
        out.put("sideStandSensorStatus", Boolean.toString((f[2] & 0x10) != 0));
        out.put("sideStandStatus", Boolean.toString((f[3] & 0x40) != 0));
        put(out, "vehicleState1Raw", u8(f, 3));
        out.put("clutchPulled", Boolean.toString((f[3] & 0x01) != 0)); // from TVS Connect, not seen in captures
        out.put("brakeOn", Boolean.toString((f[3] & 0x02) != 0));
        // TVS Connect does not use this bit. In captures it clears before every start, and setting it cuts the engine.
        out.put("engineStopSwitch", Boolean.toString((f[3] & 0x80) != 0));
        out.put("fuelSensorFault", Boolean.toString((f[2] & 0xEF) != 0)); // 0x10 is the side stand sensor
        out.put("serviceDue", Boolean.toString(u8(f, 4) != 0));
        put(out, "serviceReminderRaw", u8(f, 4));
        int gear = u8(f, 5);
        if (gear < 7) put(out, "gear", gear);
        else if (gear == 8) put(out, "gear", 0); // 7 and above 8 are not gears, so the last one stays
        put(out, "batteryVoltage", u8(f, 6));
        put(out, "softwareVersion", u8(f, 7));
        put(out, "milBlinkCode", u8(f, 8));
        put(out, "vehicleModelRaw", u8(f, 9));
        // 0x20 is the engine warning. It is normal with the engine off and clears once it runs.
        out.put("engineWarning", Boolean.toString(u8(f, 10) == 0x20));
        put(out, "turnSignalCode", u8(f, 12));
        put(out, "engineTemperatureC", Math.max(0, u8(f, 13) - 25));
        put(out, "warmUpCodeRaw", u8(f, 14)); // rises while the engine runs and falls after it stops; scale unknown
        put(out, "absBlinkCode", u8(f, 16));
        put(out, "rideModeCode", u8(f, 17) & 0x0F);
        put(out, "displayBrightness", (u8(f, 17) >> 4) * 10);
    }

    private static void decode12(byte[] f, Map<String, String> out) {
        put(out, "leanAngleDeg", f[2]);
        int range = u16(f, 3);
        out.put("cruisingRangeKm", range == 0xFFFF ? "" : Integer.toString(range));
        put(out, "wheelieAngleDeg", f[5]);
        put(out, "slowingCodeRaw", u8(f, 6)); // 12 steady, 11 when slowing down, 13 seen once when moving off
        put(out, "torqueNm", u8(f, 7));
        out.put("tripDistanceKm", tenths(u16(f, 8)));
        out.put("tripTime", String.format(Locale.US, "%d h %02d min", u8(f, 10), u8(f, 11)));
        put(out, "tripMileageKmpl", u8(f, 12));
        put(out, "bikeOverspeedLimitKph", u8(f, 15));
        boolean limitOn = (f[16] & 1) != 0;
        out.put("bikeOverspeedOn", Boolean.toString(limitOn));
        out.put("bikeSpeedLimit", limitOn ? Integer.toString(u8(f, 15)) : "Off");
        // Bytes 13-14 are trip fuel in the APK. Real frames count in 0.1 l steps from an unknown start value,
        // so the fuel used is worked out from trip distance and mileage instead.
        if (u8(f, 12) > 0) out.put("tripFuelL", String.format(Locale.US, "%.1f", u16(f, 8) / 10.0 / u8(f, 12)));
    }

    private static void decode16(byte[] f, Map<String, String> out) {
        out.put("lapTime", lap(f, 2));
        put(out, "lapNumber", u8(f, 5));
        out.put("bestLapTime", lap(f, 6));
        put(out, "bestLapNumber", u8(f, 9));
        put(out, "lapTrigger", u8(f, 10));
    }

    /** Engine data that TVS Connect can read. The RTR 310 captures do not contain this frame. */
    private static void decode18(byte[] f, Map<String, String> out) {
        put(out, "engineLoadPercent", u8(f, 2));
        put(out, "accumulatedInjectionRaw", u16(f, 3));
        put(out, "manifoldPressureKpa", u8(f, 5));
        put(out, "barometricPressureKpa", u8(f, 6));
        put(out, "intakeAirTemperatureC", u8(f, 7));
        put(out, "engineTemperatureC", Math.max(0, u8(f, 8) - 25));
        put(out, "injectionTimeRaw", u16(f, 9));
        out.put("batteryVoltage", tenths(u8(f, 11)));
        put(out, "engineRunSeconds", u16(f, 12));
        put(out, "distanceSinceStart", u16(f, 14));
        put(out, "injectionVolumeRaw", u16(f, 16));
    }

    private static void decode5F(byte[] f, Map<String, String> out) {
        String side = (f[12] & 0x20) != 0 ? "rear" : "front";
        int pressure = ((f[12] & 0x0F) << 8) | u8(f, 13);
        boolean hasSensor = pressure > 0;
        for (int i = 4; i <= 9 && !hasSensor; i++) hasSensor = f[i] != 0;
        if (!hasSensor) return; // the bike sends empty frames when no sensor is fitted
        out.put(side + "TyrePsi", tenths(pressure));
        put(out, side + "TyreTempC", u8(f, 11) - 40);
        out.put(side + "TyreBatteryV", tenths(u8(f, 10)));
        out.put(side + "TyreSensorId", hex(f, 4, 10).replace(' ', ':'));
    }

    private static String lap(byte[] f, int at) {
        return String.format(Locale.US, "%02d:%02d:%02d", u8(f, at), u8(f, at + 1), u8(f, at + 2));
    }

    // ---------------------------------------------------------------- helpers

    static byte[] unmask(byte[] raw) { return U399EncryptDecryptUtils.decryptData(raw); }
    static String hex(byte[] bytes) { return hex(bytes, 0, bytes.length); }

    static String hex(byte[] bytes, int start, int end) {
        StringBuilder result = new StringBuilder();
        for (int i = start; i < end; i++) {
            if (i > start) result.append(' ');
            result.append(String.format(Locale.US, "%02X", bytes[i] & 0xFF));
        }
        return result.toString();
    }

    /** The cluster shows ASCII only. Accents are removed; anything else becomes a space. */
    static byte[] ascii(String text, int maxBytes) {
        String plain = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < plain.length() && clean.length() < maxBytes; i++) {
            char c = plain.charAt(i);
            clean.append(c >= 0x20 && c <= 0x7E ? c : ' ');
        }
        return clean.toString().getBytes(StandardCharsets.US_ASCII);
    }

    /** True when at least one letter or digit survives the ASCII conversion. */
    static boolean isReadable(String text) {
        for (byte b : ascii(text, 17)) if (Character.isLetterOrDigit(b)) return true;
        return false;
    }

    private static int u8(byte[] f, int i) { return f[i] & 0xFF; }
    private static int u16(byte[] f, int i) { return ((f[i] & 0xFF) << 8) | (f[i + 1] & 0xFF); }
    private static String tenths(int value) { return String.format(Locale.US, "%.1f", value / 10.0); }
    private static void put(Map<String, String> out, String key, int value) { out.put(key, Integer.toString(value)); }
    static int clamp(int value, int min, int max) { return Math.max(min, Math.min(max, value)); }
}
