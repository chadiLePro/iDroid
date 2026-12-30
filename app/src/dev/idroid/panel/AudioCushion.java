// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/**
 * How much sound {@link AudioLink} keeps ahead of the speaker.
 *
 * <p>It starts small, for low latency. Where the guest's sound comes too late for that, the
 * speaker runs dry and cracks: each time, the cushion grows a step. It shrinks a step after a
 * long time without a crack, so one busy moment does not cost latency for good.
 */
final class AudioCushion {
    private static final int[] STEPS_MS = {25, 40, 60};
    static final int MIN_MS = STEPS_MS[0];
    static final int MAX_MS = STEPS_MS[STEPS_MS.length - 1];
    /** Playing this long without running dry takes one step back. */
    static final long CALM_MS = 5 * 60_000;

    private int step;
    private long since;
    private int dry;

    int ms() {
        return STEPS_MS[step];
    }

    /** A burst starts: silence before it does not count as calm playing. */
    void onStart(long nowMs) {
        since = nowMs;
        dry = 0;
    }

    /** The speaker ran dry while sound was playing. Whether the cushion grew. */
    boolean onDry(long nowMs) {
        since = nowMs;
        dry++;
        if (step == STEPS_MS.length - 1) return false;
        step++;
        return true;
    }

    /** Sound arrived in time. */
    void onSteady(long nowMs) {
        if (step > 0 && nowMs - since >= CALM_MS) {
            step--;
            since = nowMs;
        }
    }

    /** How often it ran dry in this burst. */
    int dryCount() {
        return dry;
    }
}
