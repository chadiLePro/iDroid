// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** The app lock's code: how it is kept (salted and stretched, never itself), and how soon it may be tried again. */
final class LockCode {
    static final int DIGITS = 6;
    static final int ROUNDS = 120_000;
    /** Wrong codes that cost nothing. */
    static final int FREE_TRIES = 5;

    private LockCode() { }

    static boolean valid(String code) {
        if (code == null || code.length() != DIGITS) return false;
        for (int i = 0; i < DIGITS; i++) if (code.charAt(i) < '0' || code.charAt(i) > '9') return false;
        return true;
    }

    static String seal(String code) throws GeneralSecurityException {
        if (!valid(code)) throw new IllegalArgumentException("not a code");
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        return ROUNDS + ":" + Base64.getEncoder().encodeToString(salt) + ":"
                + Base64.getEncoder().encodeToString(stretch(code, salt, ROUNDS));
    }

    static boolean matches(String code, String sealed) throws GeneralSecurityException {
        if (!valid(code) || sealed == null) return false;
        String[] part = sealed.split(":");
        if (part.length != 3) return false;
        try {
            int rounds = Integer.parseInt(part[0]);
            if (rounds < 1 || rounds > 10_000_000) return false;
            return MessageDigest.isEqual(stretch(code, Base64.getDecoder().decode(part[1]), rounds),
                    Base64.getDecoder().decode(part[2]));
        } catch (IllegalArgumentException damaged) {
            return false;
        }
    }

    private static byte[] stretch(String code, byte[] salt, int rounds) throws GeneralSecurityException {
        PBEKeySpec spec = new PBEKeySpec(code.toCharArray(), salt, rounds, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    /** How long after the last of `wrong` wrong codes the next may be tried, in milliseconds. */
    static long delay(int wrong) {
        if (wrong < FREE_TRIES) return 0;
        switch (wrong - FREE_TRIES) {
            case 0: return 60_000;
            case 1: return 5 * 60_000;
            default: return 15 * 60_000;
        }
    }

    /** What is left of that wait. A clock set back since then starts it again. */
    static long remaining(int wrong, long lastWrong, long now) {
        long delay = delay(wrong);
        if (delay == 0) return 0;
        return now < lastWrong ? delay : Math.max(0, lastWrong + delay - now);
    }

    /** Leaving for a moment (a permission, Shizuku) does not ask again; the screen going off always does. */
    static final long GRACE_MS = 10_000;

    static boolean asksAgain(boolean screenWentOff, long leftAt, long now) {
        return screenWentOff || now < leftAt || now - leftAt >= GRACE_MS;
    }
}
