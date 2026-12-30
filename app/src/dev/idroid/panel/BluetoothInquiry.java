// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.MacAddress;
import android.os.Build;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;

import java.io.FileDescriptor;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** A single foreground BR/EDR inquiry, scoped to the guest's open socket. */
final class BluetoothInquiry extends BroadcastReceiver {
    // ACTION_FOUND carries the class, but Android may resolve the name later.
    private static final class Sighting {
        int cod = -1;  // absent, distinct from an all-zero 24-bit Class of Device
        int rssi;  // zero, as for an active output, until Android supplies a measurement

        void updateClass(BluetoothClass cls) {
            if (cls == null) return;
            int value = deviceClass(cls);
            // A zero class can be resolved later. Never lose a known class to it.
            if (cod < 0 || value != 0) cod = value;
        }
    }

    private final FileDescriptor fd;
    private final BluetoothDiscovery.AudioPeers<BluetoothDevice> audio;
    private final Map<BluetoothDevice, Sighting> found = new HashMap<>();
    private final boolean observeAccessory;
    private volatile boolean started, listening, stopped, finished;
    private volatile int broadcasts, classic, missingRssi, forwarded;

    private BluetoothInquiry(FileDescriptor fd, BluetoothDiscovery.AudioPeers<BluetoothDevice> audio,
                             boolean observeAccessory) {
        this.fd = fd;
        this.audio = audio;
        this.observeAccessory = observeAccessory;
    }

    // Discovery occupies the shared radio. Leave an existing discovery and
    // active links alone. Never return the adapter's list of bonds.
    static boolean idle(Context context, BluetoothAdapter adapter) {
        if (!adapter.isEnabled()
                || adapter.getProfileConnectionState(BluetoothProfile.A2DP) != BluetoothProfile.STATE_DISCONNECTED
                || adapter.getProfileConnectionState(BluetoothProfile.HEADSET) != BluetoothProfile.STATE_DISCONNECTED)
            return false;
        BluetoothManager manager = context.getSystemService(BluetoothManager.class);
        if (manager == null || !manager.getConnectedDevices(BluetoothProfile.GATT).isEmpty()
                || !manager.getConnectedDevices(BluetoothProfile.GATT_SERVER).isEmpty()) return false;
        if (Build.VERSION.SDK_INT >= 37) {
            for (BluetoothDevice device : adapter.getBondedDevices()) {
                if (device.isConnected(BluetoothDevice.TRANSPORT_BREDR)
                        || device.isConnected(BluetoothDevice.TRANSPORT_LE)) return false;
            }
        }
        return !adapter.isDiscovering();
    }

    // Settings on Android searches with a watch or a headset connected too: iOS 16's page as well.
    // A search that is running already is listened to and left alone.
    private static boolean searches(Context context, BluetoothAdapter adapter) {
        return Gpu.cpuOnlySystem(context) ? adapter.isEnabled() && !adapter.isDiscovering() : idle(context, adapter);
    }

    /** What the radio found in the last half minute, by device: iOS's next inquiry hears of it at once. */
    private static final class Heard {
        final byte[] packet;
        final long time;
        Heard(byte[] packet, long time) { this.packet = packet; this.time = time; }
    }
    private static final Map<BluetoothDevice, Heard> heard = new HashMap<>();

    private void repeat(StructPollfd[] fds, BluetoothAdapter adapter) throws ErrnoException {
        long now = SystemClock.elapsedRealtime();
        Map<BluetoothDevice, byte[]> near = new HashMap<>();
        synchronized (heard) {
            heard.values().removeIf(h -> now - h.time > 30_000);
            for (Map.Entry<BluetoothDevice, Heard> e : heard.entrySet()) near.put(e.getKey(), e.getValue().packet);
        }
        // A device connected to this phone does not answer a search, and is here all the same.
        if (Build.VERSION.SDK_INT >= 37) {
            for (BluetoothDevice device : adapter.getBondedDevices()) {
                BluetoothClass cls = device.getBluetoothClass();
                String name = device.getName();
                if (cls == null || name == null || !device.isConnected(BluetoothDevice.TRANSPORT_BREDR)) continue;
                try {
                    byte[] packet = BluetoothDiscovery.accessory(
                            MacAddress.fromString(device.getAddress()).toByteArray(), deviceClass(cls), 0, name);
                    if (packet != null) near.put(device, packet);
                } catch (IllegalArgumentException ignored) { }
            }
        }
        for (Map.Entry<BluetoothDevice, byte[]> e : near.entrySet()) {
            if (found.containsKey(e.getKey()) || !write(fds, e.getValue())) continue;
            found.put(e.getKey(), null);
            ++forwarded;
            audio.report(e.getValue(), e.getKey(), now);
        }
    }

    static void scan(Context context, StructPollfd[] fds, BluetoothDiscovery inquiry,
                     BluetoothPairing pairing, long requested) throws ErrnoException {
        BluetoothAdapter adapter = BluetoothLink.adapter(context);
        if (adapter == null) return;
        BluetoothDiscovery.AudioPeers<BluetoothDevice> audio = pairing.audio;
        boolean observeAccessory = Build.VERSION.SDK_INT >= 36 && Kernel.carPlayBluetooth();
        BluetoothInquiry receiver = new BluetoothInquiry(fds[0].fd, audio, observeAccessory);
        if (Build.VERSION.SDK_INT >= 37 && adapter.getProfileConnectionState(BluetoothProfile.A2DP)
                == BluetoothProfile.STATE_CONNECTED) {
            // Keep the headset's original one-interval delay. The local
            // accessory and the routed headset have separate selection state.
            if (Os.poll(fds, 1280) != 0) return;
            BluetoothDevice device = BluetoothOutput.active(context, adapter);
            BluetoothClass cls = device == null ? null : device.getBluetoothClass();
            if (cls != null && cls.getMajorDeviceClass() == BluetoothClass.Device.Major.AUDIO_VIDEO) {
                byte[] record = BluetoothDiscovery.accessory(MacAddress.fromString(device.getAddress()).toByteArray(),
                        deviceClass(cls), 0, device.getName());
                if (record != null && write(fds, record)) {
                    audio.route(record, SystemClock.elapsedRealtime());
                    receiver.found.put(device, null);  // sent: the search does not send it again
                }
            }
            if (observeAccessory) receiver.awaitAccessory(fds, adapter, pairing, requested);
            if (observeAccessory || !Gpu.cpuOnlySystem(context)) return;
        }
        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_FOUND);
        filter.addAction(BluetoothDevice.ACTION_NAME_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_CLASS_CHANGED);
        filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        filter.addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED);
        filter.addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED);
        filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        // The Bluetooth service can run outside the system UID. Require the
        // sender (not the panel) to hold the platform Bluetooth permission.
        context.registerReceiver(receiver, filter, Manifest.permission.BLUETOOTH_PRIVILEGED, null,
                Build.VERSION.SDK_INT >= 33 ? Context.RECEIVER_EXPORTED : 0);
        try {
            boolean ios16 = Gpu.cpuOnlySystem(context);
            if (ios16) {
                // Not on the main thread, where the receiver runs: it hears nothing until `started`.
                receiver.repeat(fds, adapter);
                receiver.listening = adapter.isDiscovering();
            }
            if (searches(context, adapter) && !receiver.stopped && Os.poll(fds, 0) == 0)
                receiver.started = inquiry.tryStart(SystemClock.elapsedRealtime(), adapter::startDiscovery);
            // An existing link may prevent a radio inquiry. The accessory
            // socket can still arrive, including after ACTION_ACL_CONNECTED.
            if (observeAccessory) receiver.awaitAccessory(fds, adapter, pairing, requested);
            else if (receiver.started || receiver.listening) Os.poll(fds, BluetoothDiscovery.SCAN_MS);
            if (ios16) Log.i("iDroidBluetooth", "iOS searched: radio=" + receiver.started + " listened="
                    + receiver.listening + " told=" + receiver.forwarded);
        } finally {
            receiver.stopped = true;
            context.unregisterReceiver(receiver);
            receiver.cancelRadio(adapter);
        }
    }

    private void cancelRadio(BluetoothAdapter adapter) {
        if (!started) return;
        started = false;
        if (!finished) adapter.cancelDiscovery();
        Log.i("iDroidBluetooth", "Classic discovery: found=" + broadcasts + " classic=" + classic
                + " missingRssi=" + missingRssi + " forwarded=" + forwarded);
    }

    private static boolean write(StructPollfd[] fds, byte[] record) throws ErrnoException {
        try {
            return Os.poll(fds, 0) == 0 && Os.write(fds[0].fd, record, 0, record.length) == record.length;
        } catch (IOException ignored) {
            return false;
        }
    }

    private void awaitAccessory(StructPollfd[] fds, BluetoothAdapter adapter, BluetoothPairing pairing,
                                long requested) throws ErrnoException {
        for (;;) {
            if (stopped) cancelRadio(adapter);
            long now = SystemClock.elapsedRealtime();
            int wait = BluetoothDiscovery.accessoryWait(requested, now);
            if (wait == 0) return;
            if (now - requested >= 1280) {
                BluetoothCarPlay.Candidate candidate = pairing.carCandidate();
                if (candidate != null) {
                    if (write(fds, candidate.record)) candidate.reported();
                    return;
                }
            }
            if (Os.poll(fds, wait) != 0) return;
        }
    }

    static int deviceClass(BluetoothClass cls) {
        int cod = cls.getDeviceClass();
        for (int bit = 1 << 13; bit < 1 << 24; bit <<= 1)
            if (cls.hasService(bit)) cod |= bit;
        return cod;
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (stopped) return;
        String action = intent.getAction();
        try {
            if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)
                    || BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)
                    || BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED.equals(action)
                    || BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
                finished = BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action);
                stopped = true;
                if (!observeAccessory || BluetoothAdapter.ACTION_STATE_CHANGED.equals(action))
                    Os.shutdown(fd, OsConstants.SHUT_RDWR);
                return;
            }
            if (!started && !listening) return;
            BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            if (device == null) return;
            Sighting seen = found.get(device);
            if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                ++broadcasts;
                // API 36.1+ reports the transport of this sighting.
                // Older versions only expose the remote's supported transports.
                int type = intent.getIntExtra(BluetoothDevice.EXTRA_DISCOVERY_RESULT_TYPE,
                        BluetoothDevice.DEVICE_TYPE_UNKNOWN);
                if (type == BluetoothDevice.DEVICE_TYPE_UNKNOWN) type = device.getType();
                if (type != BluetoothDevice.DEVICE_TYPE_CLASSIC && type != BluetoothDevice.DEVICE_TYPE_DUAL) return;
                ++classic;
                // EXTRA_RSSI is optional. A malformed or out-of-range measurement
                // is still invalid, and a later omission must not erase a real one.
                boolean measured = intent.hasExtra(BluetoothDevice.EXTRA_RSSI);
                int signal = measured ? intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE) : 0;
                if (signal < -127 || signal > 20) return;
                if (!measured) ++missingRssi;
                if (seen == null) {
                    // A null entry marks a result already sent.
                    if (found.containsKey(device) || found.size() >= 255) return;
                    seen = new Sighting();
                    found.put(device, seen);
                }
                if (measured) seen.rssi = signal;
            }
            if (seen == null) return;
            seen.updateClass(intent.getParcelableExtra(BluetoothDevice.EXTRA_CLASS));
            if (seen.cod <= 0) seen.updateClass(device.getBluetoothClass());
            if (seen.cod < 0) return;
            String name = intent.getStringExtra(BluetoothDevice.EXTRA_NAME);
            if (name == null) name = device.getName();
            if (name == null) return;
            byte[] packet = BluetoothDiscovery.accessory(MacAddress.fromString(device.getAddress()).toByteArray(),
                    seen.cod, seen.rssi, name);
            if (packet != null && !stopped && Os.write(fd, packet, 0, packet.length) == packet.length) {
                found.put(device, null);
                ++forwarded;
                long now = SystemClock.elapsedRealtime();
                audio.report(packet, device, now);
                synchronized (heard) { if (heard.size() < 64) heard.put(device, new Heard(packet, now)); }
            }
        } catch (ErrnoException | IOException | RuntimeException ignored) {
            // Permission revoked, late callback or full socket. Never log the device.
        }
    }
}
