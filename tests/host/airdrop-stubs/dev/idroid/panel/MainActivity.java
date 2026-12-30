// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;

final class MainActivity extends Activity {
    static MainActivity current;
    boolean onScreen = true;
    boolean unpinned;

    static MainActivity shown() { return current; }

    void unpinIfPinned() { unpinned = true; }

    boolean onScreen() { return onScreen; }
}
