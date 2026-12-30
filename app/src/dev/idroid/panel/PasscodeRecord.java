// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** passcode.key, the kernel's record of iOS's passcode (kernel/passcode.h): only whether a code is the one. */
final class PasscodeRecord {
    static final int SIZE = 72;
    private static final int MAGIC = 0x43504449;

    /** Whether `code` is the passcode of `record`, without counting as an attempt of iOS's. Slow. */
    static boolean matches(byte[] record, String code) throws GeneralSecurityException {
        if (record.length != SIZE || code.isEmpty()) return false;
        ByteBuffer b = ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN);
        int magic = b.getInt(), rounds = b.getInt();
        if (magic != MAGIC || rounds < 1000 || rounds > 1_000_000) return false;
        byte[] salt = Arrays.copyOfRange(record, 24, 40), hash = Arrays.copyOfRange(record, 40, 72);
        PBEKeySpec spec = new PBEKeySpec(code.toCharArray(), salt, rounds, 256);
        try {
            return MessageDigest.isEqual(hash,
                    SecretKeyFactory.getInstance("PBKDF2WithHmacSHA512").generateSecret(spec).getEncoded());
        } finally {
            spec.clearPassword();
        }
    }

    private PasscodeRecord() {
    }
}
