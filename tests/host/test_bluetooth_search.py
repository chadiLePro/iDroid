# SPDX-License-Identifier: GPL-3.0-or-later
"""Replay Android broadcasts over several inquiries of iOS 16's Bluetooth page without a radio."""

from pathlib import Path
import subprocess
import tempfile
import unittest

from test_bluetooth_inquiry import PANEL, STUBS

EXTRA = {
    "android.os.Looper": "public static Looper getMainLooper() { return null; }",
    "android.os.Handler": """
        public static Runnable posted;
        public Handler(Looper l) {}
        public boolean postDelayed(Runnable r, long delay) { posted = r; return true; }
        public void removeCallbacks(Runnable r) { if (posted == r) posted = null; }
    """,
    "android.os.ParcelUuid": """
        private final java.util.UUID id;
        public ParcelUuid(String s) { id = java.util.UUID.fromString(s); }
        public java.util.UUID getUuid() { return id; }
    """,
    "android.net.MacAddress": """
        private final String[] parts;
        private MacAddress(String value) { parts = value.split(":"); }
        public static MacAddress fromString(String value) { return new MacAddress(value); }
        public byte[] toByteArray() {
            byte[] b = new byte[6];
            for (int i = 0; i < 6; ++i) b[i] = (byte) Integer.parseInt(parts[i], 16);
            return b;
        }
    """,
    "dev.idroid.panel.BluetoothPairing":
        "BluetoothDiscovery.AudioPeers<android.bluetooth.BluetoothDevice> audio = new BluetoothDiscovery.AudioPeers<>();",
}

DRIVER = """package dev.idroid.panel;
import android.bluetooth.*;
import static android.bluetooth.BluetoothDevice.*;
import android.content.Context;
import android.content.Intent;
import android.os.*;
import android.system.*;

public class SearchReplay {
    private static final BluetoothPairing pairing = new BluetoothPairing();
    private static final BluetoothDiscovery discovery = new BluetoothDiscovery();
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static void inquiry(long at, int packets, Intent... events) throws Exception {
        SystemClock.now = at;
        Os.packets.clear();
        java.util.Collections.addAll(Os.broadcasts, events);
        BluetoothSearch.scan(new Context(), new StructPollfd[]{new StructPollfd()}, discovery, pairing);
        check(Os.packets.size() == packets);
        check(Context.listener != null && Handler.posted != null);  // it goes on between the inquiries
    }
    public static void main(String[] args) throws Exception {
        BluetoothDevice named = new BluetoothDevice("01:02:03:04:05:06"), late = new BluetoothDevice("01:02:03:04:05:07"),
                low = new BluetoothDevice("01:02:03:04:05:08");
        named.name = "Headset";
        named.uuids = new ParcelUuid[]{new ParcelUuid("0000110b-0000-1000-8000-00805f9b34fb"), null,
                new ParcelUuid("12345678-0000-1000-8000-00805f9b34fb")};
        late.name = null;
        BluetoothAdapter.started = BluetoothAdapter.cancelled = -1;
        inquiry(1000, 1, new Intent(ACTION_FOUND).putExtra(EXTRA_DEVICE, named).putExtra(EXTRA_RSSI, (short)-40),
                new Intent(ACTION_FOUND).putExtra(EXTRA_DEVICE, named),
                new Intent(ACTION_FOUND).putExtra(EXTRA_DEVICE, late),
                new Intent(ACTION_FOUND).putExtra(EXTRA_DEVICE, low)
                        .putExtra(EXTRA_DISCOVERY_RESULT_TYPE, DEVICE_TYPE_LE));
        byte[] p = Os.packets.get(0);
        check(p.length == 10 + 7 + 3 && p[9] == -40 && p[17] == 0 && p[18] == 0x0b && p[19] == 0x11);
        check(BluetoothAdapter.started == 1000 && BluetoothAdapter.cancelled == -1);
        // A name that comes between two inquiries reaches the next, and what was near is told again.
        Context.listener.onReceive(null, new Intent(ACTION_NAME_CHANGED).putExtra(EXTRA_DEVICE, late)
                .putExtra(EXTRA_NAME, "Late"));
        Context.listener.onReceive(null, new Intent(BluetoothAdapter.ACTION_DISCOVERY_FINISHED));
        inquiry(7000, 2);
        check(BluetoothAdapter.started == 7000);  // Android's had ended
        // What was told can be chosen.
        pairing.audio.input(SystemClock.now + 1);
        check(named.equals(pairing.audio.take(new byte[]{'C',1,2,3,4,5,6}, SystemClock.now + 2)));
        // Gone for a minute: not near any more.
        inquiry(80_000, 0);
        // The page was closed: the search ends, and the radio with it.
        Handler.posted.run();
        check(Context.listener == null && BluetoothAdapter.cancelled >= 80_000);
        BluetoothSearch.stop();
        inquiry(120_000, 0);
        BluetoothSearch.stop();
        check(Context.listener == null);
    }
}
"""


class BluetoothSearchTest(unittest.TestCase):
    def test_search_across_inquiries(self):
        stubs = {**STUBS, **EXTRA}
        stubs["android.bluetooth.BluetoothDevice"] += """
            public android.os.ParcelUuid[] uuids;
            public android.os.ParcelUuid[] getUuids() { return uuids; }
        """
        # Every inquiry lasts its five seconds, whenever it starts.
        stubs["android.system.Os"] = stubs["android.system.Os"].replace(
            "android.os.SystemClock.now += timeout;", "android.os.SystemClock.now += Math.min(timeout, 5120);")
        stubs["android.content.Context"] = stubs["android.content.Context"].replace(
            "listener=null;", "if (r != listener) throw new IllegalStateException(); listener=null;")
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            for qualified, body in stubs.items():
                package, name = qualified.rsplit(".", 1)
                base = " extends Exception" if name == "ErrnoException" else ""
                (folder / (name + ".java")).write_text(f"package {package}; public class {name}{base} {{{body}}}\n")
            (folder / "SearchReplay.java").write_text(DRIVER)
            sources = [PANEL / f"Bluetooth{n}.java" for n in ("Discovery", "Search", "Inquiry")]
            pairing = folder / "BluetoothPairing.java"
            pairing.write_text(pairing.read_text().replace(
                "class BluetoothPairing {", "class BluetoothPairing { BluetoothCarPlay.Candidate carCandidate() { return null; } "))
            subprocess.run(["javac", "--release", "8", "-Xlint:-options", "-d", tmp,
                            *folder.glob("*.java"), *sources], check=True)
            subprocess.run(["java", "-cp", tmp, "dev.idroid.panel.SearchReplay"], check=True, timeout=15)


if __name__ == "__main__":
    unittest.main()
