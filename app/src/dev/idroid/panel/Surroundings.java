// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

/** This phone's proximity sensor and barometer as the iPhone's, each on while iOS wants it. */
final class Surroundings implements SensorEventListener {
    private static final int FASTEST_US = 50_000;
    private static final float NEAR_CM = 5;

    private final SensorManager manager;
    private final AmbientLight.Sink sink;
    private final Handler handler;
    private final Sensor proximity, pressure;

    Surroundings(SensorManager manager, AmbientLight.Sink sink, Handler handler) {
        this.manager = manager;
        this.sink = sink;
        this.handler = handler;
        proximity = manager.getDefaultSensor(Sensor.TYPE_PROXIMITY);
        pressure = manager.getDefaultSensor(Sensor.TYPE_PRESSURE);
        Log.w("iDroid", "proximity " + (proximity != null ? proximity.getName() : "none")
                + ", pressure " + (pressure != null ? pressure.getName() : "none"));
    }

    /** iOS wants `which` every `us` microseconds; 0: not at all. */
    void rate(int which, int us) {
        Sensor sensor = which == PanelOutbox.PROXIMITY ? proximity : pressure;
        if (sensor == null) return;
        manager.unregisterListener(this, sensor);
        // An on-change sensor says at once how it is.
        if (us != 0) manager.registerListener(this, sensor, Math.max(us, FASTEST_US), handler);
    }

    void off() {
        manager.unregisterListener(this);
    }

    /** Most phones' sensors only know near (0) and far (their range). */
    static boolean near(float cm, float range) {
        return cm < Math.min(range, NEAR_CM);
    }

    @Override
    public void onSensorChanged(SensorEvent e) {
        long nanos = e.timestamp - (SystemClock.elapsedRealtimeNanos() - System.nanoTime());
        if (e.sensor.getType() == Sensor.TYPE_PRESSURE) {
            sink.sensor(nanos, PanelOutbox.PRESSURE, e.values[0], 0, 0);
        } else {
            sink.sensor(nanos, PanelOutbox.PROXIMITY, near(e.values[0], proximity.getMaximumRange()) ? 1 : 0, 0, 0);
        }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
    }
}
