package com.rtrlink.android;

/**
 * Masks and unmasks bike frames. Every byte between the two header bytes and the 0xFF trailer is XORed
 * with 0xEA, so masking and unmasking are the same step. See docs/bike_ble_protocol.md.
 */
final class U399EncryptDecryptUtils {
    private static final int KEY = 0xEA;
    private static final int BODY = 17;

    private U399EncryptDecryptUtils() { }

    static byte[] encryptData(byte[] frame) { return mask(frame); }
    static byte[] decryptData(byte[] frame) { return mask(frame); }

    /** A 20-byte phone-to-bike frame, header 0x5B. A long body is cut to 17 bytes. */
    static byte[] createEncryptedAppFrame(int id, byte[] body) {
        byte[] f = new byte[20];
        f[0] = 0x5B;
        f[1] = (byte) id;
        if (body != null) System.arraycopy(body, 0, f, 2, Math.min(body.length, BODY));
        f[19] = (byte) 0xFF;
        return mask(f);
    }

    /** A document frame, header 0x5A, as long as its body needs. */
    static byte[] createEncryptedDocFrame(int id, byte[] body) {
        byte[] f = new byte[body.length + 3];
        f[0] = 0x5A;
        f[1] = (byte) id;
        System.arraycopy(body, 0, f, 2, body.length);
        f[f.length - 1] = (byte) 0xFF;
        return mask(f);
    }

    private static byte[] mask(byte[] frame) {
        if (frame == null) return new byte[0];
        byte[] out = frame.clone();
        for (int i = 2; i < out.length - 1; i++) out[i] ^= (byte) KEY;
        return out;
    }
}
