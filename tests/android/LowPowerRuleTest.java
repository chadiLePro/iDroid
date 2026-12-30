// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.io.IOException;

/** Low Power Mode and the battery saver follow each other, and an echo changes nothing. */
public final class LowPowerRuleTest {
    private static final class Fake implements LowPowerRule.Mode {
        boolean on, refuse;
        int sets;

        @Override
        public boolean enabled() {
            return on;
        }

        @Override
        public void set(boolean to) throws IOException {
            if (refuse) throw new IOException("refused");
            on = to;
            sets++;
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) throws IOException {
        Fake ios = new Fake(), android = new Fake();
        android.on = true;
        check(LowPowerRule.follow(ios, true) && ios.on, "iOS follows Android");
        check(!LowPowerRule.follow(android, ios.on) && android.sets == 0, "the echo changes nothing");
        ios.on = false;
        check(LowPowerRule.follow(android, false) && !android.on, "Android follows iOS");
        check(!LowPowerRule.follow(ios, android.on), "nor does this one");
        android.refuse = true;
        boolean threw = false;
        try {
            LowPowerRule.follow(android, true);
        } catch (IOException e) {
            threw = true;
        }
        check(threw && !android.on, "a refusal is not a success");
        System.out.println("LowPowerRuleTest: ok");
    }
}
