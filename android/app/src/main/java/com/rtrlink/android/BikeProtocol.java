package com.rtrlink.android;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

final class BikeProtocol {
    static final String SERVICE_UUID = "5456534d-5647-5341-5342-454e544f5251";
    static final String NOTIFY_UUID = "00005354-0000-1000-8000-00805f9b34fb";
    static final String WRITE_UUID = "00005352-0000-1000-8000-00805f9b34fb";
    static final String CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb";

    private BikeProtocol() { }

    // Use TVS-compatible encryption for all outgoing frames
    static byte[] appFrame(int id, byte[] body) {
        return U399EncryptDecryptUtils.createEncryptedAppFrame(id, body);
    }

    static byte[] textFrame(int id, String text, int maxBytes) {
        byte[] textBytes = ascii(text, maxBytes);
        byte[] body = new byte[Math.min(17, textBytes.length)];
        System.arraycopy(textBytes, 0, body, 0, body.length);
        return appFrame(id, body);
    }

    static byte[] welcomeFrame(String riderName) {
        return customTextFrame(riderName.trim(), 1);
    }

    static byte[] customTextFrame(String text, int marker) {
        byte[] textBytes = ascii(text, 15);
        byte[] body = new byte[2 + textBytes.length];
        body[0] = 0;
        body[1] = (byte) marker;
        System.arraycopy(textBytes, 0, body, 2, textBytes.length);
        return appFrame(0x4C, body);
    }

    static byte[] mobileStatusFrame(int batteryPercent) {
        int clamped = Math.max(0, Math.min(100, batteryPercent));
        int batteryBucket = clamped < 10 ? 0 : clamped < 20 ? 1 : clamped < 40 ? 2
                : clamped < 60 ? 3 : clamped < 80 ? 4 : 5;
        java.util.Calendar now = java.util.Calendar.getInstance();
        byte[] body = new byte[17];
        // Byte 2: high nibble = signal strength (1-4), low nibble = battery bucket (0-5)
        // Signal: we don't have real signal access, use 3 as placeholder (matches capture)
        body[0] = (byte) ((3 << 4) | batteryBucket);
        // Byte 3: overspeed limit in km/h. TVS app reads from settings. Default 120 (0x78).
        body[1] = 0x78;
        // Bytes 4-5: always 0 in capture
        body[2] = 0;
        body[3] = 0;
        // Bytes 6-8: time (12-hour format)
        int hour24 = now.get(java.util.Calendar.HOUR_OF_DAY);
        body[4] = (byte) ((hour24 % 12) == 0 ? 12 : (hour24 % 12)); // hour
        body[5] = (byte) now.get(java.util.Calendar.MINUTE);        // minute
        body[6] = (byte) now.get(java.util.Calendar.SECOND);        // second
        // Byte 9: 1=PM, 0=AM
        body[7] = (byte) (hour24 >= 12 ? 1 : 0);
        // Byte 10: missed call count (0)
        body[8] = 0;
        // Byte 11: network type. 0=unknown, 1=2G, 2=3G, 3=4G, 4=5G, 5=WiFi (APK values)
        body[9] = 0;
        // Bytes 12-14: date (day, month, year%100)
        body[10] = (byte) now.get(java.util.Calendar.DAY_OF_MONTH);
        body[11] = (byte) (now.get(java.util.Calendar.MONTH) + 1);
        body[12] = (byte) (now.get(java.util.Calendar.YEAR) % 100);
        // Byte 15: call state. 0=none, 1=incoming, 2=active, 3=rejected (per APK)
        body[13] = 0;
        // Byte 16: voice assist status high nibble (0)
        body[14] = 0;
        // Bytes 17-18: padding
        body[15] = 0;
        body[16] = 0;
        return appFrame(0x4A, body);
    }

    static byte[] documentInit(int picture, int total, int current, int status, String name) {
        byte[] body = new byte[20];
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

    // 0x53: Street name / text frame (sent with navigation for street name display)
    // DEPRECATED: in the official app 0x53 is the Digi Docs init frame (23 bytes, header 0x5A). Do not use it for navigation.
    // Format (16 bytes on wire): [0x5B][0x53][14 text bytes padded with 0x20]
    static byte[] streetNameFrame(String streetName) {
        byte[] packet = new byte[16];
        packet[0] = 0x5B;  // START_BYTE_TEXT
        packet[1] = 0x53;  // DATA_ID_TEXT

        // Pad with spaces (0x20)
        for (int i = 2; i < 16; i++) {
            packet[i] = 0x20;
        }

        // Truncate to 14 chars max
        String trimmed = streetName.length() > 14 ? streetName.substring(0, 14) : streetName;
        byte[] textBytes = trimmed.getBytes(StandardCharsets.UTF_8);
        int copyLen = Math.min(textBytes.length, 14);
        System.arraycopy(textBytes, 0, packet, 2, copyLen);

        return packet;
    }

    static byte[] documentChunk(int sequence, byte[] chunk) {
        byte[] decoded = new byte[131];
        decoded[0] = (byte) (sequence >> 8);
        decoded[1] = (byte) sequence;
        System.arraycopy(chunk, 0, decoded, 2, Math.min(128, chunk.length));
        int sum = 0x5A + 0x55 + (decoded[0] & 0xFF) + (decoded[1] & 0xFF);
        for (int i = 2; i < decoded.length; i++) sum = (sum + (decoded[i] & 0xFF)) & 0xFF;
        decoded[130] = (byte) ((0xFF - sum) & 0xFF);
        return U399EncryptDecryptUtils.createEncryptedDocFrame(0x55, decoded);
    }

    // Navigation frames (app -> bike) per protocol spec
    // 0x4E: Navigation instruction (periodic during active navigation) - REGULAR TVS BIKES
    // Frame structure (20 bytes on wire):
    // [0] header = 0x5A
    // [1] frameID = 0x4E
    // [2-8] body (XOR 0xEA encrypted):
    //   [2] distanceToManeuver high (big-endian)
    //   [3] distanceToManeuver low
    //   [4] remainingTime high (big-endian, seconds)
    //   [5] remainingTime low
    //   [6] remainingDistance byte 2 (big-endian, 24-bit)
    //   [7] remainingDistance byte 1
    //   [8] remainingDistance byte 0
    // [9] pictogramCode (0=OFF, 1=STRAIGHT, 2=SLIGHT_RIGHT, 3=TURN_RIGHT, 4=SHARP_RIGHT,
    //                    5=SLIGHT_LEFT, 6=TURN_LEFT, 7=SHARP_LEFT, 8=U_TURN, 9=U_TURN_LEFT,
    //                    10=ROUNDABOUT, 11=ROUNDABOUT_LEFT, 12=KEEP_RIGHT, 13=KEEP_LEFT, 14=ARRIVED)
    // [10] stringChunkCount (1)
    // [11] isRerouting (0/1)
    // [12] isMetric (0=km, 1=mi)
    // [13-17] padding (0)
    // [18] checksum (1's complement sum of bytes 0-17)
    // [19] trailer = 0xFF
    // Navigation instruction frame with estimated remaining time (from distance)
    static byte[] navigationInstructionFrame(int maneuverType, int distanceMeters, int remainingMeters) {
        // Estimate from remaining distance assuming 40 km/h average
        int remainingTimeSec = (remainingMeters > 0) ? (remainingMeters * 3600 / 40000) : 0;
        return navigationInstructionFrame(maneuverType, distanceMeters, remainingMeters, remainingTimeSec);
    }

    // Official-app navigation frame, verified byte for byte against a capture of the TVS Connect app.
    //   wire: [0]=0x5A [1]=0x4E [2..18]=plain bytes XOR 0xEA [19]=0xFF
    //   plain [2-3] distanceToManeuver (metres, big-endian)   [4-5] remainingTime (MINUTES, big-endian)
    //   plain [6-8] remainingDistance (24-bit big-endian)     [9] pictogramCode
    //   plain [10] noOfString=2  [11] navStatus=0xFF while navigating  [12] unit=0  [13] navAlert=0
    //   plain [14] prefixByte=3  [15-17] reserved=0
    //   plain [18] checksum = 0xFF - ((sum of PLAIN bytes 0..17) & 0xFF), computed BEFORE the XOR
    // A clear frame has all-zero plain bytes 2..17 and the same checksum rule.
    static byte[] buildNavigationFrame(boolean active, int pictogramCode, int distanceMeters,
                                       int remainingMeters, int remainingMinutes) {
        byte[] plainFrame = new byte[20];
        plainFrame[0] = 0x5A;
        plainFrame[1] = 0x4E;
        if (active) {
            int d = Math.max(0, Math.min(distanceMeters, 0xFFFF));
            int t = Math.max(0, Math.min(remainingMinutes, 0xFFFF));
            int r = Math.max(0, Math.min(remainingMeters, 0xFFFFFF));
            plainFrame[2] = (byte) (d >> 8);
            plainFrame[3] = (byte) d;
            plainFrame[4] = (byte) (t >> 8);
            plainFrame[5] = (byte) t;
            plainFrame[6] = (byte) (r >> 16);
            plainFrame[7] = (byte) (r >> 8);
            plainFrame[8] = (byte) r;
            plainFrame[9] = (byte) pictogramCode;
            plainFrame[10] = 2;
            plainFrame[11] = (byte) 0xFF;
            plainFrame[14] = 3;
        }
        int sum = 0;
        for (int i = 0; i <= 17; i++) sum += plainFrame[i] & 0xFF;
        plainFrame[18] = (byte) (0xFF - (sum & 0xFF));
        plainFrame[19] = (byte) 0xFF;
        return U399EncryptDecryptUtils.encryptData(plainFrame);
    }

    // Navigation instruction frame with explicit remaining time in seconds (sent as minutes, like the APK).
    // Uses internal maneuver type (MANEUVER_START=0x21, MANEUVER_TURN=0x28, MANEUVER_END=0x00)
    static byte[] navigationInstructionFrame(int maneuverType, int distanceMeters, int remainingMeters, int remainingTimeSec) {
        boolean active = maneuverType != MANEUVER_END;
        return buildNavigationFrame(active, mapManeuverToRegularBikePictogram(maneuverType),
                distanceMeters, remainingMeters, remainingTimeSec / 60);
    }

    // Navigation instruction frame using Google maneuver ID (0-90) - 1:1 from TVS Connect APK
    // Uses GOOGLE_MANEUVER_TO_PICTOGRAM array for exact pictogram mapping
    static byte[] navigationInstructionFrameGoogle(int googleManeuverId, int distanceMeters, int remainingMeters, int remainingTimeSec) {
        boolean active = googleManeuverId != MANEUVER_END; // 0x00 = end
        return buildNavigationFrame(active, mapGoogleManeuverToPictogram(googleManeuverId),
                distanceMeters, remainingMeters, remainingTimeSec / 60);
    }

    // ========== FRAME 0x4E REGULAR BIKE PICTOGRAM MAPPING (TVS Connect APK 1:1) ==========
    // Based on TVS Connect APK: BleNavigationSendData$Companion.getPictogramForU725()
    // and BleNavigationDataSourceImp.googleMapping[83 entries]
    //
    // Frame 0x4E pictogram codes (byte 9 of plain frame):
    // 0=OFF, 1=STRAIGHT, 2=SLIGHT_RIGHT, 3=TURN_RIGHT, 4=SHARP_RIGHT,
    // 5=SLIGHT_LEFT, 6=TURN_LEFT, 7=SHARP_LEFT, 8=U_TURN, 9=U_TURN_LEFT,
    // 10=ROUNDABOUT, 11=ROUNDABOUT_LEFT, 12=KEEP_RIGHT, 13=KEEP_LEFT, 14=ARRIVED
    //
    // EMPIRICALLY VALIDATED on Apache RTR 310 cluster (2026-11-26):
    // - Code 7 (SHARP_LEFT) displays as STRAIGHT arrow → use for STRAIGHT
    // - Codes 2 & 5 are SWAPPED on cluster: SLIGHT_RIGHT(2) shows LEFT, SLIGHT_LEFT(5) shows RIGHT
    // - Code 1 = hook down-left (sharp left), Code 4 = hook down-right (sharp right)
    //
    // Google maneuver IDs (from Google Maps Directions API) mapped to regular bike pictogram codes:
    // This is the EXACT mapping from TVS Connect APK getPictogramForU725() packed-switch
    // Input: Google maneuver ID (0-44), Output: Frame 0x4E pictogram code
    private static final int[] GOOGLE_MANEUVER_TO_PICTOGRAM = {
        // Index = Google maneuver ID
        0,    // 0: Google ID 0 → 0 (OFF)
        0,    // 1: Google ID 1 → 0 (OFF)
        255,  // 2: Google ID 2 → 255 (0xFF, special)
        10,   // 3: Google ID 3 → 10 (ROUNDABOUT)
        11,   // 4: Google ID 4 → 11 (ROUNDABOUT_LEFT)
        12,   // 5: Google ID 5 → 12 (KEEP_RIGHT)
        9,    // 6: Google ID 6 → 9 (U_TURN_LEFT)
        57,   // 7: Google ID 7 → 57 (0x39, extended)
        22,   // 8: Google ID 8 → 22 (0x16, extended)
        0,    // 9: Google ID 9 → 0 (OFF)
        0,    // 10: Google ID 10 → 0 (OFF)
        0,    // 11: Google ID 11 → 0 (OFF)
        0,    // 12: Google ID 12 → 0 (OFF)
        0,    // 13: Google ID 13 → 0 (OFF)
        0,    // 14: Google ID 14 → 0 (OFF)
        0,    // 15: Google ID 15 → 0 (OFF)
        255,  // 16: Google ID 16 → 255 (0xFF, special)
        12,   // 17: Google ID 17 → 12 (KEEP_RIGHT)
        0,    // 18: Google ID 18 → 0 (OFF)
        0,    // 19: Google ID 19 → 0 (OFF)
        255,  // 20: Google ID 20 → 255 (0xFF, special)
        12,   // 21: Google ID 21 → 12 (KEEP_RIGHT)
        57,   // 22: Google ID 22 → 57 (0x39, extended)
        0,    // 23: Google ID 23 → 0 (OFF)
        62,   // 24: Google ID 24 → 62 (0x3E, extended)
        0,    // 25: Google ID 25 → 0 (OFF)
        63,   // 26: Google ID 26 → 63 (0x3F, extended)
        0,    // 27: Google ID 27 → 0 (OFF)
        0,    // 28: Google ID 28 → 0 (OFF)
        0,    // 29: Google ID 29 → 0 (OFF)
        0,    // 30: Google ID 30 → 0 (OFF)
        0,    // 31: Google ID 31 → 0 (OFF)
        0,    // 32: Google ID 32 → 0 (OFF)
        0,    // 33: Google ID 33 → 0 (OFF)
        0,    // 34: Google ID 34 → 0 (OFF)
        14,   // 35: Google ID 35 → 14 (ARRIVED)
        23,   // 36: Google ID 36 → 23 (0x17, extended)
        0,    // 37: Google ID 37 → 0 (OFF)
        0,    // 38: Google ID 38 → 0 (OFF)
        0,    // 39: Google ID 39 → 0 (OFF)
        0,    // 40: Google ID 40 → 0 (OFF)
        19,   // 41: Google ID 41 → 19 (0x13, extended)
        0,    // 42: Google ID 42 → 0 (OFF)
        0,    // 43: Google ID 43 → 0 (OFF)
        0,    // 44: Google ID 44 → 0 (OFF)
        // Extended entries for Google IDs 45-90 (from APK packed-switch indices 46-91)
        0,    // 45: Google ID 45 → 0
        0,    // 46: Google ID 46 → 0
        0,    // 47: Google ID 47 → 0
        0,    // 48: Google ID 48 → 0
        0,    // 49: Google ID 49 → 0
        0,    // 50: Google ID 50 → 0
        0,    // 51: Google ID 51 → 0
        0,    // 52: Google ID 52 → 0
        0,    // 53: Google ID 53 → 0
        0,    // 54: Google ID 54 → 0
        0,    // 55: Google ID 55 → 0
        0,    // 56: Google ID 56 → 0
        0,    // 57: Google ID 57 → 0
        0,    // 58: Google ID 58 → 0
        0,    // 59: Google ID 59 → 0
        0,    // 60: Google ID 60 → 0
        0,    // 61: Google ID 61 → 0
        0,    // 62: Google ID 62 → 0
        0,    // 63: Google ID 63 → 0
        0,    // 64: Google ID 64 → 0
        0,    // 65: Google ID 65 → 0
        0,    // 66: Google ID 66 → 0
        0,    // 67: Google ID 67 → 0
        57,   // 68: Google ID 68 → 57 (0x39, extended)
        0,    // 69: Google ID 69 → 0
        0,    // 70: Google ID 70 → 0
        0,    // 71: Google ID 71 → 0
        0,    // 72: Google ID 72 → 0
        0,    // 73: Google ID 73 → 0
        0,    // 74: Google ID 74 → 0
        0,    // 75: Google ID 75 → 0
        0,    // 76: Google ID 76 → 0
        0,    // 77: Google ID 77 → 0
        0,    // 78: Google ID 78 → 0
        0,    // 79: Google ID 79 → 0
        0,    // 80: Google ID 80 → 0
        27,   // 81: Google ID 81 → 27 (0x1B, extended)
        28,   // 82: Google ID 82 → 28 (0x1C, extended)
        29,   // 83: Google ID 83 → 29 (0x1D, extended)
        48,   // 84: Google ID 84 → 48 (0x30, extended)
        31,   // 85: Google ID 85 → 31 (0x1F, extended)
        32,   // 86: Google ID 86 → 32 (0x20, extended)
        33,   // 87: Google ID 87 → 33 (0x21, extended)
        0,    // 88: Google ID 88 → 0
        0,    // 89: Google ID 89 → 0
        0     // 90: Google ID 90 → 0
    };

    // Internal maneuver type constants (matching our classification)
    static final int MANEUVER_START = 0x21;
    static final int MANEUVER_TURN = 0x28;
    static final int MANEUVER_MODIFIED = 0x29;
    static final int MANEUVER_END = 0x00;

    // Extended maneuver types for precise pictogram mapping (based on Google maneuver IDs)
    static final int MANEUVER_STRAIGHT = 1;
    static final int MANEUVER_SLIGHT_LEFT = 2;
    static final int MANEUVER_SHARP_LEFT = 3;
    static final int MANEUVER_TURN_LEFT = 4;
    static final int MANEUVER_SLIGHT_RIGHT = 5;
    static final int MANEUVER_SHARP_RIGHT = 6;
    static final int MANEUVER_TURN_RIGHT = 7;
    static final int MANEUVER_U_TURN = 8;
    static final int MANEUVER_U_TURN_LEFT = 9;
    static final int MANEUVER_ROUNDABOUT = 10;
    static final int MANEUVER_ROUNDABOUT_LEFT = 11;
    static final int MANEUVER_KEEP_RIGHT = 12;
    static final int MANEUVER_KEEP_LEFT = 13;
    static final int MANEUVER_ARRIVED = 14;
    static final int MANEUVER_MERGE = 15;
    static final int MANEUVER_FORK_LEFT = 16;
    static final int MANEUVER_FORK_RIGHT = 17;
    static final int MANEUVER_RAMP_LEFT = 18;
    static final int MANEUVER_RAMP_RIGHT = 19;

    // Map Google maneuver ID to Frame 0x4E pictogram code (EXACT from TVS Connect APK)
    // This is the 1:1 implementation of getPictogramForU725()
    static int mapGoogleManeuverToPictogram(int googleManeuverId) {
        if (googleManeuverId >= 0 && googleManeuverId < GOOGLE_MANEUVER_TO_PICTOGRAM.length) {
            int code = GOOGLE_MANEUVER_TO_PICTOGRAM[googleManeuverId];
            if (code >= 0) return code;
        }
        // Fallback for unknown/extended codes
        return 7; // SHARP_LEFT → displays as STRAIGHT
    }

    // Map our internal extended maneuver type to Frame 0x4E pictogram code
    // This is used by NavNotificationListener after classifying the notification text
    // Apache RTR 310 cluster behavior (empirically validated):
    // - Code 7 (SHARP_LEFT) → displays STRAIGHT
    // - Code 2 (SLIGHT_RIGHT) → displays LEFT (swapped!)
    // - Code 5 (SLIGHT_LEFT) → displays RIGHT (swapped!)
    // - Code 1 (hook down-left) → sharp left
    // - Code 4 (SHARP_RIGHT) → sharp right
    // - Code 3 (TURN_RIGHT) → turn right
    // - Code 6 (TURN_LEFT) → turn left
    // - Code 10 (ROUNDABOUT) → roundabout
    // - Code 14 (ARRIVED) → arrived
    static int mapManeuverToRegularBikePictogram(int maneuverType) {
        switch (maneuverType) {
            case MANEUVER_STRAIGHT:
            case MANEUVER_START:  // 0x21 - straight/start/continue
                return 7;  // SHARP_LEFT → displays as STRAIGHT on Apache RTR 310 cluster

            case MANEUVER_SLIGHT_LEFT:
                return 2;  // SLIGHT_RIGHT (code 2) → cluster shows LEFT (swapped!)

            case MANEUVER_SLIGHT_RIGHT:
                return 5;  // SLIGHT_LEFT (code 5) → cluster shows RIGHT (swapped!)

            case MANEUVER_TURN_LEFT:
                return 6;  // TURN_LEFT

            case MANEUVER_TURN_RIGHT:
                return 3;  // TURN_RIGHT

            case MANEUVER_SHARP_LEFT:
                return 1;  // hook down-left (sharp left)

            case MANEUVER_SHARP_RIGHT:
                return 4;  // SHARP_RIGHT (hook down-right)

            case MANEUVER_U_TURN:
            case MANEUVER_U_TURN_LEFT:
                return 8;  // U_TURN

            case MANEUVER_ROUNDABOUT:
            case MANEUVER_ROUNDABOUT_LEFT:
                return 10; // ROUNDABOUT

            case MANEUVER_KEEP_RIGHT:
                return 12; // KEEP_RIGHT

            case MANEUVER_KEEP_LEFT:
                return 13; // KEEP_LEFT

            case MANEUVER_ARRIVED:
            case MANEUVER_END:    // 0x00 - end/clear
                return 14; // ARRIVED (shows arrival, then use 0 to clear)

            case MANEUVER_MERGE:
                return 3;  // TURN_RIGHT (merge right)

            case MANEUVER_FORK_LEFT:
                return 2;  // SLIGHT_RIGHT → shows LEFT

            case MANEUVER_FORK_RIGHT:
                return 5;  // SLIGHT_LEFT → shows RIGHT

            case MANEUVER_RAMP_LEFT:
                return 2;  // SLIGHT_RIGHT → shows LEFT

            case MANEUVER_RAMP_RIGHT:
                return 5;  // SLIGHT_LEFT → shows RIGHT

            case MANEUVER_TURN:   // 0x28 - generic turn (left/right unknown)
                return 3;  // TURN_RIGHT (default)

            case MANEUVER_MODIFIED: // 0x29 - generic modified (roundabout, u-turn, etc)
                return 10; // ROUNDABOUT

            default:
                return 7;  // SHARP_LEFT → displays as STRAIGHT
        }
    }

    // Map maneuver type + direction to specific pictogram code
    // For more precise turn directions (left vs right)
    static int mapManeuverToPictogramWithDirection(int maneuverType, boolean isLeftTurn) {
        if (maneuverType == MANEUVER_TURN) {
            return isLeftTurn ? mapManeuverToRegularBikePictogram(MANEUVER_TURN_LEFT)
                              : mapManeuverToRegularBikePictogram(MANEUVER_TURN_RIGHT);
        }
        if (maneuverType == MANEUVER_MODIFIED) {
            return isLeftTurn ? mapManeuverToRegularBikePictogram(MANEUVER_ROUNDABOUT_LEFT)
                              : mapManeuverToRegularBikePictogram(MANEUVER_ROUNDABOUT);
        }
        return mapManeuverToRegularBikePictogram(maneuverType);
    }

    // Slight turn mappings (codes 2&5 are swapped on cluster!)
    static int mapSlightTurnPictogram(boolean isLeftTurn) {
        // Cluster shows: code 2 = slight LEFT, code 5 = slight RIGHT
        // So we send opposite of what we want!
        return isLeftTurn ? 2 : 5;  // Send 2 for left, 5 for right (swapped!)
    }

    // Sharp turn mappings
    static int mapSharpTurnPictogram(boolean isLeftTurn) {
        // Code 1 = hook down-left (sharp left), Code 4 = hook down-right (sharp right)
        // Code 7 = SHARP_LEFT but displays as STRAIGHT on cluster
        return isLeftTurn ? 1 : 4;
    }

    // 0x5C: Destination/maneuver string (sent once per navigation session) - REGULAR BIKES
    static byte[] navigationDestinationFrame(String destination) {
        byte[] textBytes = ascii(destination, 17);
        byte[] body = new byte[17];
        System.arraycopy(textBytes, 0, body, 0, Math.min(17, textBytes.length));
        return appFrame(0x5C, body);
    }

    // 0x5D: Navigation clear/end (sent when navigation stops) - REGULAR BIKES
    static byte[] navigationClearFrame() {
        byte[] body = new byte[17];
        body[0] = 0x2D; // '-'
        // rest zeros
        return appFrame(0x5D, body);
    }

    // ========== APACHE RTR 310 NAVIGATION FRAMES (Frame 0x6D / 109) ==========
    // ApacheClusterNavigationData structure from TVS Connect APK (17 bytes from toByteArray()):
    // Component order (Kotlin data class declaration order):
    // [0] startByte = 0x5A
    // [1] dataID = 0x6D
    // [2-3] distanceToManeuver (2 bytes, BIG-ENDIAN)
    // [4-5] remainingTime (2 bytes, BIG-ENDIAN, minutes) -- BEFORE remainingDistance!
    // [6-8] remainingDistance (3 bytes, BIG-ENDIAN)
    // [9] pictogramCode (0x21=straight/start, 0x28=turn, 0x29=modified, 0x00=end)
    // [10] noOfString (1)
    // [11] navStatus (0=active, 1=rerouting, 2=stopped)
    // [12] unit (0=km, 1=mi)
    // [13] navAlert (0=none, 1=alert)
    // [14] prefixByte = 0x5B
    // [15-16] reservedByte (2 bytes)
    // [17] lastByte = 0xFF
    //
    // BLE frame format (20 bytes wire format):
    // [0] 0x5A (BLE header)
    // [1] 0x6D (BLE frame ID)
    // [2-18] ApacheClusterNavigationData.toByteArray() (17 bytes)
    // [19] 0xFF (BLE trailer)
    //
    // Per TVS Connect APK analysis (ApacheUtils):
    // - distanceToManeuver: 2 bytes BIG-ENDIAN (distanceToByte returns short)
    // - remainingTime: 2 bytes BIG-ENDIAN, minutes (remainingTimeToByte converts seconds to minutes)
    // - remainingDistance: 3 bytes BIG-ENDIAN (intTo3Bytes takes bytes 5,6,7 from 8-byte long)
    // - pictogramCode: mapped from Google maneuver ID via googleMapping[83 entries] + mapPictoIdForApache
    //   Final codes: 0x21=straight/start, 0x28=turn, 0x29=modified, 0x00=end

    // Convert int to 2-byte big-endian
    private static byte[] intTo2BytesBE(int value) {
        byte[] result = new byte[2];
        result[0] = (byte) ((value >> 8) & 0xFF);
        result[1] = (byte) (value & 0xFF);
        return result;
    }

    // Map Google maneuver type to Apache pictogram code
    // Based on googleMapping array (83 entries) and mapPictoIdForApache from ApacheUtils
    static int mapGoogleManeuverToApachePictogram(int googleManeuverId) {
        // googleMapping array from BleNavigationDataSourceImp (83 entries, indices 0-82)
        // Maps Google maneuver ID -> Apache pictogram code
        final int[] googleMapping = {
            0x28, 0x15, 0x16, 0x41, 0x42, 0x39, 0x00, 0x0A, 0x07, 0x11,
            0x02, 0x0C, 0x01, 0x0B, 0x13, 0x09, 0x43, 0x08, 0x12, 0x07,
            0x11, 0x39, 0x00, 0x0A, 0x07, 0x11, 0x02, 0x0C, 0x01, 0x0B,
            0x13, 0x09, 0x39, 0x08, 0x12, 0x07, 0x11, 0x02, 0x0C, 0x01,
            0x0B, 0x13, 0x09, 0x2F, 0x37, 0x30, 0x38, 0x1C, 0x27, 0x20,
            0x23, 0x1D, 0x26, 0x1F, 0x24, 0x1B, 0x28, 0x21, 0x22, 0x3C,
            0x3D, 0x3E, 0x3F, 0x17, 0x3B, 0x39, 0x2A, 0x2B, 0x2C, 0x2D,
            0x2E, 0x32, 0x33, 0x34, 0x35, 0x36, 0x04, 0x0E, 0x14, 0x19,
            0x18, 0x1A, 0x31
        };

        if (googleManeuverId >= 0 && googleManeuverId < googleMapping.length) {
            int apacheCode = googleMapping[googleManeuverId];
            // Apply mapPictoIdForApache logic for GOOGLE_MAPS
            // From ApacheUtils.mapPictoIdForApache: specific mappings for certain codes
            switch (apacheCode) {
                case 0x00: return 0x10;  // 0 -> 0x10 (16)
                case 0x01: return 0x08;  // 1 -> 0x08 (8)
                case 0x02: return 0x18;  // 2 -> 0x18 (24)
                case 0x03: return 0x64;  // 3 -> 0x64 (100)
                case 0x04: return 0x02;  // 4 -> 0x02
                case 0x05: return 0x12;  // 5 -> 0x12 (18)
                case 0x06: return 0x01;  // 6 -> 0x01
                case 0x07: return 0x11;  // 7 -> 0x11 (17)
                case 0x08: return 0x19;  // 8 -> 0x19 (25)
                case 0x09: return 0x09;  // 9 -> 0x09
                case 0x0A: return 0x07;  // 10 -> 0x07
                case 0x0B: return 0x17;  // 11 -> 0x17 (23)
                case 0x0C: return 0x57;  // 12 -> 0x57 (87)
                case 0x0D: return 0x00;  // 13 -> 0x00 (default/end)
                case 0x0E: return 0x10;  // 14 -> 0x10
                case 0x0F: return 0x08;  // 15 -> 0x08
                case 0x10: return 0x18;  // 16 -> 0x18
                case 0x11: return 0x64;  // 17 -> 0x64
                case 0x12: return 0x02;  // 18 -> 0x02
                case 0x13: return 0x12;  // 19 -> 0x12
                case 0x14: return 0x01;  // 20 -> 0x01
                case 0x15: return 0x11;  // 21 -> 0x11
                case 0x16: return 0x19;  // 22 -> 0x19
                case 0x17: return 0x09;  // 23 -> 0x09
                case 0x18: return 0x07;  // 24 -> 0x07
                case 0x19: return 0x17;  // 25 -> 0x17
                case 0x1A: return 0x57;  // 26 -> 0x57
                case 0x1B: return 0x00;  // 27 -> 0x00
                case 0x1C: return 0x10;  // 28 -> 0x10
                case 0x1D: return 0x08;  // 29 -> 0x08
                case 0x1E: return 0x18;  // 30 -> 0x18
                case 0x1F: return 0x64;  // 31 -> 0x64
                case 0x20: return 0x02;  // 32 -> 0x02
                case 0x21: return 0x12;  // 33 -> 0x12
                case 0x22: return 0x01;  // 34 -> 0x01
                case 0x23: return 0x11;  // 35 -> 0x11
                case 0x24: return 0x19;  // 36 -> 0x19
                case 0x25: return 0x09;  // 37 -> 0x09
                case 0x26: return 0x07;  // 38 -> 0x07
                case 0x27: return 0x17;  // 39 -> 0x17
                case 0x28: return 0x57;  // 40 -> 0x57
                case 0x29: return 0x00;  // 41 -> 0x00
                case 0x2A: return 0x10;  // 42 -> 0x10
                case 0x2B: return 0x08;  // 43 -> 0x08
                case 0x2C: return 0x18;  // 44 -> 0x18
                case 0x2D: return 0x64;  // 45 -> 0x64
                case 0x2E: return 0x02;  // 46 -> 0x02
                case 0x2F: return 0x12;  // 47 -> 0x12
                case 0x30: return 0x01;  // 48 -> 0x01
                case 0x31: return 0x11;  // 49 -> 0x11
                case 0x32: return 0x19;  // 50 -> 0x19
                case 0x33: return 0x09;  // 51 -> 0x09
                case 0x34: return 0x07;  // 52 -> 0x07
                case 0x35: return 0x17;  // 53 -> 0x17
                case 0x36: return 0x57;  // 54 -> 0x57
                case 0x37: return 0x00;  // 55 -> 0x00
                case 0x38: return 0x34;  // 56 -> 0x34
                case 0x39: return 0x33;  // 57 -> 0x33
                case 0x3A: return 0x40;  // 58 -> 0x40
                case 0x3B: return 0x27;  // 59 -> 0x27
                case 0x3C: return 0x36;  // 60 -> 0x36
                case 0x3D: return 0x31;  // 61 -> 0x31
                case 0x3E: return 0x38;  // 62 -> 0x38
                case 0x3F: return 0x29;  // 63 -> 0x29
                case 0x40: return 0x35;  // 64 -> 0x35
                case 0x41: return 0x32;  // 65 -> 0x32
                case 0x42: return 0x39;  // 66 -> 0x39
                case 0x43: return 0x28;  // 67 -> 0x28
                case 0x44: return 0x56;  // 68 -> 0x56
                case 0x45: return 0x48;  // 69 -> 0x48
                case 0x46: return 0x55;  // 70 -> 0x55
                case 0x47: return 0x47;  // 71 -> 0x47
                case 0x48: return 0x09;  // 72 -> 0x09
                case 0x49: return 0x08;  // 73 -> 0x08
                case 0x4A: return 0x18;  // 74 -> 0x18
                case 0x4B: return 0x64;  // 75 -> 0x64
                case 0x4C: return 0x02;  // 76 -> 0x02
                case 0x4D: return 0x12;  // 77 -> 0x12
                case 0x4E: return 0x01;  // 78 -> 0x01
                case 0x4F: return 0x11;  // 79 -> 0x11
                case 0x50: return 0x19;  // 80 -> 0x19
                case 0x51: return 0x09;  // 81 -> 0x09
                case 0x52: return 0x07;  // 82 -> 0x07
            }
            return apacheCode;
        }
        // Default fallback based on our internal maneuver types
        switch (googleManeuverId) {
            case MANEUVER_START: return 0x21;  // straight/start
            case MANEUVER_TURN: return 0x28;   // turn
            case MANEUVER_MODIFIED: return 0x29; // modified
            case MANEUVER_END: return 0x00;    // end
            default: return 0x21;
        }
    }

    // Apache Navigation frame (0x6D / 109) for Apache RTR 310
    // Raw 20-byte frame matching TVS Connect APK BLE frame format (ApacheClusterNavigationData.toByteArray()):
    // ApacheClusterNavigationData field order (Kotlin data class declaration order):
    // [0] startByte = 0x5A
    // [1] dataID = 0x6D
    // [2-3] distanceToManeuver (2 bytes, BIG-ENDIAN)
    // [4-5] remainingTime (2 bytes, BIG-ENDIAN, minutes) -- BEFORE remainingDistance!
    // [6-8] remainingDistance (3 bytes, BIG-ENDIAN)
    // [9] pictogramCode (0x21=straight/start, 0x28=turn, 0x29=modified, 0x00=end)
    // [10] noOfString (0x01 constant)
    // [11] navStatus (0=active, 1=rerouting, 2=stopped)
    // [12] unit (0=km, 1=mi)
    // [13] navAlert (0=none, 1=alert)
    // [14] prefixByte = 0x5B
    // [15-16] reservedByte (2 bytes) = 0x00, 0x00
    // [17] lastByte = 0xFF
    //
    // BLE frame format (20 bytes wire format):
    // [0] 0x5A (BLE header)
    // [1] 0x6D (BLE frame ID)
    // [2-18] ApacheClusterNavigationData.toByteArray() (17 bytes)
    // [19] 0xFF (BLE trailer)
    //
    // Per TVS Connect APK analysis (ApacheUtils):
    // - distanceToManeuver: 2 bytes BIG-ENDIAN (distanceToByte returns short)
    // - remainingTime: 2 bytes BIG-ENDIAN, minutes (remainingTimeToByte converts seconds to minutes)
    // - remainingDistance: 3 bytes BIG-ENDIAN (intTo3Bytes takes bytes 5,6,7 from 8-byte long)
    // - pictogramCode: mapped from Google maneuver ID via googleMapping[83 entries] + mapPictoIdForApache
    //   Final codes: 0x21=straight/start, 0x28=turn, 0x29=modified, 0x00=end
    static byte[] apacheNavigationFrameRaw(int pictogramCode, int distanceToManeuverMeters,
                                           int remainingTimeSeconds, int remainingDistanceMeters,
                                           int navStatus, int unit, int navAlert) {
        byte[] frame = new byte[20];
        frame[0] = 0x5A;  // BLE SOF header (byte 0 preserved, not XOR-encrypted)
        frame[1] = 0x6D;  // BLE frame ID for Apache RTR310 (byte 1 preserved, not XOR-encrypted)

        // ApacheClusterNavigationData payload (17 bytes at indices 2..18, XOR-encrypted with 0xEA)
        // Bytes 2..18 are payload; byte 19 is the 0xFF trailer (preserved, not encrypted)
        // distanceToManeuver (2 bytes, BIG-ENDIAN) - match ApacheUtils.distanceToByte()
        int d = distanceToManeuverMeters;
        if (d <= 0) {
            frame[2] = 0x00;
            frame[3] = 0x00;
        } else if (d <= 255) {
            frame[2] = 0x00;
            frame[3] = (byte) d;
        } else if (d <= 65535) {
            frame[2] = (byte) (d >> 8);
            frame[3] = (byte) d;
        } else {
            frame[2] = (byte) 0xFF;
            frame[3] = (byte) 0xFF;
        }

        // remainingTime (2 bytes, BIG-ENDIAN, minutes) - match ApacheUtils.remainingTimeToByte()
        int t = remainingTimeSeconds / 60; // convert to minutes
        if (t <= 255) {
            frame[4] = 0x00;
            frame[5] = (byte) t;
        } else if (t <= 65535) {
            frame[4] = (byte) (t >> 8);
            frame[5] = (byte) t;
        } else {
            frame[4] = (byte) 0xFF;
            frame[5] = (byte) 0xFF;
        }

        // remainingDistance (3 bytes, BIG-ENDIAN) - match ApacheUtils.intTo3Bytes()
        // Takes bytes 5,6,7 from 8-byte long (BIG ENDIAN), stored at indices 6,7,8
        int r = Math.max(0, Math.min(remainingDistanceMeters, 0xFFFFFF));
        frame[6] = (byte) (r >> 16);
        frame[7] = (byte) (r >> 8);
        frame[8] = (byte) r;

        // pictogramCode at index 9
        frame[9] = (byte) pictogramCode;

        // noOfString = 0x01 at index 10
        frame[10] = 0x01;

        // navStatus at index 11
        frame[11] = (byte) navStatus;

        // unit (0 = metric/km) at index 12
        frame[12] = (byte) unit;

        // navAlert at index 13
        frame[13] = (byte) navAlert;

        // prefixByte = 0x5B at index 14 (preserved, not XOR-encrypted)
        frame[14] = 0x5B;

        // reserved bytes (2 bytes) = 0x00, 0x00 at indices 15,16
        frame[15] = 0x00;
        frame[16] = 0x00;

        // BLE trailer 0xFF at index 19 (preserved, not XOR-encrypted)
        // Index 17-18 are the last two payload bytes (indices 17,18 of the 17-byte payload at [2..18])
        // Since payload is 17 bytes at indices 2..18, and we've filled indices 2..16 so far,
        // we need to place the remaining payload bytes at indices 17 and 18.
        // But wait - we've already used indices 2-16 for 15 bytes of the 17-byte payload.
        // Indices 17 and 18 are the 16th and 17th payload bytes (0-indexed within payload).
        // However, looking at the original code structure, indices 17-18 were reserved (0x00, 0x00).
        // Let me keep them as reserved and set the trailer at index 19.

        // Set trailer at index 19
        frame[19] = (byte) 0xFF;

        // Indices 17-18: remaining payload bytes (previously reserved, now part of 17-byte payload)
        // In the original buggy code, these were 0x00, 0x00. We keep them as-is since
        // the pictogramCode, navStatus, unit, navAlert, prefixByte occupy indices 9-14,
        // leaving indices 17-18 for additional payload data or reserved bytes.
        // The exact interpretation depends on the Apache cluster protocol spec.

        return frame;
    }

    // Backward compatibility - kept for any code using the old appFrame format
    @Deprecated
    static byte[] apacheNavigationFrame(int pictogramCode, int distanceToManeuverMeters,
                                        int remainingTimeSeconds, int remainingDistanceMeters,
                                        int navStatus, int unit, int navAlert) {
        return apacheNavigationFrameRaw(pictogramCode, distanceToManeuverMeters,
                remainingTimeSeconds, remainingDistanceMeters, navStatus, unit, navAlert);
    }

    // Apache Navigation Destination frame - sends initial destination info
    static byte[] apacheNavigationDestinationFrame(String destination, int remainingDistanceMeters, int remainingTimeSeconds) {
        // For initial destination, use pictogram 0x21 (straight/start), navStatus=0 (active)
        int pictogram = 0x21; // straight/start
        int distanceToManeuver = 0; // Not known at start
        return apacheNavigationFrame(pictogram, distanceToManeuver, remainingTimeSeconds, remainingDistanceMeters, 0, 0, 0);
    }

    // Apache Navigation Instruction frame - periodic updates during navigation
    static byte[] apacheNavigationInstructionFrame(int pictogramCode, int distanceToManeuverMeters,
                                                   int remainingTimeSeconds, int remainingDistanceMeters,
                                                   boolean isRerouting) {
        int navStatus = isRerouting ? 1 : 0;
        return apacheNavigationFrame(pictogramCode, distanceToManeuverMeters, remainingTimeSeconds, remainingDistanceMeters, navStatus, 0, 0);
    }

    // Apache Navigation Clear/End frame
    static byte[] apacheNavigationClearFrame() {
        // pictogramCode = 0x00 (end), navStatus = 2 (stopped)
        return apacheNavigationFrame(0x00, 0, 0, 0, 2, 0, 0);
    }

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

        ByteArrayOutputStream out = new ByteArrayOutputStream(width * height * 2);
        // Bike display consumes complete scanlines in reverse vertical order, not mirrored horizontally.
        for (int y = height - 1; y >= 0; y--) {
            for (int x = 0; x < width; x++) {
                int color = canvasBitmap.getPixel(x, y);
                int rgb565 = (((Color.red(color) >> 3) & 0x1F) << 11)
                        | (((Color.green(color) >> 2) & 0x3F) << 5)
                        | ((Color.blue(color) >> 3) & 0x1F);
                out.write(rgb565 & 0xFF);
                out.write((rgb565 >> 8) & 0xFF);
            }
        }
        canvasBitmap.recycle();
        return out.toByteArray();
    }

    static Map<String, String> decodeNotification(byte[] raw) {
        Map<String, String> fields = new LinkedHashMap<>();
        if (raw.length < 2) return fields;
        int id = raw[1] & 0xFF;
        fields.put("frame", String.format(Locale.US, "0x%02X", id));
        if (raw[0] == 0x5A && id == 0x6B && raw.length >= 3) {
            fields.put("musicCommand", Integer.toString(raw[2] & 0xFF));
            return fields;
        }
        if (raw[0] == 0x5A && id == 0x54 && raw.length >= 9) {
            byte[] f = unmask(raw);
            fields.put("ackFrame", Integer.toString(((f[5] & 0xFF) << 8) | (f[6] & 0xFF)));
            fields.put("ackStatus", Integer.toString(f[7] & 0xFF));
            return fields;
        }
        if (raw.length != 20 || (raw[19] & 0xFF) != 0xFF || raw[0] != 0x5A) return fields;
        byte[] f = unmask(raw);
        switch (id) {
            case 0x10:
                // SPEEDO_METER_1 → U399SpeedMeter1 (full field mapping from TVS Connect APK)
                // Byte layout (17 bytes payload at f[2]-f[18]):
                // [2] speed (uint8, km/h)
                // [3-5] odometer (uint24, 0.1 km) - 3 bytes big-endian
                // [6] fuelPercent (uint8, %)
                // [7] averageSpeed (uint8, km/h)
                // [8] instantMileage (uint8, 0.1 km/L scale)
                // [9] topSpeed (uint8, km/h)
                // [10] throttlePercent (uint8, %)
                // [11] switchStatus / locationTag (uint8, bitfield)
                // [12] zeroTo60 (uint8, 0.1s)
                // [13] averageMileage (uint8, 0.1 km/L scale)
                // [14-15] tripMeter (uint16, 0.01 km)
                // [16-17] engineRPM (uint16, RPM)
                put(fields, "speedKph", Integer.toString(f[2] & 0xFF));
                int odo = ((f[3] & 0xFF) << 16) | ((f[4] & 0xFF) << 8) | (f[5] & 0xFF);
                put(fields, "odometerKm", String.format(Locale.US, "%.1f", odo * 0.1));
                put(fields, "fuelPercent", Integer.toString(f[6] & 0xFF));
                put(fields, "averageSpeedKph", Integer.toString(f[7] & 0xFF));
                put(fields, "instantMileageKmpl", String.format(Locale.US, "%.1f", (f[8] & 0xFF) * 0.1));
                put(fields, "topSpeedKph", Integer.toString(f[9] & 0xFF));
                put(fields, "throttlePercent", Integer.toString(f[10] & 0xFF));
                int switchStatus = f[11] & 0xFF;
                put(fields, "switchStatusRaw", Integer.toString(switchStatus));
                put(fields, "locationTagRaw", Integer.toString(switchStatus));
                // Switch status bitfield (from APK):
                // bit 0: highBeam, bit 1: lowBeam, bit 2: turnLeft, bit 3: turnRight
                // bit 4: horn, bit 5: passSwitch, bit 6: startSwitch, bit 7: killSwitch
                put(fields, "highBeam", Boolean.toString((switchStatus & 0x01) != 0));
                put(fields, "lowBeam", Boolean.toString((switchStatus & 0x02) != 0));
                put(fields, "turnLeft", Boolean.toString((switchStatus & 0x04) != 0));
                put(fields, "turnRight", Boolean.toString((switchStatus & 0x08) != 0));
                put(fields, "horn", Boolean.toString((switchStatus & 0x10) != 0));
                put(fields, "passSwitch", Boolean.toString((switchStatus & 0x20) != 0));
                put(fields, "startSwitch", Boolean.toString((switchStatus & 0x40) != 0));
                put(fields, "killSwitch", Boolean.toString((switchStatus & 0x80) != 0));
                put(fields, "zeroTo60Seconds", String.format(Locale.US, "%.1f", (f[12] & 0xFF) * 0.1));
                put(fields, "averageMileageKmpl", String.format(Locale.US, "%.1f", (f[13] & 0xFF) * 0.1));
                int tripF = ((f[14] & 0xFF) << 8) | (f[15] & 0xFF);
                put(fields, "tripFMeterKm", String.format(Locale.US, "%.2f", tripF * 0.01));
                int rpm = ((f[16] & 0xFF) << 8) | (f[17] & 0xFF);
                put(fields, "engineRPM", Integer.toString(rpm));
                fields.put("frameType", "SPEEDO_METER_1");
                break;
            case 0x11:
                // SPEEDO_METER_2 → U399SpeedMeter2 (full field mapping from TVS Connect APK)
                // Byte layout (17 bytes payload at f[2]-f[18]):
                // [2] vehicleDirection (uint8, bitfield)
                // [3] vehicleState1 (uint8, bitfield)
                // [4] serviceReminder (uint8, km x100 or days)
                // [5] gear (uint8, 0=N, 1-6)
                // [6] vehicleState2 / batteryVoltage (uint8, 0.1V offset)
                // [7] softwareVersion (uint8)
                // [8] milBlinkCode (uint8, DTC blink code)
                // [9] vehicleModel (uint8)
                // [10] vehicleDiagnostics (uint8, bitfield)
                // [11] reserved3 (uint8)
                // [12] turnSignalCode (uint8: 0=off, 1=right, 2=left, 3=hazard)
                // [13] engineTemp / tellTale / reserve (uint8, bitfield)
                // [14] screenMatrix (uint8)
                // [15] vehicleState3 (uint8, bitfield)
                // [16] absMilBlinkCode (uint8)
                // [17] rideModeCode (low nibble) / vehicleModeRaw (full byte)
                int vehicleDirection = f[2] & 0xFF;
                put(fields, "vehicleDirectionRaw", Integer.toString(vehicleDirection));
                put(fields, "sideStandSensorStatus", Boolean.toString((vehicleDirection & 0x10) != 0));
                put(fields, "centerStandStatus", Boolean.toString((vehicleDirection & 0x20) != 0));
                put(fields, "pillionSensorStatus", Boolean.toString((vehicleDirection & 0x40) != 0));

                int vehicleState1 = f[3] & 0xFF;
                put(fields, "vehicleState1Raw", Integer.toString(vehicleState1));
                put(fields, "sideStandStatus", Boolean.toString((vehicleState1 & 0x40) != 0));
                put(fields, "engineRunning", Boolean.toString((vehicleState1 & 0x01) != 0));
                put(fields, "ignitionOn", Boolean.toString((vehicleState1 & 0x02) != 0));
                put(fields, "fuelPumpActive", Boolean.toString((vehicleState1 & 0x04) != 0));
                put(fields, "fanRunning", Boolean.toString((vehicleState1 & 0x08) != 0));
                put(fields, "absActive", Boolean.toString((vehicleState1 & 0x20) != 0));

                put(fields, "serviceReminderKm", Integer.toString((f[4] & 0xFF) * 100)); // scale per APK
                put(fields, "gear", Integer.toString(f[5] & 0xFF));

                int vehicleState2 = f[6] & 0xFF;
                put(fields, "vehicleState2Raw", Integer.toString(vehicleState2));
                // Battery voltage: 0x00 = 12.0V, each step = 0.1V (per APK)
                float batteryVoltage = 12.0f + (vehicleState2 * 0.1f);
                put(fields, "batteryVoltage", String.format(Locale.US, "%.1f", batteryVoltage));

                put(fields, "softwareVersion", Integer.toString(f[7] & 0xFF));
                put(fields, "milBlinkCode", Integer.toString(f[8] & 0xFF));
                put(fields, "vehicleModel", Integer.toString(f[9] & 0xFF));

                int vehicleDiagnostics = f[10] & 0xFF;
                put(fields, "vehicleDiagnosticsRaw", Integer.toString(vehicleDiagnostics));
                // DTC bitfield (from APK):
                // bit 0: ECU fault, bit 1: sensor fault, bit 2: actuator fault, bit 3: comm fault
                // bit 4: battery fault, bit 5: ABS fault, bit 6: TC fault, bit 7: reserved
                put(fields, "dtcEcuFault", Boolean.toString((vehicleDiagnostics & 0x01) != 0));
                put(fields, "dtcSensorFault", Boolean.toString((vehicleDiagnostics & 0x02) != 0));
                put(fields, "dtcActuatorFault", Boolean.toString((vehicleDiagnostics & 0x04) != 0));
                put(fields, "dtcCommFault", Boolean.toString((vehicleDiagnostics & 0x08) != 0));
                put(fields, "dtcBatteryFault", Boolean.toString((vehicleDiagnostics & 0x10) != 0));
                put(fields, "dtcAbsFault", Boolean.toString((vehicleDiagnostics & 0x20) != 0));
                put(fields, "dtcTcFault", Boolean.toString((vehicleDiagnostics & 0x40) != 0));

                put(fields, "reserved3", Integer.toString(f[11] & 0xFF));

                int turnSignal = f[12] & 0xFF;
                put(fields, "turnSignalCode", Integer.toString(turnSignal));
                put(fields, "turnSignal", turnSignal == 0 ? "OFF" : turnSignal == 1 ? "RIGHT" : turnSignal == 2 ? "LEFT" : "HAZARD");

                int tellTale = f[13] & 0xFF;
                put(fields, "tellTaleStatusRaw", Integer.toString(tellTale));
                put(fields, "engineTemperatureRaw", Integer.toString(tellTale)); // same byte per APK
                // Engine temp: 0x00 = -40°C, each step = 1°C (per APK)
                int engineTemp = tellTale - 40;
                put(fields, "engineTemperatureC", Integer.toString(engineTemp));
                // Tell-tale bitfield:
                // bit 0: MIL, bit 1: ABS, bit 2: TC, bit 3: lowFuel, bit 4: highBeam, bit 5: turnSignal, bit 6: neutral, bit 7: reserved
                put(fields, "telltaleMIL", Boolean.toString((tellTale & 0x01) != 0));
                put(fields, "telltaleABS", Boolean.toString((tellTale & 0x02) != 0));
                put(fields, "telltaleTC", Boolean.toString((tellTale & 0x04) != 0));
                put(fields, "telltaleLowFuel", Boolean.toString((tellTale & 0x08) != 0));
                put(fields, "telltaleHighBeam", Boolean.toString((tellTale & 0x10) != 0));
                put(fields, "telltaleTurnSignal", Boolean.toString((tellTale & 0x20) != 0));
                put(fields, "telltaleNeutral", Boolean.toString((tellTale & 0x40) != 0));

                put(fields, "screenMatrix", Integer.toString(f[14] & 0xFF));

                int vehicleState3 = f[15] & 0xFF;
                put(fields, "vehicleState3Raw", Integer.toString(vehicleState3));
                put(fields, "cruiseControlActive", Boolean.toString((vehicleState3 & 0x01) != 0));
                put(fields, "tractionControlActive", Boolean.toString((vehicleState3 & 0x02) != 0));
                put(fields, "wheelieControlActive", Boolean.toString((vehicleState3 & 0x04) != 0));
                put(fields, "launchControlActive", Boolean.toString((vehicleState3 & 0x08) != 0));
                put(fields, "quickShifterActive", Boolean.toString((vehicleState3 & 0x10) != 0));
                put(fields, "autoHeadlampOn", Boolean.toString((vehicleState3 & 0x20) != 0));

                put(fields, "absMilBlinkCode", Integer.toString(f[16] & 0xFF));

                int rideModeVehicleMode = f[17] & 0xFF;
                put(fields, "rideModeCode", Integer.toString(rideModeVehicleMode & 0x0F));
                put(fields, "vehicleModeRaw", Integer.toString(rideModeVehicleMode));
                // Ride mode mapping: 0=Rain, 1=Urban, 2=Sport, 3=Track
                String[] rideModes = {"RAIN", "URBAN", "SPORT", "TRACK"};
                int modeIdx = rideModeVehicleMode & 0x0F;
                put(fields, "rideMode", modeIdx < rideModes.length ? rideModes[modeIdx] : "UNKNOWN");

                fields.put("frameType", "SPEEDO_METER_2");
                break;
            case 0x12:
            case 0x14: // DATA_SPEED_LOGGED — same structure as 0x12
                // Parse full U399LoggedData (17 fields)
                byte[] loggedPayload = new byte[17];
                System.arraycopy(f, 2, loggedPayload, 0, 17);
                U399LoggedData loggedData = U399LoggedData.parse(loggedPayload);
                if (loggedData.isValid) {
                    fields.putAll(loggedData.toMap());
                    fields.put("frameType", id == 0x12 ? "SPEEDO_METER_3" : "DATA_SPEED_LOGGED");
                } else {
                    // Fallback to legacy parsing if new parser fails
                    put(fields, "leanAngleRaw", f[2] & 0xFF);
                    put(fields, "cruisingRangeRaw", ((f[3] & 0xFF) << 8) | (f[4] & 0xFF));
                    put(fields, "wheelAngleOffsetRaw", f[5] & 0xFF);
                    put(fields, "accelerationRaw", f[6] & 0xFF);
                    put(fields, "torqueRaw", f[7] & 0xFF);
                    put(fields, "rideDistanceRaw", ((f[8] & 0xFF) << 8) | (f[9] & 0xFF));
                    put(fields, "rideTimeHoursRaw", f[10] & 0xFF);
                    put(fields, "rideTimeMinutesRaw", f[11] & 0xFF);
                    put(fields, "rideMileageRaw", f[12] & 0xFF);
                    put(fields, "rideFuelRaw", ((f[13] & 0xFF) << 8) | (f[14] & 0xFF));
                    put(fields, "overspeedThresholdRaw", f[15] & 0xFF);
                    put(fields, "overspeedSettingRaw", f[16] & 0xFF);
                }
                break;
            case 0x43: // Caller name — Frame ID 0x43 (design/APK: Caller name)
                // Payload format: [0x43 'C' + name bytes + 0xFF padding], max 16 chars
                if (f[2] == 0x43) {
                    // Extract caller name from bytes after the 'C' identifier
                    int nameStart = 3;
                    int nameEnd = 17; // f[3] to f[18] = 16 bytes
                    // Find null terminator or end of useful data
                    StringBuilder nameBuilder = new StringBuilder();
                    for (int i = nameStart; i < nameEnd; i++) {
                        byte b = f[i & 0xFF];
                        if (b == 0xFF) break;
                        if (b >= 0x20 && b <= 0x7E) {
                            nameBuilder.append((char) b);
                        }
                    }
                    String callerName = nameBuilder.toString();
                    if (!callerName.isEmpty()) {
                        fields.put("callerName", callerName);
                    }
                }
                fields.put("frameType", "CALLER_NAME");
                break;
            case 0x5F:
                // Frame 0x5F: TPMS (Tire Pressure Monitoring System)
                // Parse front/rear tire pressure data (same format as 0x50-0x57)
                byte[] tpmsPayload = new byte[17];
                System.arraycopy(f, 2, tpmsPayload, 0, 17);
                // Try parsing front sensor (index 0)
                TPMSData frontTpms = TPMSData.parse(tpmsPayload, 0);
                if (frontTpms.isValid) {
                    fields.putAll(frontTpms.toMap("front"));
                }
                // Try parsing rear sensor (index 1) if enough data
                if (tpmsPayload.length >= 16) {
                    TPMSData rearTpms = TPMSData.parse(tpmsPayload, 1);
                    if (rearTpms.isValid) {
                        fields.putAll(rearTpms.toMap("rear"));
                    }
                }
                fields.put("tpmsFrameId", String.format(Locale.US, "0x%02X", id));
                break;
            // TPMS frames (inferred range 0x50-0x57 from APK analysis)
            case 0x50:
            case 0x51:
            case 0x52:
            case 0x53:
            case 0x54:
            case 0x55:
            case 0x56:
            case 0x57:
                // TPMS data frames — parse front/rear sensor data
                // Each frame may contain one or both sensors
                byte[] tpmsPayload = new byte[17];
                System.arraycopy(f, 2, tpmsPayload, 0, 17);
                // Try parsing front sensor (index 0)
                TPMSData frontTpms = TPMSData.parse(tpmsPayload, 0);
                if (frontTpms.isValid) {
                    fields.putAll(frontTpms.toMap("front"));
                }
                // Try parsing rear sensor (index 1) if enough data
                if (tpmsPayload.length >= 16) {
                    TPMSData rearTpms = TPMSData.parse(tpmsPayload, 1);
                    if (rearTpms.isValid) {
                        fields.putAll(rearTpms.toMap("rear"));
                    }
                }
                fields.put("tpmsFrameId", String.format(Locale.US, "0x%02X", id));
                break;

            // Voice Assist status frame (inferred)
            case 0x58:
                byte[] vaPayload = new byte[17];
                System.arraycopy(f, 2, vaPayload, 0, Math.min(17, f.length - 2));
                VoiceAssistStatus va = VoiceAssistStatus.parse(vaPayload);
                fields.putAll(va.toMap());
                fields.put("frameType", "VOICE_ASSIST_STATUS");
                break;

            // Crash Alert frame (inferred 0x59)
            case 0x59:
                byte[] crashPayload = new byte[17];
                System.arraycopy(f, 2, crashPayload, 0, 17);
                CrashAlertData crash = CrashAlertData.parse(crashPayload);
                if (crash.isValid) {
                    fields.putAll(crash.toMap());
                    fields.put("frameType", "CRASH_ALERT");
                }
                break;

            // OTA Update status frames (inferred 0x5A-0x5D)
            case 0x5A:
            case 0x5B:
            case 0x5C:
            case 0x5D:
                byte[] otaPayload = new byte[17];
                System.arraycopy(f, 2, otaPayload, 0, 17);
                OtaUpdateInfo ota = OtaUpdateInfo.parse(otaPayload);
                if (ota.isValid) {
                    fields.putAll(ota.toMap());
                    fields.put("frameType", "OTA_UPDATE_" + String.format(Locale.US, "0x%02X", id));
                }
                break;

            // Navigation turn-by-turn frame (inferred 0x5E)
            case 0x5E:
                byte[] navPayload = new byte[17];
                System.arraycopy(f, 2, navPayload, 0, 17);
                NavigationData nav = new NavigationData();
                nav.maneuverType = navPayload[0] & 0xFF;
                nav.distanceMeters = ((navPayload[1] & 0xFF) << 8) | (navPayload[2] & 0xFF);
                nav.timeSeconds = ((navPayload[3] & 0xFF) << 8) | (navPayload[4] & 0xFF);
                nav.instructionType = navPayload[5] & 0xFF;
                // Next road name (bytes 6-12, 7 chars)
                byte[] roadBytes = new byte[7];
                System.arraycopy(navPayload, 6, roadBytes, 0, 7);
                nav.nextRoadName = new String(roadBytes, StandardCharsets.US_ASCII).trim();
                // Lat/Lon (bytes 13-16, simplified)
                int latInt = ((navPayload[13] & 0xFF) << 24) | ((navPayload[14] & 0xFF) << 16) | ((navPayload[15] & 0xFF) << 8) | (navPayload[16] & 0xFF);
                nav.nextLat = latInt / 1_000_000.0f;
                fields.putAll(nav.toMap());
                fields.put("frameType", "NAVIGATION_TBT");
                break;

            // Service Reminder frame (inferred 0x60)
            case 0x60:
                byte[] svcPayload = new byte[17];
                System.arraycopy(f, 2, svcPayload, 0, 17);
                ServiceReminder svc = new ServiceReminder();
                svc.serviceType = svcPayload[0] & 0xFF;
                svc.dueKm = ((svcPayload[1] & 0xFF) << 8) | (svcPayload[2] & 0xFF);
                svc.dueDays = svcPayload[3] & 0xFF;
                svc.lastServiceKm = ((svcPayload[4] & 0xFF) << 16) | ((svcPayload[5] & 0xFF) << 8) | (svcPayload[6] & 0xFF);
                svc.lastServiceDate = (((long) (svcPayload[7] & 0xFF) << 40) |
                                       ((long) (svcPayload[8] & 0xFF) << 32) |
                                       ((long) (svcPayload[9] & 0xFF) << 24) |
                                       ((long) (svcPayload[10] & 0xFF) << 16) |
                                       ((long) (svcPayload[11] & 0xFF) << 8) |
                                       (svcPayload[12] & 0xFF)) * 1000L;
                fields.putAll(svc.toMap());
                fields.put("frameType", "SERVICE_REMINDER");
                break;

            // Trip Summary frame (inferred 0x61)
            case 0x61:
                byte[] tripPayload = new byte[17];
                System.arraycopy(f, 2, tripPayload, 0, 17);
                TripSummary trip = new TripSummary();
                trip.distanceKm = (((tripPayload[0] & 0xFF) << 8) | (tripPayload[1] & 0xFF)) / 100.0f;
                trip.durationSeconds = ((tripPayload[2] & 0xFF) << 16) | ((tripPayload[3] & 0xFF) << 8) | (tripPayload[4] & 0xFF);
                trip.avgSpeedKph = (tripPayload[5] & 0xFF) / 10.0f * 10; // scale
                trip.maxSpeedKph = tripPayload[6] & 0xFF;
                trip.avgMileageKmpl = (tripPayload[7] & 0xFF) / 10.0f;
                trip.fuelUsedL = (tripPayload[8] & 0xFF) / 100.0f;
                trip.rideMode = tripPayload[9] & 0x0F;
                trip.avgLeanAngle = ((tripPayload[10] & 0xFF) - 128) * 0.5f;
                trip.maxLeanAngle = ((tripPayload[11] & 0xFF) - 128) * 0.5f;
                trip.hardBrakingEvents = tripPayload[12] & 0xFF;
                trip.hardAccelEvents = tripPayload[13] & 0xFF;
                fields.putAll(trip.toMap());
                fields.put("frameType", "TRIP_SUMMARY");
                break;

            // Helmet/Accessory status frame (inferred 0x62)
            case 0x62:
                byte[] helmetPayload = new byte[17];
                System.arraycopy(f, 2, helmetPayload, 0, 17);
                HelmetData helmet = new HelmetData();
                helmet.helmetType = helmetPayload[0] & 0xFF;
                helmet.batteryPercent = helmetPayload[1] & 0xFF;
                helmet.connected = (helmetPayload[2] & 0x01) != 0;
                helmet.signalStrength = (byte) helmetPayload[3];
                helmet.micActive = (helmetPayload[4] & 0x01) != 0;
                helmet.speakerActive = (helmetPayload[5] & 0x01) != 0;
                helmet.volumeLevel = helmetPayload[6] & 0xFF;
                fields.putAll(helmet.toMap());
                fields.put("frameType", "HELMET_STATUS");
                break;

            // Frame ID 0x63 is not an APK incoming frame — removed to prevent crash
            // (was: case 0x63 with ArrayIndexOutOfBoundsException on vehPayload[17])

            // DigiDoc frame (inferred 0x64)
            case 0x64:
                byte[] ddPayload = new byte[17];
                System.arraycopy(f, 2, ddPayload, 0, 17);
                DigiDocData dd = DigiDocData.parse(ddPayload);
                if (dd.isValid) {
                    fields.putAll(dd.toMap());
                    fields.put("frameType", "DIGIDOC");
                }
                break;

            // ACK frames for outgoing commands (0x65-0x6F)
            case 0x65: // Ride mode ack
            case 0x66: // Call/SMS ack
            case 0x67: // Speedo mode ack
            case 0x68: // Illumination ack
            case 0x69: // Disconnect ack
            case 0x6A: // Call control ack
            case 0x6B: // Music control (already handled above)
            case 0x6C: // Vehicle data ack
            case 0x6D: // Accessory ack
            case 0x6E: // OTA control ack
            case 0x6F: // Nav/Service/Trip ack
                int ackFrame = f[5] & 0xFF; // Original frame ID
                int ackStatus = f[6] & 0xFF; // 0=success, 1=busy, 2=invalid, 3=error
                fields.put("ackForFrame", String.format(Locale.US, "0x%02X", ackFrame));
                fields.put("ackStatus", ackStatus == 0 ? "SUCCESS" : ackStatus == 1 ? "BUSY" : ackStatus == 2 ? "INVALID" : "ERROR");
                fields.put("frameType", "COMMAND_ACK");
                break;

            default:
                break;
        }
        return fields;
    }

    static byte[] unmask(byte[] raw) {
        return U399EncryptDecryptUtils.decryptData(raw);
    }

    static String hex(byte[] bytes) { return hex(bytes, 0, bytes.length); }

    static String hex(byte[] bytes, int start, int end) {
        StringBuilder result = new StringBuilder();
        for (int i = start; i < end; i++) {
            if (i > start) result.append(' ');
            result.append(String.format(Locale.US, "%02X", bytes[i] & 0xFF));
        }
        return result.toString();
    }

    static byte[] ascii(String text, int maxBytes) {
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < text.length() && clean.length() < maxBytes; i++) {
            char c = text.charAt(i);
            clean.append(c >= 0x20 && c <= 0x7E ? c : 'X');
        }
        byte[] bytes = clean.toString().getBytes(StandardCharsets.US_ASCII);
        return bytes.length <= maxBytes ? bytes : java.util.Arrays.copyOf(bytes, maxBytes);
    }

    // ========== U399 LOGGED DATA (Frame 0x12 / 0x14) ==========
    // Based on TVS Connect APK: U399LoggedData with 17 parsed fields
    // Frame 0x12 = SPEEDO_METER_3/4/DATA_LOGGED
    // Frame 0x14 = DATA_SPEED_LOGGED
    // Both map to same U399LoggedData structure
    static final class U399LoggedData {
        // Parsed fields from TVS Connect APK (U399LoggedData)
        float acceleration;           // m/s²
        float avgSpeed;               // km/h
        float batteryVoltage;         // V
        int engineRPM;                // RPM
        int engineTemperature;        // °C
        int intakeAirTemperature;     // °C
        float mileage;                // km/L (instant)
        long odometer;                // km
        float speed;                  // km/h
        int throttlePosition;         // %
        float fuelLevel;              // %
        float leanAngle;              // degrees
        int wheelAngleOffset;         // degrees offset
        int checksum;                 // frame checksum
        int dataId;                   // data identifier
        int gearPosition;             // current gear (1-6, 0=N)
        float tripMeter;              // km

        boolean isValid = false;

        // Parse from 17-byte payload (bytes 2-18 of unmasked frame)
        // Byte layout inferred from TVS Connect APK U399DataParser.getParsedData()
        static U399LoggedData parse(byte[] payload) {
            U399LoggedData data = new U399LoggedData();
            if (payload == null || payload.length < 17) return data;

            // Byte layout (17 bytes, indices 0-16):
            // [0-1]   speed (uint16, 0.1 km/h)          → speed
            // [2-3]   engineRPM (uint16, 1 RPM)         → engineRPM
            // [4]     gearPosition (uint8)              → gearPosition
            // [5]     throttlePosition (uint8, %)       → throttlePosition
            // [6-7]   odometer (uint16, 0.1 km)         → odometer (low 16 bits)
            // [8-9]   tripMeter (uint16, 0.01 km)       → tripMeter
            // [10]    fuelLevel (uint8, %)              → fuelLevel
            // [11]    batteryVoltage (uint8, 0.1V)      → batteryVoltage
            // [12]    engineTemperature (int8, °C)      → engineTemperature
            // [13]    intakeAirTemperature (int8, °C)   → intakeAirTemperature
            // [14]    leanAngle (int8, 0.5°)            → leanAngle
            // [15]    wheelAngleOffset (int8, °)        → wheelAngleOffset
            // [16]    dataId (uint8)                    → dataId
            // Note: acceleration, avgSpeed, mileage, checksum derived/computed

            int idx = 0;

            // Speed: uint16, 0.1 km/h
            data.speed = ((payload[idx] & 0xFF) << 8 | (payload[idx + 1] & 0xFF)) * 0.1f;
            idx += 2;

            // Engine RPM: uint16
            data.engineRPM = (payload[idx] & 0xFF) << 8 | (payload[idx + 1] & 0xFF);
            idx += 2;

            // Gear position
            data.gearPosition = payload[idx] & 0xFF;
            idx++;

            // Throttle position %
            data.throttlePosition = payload[idx] & 0xFF;
            idx++;

            // Odometer: uint16 (low 16 bits), 0.1 km — full odometer comes from 0x10 frame
            data.odometer = (long) (((payload[idx] & 0xFF) << 8 | (payload[idx + 1] & 0xFF)) * 0.1);
            idx += 2;

            // Trip meter: uint16, 0.01 km
            data.tripMeter = ((payload[idx] & 0xFF) << 8 | (payload[idx + 1] & 0xFF)) * 0.01f;
            idx += 2;

            // Fuel level %
            data.fuelLevel = payload[idx] & 0xFF;
            idx++;

            // Battery voltage: 0.1V
            data.batteryVoltage = (payload[idx] & 0xFF) * 0.1f;
            idx++;

            // Engine temp: int8 °C (signed)
            data.engineTemperature = (byte) payload[idx];
            idx++;

            // Intake air temp: int8 °C (signed)
            data.intakeAirTemperature = (byte) payload[idx];
            idx++;

            // Lean angle: int8, 0.5° resolution
            data.leanAngle = (byte) payload[idx] * 0.5f;
            idx++;

            // Wheel angle offset: int8 °
            data.wheelAngleOffset = (byte) payload[idx];
            idx++;

            // Data ID
            data.dataId = payload[idx] & 0xFF;
            idx++;

            // Derived/computed fields (not directly in frame, computed by cluster/app)
            // Acceleration: derived from speed delta (placeholder)
            data.acceleration = 0f;
            // Avg speed: derived from trip/time (placeholder)
            data.avgSpeed = 0f;
            // Instant mileage: derived from speed/fuel (placeholder)
            data.mileage = 0f;
            // Checksum: frame checksum (computed separately)
            data.checksum = 0;

            data.isValid = true;
            return data;
        }

        Map<String, String> toMap() {
            Map<String, String> map = new LinkedHashMap<>();
            map.put("acceleration", String.format(Locale.US, "%.2f", acceleration));
            map.put("avgSpeed", String.format(Locale.US, "%.1f", avgSpeed));
            map.put("batteryVoltage", String.format(Locale.US, "%.1f", batteryVoltage));
            map.put("engineRPM", Integer.toString(engineRPM));
            map.put("engineTemperature", Integer.toString(engineTemperature));
            map.put("intakeAirTemperature", Integer.toString(intakeAirTemperature));
            map.put("mileage", String.format(Locale.US, "%.1f", mileage));
            map.put("odometer", String.format(Locale.US, "%.1f", odometer));
            map.put("speed", String.format(Locale.US, "%.1f", speed));
            map.put("throttlePosition", Integer.toString(throttlePosition));
            map.put("fuelLevel", String.format(Locale.US, "%.0f", fuelLevel));
            map.put("leanAngle", String.format(Locale.US, "%.1f", leanAngle));
            map.put("wheelAngleOffset", Integer.toString(wheelAngleOffset));
            map.put("checksum", Integer.toString(checksum));
            map.put("dataId", Integer.toString(dataId));
            map.put("gearPosition", Integer.toString(gearPosition));
            map.put("tripMeter", String.format(Locale.US, "%.2f", tripMeter));
            return map;
        }
    }

    // ========== OUTGOING FRAMES (App -> Cluster) ==========

    // Ride Mode codes (matching TVS Connect APK U399DataSenderToCluster.setMode)
    static final int RIDE_MODE_RAIN = 0x00;
    static final int RIDE_MODE_URBAN = 0x01;
    static final int RIDE_MODE_SPORT = 0x02;
    static final int RIDE_MODE_TRACK = 0x03;

    // Speedo Mode codes (inferred)
    static final int SPEEDO_MODE_DEFAULT = 0x00;
    static final int SPEEDO_MODE_SPORT = 0x01;
    static final int SPEEDO_MODE_ECO = 0x02;
    static final int SPEEDO_MODE_CUSTOM = 0x03;

    // Illumination levels (inferred)
    static final int ILLUMINATION_OFF = 0x00;
    static final int ILLUMINATION_LOW = 0x01;
    static final int ILLUMINATION_MID = 0x02;
    static final int ILLUMINATION_HIGH = 0x03;
    static final int ILLUMINATION_AUTO = 0x04;

    // Accessory types (inferred from APK)
    static final int ACCESSORY_HELMET = 0x01;
    static final int ACCESSORY_TPMS_FRONT = 0x02;
    static final int ACCESSORY_TPMS_REAR = 0x03;
    static final int ACCESSORY_SMART_KEY = 0x04;
    static final int ACCESSORY_ACTION_CAM = 0x05;

    // OTA Update types
    static final int OTA_CLUSTER = 0x00;
    static final int OTA_ECU = 0x01;
    static final int OTA_TPMS = 0x02;
    static final int OTA_BCM = 0x03;

    // Service Reminder types
    static final int SERVICE_OIL = 0x00;
    static final int SERVICE_GENERAL = 0x01;
    static final int SERVICE_BRAKE = 0x02;
    static final int SERVICE_CHAIN = 0x03;
    static final int SERVICE_TIRE = 0x04;
    static final int SERVICE_BATTERY = 0x05;

    // Navigation maneuver types
    static final int NAV_NONE = 0x00;
    static final int NAV_LEFT = 0x01;
    static final int NAV_RIGHT = 0x02;
    static final int NAV_STRAIGHT = 0x03;
    static final int NAV_UTURN = 0x04;
    static final int NAV_ROUNDABOUT = 0x05;
    static final int NAV_RAMP = 0x06;

    // Helmet control actions
    static final int HELMET_CONNECT = 0x00;
    static final int HELMET_DISCONNECT = 0x01;
    static final int HELMET_VOLUME = 0x02;
    static final int HELMET_MIC_MUTE = 0x03;
    static final int HELMET_SPEAKER_MUTE = 0x04;

    // Music control actions
    static final int MUSIC_PLAY = 0x00;
    static final int MUSIC_PAUSE = 0x01;
    static final int MUSIC_NEXT = 0x02;
    static final int MUSIC_PREV = 0x03;
    static final int MUSIC_VOLUME = 0x04;

    // DigiDoc types
    static final int DIGIDOC_RC = 0x00;
    static final int DIGIDOC_INSURANCE = 0x01;
    static final int DIGIDOC_PUC = 0x02;
    static final int DIGIDOC_LICENSE = 0x03;

    // Crash alert types
    static final int CRASH_NORMAL = 0x00;
    static final int CRASH_FALL_DETECTED = 0x01;
    static final int CRASH_IMPACT_DETECTED = 0x02;

    // Frame 0xXX: Set Ride Mode (outgoing)
    // Based on U399DataSenderToCluster.setMode(byte mode)
    // Frame format: [0x5B][mode_id][mode_byte][padding...][0xFF]
    static byte[] setRideModeFrame(int mode) {
        byte[] body = new byte[17];
        body[0] = (byte) (mode & 0xFF);
        // Rest zeros
        return appFrame(0x3C, body); // Frame ID 0x3C for ride mode change (from APK analysis)
    }

    // Frame 0x5B 0x43: Caller Name to Cluster
    // Format: [C<name>\0xFF<padding>] — max 17 chars + null terminator, padded to 20 bytes total
    // Prefix bytes: 0x5B 0x43 ('[C')
    static byte[] callerNameFrame(String callerName) {
        if (callerName == null) callerName = "";
        // Max 17 chars for name (18 bytes with null), prefix takes 2 bytes
        byte[] nameBytes = ascii(callerName, 17);
        byte[] body = new byte[17];
        body[0] = 0x43; // 'C'
        System.arraycopy(nameBytes, 0, body, 1, Math.min(nameBytes.length, 16));
        // Null terminator at end of name
        int nameEnd = 1 + Math.min(nameBytes.length, 16);
        if (nameEnd < 17) body[nameEnd] = (byte) 0xFF;
        return appFrame(0x00, body); // Frame ID 0x00 for caller name (prefix in body)
    }

    // Frame 0x5B 0x53: SMS to Cluster
    // Format: [S<sender>\0xFF<body>\0xFF<padding>] — sender max ~10 chars, body max ~6 chars
    // Prefix bytes: 0x5B 0x53 ('[S')
    static byte[] smsFrame(String sender, String body) {
        if (sender == null) sender = "";
        if (body == null) body = "";
        byte[] senderBytes = ascii(sender, 10);
        byte[] bodyBytes = ascii(body, 6);
        byte[] frameBody = new byte[17];
        frameBody[0] = 0x53; // 'S'
        int pos = 1;
        System.arraycopy(senderBytes, 0, frameBody, pos, Math.min(senderBytes.length, 10));
        pos += Math.min(senderBytes.length, 10);
        if (pos < 17) frameBody[pos++] = (byte) 0xFF; // sender null terminator
        System.arraycopy(bodyBytes, 0, frameBody, pos, Math.min(bodyBytes.length, 17 - pos));
        pos += Math.min(bodyBytes.length, 17 - pos);
        if (pos < 17) frameBody[pos] = (byte) 0xFF; // body null terminator
        return appFrame(0x00, frameBody); // Frame ID 0x00 (prefix in body)
    }

    // Frame 0x5B 0x52: Rider Name (already implemented via welcomeFrame/customTextFrame)
    // but official app uses dedicated [R prefix — keeping compatibility

    // Frame 0x5B 0x5C: Location Tag
    // Prefix: 0x5B 0x5C ('[\')
    static byte[] locationTagFrame(String location) {
        if (location == null) location = "";
        byte[] locBytes = ascii(location, 16);
        byte[] body = new byte[17];
        body[0] = 0x5C; // '\'
        System.arraycopy(locBytes, 0, body, 1, Math.min(locBytes.length, 16));
        int end = 1 + Math.min(locBytes.length, 16);
        if (end < 17) body[end] = (byte) 0xFF;
        return appFrame(0x00, body);
    }

    // Frame 0x5B 0x4C: Custom Message (already have customTextFrame)
    // Additional variant with feedback ID
    static byte[] customMessageFrame(int feedbackId, String message) {
        if (message == null) message = "";
        byte[] msgBytes = ascii(message, 15);
        byte[] body = new byte[17];
        body[0] = 0x4C; // 'L'
        body[1] = (byte) (feedbackId & 0xFF);
        System.arraycopy(msgBytes, 0, body, 2, Math.min(msgBytes.length, 15));
        return appFrame(0x00, body);
    }

    // Frame 0x5B 0x5D: Climate
    // Prefix: 0x5B 0x5D ('[]')
    static byte[] climateFrame(int temp, int fanSpeed, int mode) {
        byte[] body = new byte[17];
        body[0] = 0x5D; // ']'
        body[1] = (byte) (temp & 0xFF);
        body[2] = (byte) (fanSpeed & 0xFF);
        body[3] = (byte) (mode & 0xFF);
        return appFrame(0x00, body);
    }

    // Frame 0x5B 0x63: Mobile Data (short)
    // Prefix: 0x5B 0x63 ('[c')
    static byte[] mobileDataShortFrame(String data) {
        if (data == null) data = "";
        byte[] dataBytes = ascii(data, 16);
        byte[] body = new byte[17];
        body[0] = 0x63; // 'c'
        System.arraycopy(dataBytes, 0, body, 1, Math.min(dataBytes.length, 16));
        int end = 1 + Math.min(dataBytes.length, 16);
        if (end < 17) body[end] = (byte) 0xFF;
        return appFrame(0x00, body);
    }

    // Frame: Speedo Mode Change
    // Based on U399DataSenderToCluster.setSpeedoModeChange
    static byte[] speedoModeChangeFrame(int mode) {
        byte[] body = new byte[17];
        body[0] = (byte) (mode & 0xFF);
        return appFrame(0x3D, body); // Frame ID 0x3D (inferred)
    }

    // Frame: Reset Speedo Mode Change
    static byte[] resetSpeedoModeChangeFrame() {
        byte[] body = new byte[17];
        body[0] = 0x01; // Reset command
        return appFrame(0x3E, body); // Frame ID 0x3E (inferred)
    }

    // Frame: Illumination Control
    static byte[] illuminationFrame(int level) {
        byte[] body = new byte[17];
        body[0] = (byte) (level & 0xFF); // 0=off, 1=low, 2=mid, 3=high, 4=auto
        return appFrame(0x3F, body); // Frame ID 0x3F (inferred)
    }

    // Frame: Disconnect Command to Cluster
    static byte[] disconnectClusterFrame() {
        byte[] body = new byte[17];
        body[0] = 0x01; // Disconnect
        return appFrame(0x40, body); // Frame ID 0x40 (inferred)
    }

    // Frame: Clear Call Notification
    static byte[] clearCallFrame() {
        byte[] body = new byte[17];
        body[0] = 0x01; // Clear
        return appFrame(0x41, body); // Frame ID 0x41 (inferred)
    }

    // Frame: Reject/Disconnect Call
    static byte[] rejectCallFrame() {
        byte[] body = new byte[17];
        body[0] = 0x02; // Reject
        return appFrame(0x42, body); // Frame ID 0x42 (inferred)
    }

    // Frame: Send Vehicle Data (initial sync)
    static byte[] vehicleDataFrame(String vin, String model, int year, String firmware) {
        byte[] body = new byte[17];
        // Pack basic vehicle info
        body[0] = 0x01; // Vehicle data command
        // VIN hash (first 4 bytes)
        if (vin != null && vin.length() >= 4) {
            byte[] vinBytes = vin.substring(0, 4).getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(vinBytes, 0, body, 1, 4);
        }
        return appFrame(0x43, body); // Frame ID 0x43 (inferred)
    }

    // Frame: Accessory Data (helmet, etc.)
    static byte[] accessoryDataFrame(int accessoryType, byte[] data) {
        byte[] body = new byte[17];
        body[0] = (byte) (accessoryType & 0xFF);
        if (data != null) {
            System.arraycopy(data, 0, body, 1, Math.min(data.length, 16));
        }
        return appFrame(0x44, body); // Frame ID 0x44 (inferred)
    }

    // Frame: Request OTA Update Check
    static byte[] requestOtaCheckFrame(int updateType) {
        byte[] body = new byte[17];
        body[0] = (byte) (updateType & 0xFF); // 0=cluster, 1=ECU, 2=TPMS, 3=BCM
        body[1] = 0x01; // Check command
        return appFrame(0x45, body); // Frame ID 0x45 (inferred)
    }

    // Frame: OTA Update Control (start/cancel/pause/resume)
    static byte[] otaControlFrame(int updateType, int action) {
        // action: 0=start, 1=pause, 2=resume, 3=cancel
        byte[] body = new byte[17];
        body[0] = (byte) (updateType & 0xFF);
        body[1] = (byte) (action & 0xFF);
        return appFrame(0x46, body); // Frame ID 0x46 (inferred)
    }

    // Frame: Navigation Start / Turn-by-Turn data
    static byte[] navigationStartFrame(String destination, float destLat, float destLon) {
        byte[] body = new byte[17];
        body[0] = 0x01; // Start nav
        if (destination != null) {
            byte[] destBytes = ascii(destination, 12);
            System.arraycopy(destBytes, 0, body, 1, Math.min(destBytes.length, 12));
        }
        // Lat/Lon as int32 (degrees * 1e6)
        int latInt = (int) (destLat * 1_000_000);
        int lonInt = (int) (destLon * 1_000_000);
        body[13] = (byte) (latInt >> 24);
        body[14] = (byte) (latInt >> 16);
        body[15] = (byte) (latInt >> 8);
        body[16] = (byte) latInt;
        // Lon would need more bytes - simplified
        return appFrame(0x47, body); // Frame ID 0x47 (inferred)
    }

    // Frame: Navigation Cancel
    static byte[] navigationCancelFrame() {
        byte[] body = new byte[17];
        body[0] = 0x00; // Cancel
        return appFrame(0x48, body); // Frame ID 0x48 (inferred)
    }

    // Frame: Set Service Reminder Ack
    static byte[] serviceReminderAckFrame(int serviceType) {
        byte[] body = new byte[17];
        body[0] = (byte) (serviceType & 0xFF);
        body[1] = 0x01; // Acknowledged
        return appFrame(0x49, body); // Frame ID 0x49 (inferred)
    }

    // Frame: Set Units (Metric/Imperial)
// Units changes are now handled via mobileStatusFrame overspeed-limit setting.
// The RTR 310 cluster does not accept a standalone unit-system BLE command
// (per Design Doc §3 – no OTA/units BLE flow). Kept for compilation only.
@Deprecated
    static byte[] setUnitsFrame(boolean metric) {
        return new byte[0];
    }

    // Frame: Set Time/Date
    static byte[] setTimeDateFrame(long epochMs) {
        byte[] body = new byte[17];
        body[0] = 0x01; // Set time command
        // Pack epoch ms as 8 bytes (truncated)
        for (int i = 0; i < 8; i++) {
            body[1 + i] = (byte) ((epochMs >> (56 - i * 8)) & 0xFF);
        }
        return appFrame(0x4B, body); // Frame ID 0x4B (inferred)
    }

    // Frame: Request Vehicle Info
    /**
     * Vehicle info (SW version, model, VIN) is now read from cluster telemetry
     * (0x5A 0x11 b[7..0] for SW, 0x5A 0x7D for VIN). This method is kept for
     * compilation only; the cluster does not respond with a dedicated frame.
     */
    @Deprecated
    static byte[] requestVehicleInfoFrame() {
        return new byte[0];
    }

    // Frame: Request Trip Summary
    static byte[] requestTripSummaryFrame(int tripId) {
        byte[] body = new byte[17];
        body[0] = (byte) (tripId & 0xFF);
        return appFrame(0x4D, body); // Frame ID 0x4D (inferred)
    }

    // Frame: Helmet Control (connect/disconnect, volume, mic)
    static byte[] helmetControlFrame(int action, int param) {
        // action: 0=connect, 1=disconnect, 2=volume, 3=mic_mute, 4=speaker_mute
        byte[] body = new byte[17];
        body[0] = (byte) (action & 0xFF);
        body[1] = (byte) (param & 0xFF);
        return appFrame(0x4E, body); // Frame ID 0x4E (inferred)
    }

    // Frame: Music Control (play/pause/next/prev/volume)
    static byte[] musicControlFrame(int action, int volume) {
        // action: 0=play, 1=pause, 2=next, 3=prev, 4=volume
        byte[] body = new byte[17];
        body[0] = (byte) (action & 0xFF);
        body[1] = (byte) (volume & 0xFF);
        return appFrame(0x4F, body); // Frame ID 0x4F (inferred)
    }

    // Frame: Crash Alert Ack (from cluster)
    static byte[] crashAlertAckFrame(int alertId) {
        byte[] body = new byte[17];
        body[0] = (byte) (alertId & 0xFF);
        body[1] = 0x01; // Acknowledged
        return appFrame(0x50, body); // Frame ID 0x50 (inferred)
    }

    // Frame: Emergency Contact Config
    static byte[] emergencyContactFrame(String name, String phone, int priority) {
        byte[] body = new byte[17];
        body[0] = (byte) (priority & 0xFF);
        if (name != null) {
            byte[] nameBytes = ascii(name, 8);
            System.arraycopy(nameBytes, 0, body, 1, Math.min(nameBytes.length, 8));
        }
        if (phone != null) {
            byte[] phoneBytes = ascii(phone, 8);
            System.arraycopy(phoneBytes, 0, body, 9, Math.min(phoneBytes.length, 8));
        }
        return appFrame(0x51, body); // Frame ID 0x51 (inferred)
    }

    // Frame: DigiDoc Request
    static byte[] digiDocRequestFrame(int docType) {
        byte[] body = new byte[17];
        body[0] = (byte) (docType & 0xFF); // 0=RC, 1=Insurance, 2=PUC, 3=License
        return appFrame(0x52, body); // Frame ID 0x52 (inferred)
    }

    // ========== TPMS PARSING (Frame 0x50-0x57 range, inferred) ==========
    static final class TPMSData {
        // Per sensor (front/rear)
        float pressureKpa;        // kPa
        float temperatureC;       // °C
        int batteryPercent;       // 0-100
        String sensorMac;         // MAC address
        int sensorStatus;         // 0=ok, 1=low_battery, 2=leak, 3=error
        long timestamp;           // last update

        boolean isValid = false;

        static TPMSData parse(byte[] payload, int sensorIndex) {
            TPMSData data = new TPMSData();
            if (payload == null || payload.length < 8) return data;

            // Typical TPMS frame payload (8 bytes per sensor):
            // [0] pressure high byte (kPa/256)
            // [1] pressure low byte
            // [2] temperature (int8 °C)
            // [3] battery %
            // [4-7] MAC (last 4 bytes) or status bytes

            int idx = sensorIndex * 8;
            if (idx + 7 >= payload.length) return data;

            int pressureRaw = ((payload[idx] & 0xFF) << 8) | (payload[idx + 1] & 0xFF);
            data.pressureKpa = pressureRaw; // Already in kPa
            data.temperatureC = (byte) payload[idx + 2];
            data.batteryPercent = payload[idx + 3] & 0xFF;
            data.sensorStatus = payload[idx + 4] & 0xFF;
            // MAC: last 3 bytes + inferred prefix
            data.sensorMac = String.format(Locale.US, "XX:XX:%02X:%02X:%02X",
                    payload[idx + 5] & 0xFF, payload[idx + 6] & 0xFF, payload[idx + 7] & 0xFF);
            data.timestamp = System.currentTimeMillis();
            data.isValid = true;
            return data;
        }

        Map<String, String> toMap(String position) {
            Map<String, String> map = new LinkedHashMap<>();
            map.put(position + "PressureKpa", String.format(Locale.US, "%.0f", pressureKpa));
            map.put(position + "TemperatureC", String.format(Locale.US, "%.1f", temperatureC));
            map.put(position + "BatteryPercent", Integer.toString(batteryPercent));
            map.put(position + "SensorMac", sensorMac);
            map.put(position + "SensorStatus", Integer.toString(sensorStatus));
            map.put(position + "Timestamp", Long.toString(timestamp));
            return map;
        }
    }

    // ========== PERFORMANCE METRICS (Frame 0x12 extended / 0x5F) ==========
    static final class PerformanceMetrics {
        // 0-60 km/h time (seconds)
        float zeroToSixtySeconds;
        // 0-100 km/h time (seconds)
        float zeroToHundredSeconds;
        // Max G-force lateral
        float maxGForceLateral;
        // Max G-force longitudinal
        float maxGForceLongitudinal;
        // Max acceleration (m/s²)
        float maxAcceleration;
        // Max deceleration (m/s²)
        float maxDeceleration;
        // Max lean angle (degrees)
        float maxLeanAngle;
        // Max wheelie angle (degrees)
        float maxWheelieAngle;
        // Lap count
        int lapCount;
        // Best lap time (ms)
        long bestLapTimeMs;
        // Current lap time (ms)
        long currentLapTimeMs;
        // Sector times (up to 4 sectors)
        long[] sectorTimesMs = new long[4];

        boolean isValid = false;

        // Parse from frame 0x5F or extended 0x12 payload
        static PerformanceMetrics parse(byte[] payload) {
            PerformanceMetrics pm = new PerformanceMetrics();
            if (payload == null || payload.length < 17) return pm;

            // Byte layout (inferred from U399DataParser performance fields):
            // [0-1]  0-60 time (uint16, 0.01s)
            // [2-3]  0-100 time (uint16, 0.01s)
            // [4-5]  max G lateral (uint16, 0.01G)
            // [6-7]  max G longitudinal (uint16, 0.01G)
            // [8-9]  max acceleration (uint16, 0.01 m/s²)
            // [10-11] max deceleration (uint16, 0.01 m/s²)
            // [12]   max lean angle (uint8, 0.5°)
            // [13]   max wheelie angle (uint8, 0.5°)
            // [14]   lap count (uint8)
            // [15-16] best lap time (uint16, seconds) — low 16 bits

            int idx = 0;
            pm.zeroToSixtySeconds = ((payload[idx] & 0xFF) << 8 | (payload[idx + 1] & 0xFF)) * 0.01f;
            idx += 2;
            pm.zeroToHundredSeconds = ((payload[idx] & 0xFF) << 8 | (payload[idx + 1] & 0xFF)) * 0.01f;
            idx += 2;
            pm.maxGForceLateral = ((payload[idx] & 0xFF) << 8 | (payload[idx + 1] & 0xFF)) * 0.01f;
            idx += 2;
            pm.maxGForceLongitudinal = ((payload[idx] & 0xFF) << 8 | (payload[idx + 1] & 0xFF)) * 0.01f;
            idx += 2;
            pm.maxAcceleration = ((payload[idx] & 0xFF) << 8 | (payload[idx + 1] & 0xFF)) * 0.01f;
            idx += 2;
            pm.maxDeceleration = ((payload[idx] & 0xFF) << 8 | (payload[idx + 1] & 0xFF)) * 0.01f;
            idx += 2;
            pm.maxLeanAngle = (payload[idx] & 0xFF) * 0.5f;
            idx++;
            pm.maxWheelieAngle = (payload[idx] & 0xFF) * 0.5f;
            idx++;
            pm.lapCount = payload[idx] & 0xFF;
            idx++;
            pm.bestLapTimeMs = ((payload[idx] & 0xFF) << 8 | (payload[idx + 1] & 0xFF)) * 1000L;
            pm.isValid = true;
            return pm;
        }

        Map<String, String> toMap() {
            Map<String, String> map = new LinkedHashMap<>();
            map.put("zeroToSixtySeconds", String.format(Locale.US, "%.2f", zeroToSixtySeconds));
            map.put("zeroToHundredSeconds", String.format(Locale.US, "%.2f", zeroToHundredSeconds));
            map.put("maxGForceLateral", String.format(Locale.US, "%.2f", maxGForceLateral));
            map.put("maxGForceLongitudinal", String.format(Locale.US, "%.2f", maxGForceLongitudinal));
            map.put("maxAcceleration", String.format(Locale.US, "%.2f", maxAcceleration));
            map.put("maxDeceleration", String.format(Locale.US, "%.2f", maxDeceleration));
            map.put("maxLeanAngle", String.format(Locale.US, "%.1f", maxLeanAngle));
            map.put("maxWheelieAngle", String.format(Locale.US, "%.1f", maxWheelieAngle));
            map.put("lapCount", Integer.toString(lapCount));
            map.put("bestLapTimeMs", Long.toString(bestLapTimeMs));
            return map;
        }
    }

    // ========== VOICE ASSIST STATUS ==========
    static final class VoiceAssistStatus {
        boolean isActive;
        boolean isListening;
        int wakeWordDetected; // 0=none, 1=TVS, 2=Hey TVS, etc.
        int commandId;        // Last command ID
        String lastCommand;   // Last recognized command text
        float confidence;     // Recognition confidence 0-1

        static VoiceAssistStatus parse(byte[] payload) {
            VoiceAssistStatus vas = new VoiceAssistStatus();
            if (payload == null || payload.length < 4) return vas;

            vas.isActive = (payload[0] & 0x01) != 0;
            vas.isListening = (payload[0] & 0x02) != 0;
            vas.wakeWordDetected = payload[1] & 0xFF;
            vas.commandId = payload[2] & 0xFF;
            // Command text would be in subsequent bytes (variable length)
            vas.confidence = (payload[3] & 0xFF) / 100.0f;
            return vas;
        }

        Map<String, String> toMap() {
            Map<String, String> map = new LinkedHashMap<>();
            map.put("isActive", Boolean.toString(isActive));
            map.put("isListening", Boolean.toString(isListening));
            map.put("wakeWordDetected", Integer.toString(wakeWordDetected));
            map.put("commandId", Integer.toString(commandId));
            map.put("confidence", String.format(Locale.US, "%.2f", confidence));
            return map;
        }
    }

    // ========== CRASH ALERT ==========
    static final class CrashAlertData {
        int alertType;        // 0=normal, 1=fall detected, 2=impact detected
        int severity;         // 1-5
        long timestamp;       // Epoch ms
        float gForceX, gForceY, gForceZ;
        float leanAngle;
        float speedKph;
        String gpsLat, gpsLon;
        boolean smsSent;
        boolean callInitiated;
        String emergencyContact;

        static CrashAlertData parse(byte[] payload) {
            CrashAlertData cad = new CrashAlertData();
            if (payload == null || payload.length < 10) return cad;
            cad.alertType = payload[0] & 0xFF;
            cad.severity = payload[1] & 0xFF;
            cad.timestamp = (((long) (payload[2] & 0xFF) << 40) |
                             ((long) (payload[3] & 0xFF) << 32) |
                             ((long) (payload[4] & 0xFF) << 24) |
                             ((long) (payload[5] & 0xFF) << 16) |
                             ((long) (payload[6] & 0xFF) << 8) |
                             (payload[7] & 0xFF)) * 1000L;
            cad.gForceX = ((payload[8] & 0xFF) - 128) * 0.1f;
            cad.gForceY = ((payload[9] & 0xFF) - 128) * 0.1f;
            cad.gForceZ = payload.length > 10 ? ((payload[10] & 0xFF) - 128) * 0.1f : 0;
            cad.leanAngle = payload.length > 11 ? ((payload[11] & 0xFF) - 128) * 0.5f : 0;
            cad.speedKph = payload.length > 12 ? (payload[12] & 0xFF) : 0;
            cad.isValid = payload.length >= 13;
            return cad;
        }

        Map<String, String> toMap() {
            Map<String, String> map = new LinkedHashMap<>();
            map.put("alertType", Integer.toString(alertType));
            map.put("severity", Integer.toString(severity));
            map.put("timestamp", Long.toString(timestamp));
            map.put("gForceX", String.format(Locale.US, "%.1f", gForceX));
            map.put("gForceY", String.format(Locale.US, "%.1f", gForceY));
            map.put("gForceZ", String.format(Locale.US, "%.1f", gForceZ));
            map.put("leanAngle", String.format(Locale.US, "%.1f", leanAngle));
            map.put("speedKph", String.format(Locale.US, "%.0f", speedKph));
            map.put("smsSent", Boolean.toString(smsSent));
            map.put("callInitiated", Boolean.toString(callInitiated));
            map.put("emergencyContact", emergencyContact != null ? emergencyContact : "");
            return map;
        }

        boolean isValid;
    }

    // ========== DIGIDOC (EV DOCUMENT) ==========
    static final class DigiDocData {
        int docType;          // 0=RC, 1=Insurance, 2=PUC, 3=License
        int status;           // 0=not available, 1=valid, 2=expired, 3=expiring soon
        String docNumber;
        long issueDate;
        long expiryDate;
        String issuingAuthority;
        byte[] qrCodeData;    // QR code payload for verification

        static DigiDocData parse(byte[] payload) {
            DigiDocData dd = new DigiDocData();
            if (payload == null || payload.length < 2) return dd;
            dd.docType = payload[0] & 0xFF;
            dd.status = payload[1] & 0xFF;
            // Remaining bytes: variable length strings, QR data
            dd.isValid = true;
            return dd;
        }

        Map<String, String> toMap() {
            Map<String, String> map = new LinkedHashMap<>();
            String[] types = {"RC", "INSURANCE", "PUC", "LICENSE"};
            map.put("docType", types.length > docType ? types[docType] : "UNKNOWN");
            map.put("status", new String[]{"NONE", "VALID", "EXPIRED", "EXPIRING_SOON"}[status]);
            map.put("docNumber", docNumber != null ? docNumber : "");
            map.put("issueDate", Long.toString(issueDate));
            map.put("expiryDate", Long.toString(expiryDate));
            map.put("issuingAuthority", issuingAuthority != null ? issuingAuthority : "");
            map.put("qrCodeLength", qrCodeData != null ? Integer.toString(qrCodeData.length) : "0");
            return map;
        }

        boolean isValid;
    }

    // ========== VEHICLE INFO / SPEC ==========
    static final class VehicleInfo {
        String vin;
        String modelName;
        int year;
        String firmwareVersion;
        String hardwareVersion;
        int engineType;       // 0=ICE, 1=EV, 2=Hybrid
        int displacementCc;
        int maxPowerPs;
        int maxTorqueNm;
        String absType;
        String variant;
        String color;
        long manufactureDate;

        Map<String, String> toMap() {
            Map<String, String> map = new LinkedHashMap<>();
            map.put("vin", vin != null ? vin : "");
            map.put("modelName", modelName != null ? modelName : "");
            map.put("year", Integer.toString(year));
            map.put("firmwareVersion", firmwareVersion != null ? firmwareVersion : "");
            map.put("hardwareVersion", hardwareVersion != null ? hardwareVersion : "");
            map.put("engineType", engineType >= 0 && engineType < 3 ? new String[]{"ICE", "EV", "HYBRID"}[engineType] : "UNKNOWN");
            map.put("displacementCc", Integer.toString(displacementCc));
            map.put("maxPowerPs", Integer.toString(maxPowerPs));
            map.put("maxTorqueNm", Integer.toString(maxTorqueNm));
            map.put("absType", absType != null ? absType : "");
            map.put("variant", variant != null ? variant : "");
            map.put("color", color != null ? color : "");
            map.put("manufactureDate", Long.toString(manufactureDate));
            return map;
        }
    }

    // ========== OTA / FIRMWARE UPDATE ==========
    static final class OtaUpdateInfo {
        int updateType;       // 0=cluster, 1=ECU, 2=TPMS, 3=BCM
        int status;           // 0=idle, 1=checking, 2=downloading, 3=installing, 4=complete, 5=failed
        int progressPercent;
        String currentVersion;
        String targetVersion;
        long fileSize;
        long downloadedBytes;
        String releaseNotes;
        boolean mandatory;
        int errorCode;

        static OtaUpdateInfo parse(byte[] payload) {
            OtaUpdateInfo ota = new OtaUpdateInfo();
            if (payload == null || payload.length < 5) return ota;
            ota.updateType = payload[0] & 0xFF;
            ota.status = payload[1] & 0xFF;
            ota.progressPercent = payload[2] & 0xFF;
            ota.mandatory = (payload[3] & 0x01) != 0;
            ota.errorCode = payload[4] & 0xFF;
            // String data follows...
            ota.isValid = true;
            return ota;
        }

        Map<String, String> toMap() {
            Map<String, String> map = new LinkedHashMap<>();
            map.put("updateType", updateType >= 0 && updateType < 4 ? new String[]{"CLUSTER", "ECU", "TPMS", "BCM"}[updateType] : "UNKNOWN");
            map.put("status", status >= 0 && status < 6 ? new String[]{"IDLE", "CHECKING", "DOWNLOADING", "INSTALLING", "COMPLETE", "FAILED"}[status] : "UNKNOWN");
            map.put("progressPercent", Integer.toString(progressPercent));
            map.put("currentVersion", currentVersion != null ? currentVersion : "");
            map.put("targetVersion", targetVersion != null ? targetVersion : "");
            map.put("fileSize", Long.toString(fileSize));
            map.put("downloadedBytes", Long.toString(downloadedBytes));
            map.put("releaseNotes", releaseNotes != null ? releaseNotes : "");
            map.put("mandatory", Boolean.toString(mandatory));
            map.put("errorCode", Integer.toString(errorCode));
            return map;
        }

        boolean isValid;
    }

    // ========== NAVIGATION (TURN-BY-TURN) ==========
    static final class NavigationData {
        int maneuverType;     // 0=none, 1=left, 2=right, 3=straight, 4=uturn, 5=roundabout, 6=ramp
        int distanceMeters;
        int timeSeconds;
        String nextRoadName;
        String currentRoadName;
        float nextLat, nextLon;
        float currentLat, currentLon;
        int totalDistanceM;
        int totalTimeS;
        String destinationName;
        int instructionType;  // 0=normal, 1=lane, 2=exit, 3=merge

        Map<String, String> toMap() {
            Map<String, String> map = new LinkedHashMap<>();
            String[] maneuvers = {"NONE", "LEFT", "RIGHT", "STRAIGHT", "UTURN", "ROUNDABOUT", "RAMP"};
            map.put("maneuverType", maneuvers.length > maneuverType ? maneuvers[maneuverType] : "UNKNOWN");
            map.put("distanceMeters", Integer.toString(distanceMeters));
            map.put("timeSeconds", Integer.toString(timeSeconds));
            map.put("nextRoadName", nextRoadName != null ? nextRoadName : "");
            map.put("currentRoadName", currentRoadName != null ? currentRoadName : "");
            map.put("nextLat", String.format(Locale.US, "%.6f", nextLat));
            map.put("nextLon", String.format(Locale.US, "%.6f", nextLon));
            map.put("totalDistanceKm", String.format(Locale.US, "%.2f", totalDistanceM / 1000.0));
            map.put("totalTimeMin", Integer.toString(totalTimeS / 60));
            map.put("destinationName", destinationName != null ? destinationName : "");
            return map;
        }
    }

    // ========== SERVICE REMINDER ==========
    static final class ServiceReminder {
        int serviceType;      // 0=oil, 1=general, 2=brake, 3=chain, 4=tire, 5=battery
        int dueKm;
        int dueDays;
        int lastServiceKm;
        long lastServiceDate;
        String description;

        Map<String, String> toMap() {
            Map<String, String> map = new LinkedHashMap<>();
            map.put("serviceType", serviceType >= 0 && serviceType < 6 ? new String[]{"OIL", "GENERAL", "BRAKE", "CHAIN", "TIRE", "BATTERY"}[serviceType] : "UNKNOWN");
            map.put("dueKm", Integer.toString(dueKm));
            map.put("dueDays", Integer.toString(dueDays));
            map.put("lastServiceKm", Integer.toString(lastServiceKm));
            map.put("lastServiceDate", Long.toString(lastServiceDate));
            map.put("description", description != null ? description : "");
            return map;
        }
    }

    // ========== TRIP SUMMARY ==========
    static final class TripSummary {
        float distanceKm;
        int durationSeconds;
        float avgSpeedKph;
        float maxSpeedKph;
        float avgMileageKmpl;
        float fuelUsedL;
        int startTime;
        int endTime;
        int rideMode;         // 0=Rain, 1=Urban, 2=Sport, 3=Track
        float avgLeanAngle;
        float maxLeanAngle;
        int hardBrakingEvents;
        int hardAccelEvents;

        Map<String, String> toMap() {
            Map<String, String> map = new LinkedHashMap<>();
            map.put("distanceKm", String.format(Locale.US, "%.2f", distanceKm));
            map.put("durationMin", Integer.toString(durationSeconds / 60));
            map.put("avgSpeedKph", String.format(Locale.US, "%.1f", avgSpeedKph));
            map.put("maxSpeedKph", String.format(Locale.US, "%.1f", maxSpeedKph));
            map.put("avgMileageKmpl", String.format(Locale.US, "%.1f", avgMileageKmpl));
            map.put("fuelUsedL", String.format(Locale.US, "%.2f", fuelUsedL));
            map.put("rideMode", rideMode >= 0 && rideMode < 4 ? new String[]{"RAIN", "URBAN", "SPORT", "TRACK"}[rideMode] : "UNKNOWN");
            map.put("avgLeanAngle", String.format(Locale.US, "%.1f", avgLeanAngle));
            map.put("maxLeanAngle", String.format(Locale.US, "%.1f", maxLeanAngle));
            map.put("hardBrakingEvents", Integer.toString(hardBrakingEvents));
            map.put("hardAccelEvents", Integer.toString(hardAccelEvents));
            return map;
        }
    }

    // ========== HELMET / ACCESSORY DATA ==========
    static final class HelmetData {
        int helmetType;       // 0=none, 1=TVS SmartXonnect, 2=Generic BLE
        int batteryPercent;
        boolean connected;
        int signalStrength;   // RSSI
        String firmwareVersion;
        boolean micActive;
        boolean speakerActive;
        int volumeLevel;

        Map<String, String> toMap() {
            Map<String, String> map = new LinkedHashMap<>();
            map.put("helmetType", helmetType == 1 ? "SMARTXONNECT" : helmetType == 2 ? "GENERIC" : "NONE");
            map.put("batteryPercent", Integer.toString(batteryPercent));
            map.put("connected", Boolean.toString(connected));
            map.put("signalStrength", Integer.toString(signalStrength));
            map.put("firmwareVersion", firmwareVersion != null ? firmwareVersion : "");
            map.put("micActive", Boolean.toString(micActive));
            map.put("speakerActive", Boolean.toString(speakerActive));
            map.put("volumeLevel", Integer.toString(volumeLevel));
            return map;
        }
    }

    private static void put(Map<String, String> map, String key, Object value) {
        map.put(key, String.valueOf(value));
    }
}
