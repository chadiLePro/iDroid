// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.provider.Settings;

/**
 * iDroid as Android's home screen, an option of Settings: the HomeAlias in the manifest, which
 * names MainActivity with the HOME category, is enabled, and Android's own choice of home app
 * is opened for the user to pick it (an app cannot pick itself). With it picked, Android's Home
 * brings iOS, and Home again with iOS in front is iOS's Home (MainActivity.onNewIntent).
 * Turned off, the alias is disabled and Android goes back to its own home app.
 */
final class HomeScreen {
    private HomeScreen() {}

    private static ComponentName alias(Context c) {
        return new ComponentName(c, c.getPackageName() + ".HomeAlias");
    }

    static boolean enabled(Context c) {
        return c.getPackageManager().getComponentEnabledSetting(alias(c))
                == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
    }

    static void set(Context c, boolean on) {
        c.getPackageManager().setComponentEnabledSetting(alias(c),
                on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);
        if (!on) return;
        try {
            c.startActivity(new Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException e) {
            c.startActivity(new Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    static boolean isHome(Intent i) {
        return i != null && Intent.ACTION_MAIN.equals(i.getAction()) && i.hasCategory(Intent.CATEGORY_HOME);
    }
}
