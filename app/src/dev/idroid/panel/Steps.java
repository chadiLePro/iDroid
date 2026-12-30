// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Handler;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import java.util.TimeZone;

/** This phone's step counter as the iPhone's (kernel/iokit.cpp, steps_from_host). */
final class Steps implements SensorEventListener {
    static final int REQUEST = 43;  // Activity.requestPermissions' code
    private static final String ASKED = "steps-asked";
    // iOS's locationd has to be up: what it is told before is lost.
    private static final long BOOT_MS = 60_000;
    private static final long REPORT_MS = 2500, STILL_MS = 6000, RETRY_MS = 10_000;

    private final Context context;
    private final SensorManager manager;
    private final AmbientLight.Sink sink;
    private final Handler handler;
    private final Sensor counter;
    private final SharedPreferences kept;
    private final StepTotal steps = new StepTotal();
    private final Runnable start = this::start, report = this::report, still = this::still;
    private long told, toldNanos;
    private double toldActive;
    private boolean listening, connected, reporting;
    private long connectedAt;

    Steps(Context context, SensorManager manager, AmbientLight.Sink sink, Handler handler) {
        this.context = context;
        this.manager = manager;
        this.sink = sink;
        this.handler = handler;
        counter = manager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
        kept = context.getSharedPreferences("steps", Context.MODE_PRIVATE);
        steps.total = kept.getLong("total", 0);
        steps.active = Double.longBitsToDouble(kept.getLong("active", 0));
        steps.raw = kept.getLong("raw", -1);
        steps.boot = kept.getInt("boot", 0);
        steps.day = kept.getLong("day", 0);
        told = Math.min(kept.getLong("told", steps.total), steps.total);
        toldActive = Math.min(Double.longBitsToDouble(kept.getLong("told-active", 0)), steps.active);
    }

    private static boolean granted(Context c) {
        return Build.VERSION.SDK_INT < 29
                || c.checkSelfPermission(Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED;
    }

    /** Asks for the permission once. Android shows one request at a time: the location's goes first. */
    static void ask(Activity a) {
        SharedPreferences prefs = a.getSharedPreferences("panel", Context.MODE_PRIVATE);
        if (granted(a) || prefs.getBoolean(ASKED, false) || !LocationLink.settled(a)) return;
        a.requestPermissions(new String[] {Manifest.permission.ACTIVITY_RECOGNITION}, REQUEST);
    }

    static void asked(Activity a) {
        a.getSharedPreferences("panel", Context.MODE_PRIVATE).edit().putBoolean(ASKED, true).apply();
    }

    // The rest is on `handler`.

    void start() {
        if (listening || counter == null) return;
        if (granted(context)) listening = manager.registerListener(this, counter, SensorManager.SENSOR_DELAY_NORMAL, handler);
        if (listening) Log.w("iDroid", "steps from " + counter.getName());
        else handler.postDelayed(start, RETRY_MS);
    }

    void connected() {
        connected = true;
        connectedAt = SystemClock.uptimeMillis();
        reporting = false;
        handler.removeCallbacks(report);
        schedule();
    }

    void disconnected() {
        connected = false;
        reporting = false;
        handler.removeCallbacks(report);
        handler.removeCallbacks(still);
    }

    void stop() {
        disconnected();
        handler.removeCallbacks(start);
        manager.unregisterListener(this);
        listening = false;
    }

    private void schedule() {
        if (!connected || reporting || steps.total == told) return;
        reporting = true;
        handler.postDelayed(report, Math.max(REPORT_MS, connectedAt + BOOT_MS - SystemClock.uptimeMillis()));
    }

    /** What iOS has, which it may have forgotten since, and what there is now. */
    private void report() {
        reporting = false;
        if (!connected || steps.total == told) return;
        long now = System.nanoTime();
        // The walk ends now: a start's may have taken long.
        double walked = Math.max(1, Math.min(3600, steps.active - toldActive));
        long before = Math.max(Math.max(toldNanos, 1), now - (long) (walked * 1e9));
        sink.sensor(before, PanelOutbox.STEPS, told, 0, (float) toldActive);
        sink.sensor(now, PanelOutbox.STEPS, steps.total, steps.cadence(), (float) steps.active);
        told = steps.total;
        toldActive = steps.active;
        toldNanos = now;
        save();
        handler.removeCallbacks(still);
        handler.postDelayed(still, STILL_MS);
    }

    private void still() {
        if (!connected) return;
        toldNanos = System.nanoTime();
        sink.sensor(toldNanos, PanelOutbox.STEPS, told, 0, (float) toldActive);
    }

    private void save() {
        kept.edit().putLong("total", steps.total).putLong("active", Double.doubleToLongBits(steps.active))
                .putLong("raw", steps.raw).putInt("boot", steps.boot).putLong("day", steps.day)
                .putLong("told", told).putLong("told-active", Double.doubleToLongBits(toldActive)).apply();
    }

    private static long day(long millis) {
        return Math.floorDiv(millis + TimeZone.getDefault().getOffset(millis), 86_400_000L);
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        long now = System.currentTimeMillis();
        int boot = Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 0);
        boolean first = steps.raw < 0;
        long added = steps.count((long) e.values[0], e.timestamp, boot,
                day(now - SystemClock.elapsedRealtime()), day(now));
        if (first || added > 0 && !connected) save();
        if (added > 0) schedule();
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }
}
