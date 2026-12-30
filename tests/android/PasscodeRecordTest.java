// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.util.HexFormat;

/** The kernel's record of a passcode (made by kernel/passcode.h) as the app reads it. */
public final class PasscodeRecordTest {
    private static final String RECORD =
            "49445043e803000000000000000000000000000000000000c8cbced1d4d7dadde0e3e6e9eceff2f5d7c9164fd61b6483e57fb1c83ff5461b6ebc4e696ac76e0ff928af12ae3cdd62";

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) throws Exception {
        byte[] record = HexFormat.of().parseHex(RECORD);
        check(record.length == PasscodeRecord.SIZE, "its size");
        check(PasscodeRecord.matches(record, "428193"), "the passcode");
        check(!PasscodeRecord.matches(record, "428194") && !PasscodeRecord.matches(record, "42819"), "another");
        check(!PasscodeRecord.matches(record, ""), "none");
        check(!PasscodeRecord.matches(new byte[PasscodeRecord.SIZE], "428193"), "an empty record");
        check(!PasscodeRecord.matches(new byte[3], "428193"), "one cut short");
        System.out.println("PasscodeRecordTest: ok");
    }
}
