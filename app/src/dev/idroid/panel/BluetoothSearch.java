// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.MacAddress;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.StructPollfd;
import android.util.Log;

import java.io.FileDescriptor;
import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The radio search behind iOS 16's Bluetooth page. The page inquires for five seconds, again and
 * again; Android searches for twelve and learns many names only at the end. So one Android search
 * goes on across the inquiries, and each of them hears at once of everything found lately, with
 * the services that the device says it has: iOS lists a device by those or by its class.
 */
final class BluetoothSearch extends BroadcastReceiver {
    private static final long NEAR_MS = 60_000, IDLE_MS = 6_000;

    private static final class Seen {
        int cod = -1, rssi;
        String name;
        long time;
    }

    // All of it under the class lock. The receiver runs on the main thread, an inquiry on its own.
    private static final Map<BluetoothDevice, Seen> near = new LinkedHashMap<>();
    private static final Set<BluetoothDevice> told = new HashSet<>(), logged = new HashSet<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static BluetoothSearch running;
    private static FileDescriptor sink;  // the open inquiry
    private static BluetoothDiscovery.AudioPeers<BluetoothDevice> audio;
    private static int found, classic;

    private final Context context;
    private final BluetoothAdapter adapter;
    private final Runnable idle = this::end;

    private BluetoothSearch(Context context, BluetoothAdapter adapter) {
        this.context = context;
        this.adapter = adapter;
    }

    /** One inquiry of iOS, until it closes its socket. */
    static void scan(Context context, StructPollfd[] fds, BluetoothDiscovery inquiry, BluetoothPairing pairing)
            throws ErrnoException {
        BluetoothAdapter adapter = BluetoothLink.adapter(context);
        if (adapter == null || !adapter.isEnabled()) return;
        String state;
        synchronized (BluetoothSearch.class) {
            sink = fds[0].fd;
            audio = pairing.audio;
            told.clear();
            if (running != null) main.removeCallbacks(running.idle);
            // A search of Android's own Settings is listened to, and left alone.
            state = adapter.isDiscovering() ? "goes on" : "none";
            if (running == null) {
                running = new BluetoothSearch(context, adapter);
                running.listen();
            }
            if (!adapter.isDiscovering() && inquiry.tryStart(SystemClock.elapsedRealtime(), adapter::startDiscovery)) {
                running.ours = true;
                state = "started";
            }
            connected(context, adapter);
            long now = SystemClock.elapsedRealtime();
            near.values().removeIf(s -> now - s.time > NEAR_MS);
            for (Map.Entry<BluetoothDevice, Seen> e : near.entrySet()) tell(e.getKey(), e.getValue());
        }
        try {
            Os.poll(fds, BluetoothDiscovery.SCAN_MS);
        } finally {
            synchronized (BluetoothSearch.class) {
                if (sink == fds[0].fd) sink = null;
                if (running != null) main.postDelayed(running.idle, IDLE_MS);
                Log.i("iDroidBluetooth", "iOS searched: radio " + state + ", found=" + found + " classic=" + classic
                        + " near=" + near.size() + " told=" + told.size());
            }
        }
    }

    /** Before a connection: the radio does one or the other. */
    static void stop() {
        synchronized (BluetoothSearch.class) { if (running != null) running.end(); }
    }

    private boolean ours;

    private void listen() {
        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        filter.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_CLASS_CHANGED);
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        // The Bluetooth service can run outside the system UID. Require the
        // sender (not the panel) to hold the platform Bluetooth permission.
        context.registerReceiver(this, filter, Manifest.permission.BLUETOOTH_PRIVILEGED, null,
                Build.VERSION.SDK_INT >= 33 ? Context.RECEIVER_EXPORTED : 0);
        found = classic = 0;
        logged.clear();
    }

    private void end() {
        synchronized (BluetoothSearch.class) {
            if (running != this) return;
            running = null;
            main.removeCallbacks(idle);
            context.unregisterReceiver(this);
            try {
                if (ours) adapter.cancelDiscovery();
            } catch (RuntimeException ignored) { }  // permission revoked
        }
    }

    // A device connected to this phone does not answer a search, and is here all the same.
    private static void connected(Context context, BluetoothAdapter adapter) {
        if (Build.VERSION.SDK_INT < 37) return;
        BluetoothDevice active = adapter.getProfileConnectionState(BluetoothProfile.A2DP)
                == BluetoothProfile.STATE_CONNECTED ? BluetoothOutput.active(context, adapter) : null;
        for (BluetoothDevice device : adapter.getBondedDevices()) {
            if (!device.isConnected(BluetoothDevice.TRANSPORT_BREDR)) continue;
            Seen seen = new Seen();
            BluetoothClass cls = device.getBluetoothClass();
            if (cls == null) continue;
            seen.cod = BluetoothInquiry.deviceClass(cls);
            seen.name = device.getName();
            byte[] record = tell(device, seen);
            // The active media route can only be associated by a tap after this.
            if (record != null && device.equals(active)
                    && cls.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO)
                audio.route(record, SystemClock.elapsedRealtime());
        }
    }

    /** Tells the open inquiry of a device, once, when its class and its name are known. */
    private static byte[] tell(BluetoothDevice device, Seen seen) {
        if (sink == null || seen.cod < 0 || seen.name == null || told.contains(device)) return null;
        try {
            byte[] record = BluetoothDiscovery.accessory(MacAddress.fromString(device.getAddress()).toByteArray(),
                    seen.cod, seen.rssi, seen.name);
            if (record == null) return null;
            int[] services = services(device);
            byte[] packet = BluetoothDiscovery.withServices(record, services);
            if (Os.write(sink, packet, 0, packet.length) != packet.length) return null;
            told.add(device);
            audio.report(record, device, SystemClock.elapsedRealtime());
            // What it is, never which one it is: iOS lists some kinds and not others.
            if (logged.add(device)) Log.i("iDroidBluetooth", "told iOS of a device: class " + Integer.toHexString(seen.cod)
                    + ", services " + services.length);
            return record;
        } catch (ErrnoException | IOException | IllegalArgumentException ignored) {
            return null;  // the inquiry has just ended
        }
    }

    /** The 16-bit services of the device, as it advertised them or as Android read them. */
    private static int[] services(BluetoothDevice device) {
        ParcelUuid[] uuids = device.getUuids();
        if (uuids == null) return new int[0];
        int[] all = new int[uuids.length];
        int n = 0;
        for (ParcelUuid uuid : uuids) {
            int id = uuid == null ? 0 : BluetoothDiscovery.shortUuid(uuid.getUuid());
            if (id != 0) all[n++] = id;
        }
        return java.util.Arrays.copyOf(all, n);
    }

    @Override public void onReceive(Context c, Intent intent) {
        String action = intent.getAction();
        synchronized (BluetoothSearch.class) {
            if (running != this) return;
            if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) {
                ours = false;  // the next inquiry starts another
                return;
            }
            try {
                BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                if (device == null) return;
                Seen seen = near.get(device);
                if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                    ++found;
                    int type = intent.getIntExtra(BluetoothDevice.EXTRA_DISCOVERY_RESULT_TYPE,
                            BluetoothDevice.DEVICE_TYPE_UNKNOWN);
                    if (type == BluetoothDevice.DEVICE_TYPE_UNKNOWN) type = device.getType();
                    // Low-energy devices have a search of their own (BluetoothLink.scanLe).
                    if (type != BluetoothDevice.DEVICE_TYPE_CLASSIC && type != BluetoothDevice.DEVICE_TYPE_DUAL) return;
                    ++classic;
                    if (seen == null) {
                        if (near.size() >= 64) return;
                        near.put(device, seen = new Seen());
                    }
                    seen.time = SystemClock.elapsedRealtime();
                    if (intent.hasExtra(BluetoothDevice.EXTRA_RSSI)) {
                        int rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE);
                        if (rssi >= -127 && rssi <= 20) seen.rssi = rssi;
                    }
                }
                if (seen == null) return;
                // A class or a name can come later, and is never lost to an empty one.
                learn(seen, intent.getParcelableExtra(BluetoothDevice.EXTRA_CLASS));
                if (seen.cod <= 0) learn(seen, device.getBluetoothClass());
                String name = intent.getStringExtra(BluetoothDevice.EXTRA_NAME);
                if (name == null) name = device.getName();
                if (name != null) seen.name = name;
                tell(device, seen);
            } catch (RuntimeException ignored) {
                // Permission revoked, or a late broadcast. Never log the device.
            }
        }
    }

    private static void learn(Seen seen, BluetoothClass cls) {
        if (cls == null) return;
        int value = BluetoothInquiry.deviceClass(cls);
        if (seen.cod < 0 || value != 0) seen.cod = value;
    }
}
