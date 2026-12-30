// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/** Standalone unit test for {@link AudioCushion}. */
public final class AudioCushionTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        AudioCushion c = new AudioCushion();
        c.onStart(1000);
        check(c.ms() == 25, "starts small");
        c.onSteady(1000 + AudioCushion.CALM_MS);
        check(c.ms() == 25, "never below the smallest");

        check(c.onDry(2000) && c.ms() == 40, "grows once");
        check(c.onDry(3000) && c.ms() == 60, "grows twice");
        check(!c.onDry(4000) && c.ms() == AudioCushion.MAX_MS, "stops growing");
        check(c.dryCount() == 3, "counts each");

        c.onSteady(4000 + AudioCushion.CALM_MS - 1);
        check(c.ms() == 60, "calm not long enough");
        c.onSteady(4000 + AudioCushion.CALM_MS);
        check(c.ms() == 40, "one step back");
        c.onSteady(4001 + AudioCushion.CALM_MS);
        check(c.ms() == 40, "one step at a time");

        // A new burst keeps what was learnt, and its silence before is no calm playing.
        c.onStart(10_000_000);
        check(c.ms() == 40 && c.dryCount() == 0, "a new burst");
        c.onSteady(10_000_100);
        check(c.ms() == 40, "silence is not calm");
        System.out.println("AudioCushionTest passed");
    }
}
