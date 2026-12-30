// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/** Samsung's battery health in the battery service's report: what is not there is not made up. */
public final class BatteryHealthTest {
    private static void check(String report, int health, int cycles) {
        BatteryHealth h = BatteryHealth.parse(report);
        if (h.health != health || h.cycles != cycles)
            throw new AssertionError(report + ": " + h.health + ", " + h.cycles);
    }

    public static void main(String[] args) {
        check("", -1, -1);
        check("Current Battery Service state:\n  AC powered: false\n  level: 56\n  health: 2\n", -1, -1);
        check("  mSavedBatteryAsoc: 100\n  mSavedBatteryUsage: 1234\n", 100, 12);
        check("  mSavedBatteryAsoc: [98]\n  mSavedBatteryUsage: [25099]\n", 98, 250);
        check("  mSavedBatteryAsoc: -1\n  mSavedBatteryBsoh: 96.6\n  mSavedBatteryUsage: -1\n", 97, -1);
        check("  mSavedBatteryAsoc: 0\n  mSavedBatteryUsage: 0\n", -1, -1);
        check("  mSavedBatteryAsoc: 250\n", -1, -1);
        System.out.println("BatteryHealthTest: ok");
    }
}
