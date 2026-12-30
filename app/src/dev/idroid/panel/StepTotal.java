// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/**
 * Steps in all, as an iPhone's coprocessor counts them, out of Android's counter, which starts
 * again with the phone. Those made while iDroid was closed count where they are of today.
 */
final class StepTotal {
    private static final double WALK = 1.8;  // steps a second
    private static final double GAP_S = 6, SPAN_S = 10;

    long total;        // steps
    double active;     // seconds walked
    long raw = -1;     // the counter's last; -1: none yet
    int boot;          // the phone's start it is of
    long day;          // the day it is of
    private long spanNanos, lastNanos;
    private long spanTotal;

    /**
     * The counter says `count` at `nanos`, on `today` of the phone's start number `bootNow`, which
     * was on the day `bootDay`. The steps that are new.
     */
    long count(long count, long nanos, int bootNow, long bootDay, long today) {
        long before = raw >= 0 && boot == bootNow && raw <= count ? raw : -1;
        long added;
        if (before >= 0 && (day == today || lastNanos != 0)) added = count - before;
        else if (before < 0 && !(raw >= 0 && boot == bootNow) && bootDay == today) added = count;
        else added = 0;
        raw = count;
        boot = bootNow;
        day = today;
        if (added == 0) {
            if (lastNanos == 0) lastNanos = nanos;
            return 0;
        }
        double since = (nanos - lastNanos) / 1e9;
        if (lastNanos == 0 || spanNanos == 0 || since > GAP_S) {
            spanNanos = nanos;
            spanTotal = total + added;
        } else if ((nanos - spanNanos) / 1e9 > SPAN_S) {
            spanNanos += (lastNanos - spanNanos) / 2;
            spanTotal += (total - spanTotal) / 2;
        }
        lastNanos = nanos;
        total += added;
        active += added / cadence();
        return added;
    }

    /** Steps a second while walking. */
    float cadence() {
        double s = (lastNanos - spanNanos) / 1e9;
        if (s < 2 || total <= spanTotal) return (float) WALK;
        return (float) Math.max(0.5, Math.min(4.5, (total - spanTotal) / s));
    }
}
