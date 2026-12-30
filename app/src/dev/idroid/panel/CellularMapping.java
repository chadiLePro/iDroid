// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Android's cellular status in iOS's terms (CellularLink, kernel/cellular.h). */
final class CellularMapping {
    static final int CARRIER_BYTES = 61;
    static final int STATUS_NONE = 0;
    static final int STATUS_CONNECTED = 5;
    private static final int STATUS_NO_SERVICE = 2;

    private CellularMapping() {}

    static int status(boolean radioOff, boolean callsInService, int type) {
        // Android may report the radio off before it clears the last reported network type.
        if (radioOff) return STATUS_NONE;
        // A data-only SIM may have a network even when it has no call service.
        return callsInService || type != 0 ? STATUS_CONNECTED : STATUS_NO_SERVICE;
    }

    /**
     * iOS's number for the network type (STStatusBarDataCellularEntry's), from Android's
     * TelephonyManager.NETWORK_TYPE_* and TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_*.
     */
    static int type(int network, int override) {
        if (network == 18) return 0;               // IWLAN: calls over Wi-Fi
        switch (override) {
            case 1: return 6;                      // LTE_CA: iOS has no glyph for its LTE+ (9)
            case 2: return 7;                      // LTE_ADVANCED_PRO: 5GE
            case 3: return 10;                     // NR_NSA: 5G
            case 4: case 5: return 11;             // NR_NSA_MMWAVE, NR_ADVANCED: 5G+
        }
        switch (network) {
            case 1: case 16: return 2;             // GPRS, GSM
            case 2: return 3;                      // EDGE
            case 4: case 7: return 1;              // CDMA, 1xRTT
            case 3: case 5: case 6: case 8: case 9: case 10: case 12: case 14: case 15: case 17:
                return 4;                          // UMTS, EVDO, HSPA, eHRPD, HSPA+, TD-SCDMA: 3G
            case 13: return 6;                     // LTE
            case 20: return 10;                    // NR: 5G
            default: return 0;
        }
    }

    /** Whether iOS shows a card: one without service, as a disabled one is, only where no other has any. */
    static boolean shown(int status, boolean anyConnected) {
        return status != STATUS_NONE && (status == STATUS_CONNECTED || !anyConnected);
    }

    /** The first of a card's names that says something. */
    static String name(String... names) {
        for (String name : names) if (name != null && !name.trim().isEmpty()) return name;
        return "";
    }

    /** The carrier's name in UTF-8 with a NUL after it, cut between characters where it is too long. */
    static byte[] carrier(String name) {
        byte[] utf8 = name.trim().getBytes(StandardCharsets.UTF_8);
        int end = Math.min(utf8.length, CARRIER_BYTES - 1);
        while (end < utf8.length && end > 0 && (utf8[end] & 0xc0) == 0x80) end--;
        return Arrays.copyOf(Arrays.copyOf(utf8, end), CARRIER_BYTES);
    }

    // The 'IDCS' record's bits (kernel/cellular.h).
    static final int KNOWN = 1 << 31, DATA_ON = 1, ROAMING_ON = 2, SUPPORTS_5G = 4, AIRPLANE_ON = 8, RATE_SHIFT = 4;
    static final int RATE_LTE = 3, RATE_5G = 4;  // iOS's CTDataRate
    // TelephonyManager.NETWORK_TYPE_BITMASK_*, as the radio's settings take them.
    static final long LTE = 1L << 12 | 1L << 18, NR = 1L << 19;

    /** `allowed`: the network types the user lets the phone use; 0: Android does not say. */
    static int settings(boolean data, boolean roaming, long allowed, long radio) {
        boolean can = radio == 0 || (radio & NR) != 0 || (allowed & NR) != 0;
        int rate = can && (allowed == 0 || (allowed & NR) != 0) ? RATE_5G : RATE_LTE;
        return KNOWN | (data ? DATA_ON : 0) | (roaming ? ROAMING_ON : 0) | (can ? SUPPORTS_5G : 0)
                | rate << RATE_SHIFT;
    }

    /** Where a count goes among: iDroid's at home, iDroid's roaming, the others' at home, the others' roaming. */
    static int usage(boolean mine, boolean roaming) {
        return (mine ? 0 : 2) + (roaming ? 1 : 0);
    }

    /** The network types for the fastest one the user picked in iOS; older ones stay as they are. */
    static long allowed(long now, int rate) {
        return rate == RATE_5G ? now | LTE | NR : (now | LTE) & ~NR;
    }
}
