// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import java.io.IOException;

/** iOS's Low Power Mode and Android's battery saver, each as the other (LowPower). */
final class LowPowerRule {
    /** iOS's Low Power Mode, or Android's battery saver. */
    interface Mode {
        boolean enabled() throws IOException;
        void set(boolean on) throws IOException;
    }

    /** The other side changed to `on`. Returns whether this one had to be changed. */
    static boolean follow(Mode mode, boolean on) throws IOException {
        if (mode.enabled() == on) return false;
        mode.set(on);
        return true;
    }

    private LowPowerRule() {
    }
}
