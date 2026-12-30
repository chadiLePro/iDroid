// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.telephony.PhoneStateListener;
import android.telephony.ServiceState;
import android.telephony.SignalStrength;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyDisplayInfo;
import android.telephony.TelephonyManager;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

/**
 * The phone's SIM cards for iOS's status bar: signal bars, carrier and network type go to
 * ikernel as an 'IDCL' record over the battery link (kernel/cellular.h), and idroid-cellular
 * (guest/cellular) shows them in iOS.
 *
 * Off until it is turned on in Settings, since it needs Android's Phone permission. It listens
 * only while iDroid is in front (onStart to onStop), on the main thread.
 */
@SuppressWarnings("deprecation")  // PhoneStateListener: the one listener of every Android version
final class CellularLink {
    static final int MAGIC = 0x4c434449;  // 'IDCL'
    private static final int SETTINGS_MAGIC = 0x53434449;  // 'IDCS'
    private static final int USAGE_MAGIC = 0x55434449;  // 'IDCU'
    private static final int SET_DATA = 1, SET_ROAMING = 2, SET_RATE = 3, SET_AIRPLANE = 4, SET_LOW_POWER = 5;  // kernel/cellular.h's Set
    static final int REQUEST = 42;        // Activity.requestPermissions' code
    private static final String KEY = "cellular-status";  // the "panel" preferences' key
    private static final int SIMS = 2;
    private static final long SETTLE_MS = 200;

    private static CellularLink running;

    private final Context app;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable publish = this::publish;
    private final TelephonyManager telephony;
    private final SubscriptionManager subscriptions;
    private final ConnectivityManager connectivity;
    private boolean networkRegistered;
    private boolean subscriptionsRegistered;
    private List<Sim> sims;      // null: not read yet
    private boolean mobileData;  // Android's Internet connection is a SIM card's

    private final SubscriptionManager.OnSubscriptionsChangedListener subscriptionListener =
            new SubscriptionManager.OnSubscriptionsChangedListener() {
                @Override
                public void onSubscriptionsChanged() {
                    readSims();
                }
            };
    private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
            mobileData = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
            changed();
        }

        @Override
        public void onLost(Network network) {
            mobileData = false;
            changed();
        }
    };

    /** One SIM card, and what Android last said about it. */
    private final class Sim extends PhoneStateListener {
        final int id;
        final TelephonyManager manager;
        String carrier;
        ServiceState service;
        int bars, type;

        Sim(int id) {
            this.id = id;
            manager = telephony.createForSubscriptionId(id);
            manager.listen(this, LISTEN_SERVICE_STATE | LISTEN_SIGNAL_STRENGTHS | LISTEN_USER_MOBILE_DATA_STATE
                    | (Build.VERSION.SDK_INT >= 30 ? LISTEN_DISPLAY_INFO_CHANGED : LISTEN_DATA_CONNECTION_STATE));
        }

        @Override
        public void onServiceStateChanged(ServiceState state) {
            service = state;
            changed();
        }

        @Override
        public void onSignalStrengthsChanged(SignalStrength strength) {
            if (strength == null) return;
            bars = Math.max(0, Math.min(4, strength.getLevel()));
            changed();
        }

        @Override
        public void onDisplayInfoChanged(TelephonyDisplayInfo info) {
            if (info == null) return;
            type = CellularMapping.type(info.getNetworkType(), info.getOverrideNetworkType());
            changed();
        }

        @Override
        public void onUserMobileDataStateChanged(boolean enabled) {
            changed();
        }

        @Override
        public void onDataConnectionStateChanged(int state, int networkType) {
            type = CellularMapping.type(networkType, 0);
            changed();
        }

        /** The network's own name; where Android keeps that back, the SIM card's. */
        String name() {
            return CellularMapping.name(service.getOperatorAlphaLong(), manager.getNetworkOperatorName(),
                    manager.getSimOperatorName(), carrier);
        }

        int status() {
            int state = service.getState();
            return CellularMapping.status(state == ServiceState.STATE_POWER_OFF,
                    state == ServiceState.STATE_IN_SERVICE, type);
        }
    }

    private CellularLink(Context app, TelephonyManager telephony,
                         SubscriptionManager subscriptions, ConnectivityManager connectivity) {
        this.app = app;
        this.telephony = telephony;
        this.subscriptions = subscriptions;
        this.connectivity = connectivity;
    }

    private boolean begin() {
        try {
            connectivity.registerDefaultNetworkCallback(networkCallback, main);
            networkRegistered = true;
            // Register after running is assigned so an immediate callback sees running == this.
            subscriptions.addOnSubscriptionsChangedListener(subscriptionListener);
            subscriptionsRegistered = true;
            return true;
        } catch (RuntimeException e) {
            Log.w("iDroid", "CellularLink registration failed", e);
            return false;
        }
    }

    static boolean supported(Context c) {
        return Device.current(c) == Device.PHONE
                && c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY);
    }

    static boolean optedIn(Context c) {
        return supported(c) && c.getSharedPreferences("panel", Context.MODE_PRIVATE).getBoolean(KEY, false);
    }

    static boolean granted(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
    }

    /** Changes the setting; to turn it on, the permission is asked for first where it is missing. */
    static void toggle(Activity a, boolean on) {
        if (on && !granted(a)) {
            a.requestPermissions(new String[] {Manifest.permission.READ_PHONE_STATE}, REQUEST);
            return;
        }
        a.getSharedPreferences("panel", Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply();
        if (!on) {
            stop();
            clear(a);
        }
    }

    static void start(Context c) {
        if (running != null || !optedIn(c)) return;
        if (!granted(c)) {
            clear(c);  // the permission was taken back
            return;
        }
        Context app = c.getApplicationContext();
        TelephonyManager telephony = app.getSystemService(TelephonyManager.class);
        SubscriptionManager subscriptions = app.getSystemService(SubscriptionManager.class);
        ConnectivityManager connectivity = app.getSystemService(ConnectivityManager.class);
        if (telephony == null || subscriptions == null || connectivity == null) {
            clear(app);
            return;
        }
        CellularLink link = new CellularLink(app, telephony, subscriptions, connectivity);
        running = link;
        if (!link.begin()) {
            stop();
            clear(app);
        }
    }

    /** Stops listening. iOS keeps what it has, for when iDroid is in front again. */
    static void stop() {
        CellularLink link = running;
        if (link == null) return;
        running = null;
        link.main.removeCallbacks(link.publish);
        if (link.networkRegistered) {
            link.networkRegistered = false;
            try { link.connectivity.unregisterNetworkCallback(link.networkCallback); }
            catch (RuntimeException ignored) { }
        }
        if (link.subscriptionsRegistered) {
            link.subscriptionsRegistered = false;
            try { link.subscriptions.removeOnSubscriptionsChangedListener(link.subscriptionListener); }
            catch (RuntimeException ignored) { }
        }
        link.drop(link.sims);
        link.sims = null;
    }

    private static void clear(Context c) {
        BatteryLink.post(c, record().array());
    }

    private static ByteBuffer record() {
        return ByteBuffer.allocate(4 + SIMS * (3 + CellularMapping.CARRIER_BYTES))
                .order(ByteOrder.LITTLE_ENDIAN).putInt(MAGIC);
    }

    private void readSims() {
        if (running != this) return;
        List<Sim> before = sims == null ? new ArrayList<>() : sims;
        List<Sim> next = new ArrayList<>();
        try {
            List<SubscriptionInfo> active = subscriptions.getActiveSubscriptionInfoList();  // by slot; null: none
            for (int i = 0; active != null && i < active.size() && i < SIMS; i++) {
                SubscriptionInfo info = active.get(i);
                Sim sim = null;
                for (Sim s : before) if (s.id == info.getSubscriptionId()) sim = s;
                if (sim == null) sim = new Sim(info.getSubscriptionId());
                CharSequence carrier = info.getCarrierName();
                sim.carrier = carrier == null ? "" : carrier.toString();
                next.add(sim);
            }
        } catch (SecurityException e) {
            before.removeAll(next);
            drop(before);
            sims = next;
            stop();
            clear(app);
            return;
        }
        sims = next;
        before.removeAll(sims);
        drop(before);
        changed();
    }

    private void drop(List<Sim> gone) {
        if (gone == null) return;
        for (Sim s : gone) {
            try { s.manager.listen(s, PhoneStateListener.LISTEN_NONE); }
            catch (RuntimeException ignored) { }
        }
    }

    /** Android tells one thing at a time, and all of it at the start: one record for them together. */
    private void changed() {
        main.removeCallbacks(publish);
        main.postDelayed(publish, SETTLE_MS);
    }

    private void publish() {
        if (running != this || sims == null) return;
        ByteBuffer b = record();
        // iOS names the network of the SIM card its data goes over, and none on Wi-Fi.
        int data = mobileData ? SubscriptionManager.getDefaultDataSubscriptionId() : -1;
        boolean served = false;
        for (Sim sim : sims) {
            if (sim.service == null) return;  // not all known yet
            served |= sim.status() == CellularMapping.STATUS_CONNECTED;
        }
        for (Sim sim : sims) {
            int status = sim.status();
            if (!CellularMapping.shown(status, served)) continue;
            b.put((byte) status).put((byte) sim.bars).put((byte) (sim.id == data ? sim.type : 0));
            b.put(CellularMapping.carrier(sim.name()));
        }
        BatteryLink.post(app, b.array());
        settings(app, 0);
    }

    private static final java.util.concurrent.ExecutorService WORK =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "mobile data"));

    /** Tells iOS what Android's mobile data is set to, for its Cellular page and Control Center. */
    private static void settings(Context app, long after) {
        WORK.execute(() -> {
            if (after > 0) android.os.SystemClock.sleep(after);
            int sim = SubscriptionManager.getDefaultDataSubscriptionId();
            if (sim < 0 || !granted(app)) return;
            try {
                TelephonyManager t = app.getSystemService(TelephonyManager.class).createForSubscriptionId(sim);
                boolean roaming = Build.VERSION.SDK_INT >= 29 && t.isDataRoamingEnabled();
                int settings = CellularMapping.settings(t.isDataEnabled(), roaming,
                        HostPrivilege.networkTypes(sim), HostPrivilege.radioTypes(sim))
                        | (HostPrivilege.airplaneMode(app) ? CellularMapping.AIRPLANE_ON : 0);
                BatteryLink.post(app, ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                        .putInt(SETTINGS_MAGIC).putInt(settings).array());
                usage(app);
            } catch (RuntimeException e) {
                Log.w("iDroid", "mobile data settings", e);
            }
        });
    }

    private static final long USAGE_MS = 30_000;
    private static long usageRead = -USAGE_MS;  // on WORK, as the next
    private static boolean usageAsked;

    /** What Android counted this month and the one before, through iDroid and through all else. */
    private static void usage(Context app) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (Build.VERSION.SDK_INT < 29 || now - usageRead < USAGE_MS) return;
        usageRead = now;
        if (!mayReadUsage(app)) {
            if (usageAsked || !HostPrivilege.isAvailable()) return;
            usageAsked = true;
            if (!HostPrivilege.allowUsageStats(app)) return;
        }
        java.util.Calendar month = java.util.Calendar.getInstance();
        month.set(java.util.Calendar.DAY_OF_MONTH, 1);
        for (int field : new int[] {java.util.Calendar.HOUR_OF_DAY, java.util.Calendar.MINUTE,
                java.util.Calendar.SECOND, java.util.Calendar.MILLISECOND}) month.set(field, 0);
        long start = month.getTimeInMillis();
        month.add(java.util.Calendar.MONTH, -1);
        long[] current = new long[4], before = new long[4];
        android.app.usage.NetworkStatsManager stats = app.getSystemService(android.app.usage.NetworkStatsManager.class);
        try {
            read(stats, start, System.currentTimeMillis(), current);
            read(stats, month.getTimeInMillis(), start, before);
        } catch (android.os.RemoteException | RuntimeException e) {
            Log.w("iDroid", "mobile data used: " + e.getClass().getSimpleName());
            return;
        }
        ByteBuffer b = ByteBuffer.allocate(4 + 64).order(ByteOrder.LITTLE_ENDIAN).putInt(USAGE_MAGIC);
        b.putLong(current[0]).putLong(current[1]).putLong(before[0]).putLong(before[1]);
        b.putLong(current[2]).putLong(current[3]).putLong(before[2]).putLong(before[3]);
        BatteryLink.post(app, b.array());
    }

    /** Adds up iDroid's bytes at home and roaming, then everyone else's. */
    private static void read(android.app.usage.NetworkStatsManager stats, long from, long to, long[] sums)
            throws android.os.RemoteException {
        int mine = android.os.Process.myUid();
        try (android.app.usage.NetworkStats all = stats.querySummary(ConnectivityManager.TYPE_MOBILE, null, from, to)) {
            android.app.usage.NetworkStats.Bucket b = new android.app.usage.NetworkStats.Bucket();
            while (all != null && all.getNextBucket(b)) {
                boolean roaming = b.getRoaming() == android.app.usage.NetworkStats.Bucket.ROAMING_YES;
                sums[CellularMapping.usage(b.getUid() == mine, roaming)] +=
                        Math.max(0, b.getRxBytes()) + Math.max(0, b.getTxBytes());
            }
        }
    }

    private static boolean mayReadUsage(Context app) {
        android.app.AppOpsManager ops = app.getSystemService(android.app.AppOpsManager.class);
        return ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(),
                app.getPackageName()) == android.app.AppOpsManager.MODE_ALLOWED;
    }

    /** The user changed one in iOS (kernel/wifi.h's kCmdCellular). iOS then gets what Android made of it. */
    static void command(Context c, int order) {
        Context app = c.getApplicationContext();
        int what = order >>> 8, value = order & 0xff;
        if (what == SET_LOW_POWER) {
            LowPower.fromIos(app, value != 0);
            return;
        }
        WORK.execute(() -> {
            int sim = SubscriptionManager.getDefaultDataSubscriptionId();
            boolean done = false;
            if (what == SET_AIRPLANE) {
                done = HostPrivilege.ready(app) && HostPrivilege.setAirplaneMode(app, value != 0);
            } else if (sim >= 0 && HostPrivilege.ready(app)) {
                if (what == SET_DATA) done = HostPrivilege.setMobileData(sim, value != 0);
                else if (what == SET_ROAMING) done = HostPrivilege.setDataRoaming(sim, value != 0);
                else if (what == SET_RATE) done = HostPrivilege.setNetworkTypes(sim, value);
            }
            Log.w("iDroid", "mobile data from iOS: " + what + " to " + value + ": " + done);
            if (!done && what == SET_AIRPLANE) HostPrivilege.airplanePanel(app);
            else if (!done) HostPrivilege.internetPanel(app);
            // Another record than the last, also where Android's settings are as they were: iOS
            // already shows what its user asked for.
            BatteryLink.forget(SETTINGS_MAGIC);
            settings(app, 700);
        });
    }
}
