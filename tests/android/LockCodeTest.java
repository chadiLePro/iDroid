// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

public class LockCodeTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) throws Exception {
        String sealed = LockCode.seal("012345");
        check(!sealed.contains("012345"), "the code itself is not kept");
        check(LockCode.matches("012345", sealed), "the right code opens");
        check(!LockCode.matches("012346", sealed), "a wrong code does not");
        check(!sealed.equals(LockCode.seal("012345")), "each has a salt of its own");
        for (String bad : new String[] {null, "", "12345", "1234567", "12345a", "١٢٣٤٥٦"})
            check(!LockCode.valid(bad) && !LockCode.matches(bad, sealed), "not a code: " + bad);
        for (String bad : new String[] {null, "", "1:2", "x:AAAA:AAAA", "1:?:?", "0:AAAA:AAAA"})
            check(!LockCode.matches("012345", bad), "a damaged record opens nothing: " + bad);

        for (int i = 0; i < 5; i++) check(LockCode.remaining(i, 1000, 1000) == 0, "the first tries are free");
        check(LockCode.remaining(5, 1000, 1000) == 60_000, "the fifth wrong code costs a minute");
        check(LockCode.remaining(5, 1000, 61_000) == 0, "which ends");
        check(LockCode.remaining(6, 1000, 0) == 300_000, "a clock set back starts the wait again");
        check(LockCode.delay(50) == 900_000, "the wait stops growing");

        check(!LockCode.asksAgain(false, 1000, 5000), "a moment away does not ask");
        check(LockCode.asksAgain(false, 1000, 11_000), "longer does");
        check(LockCode.asksAgain(true, 1000, 1001), "the screen going off always does");
    }
}
