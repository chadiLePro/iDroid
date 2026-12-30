// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Android's battery saver and iOS's Low Power Mode as one switch. iOS's own powerd switches the
 * latter (idroid-daemon's power.low_power_mode), Shizuku the former. Only changes go over, so where
 * Android refuses, as it does while the phone charges, iOS's own stays on by itself.
 */
final class LowPower {
    private static final String TOLD = "low_power_told";  // the battery saver as both sides last knew it
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> new Thread(r, "low-power"));

    private static boolean saver(Context app) {
        PowerManager power = app.getSystemService(PowerManager.class);
        return power != null && power.isPowerSaveMode();
    }

    private static SharedPreferences kept(Context app) {
        return app.getSharedPreferences("panel", Context.MODE_PRIVATE);
    }

    /** Tells iOS where the battery saver changed since the last time. Any thread. */
    static void update(Context c) {
        Context app = c.getApplicationContext();
        if (Device.current(app) != Device.PHONE) return;
        WORK.execute(() -> {
            boolean saver = saver(app);
            if (saver == kept(app).getBoolean(TOLD, false)) return;
            File root = new File(Kernel.home(app), "root");
            if (!DaemonClient.isReachable(root)) return;  // when the Home Screen is up, again
            DaemonClient daemon = DaemonClient.forRoot(root);
            try {
                LowPowerRule.follow(new LowPowerRule.Mode() {
                    @Override
                    public boolean enabled() throws IOException {
                        return Boolean.TRUE.equals(daemon.call("power.low_power_mode",
                                Collections.<String, Object>emptyMap(), DaemonClient.DEFAULT_TIMEOUT_MS).get("enabled"));
                    }

                    @Override
                    public void set(boolean on) throws IOException {
                        daemon.call("power.low_power_mode",
                                Collections.<String, Object>singletonMap("enabled", on), DaemonClient.DEFAULT_TIMEOUT_MS);
                    }
                }, saver);
                kept(app).edit().putBoolean(TOLD, saver).apply();
                Log.w("iDroid", "battery saver " + (saver ? "on" : "off") + ": iOS's Low Power Mode told");
            } catch (IOException | RuntimeException e) {
                Log.w("iDroid", "iOS's Low Power Mode", e);
            }
        });
    }

    /** iOS's Low Power Mode went on or off, by its user or by itself. */
    static void fromIos(Context c, boolean on) {
        Context app = c.getApplicationContext();
        WORK.execute(() -> {
            try {
                boolean changed = LowPowerRule.follow(new LowPowerRule.Mode() {
                    @Override
                    public boolean enabled() {
                        return saver(app);
                    }

                    @Override
                    public void set(boolean to) throws IOException {
                        if (!HostPrivilege.ready(app)) throw new IOException("no privilege");
                        if (!HostPrivilege.setBatterySaver(to)) throw new IOException("the command failed");
                        for (int i = 0; i < 20 && saver(app) != to; i++) android.os.SystemClock.sleep(100);
                        if (saver(app) != to) throw new IOException("Android keeps it " + (to ? "off" : "on"));
                    }
                }, on);
                if (changed) Log.w("iDroid", "Low Power Mode " + (on ? "on" : "off") + ": Android's battery saver too");
            } catch (IOException | RuntimeException e) {
                Log.w("iDroid", "Android's battery saver from iOS: " + e.getMessage());
            }
            kept(app).edit().putBoolean(TOLD, saver(app)).apply();
        });
    }

    private LowPower() {
    }
}
