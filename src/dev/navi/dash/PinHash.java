package dev.navi.dash;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.spec.KeySpec;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** 専用機の管理用PIN。そのまま保存せず、計算した値だけを保存する（SpacePad専用機と同じ作り）。 */
final class PinHash {
    private static final int ITERATIONS = 100_000;
    private static final int FREE_FAILURES = 5;
    static final long MAX_WAIT_MS = 15 * 60_000L;

    private PinHash() { }

    static boolean isValid(String pin) {
        if (pin == null || pin.length() < 4 || pin.length() > 8) return false;
        for (int i = 0; i < pin.length(); i++) if (pin.charAt(i) < '0' || pin.charAt(i) > '9') return false;
        return true;
    }

    static String create(String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return hex(salt) + ":" + hex(derive(pin, salt));
    }

    static boolean matches(String pin, String stored) {
        if (!isValid(pin) || stored == null) return false;
        String[] parts = stored.split(":");
        if (parts.length != 2) return false;
        try {
            return MessageDigest.isEqual(bytes(parts[1]), derive(pin, bytes(parts[0])));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** 続けて5回間違えたら30秒待たせる。そのあとは間違えるたびに倍にし、最長は15分。 */
    static long waitAfter(int failures) {
        if (failures < FREE_FAILURES) return 0;
        return Math.min(30_000L << Math.min(failures - FREE_FAILURES, 10), MAX_WAIT_MS);
    }

    private static byte[] derive(String pin, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret((KeySpec) spec).getEncoded();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        } finally {
            spec.clearPassword();
        }
    }

    private static String hex(byte[] data) {
        StringBuilder s = new StringBuilder();
        for (byte b : data) s.append(String.format("%02x", b & 0xff));
        return s.toString();
    }

    private static byte[] bytes(String text) {
        if (text.isEmpty() || text.length() % 2 != 0) throw new IllegalArgumentException();
        byte[] out = new byte[text.length() / 2];
        for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(text.substring(i * 2, i * 2 + 2), 16);
        return out;
    }
}
