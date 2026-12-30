// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

public final class RefreshRuleTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        check(RefreshRule.paceHz(false, 60f, 120) == 120f, "a dip does not slow the CPU");
        check(RefreshRule.paceHz(false, 120f, 120) == 120f, "at the full rate nothing changes");
        check(RefreshRule.paceHz(false, 120f, 60) == 120f, "a faster screen keeps its rate");
        check(RefreshRule.paceHz(true, 60f, 120) == 60f, "battery saver and heat are obeyed");
        check(RefreshRule.paceHz(false, 60f, 0) == 60f, "nothing asked for, the screen's rate");
        System.out.println("RefreshRuleTest: ok");
    }
}
