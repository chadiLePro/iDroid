// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * Starts Shizuku with iDroid. A reboot stops Shizuku, and only its own app can start it, over
 * wireless debugging: it does so by itself after a reboot once it may turn that on
 * (HostPrivilege.letShizukuStart). Where it did not, its app is opened for its Start button, once
 * for each start of iDroid, and iDroid comes back when it runs.
 */
final class ShizukuStart implements HostPrivilege.Listener {
    /** Shizuku running already gives its binder well within this. */
    private static final long WAIT_MS = 4000;
    private static boolean tried;

    private final Activity activity;
    private final Runnable beforeOpening;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable open = this::open;
    private boolean resumed, due, opened;

    ShizukuStart(Activity activity, Runnable beforeOpening) {
        this.activity = activity;
        this.beforeOpening = beforeOpening;
        if (tried) return;
        HostPrivilege.addListener(this);
        main.postDelayed(open, WAIT_MS);
    }

    void resumed(boolean now) {
        resumed = now;
        if (now) opened = false;  // back already
        if (now && due) open();
    }

    void close() {
        main.removeCallbacks(open);
        HostPrivilege.removeListener(this);
    }

    private void open() {
        if (tried || activity.isFinishing()) return;
        due = !resumed;
        if (due) return;
        tried = true;
        if (HostPrivilege.isShizukuRunning() || !HostPrivilege.wantsShizuku(activity)) return;
        if (!onWifi()) {
            Log.w("iDroid", "Shizuku is off, and starts only on Wi-Fi");
            return;
        }
        Intent app = activity.getPackageManager().getLaunchIntentForPackage(HostPrivilege.SHIZUKU);
        if (app == null) return;
        beforeOpening.run();
        opened = true;
        // In iDroid's own task: Back returns to iOS too.
        activity.startActivity(app.setFlags(0));
        Log.w("iDroid", "Shizuku is off: its app is opened");
    }

    private boolean onWifi() {
        ConnectivityManager net = activity.getSystemService(ConnectivityManager.class);
        for (Network n : net.getAllNetworks()) {
            NetworkCapabilities c = net.getNetworkCapabilities(n);
            if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return true;
        }
        return false;
    }

    @Override
    public void onPrivilegeChanged(HostPrivilege.Tier tier) {
        main.post(() -> {
            if (!opened || resumed || activity.isDestroyed() || !HostPrivilege.isShizukuRunning()) return;
            opened = false;
            try {
                activity.startActivity(new Intent(activity, activity.getClass())
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            } catch (RuntimeException e) {
                Log.w("iDroid", "back from Shizuku", e);
            }
        });
    }
}
