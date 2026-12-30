// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/** The steps StepTotal takes from Android's counter: javac with StepTotal.java. */
final class StepTotalTest {
    private static int failures;

    private static void expect(String what, double got, double want) {
        if (Math.abs(got - want) < 1e-6) return;
        failures++;
        System.out.println("FAIL " + what + ": " + got + ", want " + want);
    }

    private static StepTotal kept(StepTotal s) {
        StepTotal n = new StepTotal();
        n.total = s.total;
        n.active = s.active;
        n.raw = s.raw;
        n.boot = s.boot;
        n.day = s.day;
        return n;
    }

    public static void main(String[] args) {
        final long s = 1_000_000_000L;
        StepTotal t = new StepTotal();
        expect("first start, phone on for days", t.count(50_000, 100 * s, 7, 10, 12), 0);
        expect("then its steps", t.count(50_010, 105 * s, 7, 10, 12), 10);
        expect("the same count again", t.count(50_010, 106 * s, 7, 10, 12), 0);
        expect("past midnight", t.count(50_030, 200 * s, 7, 10, 13), 20);
        expect("in all", t.total, 30);

        t = kept(t);
        expect("closed for an hour", t.count(50_530, 3800 * s, 7, 10, 13), 500);
        t = kept(t);
        expect("closed until the next day", t.count(58_000, 90_000 * s, 7, 10, 14), 0);
        t = kept(t);
        expect("the phone started again today", t.count(300, 50 * s, 8, 14, 14), 300);
        t = kept(t);
        expect("the phone started again before today", t.count(900, 90_000 * s, 9, 15, 16), 0);
        expect("in all, later", t.total, 830);
        expect("a counter that went back", t.count(100, 90_001 * s, 9, 15, 16), 0);
        expect("and goes on", t.count(104, 90_002 * s, 9, 15, 16), 4);

        t = new StepTotal();
        expect("first start, phone started today", t.count(2000, 100 * s, 1, 5, 5), 2000);
        double active = t.active;
        expect("an average walk", active, 2000 / 1.8f);
        for (int i = 1; i <= 100; ++i) t.count(2000 + 3 * i, (1000 + i) * s, 1, 5, 5);
        expect("a run's cadence", Math.abs(t.cadence() - 3) < 0.1 ? 1 : 0, 1);
        expect("a run's time", Math.abs(t.active - active - 100) < 5 ? 1 : 0, 1);
        double before = t.active;
        t.count(2301, 5000 * s, 1, 5, 5);
        expect("a walk after a rest", t.cadence(), 1.8f);
        expect("time only grows", t.active > before ? 1 : 0, 1);
        if (failures != 0) System.exit(1);
        System.out.println("StepTotalTest passed");
    }
}
