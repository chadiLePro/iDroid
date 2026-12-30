// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.nio.charset.StandardCharsets;

public final class CellularMappingTest {
    private static void type(int network, int override, int expected) {
        int got = CellularMapping.type(network, override);
        if (got != expected)
            throw new AssertionError("network " + network + ", override " + override + ": " + got + ", not " + expected);
    }

    private static void status(boolean radioOff, boolean callsInService, int type, int expected) {
        int got = CellularMapping.status(radioOff, callsInService, type);
        if (got != expected)
            throw new AssertionError("radioOff " + radioOff + ", callsInService " + callsInService
                    + ", type " + type + ": " + got + ", not " + expected);
    }

    private static void carrier(String name, String expected) {
        byte[] b = CellularMapping.carrier(name);
        if (b.length != CellularMapping.CARRIER_BYTES || b[b.length - 1] != 0)
            throw new AssertionError(name + ": no NUL-terminated field");
        String got = new String(b, StandardCharsets.UTF_8).replace("\0", "");
        if (!got.equals(expected)) throw new AssertionError(name + ": " + got);
    }

    private static String repeat(String s, int n) {
        StringBuilder b = new StringBuilder();
        while (n-- > 0) b.append(s);
        return b.toString();
    }

    public static void main(String[] args) {
        type(0, 0, 0);     // unknown
        type(2, 0, 3);     // EDGE
        type(15, 0, 4);    // HSPA+
        type(13, 0, 6);    // LTE
        type(13, 1, 6);    // LTE with carrier aggregation
        type(13, 3, 10);   // LTE with 5G beside it
        type(20, 0, 10);   // 5G alone
        type(20, 5, 11);
        type(18, 1, 0);    // calls over Wi-Fi are no mobile network

        if (!CellularMapping.shown(5, true) || CellularMapping.shown(2, true) || !CellularMapping.shown(2, false)
                || CellularMapping.shown(0, false)) throw new AssertionError("shown cards");
        if (!"BASE".equals(CellularMapping.name(null, " ", "BASE", "x")) || !CellularMapping.name((String) null).isEmpty())
            throw new AssertionError("carrier name");
        status(false, true, 0, 5);     // voice service without a data type
        status(false, false, 6, 5);    // data-only LTE still counts as service
        status(false, false, 0, 2);    // no service while the radio is on
        status(true, false, 0, 0);     // radio off, no cached type
        status(true, false, 10, 0);    // radio off before Android clears the previous 5G type

        long proximus = CellularMapping.LTE | CellularMapping.NR | 1 << 14;
        int five = CellularMapping.settings(true, false, proximus, proximus);
        if (five != (1 << 31 | 1 | 4 | 4 << 4) || CellularMapping.settings(true, false, 0, 0) != five)
            throw new AssertionError("5G allowed, or not known");
        long four = CellularMapping.allowed(proximus, CellularMapping.RATE_LTE);
        if (four != (CellularMapping.LTE | 1 << 14) || CellularMapping.allowed(four, CellularMapping.RATE_5G) != proximus
                || CellularMapping.settings(false, true, four, proximus) != (1 << 31 | 2 | 4 | 3 << 4))
            throw new AssertionError("no faster than LTE");
        if (CellularMapping.usage(true, false) != 0 || CellularMapping.usage(true, true) != 1
                || CellularMapping.usage(false, false) != 2 || CellularMapping.usage(false, true) != 3)
            throw new AssertionError("whose data it is");
        carrier("", "");
        carrier("  Viettel ", "Viettel");
        carrier("中国移动", "中国移动");
        carrier(repeat("a", 80), repeat("a", 60));
        carrier(repeat("移", 30), repeat("移", 20));
        carrier("a" + repeat("移", 30), "a" + repeat("移", 19));
        System.out.println("CellularMappingTest: ok");
    }
}
