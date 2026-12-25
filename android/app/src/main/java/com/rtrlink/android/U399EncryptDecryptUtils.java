package com.rtrlink.android;

import java.util.Arrays;

/**
 * U399/U368 Encryption/Decryption Utility
 * Ported from TVS Connect APK: com.tvsm.connect.bluetooth.security.U399EncryptDecryptDataUtils
 * 
 * Frame format on wire:
 * - Byte 0: Header byte 1 (preserved, not encrypted)
 * - Byte 1: Header byte 2 (preserved, not encrypted)
 * - Bytes 2 to length-2: Payload (XOR encrypted with per-position key)
 * - Byte length-1: Trailer 0xFF (preserved, not encrypted)
 * 
 * For U399/U368, the key byte array is 20 bytes all set to 0xEA.
 * The per-position key for payload index i is keyByteArray[i] = 0xEA.
 */
public final class U399EncryptDecryptUtils {

    private U399EncryptDecryptUtils() { }

    // Static key byte array (20 bytes, all 0xEA) - matches TVS Connect APK exactly
    private static final byte[] KEY_BYTE_ARRAY = new byte[20];
    static {
        Arrays.fill(KEY_BYTE_ARRAY, (byte) 0xEA);
    }

    // Valid dummy byte array for testing: [0x55, 0xFF]
    public static final byte[] VALID_DUMMY_BYTE_ARRAY = new byte[] { (byte) 0x55, (byte) 0xFF };

    // Valid dummy encrypted byte array (20 bytes) - matches TVS Connect APK
    public static final byte[] VALID_DUMMY_ENCRYPTED_BYTE_ARRAY = new byte[] {
        (byte) 0x5A, (byte) 0x10, (byte) 0x6B, (byte) 0x10, (byte) 0x10, (byte) 0x10,
        (byte) 0xEA, (byte) 0x10, (byte) 0x10, (byte) 0x10, (byte) 0x10, (byte) 0x10,
        (byte) 0x10, (byte) 0x10, (byte) 0x10, (byte) 0x10, (byte) 0x10, (byte) 0x10,
        (byte) 0x10, (byte) 0xFF
    };

    /**
     * Get the per-position key byte array for a given payload length.
     * For U399/U368, returns an array of the given length filled with 0xEA.
     */
    private static byte[] getKeyByteArray(int length) {
        byte[] key = new byte[length];
        Arrays.fill(key, (byte) 0xEA);
        return key;
    }

    /**
     * Decrypt a frame received from the cluster.
     * 
     * @param encryptedFrame The encrypted frame as received (includes headers and trailer)
     * @return Decrypted frame with payload XOR-decrypted, headers and trailer preserved
     */
    public static byte[] decryptData(byte[] encryptedFrame) {
        if (encryptedFrame == null || encryptedFrame.length < 3) {
            return encryptedFrame != null ? encryptedFrame.clone() : new byte[0];
        }

        // Preserve first 2 bytes (headers)
        byte header1 = encryptedFrame[0];
        byte header2 = encryptedFrame[1];

        // Preserve last byte (trailer 0xFF)
        byte trailer = encryptedFrame[encryptedFrame.length - 1];

        // Extract payload (bytes 2 to length-2)
        int payloadLength = encryptedFrame.length - 3; // -3 for header1, header2, trailer
        if (payloadLength <= 0) {
            // Frame too short, return as-is with headers/trailer
            byte[] result = new byte[encryptedFrame.length];
            System.arraycopy(encryptedFrame, 0, result, 0, encryptedFrame.length);
            return result;
        }

        byte[] encryptedPayload = Arrays.copyOfRange(encryptedFrame, 2, 2 + payloadLength);

        // Get per-position key for this payload length
        byte[] key = getKeyByteArray(payloadLength);

        // XOR decrypt payload
        byte[] decryptedPayload = new byte[payloadLength];
        for (int i = 0; i < payloadLength; i++) {
            decryptedPayload[i] = (byte) (encryptedPayload[i] ^ key[i]);
        }

        // Reconstruct: header1 + header2 + decryptedPayload + trailer
        byte[] result = new byte[encryptedFrame.length];
        result[0] = header1;
        result[1] = header2;
        System.arraycopy(decryptedPayload, 0, result, 2, payloadLength);
        result[result.length - 1] = trailer;

        return result;
    }

    /**
     * Encrypt a frame to send to the cluster.
     * 
     * @param plainFrame The plaintext frame (includes headers and trailer 0xFF)
     * @return Encrypted frame with payload XOR-encrypted, headers and trailer preserved
     */
    public static byte[] encryptData(byte[] plainFrame) {
        if (plainFrame == null || plainFrame.length < 3) {
            return plainFrame != null ? plainFrame.clone() : new byte[0];
        }

        // Preserve first 2 bytes (headers)
        byte header1 = plainFrame[0];
        byte header2 = plainFrame[1];

        // Preserve last byte (trailer 0xFF)
        byte trailer = plainFrame[plainFrame.length - 1];

        // Extract payload (bytes 2 to length-2)
        int payloadLength = plainFrame.length - 3;
        if (payloadLength <= 0) {
            byte[] result = new byte[plainFrame.length];
            System.arraycopy(plainFrame, 0, result, 0, plainFrame.length);
            return result;
        }

        byte[] plainPayload = Arrays.copyOfRange(plainFrame, 2, 2 + payloadLength);

        // Get per-position key for this payload length
        byte[] key = getKeyByteArray(payloadLength);

        // XOR encrypt payload
        byte[] encryptedPayload = new byte[payloadLength];
        for (int i = 0; i < payloadLength; i++) {
            encryptedPayload[i] = (byte) (plainPayload[i] ^ key[i]);
        }

        // Reconstruct: header1 + header2 + encryptedPayload + trailer
        byte[] result = new byte[plainFrame.length];
        result[0] = header1;
        result[1] = header2;
        System.arraycopy(encryptedPayload, 0, result, 2, payloadLength);
        result[result.length - 1] = trailer;

        return result;
    }

    /**
     * Create an encrypted app frame (0x5B header) for outgoing commands.
     * This is the standard frame format for most app->bike commands.
     * 
     * @param frameId The frame ID (command type)
     * @param body The payload body (max 17 bytes)
     * @return Encrypted 20-byte frame ready to send
     */
    public static byte[] createEncryptedAppFrame(int frameId, byte[] body) {
        // Build plaintext frame: [0x5B][frameId][body padded to 17 bytes][0xFF]
        byte[] plainFrame = new byte[20];
        plainFrame[0] = 0x5B;
        plainFrame[1] = (byte) frameId;
        if (body != null) {
            int copyLen = Math.min(body.length, 17);
            System.arraycopy(body, 0, plainFrame, 2, copyLen);
        }
        // Bytes 2+17 = 19 are already 0 (padding)
        plainFrame[19] = (byte) 0xFF;

        return encryptData(plainFrame);
    }

    /**
     * Create an encrypted navigation frame (0x5A header) for regular bikes.
     * 
     * @param frameId The frame ID (e.g., 0x4E for navigation instruction)
     * @param body The payload body (max 17 bytes for 20-byte frame)
     * @return Encrypted frame ready to send
     */
    public static byte[] createEncryptedNavFrame(int frameId, byte[] body) {
        // Standard 20-byte frame with 0x5A header
        byte[] plainFrame = new byte[20];
        plainFrame[0] = 0x5A;
        plainFrame[1] = (byte) frameId;
        if (body != null) {
            int copyLen = Math.min(body.length, 17);
            System.arraycopy(body, 0, plainFrame, 2, copyLen);
        }
        plainFrame[19] = (byte) 0xFF;

        return encryptData(plainFrame);
    }

    /**
     * Create an encrypted document frame (variable length, 0x5A header).
     * Used for DigiDocs (0x53 init, 0x55 chunks).
     */
    public static byte[] createEncryptedDocFrame(int frameId, byte[] body) {
        // Frame: [0x5A][frameId][body][0xFF]
        byte[] plainFrame = new byte[2 + body.length + 1];
        plainFrame[0] = 0x5A;
        plainFrame[1] = (byte) frameId;
        System.arraycopy(body, 0, plainFrame, 2, body.length);
        plainFrame[plainFrame.length - 1] = (byte) 0xFF;

        return encryptData(plainFrame);
    }

    /**
     * Decrypt an incoming notification frame from the cluster.
     * Handles both 0x5B and 0x5A header frames.
     */
    public static byte[] decryptNotification(byte[] raw) {
        return decryptData(raw);
    }
}
