// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The battery's health and charge cycles from "dumpsys battery". Android's own part has neither;
 * Samsung adds what its battery settings go by (mSavedBatteryAsoc, mSavedBatteryBsoh: percent of
 * the design capacity; mSavedBatteryUsage: hundredths of a cycle). -1: not there.
 */
final class BatteryHealth {
    final int health, cycles;

    private BatteryHealth(int health, int cycles) {
        this.health = health;
        this.cycles = cycles;
    }

    static BatteryHealth parse(String report) {
        double health = number(report, "mSavedBatteryBsoh");
        if (!(health > 0 && health <= 100)) health = number(report, "mSavedBatteryAsoc");
        double usage = number(report, "mSavedBatteryUsage");
        return new BatteryHealth(health > 0 && health <= 100 ? (int) Math.round(health) : -1,
                usage >= 100 && usage < 1_000_000 ? (int) (usage / 100) : -1);
    }

    private static double number(String report, String key) {
        Matcher m = Pattern.compile("\\b" + key + "\\b\\s*[:=]\\s*\\[?\\s*(-?\\d+(?:\\.\\d+)?)").matcher(report);
        return m.find() ? Double.parseDouble(m.group(1)) : -1;
    }
}
