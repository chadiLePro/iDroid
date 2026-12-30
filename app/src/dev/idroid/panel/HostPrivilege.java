// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.IPackageManager;
import android.content.pm.PackageManager;
import android.net.wifi.IWifiManager;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;

import org.lsposed.hiddenapibypass.HiddenApiBypass;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuBinderWrapper;
import rikka.shizuku.SystemServiceHelper;

/**
 * Three-tier optional privilege backend strictly scoped to {@link WifiLink} operations:
 * <ul>
 *   <li>{@link Tier#DIRECT_ROOT}: Direct {@code su -> app_process} {@link PrivilegeRootServer}
 *       ({@code uid=0}, zero external app dependency).</li>
 *   <li>{@link Tier#SHIZUKU_ROOT} / {@link Tier#SHIZUKU_ADB}: In-process {@link ShizukuBinderWrapper}
 *       ({@code <0.5ms} IPC).</li>
 *   <li>{@link Tier#NONE}: Standard unprivileged Android SDK fallback.</li>
 * </ul>
 */
@SuppressLint({"PrivateApi", "NewApi", "SoonBlockedPrivateApi", "BlockedPrivateApi", "DiscouragedPrivateApi"})
final class HostPrivilege {
    private static final String TAG = "iDroid";
    static final String PREFS_NAME = "privilege";
    static final String KEY_MODE = "mode";
    private static final String KEY_AUTO_ROOT_AUTHORIZED = "auto_root_authorized";
    static final int REQUEST_CODE_SHIZUKU = 0x5348;
    static final String SHIZUKU = "moe.shizuku.privileged.api";

    enum Mode {
        OFF("off"),
        AUTO("auto"),
        SHIZUKU("shizuku"),
        ROOT("root");

        final String key;

        Mode(String key) {
            this.key = key;
        }

        static Mode fromKey(String k) {
            if (k == null) return OFF;
            for (Mode m : values()) {
                if (m.key.equals(k)) return m;
            }
            return OFF;
        }
    }

    enum Tier {
        NONE,
        SHIZUKU_ADB,
        SHIZUKU_ROOT,
        DIRECT_ROOT
    }

    interface Listener {
        void onPrivilegeChanged(Tier tier);
    }

    private static final Object directRootLock = new Object();
    private static final AtomicBoolean hiddenApiUnlocked = new AtomicBoolean(false);
    private static final AtomicBoolean initialized = new AtomicBoolean(false);
    private static final ConcurrentHashMap<String, Method> methodCache = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, List<String>> cachedPackagesByUid = new ConcurrentHashMap<>();
    private static final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();

    private static volatile Context appContext;
    private static volatile Mode currentMode = Mode.OFF;
    private static volatile boolean wifiLinkActive = false;
    private static volatile boolean autoRootAuthorized = false;
    private static boolean rootStarting = false;
    private static long wifiLinkSessionGen = 0;
    private static long activeLaunchGen = 0;
    private static volatile String expectedToken = "";
    private static volatile IBinder directRootBinder;
    private static volatile java.lang.Process directRootProcess;

    private static final Shizuku.OnBinderReceivedListener BINDER_RECEIVED = () -> {
        if (isShizukuGranted()) {
            onPrivilegeReady();
        } else {
            notifyListeners();
        }
    };

    private static final Shizuku.OnBinderDeadListener BINDER_DEAD = () -> {
        cachedPackagesByUid.clear();
        notifyListeners();
    };

    private static final Shizuku.OnRequestPermissionResultListener PERM_RESULT = (requestCode, grantResult) -> {
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            onPrivilegeReady();
        } else {
            notifyListeners();
        }
    };

    private HostPrivilege() { }

    static void init(Context context) {
        if (context != null) {
            appContext = context.getApplicationContext();
        }
        loadPrefs(appContext);
        if (initialized.compareAndSet(false, true)) {
            try {
                Shizuku.addBinderReceivedListenerSticky(BINDER_RECEIVED);
                Shizuku.addBinderDeadListener(BINDER_DEAD);
                Shizuku.addRequestPermissionResultListener(PERM_RESULT);
            } catch (Throwable t) {
                Log.w(TAG, "shizuku listener registration failed", t);
            }
        }
    }

    static void onWifiLinkStarted(Context context) {
        synchronized (directRootLock) {
            if (!wifiLinkActive) {
                wifiLinkActive = true;
                wifiLinkSessionGen++;
            }
        }
        init(context);
        activateConfiguredBackend(false);
    }

    static void onWifiLinkStopped() {
        synchronized (directRootLock) {
            wifiLinkActive = false;
            wifiLinkSessionGen++;
        }
        stopDirectRootDaemon();
    }

    private static void loadPrefs(Context ctx) {
        if (ctx == null) return;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            currentMode = Mode.fromKey(sp.getString(KEY_MODE, Mode.OFF.key));
            autoRootAuthorized = sp.getBoolean(KEY_AUTO_ROOT_AUTHORIZED, false);
        } catch (Throwable ignored) {
        }
    }

    /** Whether Auto may use root without asking: root was authorized through it before. */
    static boolean isAutoRootAuthorized() {
        return autoRootAuthorized;
    }

    private static void setAutoRootAuthorized(boolean authorized) {
        autoRootAuthorized = authorized;
        Context ctx = appContext;
        if (ctx != null) {
            try {
                ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean(KEY_AUTO_ROOT_AUTHORIZED, authorized)
                        .apply();
            } catch (Throwable ignored) {
            }
        }
    }

    static Mode getMode(Context ctx) {
        if (ctx != null && appContext == null) {
            appContext = ctx.getApplicationContext();
            loadPrefs(appContext);
        }
        return currentMode;
    }

    static void setMode(Context ctx, Mode mode, boolean interactivePrompt) {
        if (mode == null) mode = Mode.OFF;
        currentMode = mode;
        if (ctx != null) {
            appContext = ctx.getApplicationContext();
            ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_MODE, mode.key)
                    .apply();
        }
        if (mode == Mode.OFF || mode == Mode.SHIZUKU) {
            setAutoRootAuthorized(false);
            stopDirectRootDaemon();
        }
        cachedPackagesByUid.clear();
        activateConfiguredBackend(interactivePrompt);
        notifyListeners();
    }

    static void activateConfiguredBackend(boolean interactivePrompt) {
        Mode m = currentMode;
        if (m == Mode.OFF) return;
        if (m == Mode.ROOT) {
            if (wifiLinkActive) {
                ensureDirectRootAsync();
            }
            return;
        }
        if (m == Mode.SHIZUKU) {
            if (isShizukuGranted()) {
                onPrivilegeReady();
            } else if (interactivePrompt) {
                requestShizukuOrOpenManager(appContext);
            }
            return;
        }
        // Mode.AUTO: attach immediately if Shizuku or Direct Root is already live;
        // otherwise request Shizuku when running, or launch Direct Root only while WifiLink is active
        // (either on explicit interactive selection or when Auto root was previously authorized).
        if (isDirectRootAlive()) {
            setAutoRootAuthorized(true);
            onPrivilegeReady();
        } else if (isShizukuGranted()) {
            onPrivilegeReady();
        } else if (isShizukuRunning()) {
            if (interactivePrompt) {
                requestShizukuOrOpenManager(appContext);
            }
        } else if (hasSuBinary()) {
            if (wifiLinkActive && (interactivePrompt || autoRootAuthorized)) {
                ensureDirectRootAsync();
            }
        }
    }

    static boolean hasSuBinary() {
        String[] paths = {"/system/bin/su", "/system/xbin/su", "/sbin/su", "/debug_ramdisk/su"};
        for (String p : paths) {
            try {
                if (new File(p).exists()) return true;
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    static void addListener(Listener l) {
        if (l != null) listeners.add(l);
    }

    static void removeListener(Listener l) {
        if (l != null) listeners.remove(l);
    }

    static boolean isDirectRootAlive() {
        IBinder b = directRootBinder;
        return b != null && b.isBinderAlive() && b.pingBinder();
    }

    static boolean isShizukuRunning() {
        try {
            return Shizuku.pingBinder() && Shizuku.getVersion() >= 11;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean isShizukuGranted() {
        if (!isShizukuRunning()) return false;
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static int shizukuUid() {
        try {
            return Shizuku.getUid();
        } catch (Throwable ignored) {
            return 2000;
        }
    }

    static Tier activeTier() {
        Mode m = currentMode;
        if (m == Mode.OFF) return Tier.NONE;
        if (m == Mode.ROOT) {
            return isDirectRootAlive() ? Tier.DIRECT_ROOT : Tier.NONE;
        }
        if (m == Mode.SHIZUKU) {
            if (!isShizukuGranted()) return Tier.NONE;
            return shizukuUid() == 0 ? Tier.SHIZUKU_ROOT : Tier.SHIZUKU_ADB;
        }
        // Mode.AUTO: prefer active Direct Root first, then Shizuku.
        if (isDirectRootAlive()) return Tier.DIRECT_ROOT;
        if (isShizukuGranted()) {
            return shizukuUid() == 0 ? Tier.SHIZUKU_ROOT : Tier.SHIZUKU_ADB;
        }
        return Tier.NONE;
    }

    static boolean isAvailable() {
        return activeTier() != Tier.NONE;
    }

    static boolean hasRootCapability() {
        Tier t = activeTier();
        if (t == Tier.DIRECT_ROOT || t == Tier.SHIZUKU_ROOT) return true;
        return currentMode != Mode.OFF && currentMode != Mode.SHIZUKU && hasSuBinary();
    }

    static int effectiveUid() {
        Tier t = activeTier();
        switch (t) {
            case DIRECT_ROOT:
            case SHIZUKU_ROOT:
                return 0;
            case SHIZUKU_ADB:
                return shizukuUid();
            default:
                return Process.myUid();
        }
    }

    static int currentUserId() {
        return Process.myUid() / 100000;
    }

    static boolean verifyRootHandshakeToken(String candidate) {
        synchronized (directRootLock) {
            String exp = expectedToken;
            return wifiLinkActive
                    && exp != null && !exp.isEmpty() && exp.equals(candidate)
                    && (currentMode == Mode.ROOT || currentMode == Mode.AUTO);
        }
    }

    static boolean acceptDirectRootBinder(String candidateToken, IBinder server) {
        if (server == null) return false;
        synchronized (directRootLock) {
            String exp = expectedToken;
            boolean valid = wifiLinkActive
                    && (currentMode == Mode.ROOT || currentMode == Mode.AUTO)
                    && exp != null && !exp.isEmpty() && exp.equals(candidateToken);
            if (!valid) {
                shutdownServerBinder(server);
                return false;
            }
            expectedToken = "";
            directRootBinder = server;
            rootStarting = false;
        }
        if (currentMode == Mode.AUTO) {
            setAutoRootAuthorized(true);
        }
        try {
            server.linkToDeath(() -> {
                synchronized (directRootLock) {
                    if (directRootBinder == server) {
                        directRootBinder = null;
                    }
                }
                cachedPackagesByUid.clear();
                notifyListeners();
            }, 0);
        } catch (RemoteException ignored) {
        }
        onPrivilegeReady();
        return true;
    }

    static void ensureDirectRootAsync() {
        if (isDirectRootAlive()) {
            return;
        }
        final Context ctx = appContext;
        if (ctx == null) return;
        final long mySessionGen;
        final long myLaunchGen;
        final String token;
        synchronized (directRootLock) {
            if (!wifiLinkActive || (currentMode != Mode.ROOT && currentMode != Mode.AUTO)) {
                return;
            }
            if (isDirectRootAlive() || rootStarting) {
                return;
            }
            mySessionGen = wifiLinkSessionGen;
            myLaunchGen = ++activeLaunchGen;
            token = UUID.randomUUID().toString();
            expectedToken = token;
            rootStarting = true;
        }

        new Thread(() -> {
            try {
                String apkPath = ctx.getApplicationInfo().sourceDir;
                int userId = currentUserId();
                String cmd = "CLASSPATH='" + apkPath.replace("'", "'\\''") + "' "
                        + "/system/bin/app_process /system/bin --nice-name=idroid-priv "
                        + PrivilegeRootServer.class.getName() + " "
                        + PrivilegeBinderProvider.AUTHORITY + " " + userId + " " + token;
                java.lang.Process p = new ProcessBuilder("su", "-c", cmd)
                        .redirectErrorStream(true)
                        .start();
                synchronized (directRootLock) {
                    if (!wifiLinkActive
                            || wifiLinkSessionGen != mySessionGen
                            || activeLaunchGen != myLaunchGen
                            || (currentMode != Mode.ROOT && currentMode != Mode.AUTO)) {
                        p.destroy();
                        return;
                    }
                    directRootProcess = p;
                }
                p.waitFor();
            } catch (Throwable t) {
                Log.w(TAG, "Direct Root launch failed", t);
            } finally {
                synchronized (directRootLock) {
                    if (activeLaunchGen == myLaunchGen) {
                        rootStarting = false;
                        if (!isDirectRootAlive()) {
                            expectedToken = "";
                        }
                    }
                }
            }
        }, "idroid-direct-root").start();
    }

    private static void shutdownServerBinder(IBinder b) {
        if (b == null) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(PrivilegeRootServer.DESCRIPTOR);
            b.transact(PrivilegeRootServer.CODE_SHUTDOWN, data, reply, 0);
        } catch (Throwable ignored) {
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static void stopDirectRootDaemon() {
        IBinder b;
        java.lang.Process p;
        synchronized (directRootLock) {
            expectedToken = "";
            rootStarting = false;
            activeLaunchGen++;
            b = directRootBinder;
            directRootBinder = null;
            p = directRootProcess;
            directRootProcess = null;
        }
        shutdownServerBinder(b);
        if (p != null && p.isAlive()) {
            p.destroy();
        }
    }

    static boolean requestShizukuOrOpenManager(Context context) {
        if (isShizukuRunning() && !isShizukuGranted()) {
            try {
                Shizuku.requestPermission(REQUEST_CODE_SHIZUKU);
                return true;
            } catch (Throwable ignored) {
            }
        }
        if (context != null) {
            try {
                Intent launch = context.getPackageManager().getLaunchIntentForPackage(SHIZUKU);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(launch);
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    private static void onPrivilegeReady() {
        notifyListeners();
        letShizukuStart(appContext);
    }

    /** Whether Shizuku is what the user chose, and is there. */
    static boolean wantsShizuku(Context ctx) {
        Mode m = getMode(ctx);
        if (m == Mode.OFF || m == Mode.ROOT || (m == Mode.AUTO && isDirectRootAlive())) return false;
        return ctx.getPackageManager().getLaunchIntentForPackage(SHIZUKU) != null;
    }

    /**
     * Shizuku started over ADB starts itself after a reboot from Android 13 on where it may turn
     * wireless debugging on: WRITE_SECURE_SETTINGS, which only a shell can give it.
     */
    private static void letShizukuStart(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < 33 || activeTier() != Tier.SHIZUKU_ADB
                || ctx.getPackageManager().checkPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS, SHIZUKU)
                        == PackageManager.PERMISSION_GRANTED
                || !startGranted.compareAndSet(false, true)) return;
        new Thread(() -> Log.w(TAG, "Shizuku may start itself after a reboot: " + shizuku(startCommand())),
                "Shizuku start").start();
    }

    private static final AtomicBoolean startGranted = new AtomicBoolean();

    static String[] startCommand() {
        return new String[] {"/system/bin/pm", "grant", SHIZUKU, "android.permission.WRITE_SECURE_SETTINGS"};
    }

    private static void notifyListeners() {
        Tier t = activeTier();
        for (Listener l : listeners) {
            try {
                l.onPrivilegeChanged(t);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void unlockHiddenApis() {
        if (Build.VERSION.SDK_INT >= 28 && hiddenApiUnlocked.compareAndSet(false, true)) {
            try {
                HiddenApiBypass.addHiddenApiExemptions(
                        "Landroid/net/wifi/IWifiManager",
                        "Lcom/android/wifi/",
                        "Landroid/content/pm/IPackageManager",
                        "Lcom/android/internal/telephony/ITelephony",
                        "Landroid/os/ServiceManager");
            } catch (Throwable t) {
                Log.w(TAG, "HiddenApiBypass failed", t);
            }
        }
    }

    private static IBinder wrapShizukuService(String name) {
        Tier t = activeTier();
        if (t != Tier.SHIZUKU_ROOT && t != Tier.SHIZUKU_ADB) return null;
        unlockHiddenApis();
        try {
            IBinder raw = SystemServiceHelper.getSystemService(name);
            return raw != null ? new ShizukuBinderWrapper(raw) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static List<String> candidateCallingPackages(int callerUid, IBinder pkgMgrBinder) {
        List<String> cached = cachedPackagesByUid.get(callerUid);
        if (cached != null && !cached.isEmpty()) return cached;
        LinkedHashSet<String> set = new LinkedHashSet<>();
        boolean resolvedFromPm = false;
        if (pkgMgrBinder != null) {
            try {
                IPackageManager pm = IPackageManager.Stub.asInterface(pkgMgrBinder);
                if (pm != null) {
                    String[] pkgs = pm.getPackagesForUid(callerUid);
                    if (pkgs != null) {
                        for (String p : pkgs) {
                            if (p != null && !p.trim().isEmpty()) {
                                set.add(p.trim());
                                resolvedFromPm = true;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        set.add("com.android.shell");
        if (callerUid == 0) {
            set.add("root");
            set.add("android");
        }
        List<String> out = new ArrayList<>(set);
        if (resolvedFromPm) {
            cachedPackagesByUid.put(callerUid, out);
        }
        return out;
    }

    static Method findMethod(Class<?> cls, String name, Class<?>... params) {
        StringBuilder sb = new StringBuilder(cls.getName()).append('#').append(name).append('(');
        for (int i = 0; i < params.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(params[i].getName());
        }
        String key = sb.append(')').toString();
        Method cached = methodCache.get(key);
        if (cached != null) return cached;
        try {
            Method m = cls.getMethod(name, params);
            m.setAccessible(true);
            methodCache.put(key, m);
            return m;
        } catch (Throwable ignored) {
        }
        try {
            Method m = cls.getDeclaredMethod(name, params);
            m.setAccessible(true);
            methodCache.put(key, m);
            return m;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Turns Android's Wi-Fi on or off. False: Android did not let it. */
    static boolean setWifiEnabled(boolean on) {
        if (activeTier() == Tier.DIRECT_ROOT) return rootSwitch(PrivilegeRootServer.CODE_WIFI_POWER, on);
        IBinder wb = wrapShizukuService(Context.WIFI_SERVICE);
        if (wb == null) return false;
        IWifiManager svc = IWifiManager.Stub.asInterface(wb);
        return svc != null && callSwitch(svc, "setWifiEnabled", -1, on);
    }

    private static final java.util.concurrent.atomic.AtomicInteger wifiSwitch =
            new java.util.concurrent.atomic.AtomicInteger();

    /**
     * iOS's Wi-Fi switch, for Android's Wi-Fi: only the user moves it. The first time it asks for
     * Shizuku's permission, whose answer it waits for. Where Android's Wi-Fi cannot be switched from
     * here it opens Android's own switch. The last one called wins.
     */
    static void switchWifi(Context ctx, boolean on) {
        int turn = wifiSwitch.incrementAndGet();
        new Thread(() -> {
            if (!askForPrivilege(ctx, turn)) return;
            boolean done = isAvailable() && setWifiEnabled(on);
            Log.w(TAG, "Wi-Fi " + (on ? "on" : "off") + " from iOS: " + done + ", " + activeTier());
            if (!done) wifiPanel(ctx);
        }, "Wi-Fi switch").start();
    }

    interface Joined { void done(boolean joined); }

    /**
     * Has Android join the network picked in iOS, with the shell's own command, which keeps its
     * arguments from one Android version to the next. The command only starts it: whether Android
     * is on the network is looked up. A later pick or switch ends the wait without an answer.
     */
    static void joinWifi(Context ctx, String ssid, String security, String key, Joined answer) {
        int turn = wifiSwitch.incrementAndGet();
        new Thread(() -> {
            if (!askForPrivilege(ctx, turn)) return;
            if (!isAvailable() || !shizuku(joinCommand(ssid, security, key))) {
                answer.done(false);
                wifiPanel(ctx);
                return;
            }
            boolean on = false;
            for (int i = 0; i < 40 && !on; i++) {
                android.os.SystemClock.sleep(500);
                if (wifiSwitch.get() != turn) return;
                WifiInfo now = getPrivilegedConnectionInfo();
                on = now != null && ("\"" + ssid + "\"").equals(now.getSSID());
            }
            Log.w(TAG, "the network picked in iOS: " + (on ? "joined" : "not joined"));
            answer.done(on);
        }, "Wi-Fi join").start();
    }

    private static final java.util.concurrent.atomic.AtomicInteger bluetoothSwitch =
            new java.util.concurrent.atomic.AtomicInteger();

    /** Turns the phone's Bluetooth on or off, and answers whether it is so. The last one called wins. */
    static void switchBluetooth(Context ctx, boolean on, Joined answer) {
        int turn = bluetoothSwitch.incrementAndGet();
        new Thread(() -> {
            boolean done = false;
            if (isAvailable() && shizuku(bluetoothCommand(on))) {
                android.bluetooth.BluetoothAdapter adapter =
                        ctx.getSystemService(android.bluetooth.BluetoothManager.class).getAdapter();
                for (int i = 0; i < 30 && !done && adapter != null && bluetoothSwitch.get() == turn; i++) {
                    done = adapter.isEnabled() == on;
                    if (!done) android.os.SystemClock.sleep(200);
                }
            }
            Log.w(TAG, "Bluetooth " + (on ? "on" : "off") + " from iOS: " + done + ", " + activeTier());
            answer.done(done);
        }, "Bluetooth switch").start();
    }

    static String[] bluetoothCommand(boolean on) {
        return new String[] {"/system/bin/cmd", "bluetooth_manager", on ? "enable" : "disable"};
    }

    static String[] joinCommand(String ssid, String security, String key) {
        String[] open = {"/system/bin/cmd", "wifi", "connect-network", ssid, security};
        if (key.isEmpty()) return open;
        String[] all = java.util.Arrays.copyOf(open, 6);
        all[5] = key;
        return all;
    }

    /** Runs a command as Shizuku. Its output is only read to its end: it may name the network. */
    private static boolean shizuku(String[] command) {
        return shizuku(command, null);
    }

    /** What the command writes goes to `text`, at most 256 KiB of it. */
    private static boolean shizuku(String[] command, java.io.ByteArrayOutputStream text) {
        Tier t = activeTier();
        if (t != Tier.SHIZUKU_ROOT && t != Tier.SHIZUKU_ADB) return false;
        try {
            Method run = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
            run.setAccessible(true);
            java.lang.Process p = (java.lang.Process) run.invoke(null, command, null, null);
            try (java.io.InputStream out = p.getInputStream()) {
                byte[] b = new byte[1024];
                for (int n; (n = out.read(b)) >= 0; )
                    if (text != null && text.size() < 256 << 10) text.write(b, 0, n);
            }
            int exit = p.waitFor();
            if (exit != 0) Log.w(TAG, command[command.length > 2 ? 2 : 0] + ": exit " + exit);
            return exit == 0;
        } catch (Throwable e) {
            Log.w(TAG, "a command through Shizuku: " + (e.getCause() != null ? e.getCause() : e).getClass().getName());
            return false;
        }
    }

    /** Waits for the user's answer to Shizuku where it was not asked yet. False: a later switch took over. */
    private static boolean askForPrivilege(Context ctx, int turn) {
        if (!isAvailable()) {
            if (getMode(ctx) == Mode.OFF && isShizukuRunning()) setMode(ctx, Mode.SHIZUKU, true);
            else if (isShizukuRunning()) activateConfiguredBackend(true);
            for (int i = 0; i < 60 && isShizukuRunning() && !isAvailable(); i++) {
                if (wifiSwitch.get() != turn) return false;
                android.os.SystemClock.sleep(500);
            }
        }
        return wifiSwitch.get() == turn;
    }

    private static void wifiPanel(Context ctx) {
        panel(ctx, R.string.wifi_needs_shizuku, android.provider.Settings.Panel.ACTION_WIFI);
    }

    private static void panel(Context ctx, int why, String action) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            android.widget.Toast.makeText(ctx, why, android.widget.Toast.LENGTH_LONG).show();
            try {
                ctx.startActivity(new Intent(action)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException e) {
                Log.w(TAG, "no panel", e);
            }
        });
    }

    /** Turns the mobile data of a SIM card on or off. False: Android did not let it. */
    static boolean setMobileData(int subscription, boolean on) {
        if (activeTier() == Tier.DIRECT_ROOT) return rootSwitch(PrivilegeRootServer.CODE_MOBILE_DATA, on);
        IBinder phone = wrapShizukuService(Context.TELEPHONY_SERVICE);
        if (phone == null) return false;
        try {
            Object svc = Class.forName("com.android.internal.telephony.ITelephony$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, phone);
            if (svc == null) return false;
            return callSwitch(svc, "setDataEnabledForReason", subscription, on)   // Android 12
                    || callSwitch(svc, "setUserDataEnabled", subscription, on);
        } catch (Throwable e) {
            Log.w("iDroid", "mobile data", e);
            return false;
        }
    }

    /** Whether iDroid may switch Android's settings; asks Shizuku for it where it was not asked yet. */
    static boolean ready(Context ctx) {
        return isAvailable() || (askForPrivilege(ctx, wifiSwitch.get()) && isAvailable());
    }

    /** Lets iDroid read how much data the phone used: Android's "Usage access", which its user can take back. */
    static boolean allowUsageStats(Context ctx) {
        return shizuku(new String[] {"/system/bin/cmd", "appops", "set", ctx.getPackageName(), "GET_USAGE_STATS", "allow"});
    }

    /** Turns Android's battery saver on or off. True: the command ran, not that Android did it. */
    static boolean setBatterySaver(boolean on) {
        return shizuku(new String[] {"/system/bin/cmd", "power", "set-mode", on ? "1" : "0"});
    }

    /** The battery service's own report, with the health Samsung counts; empty where it cannot be read. */
    static String batteryReport() {
        java.io.ByteArrayOutputStream text = new java.io.ByteArrayOutputStream();
        if (!isAvailable() || !shizuku(new String[] {"/system/bin/dumpsys", "battery"}, text)) return "";
        return new String(text.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Turns Android's airplane mode on or off, with the shell's own command (Android 11). False: Android did not let it. */
    static boolean setAirplaneMode(Context ctx, boolean on) {
        shizuku(new String[] {"/system/bin/cmd", "connectivity", "airplane-mode", on ? "enable" : "disable"});
        return airplaneMode(ctx) == on;
    }

    static boolean airplaneMode(Context ctx) {
        return android.provider.Settings.Global.getInt(ctx.getContentResolver(),
                android.provider.Settings.Global.AIRPLANE_MODE_ON, 0) != 0;
    }

    /** Android's own switch, where the airplane mode cannot be switched from here. */
    static void airplanePanel(Context ctx) {
        panel(ctx, R.string.airplane_needs_shizuku, android.provider.Settings.ACTION_AIRPLANE_MODE_SETTINGS);
    }

    static boolean setDataRoaming(int subscription, boolean on) {
        Object phone = telephony();
        return phone != null && callSwitch(phone, "setDataRoamingEnabled", subscription, on);
    }

    /** The network types the user lets the SIM card use, TelephonyManager.NETWORK_TYPE_BITMASK_*; 0: not known. */
    static long networkTypes(int subscription) {
        return readTypes(telephony(), "getAllowedNetworkTypesForReason", subscription);
    }

    /** The ones the phone's radio has; 0: not known. */
    static long radioTypes(int subscription) {
        return readTypes(telephony(), "getRadioAccessFamily", SubscriptionSlot.of(subscription));
    }

    private static final class SubscriptionSlot {
        static int of(int subscription) {
            return Build.VERSION.SDK_INT >= 29
                    ? Math.max(0, android.telephony.SubscriptionManager.getSlotIndex(subscription)) : 0;
        }
    }

    /** Lets the SIM card use 5G (iOS's rate 4) or nothing faster than LTE (3). */
    static boolean setNetworkTypes(int subscription, int rate) {
        Object phone = telephony();
        long now = readTypes(phone, "getAllowedNetworkTypesForReason", subscription);
        if (now == 0) return false;
        long next = CellularMapping.allowed(now, rate);
        if (next == now) return true;
        IBinder pb = wrapShizukuService("package");
        for (Method m : phone.getClass().getMethods()) {
            if (!m.getName().equals("setAllowedNetworkTypesForReason")) continue;
            m.setAccessible(true);
            for (String pkg : candidateCallingPackages(effectiveUid(), pb)) {
                Object[] args = typesArguments(m.getParameterTypes(), subscription, next, pkg);
                if (args == null) break;
                try {
                    if (!Boolean.FALSE.equals(m.invoke(phone, args))) return true;
                } catch (Throwable e) {
                    Log.w(TAG, m.getName(), e.getCause() != null ? e.getCause() : e);
                }
            }
        }
        return false;
    }

    private static Object telephony() {
        Tier t = activeTier();
        if (t != Tier.SHIZUKU_ROOT && t != Tier.SHIZUKU_ADB) return null;
        IBinder phone = wrapShizukuService(Context.TELEPHONY_SERVICE);
        if (phone == null) return null;
        try {
            return Class.forName("com.android.internal.telephony.ITelephony$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, phone);
        } catch (Throwable e) {
            Log.w(TAG, "telephony", e);
            return null;
        }
    }

    private static long readTypes(Object phone, String name, int of) {
        if (phone == null) return 0;
        IBinder pb = wrapShizukuService("package");
        for (Method m : phone.getClass().getMethods()) {
            if (!m.getName().equals(name)) continue;
            m.setAccessible(true);  // the proxy's class is private
            for (String pkg : candidateCallingPackages(effectiveUid(), pb)) {
                Object[] args = typesArguments(m.getParameterTypes(), of, 0, pkg);
                if (args == null) break;
                try {
                    Object types = m.invoke(phone, args);
                    if (types instanceof Number) return Math.max(0, ((Number) types).longValue());
                } catch (Throwable e) {
                    Log.w(TAG, name, e.getCause() != null ? e.getCause() : e);
                }
            }
        }
        return 0;
    }

    /** As switchArguments, with network types (a long) in the place of on or off. */
    static Object[] typesArguments(Class<?>[] types, int subscription, long mask, String pkg) {
        Object[] args = new Object[types.length];
        int ints = 0;
        for (int i = 0; i < types.length; i++) {
            if (types[i] == int.class) args[i] = ints++ == 0 ? subscription : 0;  // 0: the user's reason
            else if (types[i] == long.class) args[i] = mask;
            else if (types[i] == String.class) args[i] = pkg;
            else return null;
        }
        return ints >= 1 && ints <= 2 ? args : null;
    }

    static void internetPanel(Context ctx) {
        panel(ctx, R.string.data_needs_shizuku, android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY);
    }

    private static boolean rootSwitch(int code, boolean on) {
        IBinder rb = directRootBinder;
        if (rb == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(PrivilegeRootServer.DESCRIPTOR);
            data.writeInt(on ? 1 : 0);
            if (!rb.transact(code, data, reply, 0)) return false;
            reply.readException();
            return reply.readInt() != 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static boolean callSwitch(Object service, String name, int subscription, boolean on) {
        IBinder pb = wrapShizukuService("package");
        for (Method m : service.getClass().getMethods()) {
            if (!m.getName().equals(name)) continue;
            m.setAccessible(true);  // the proxy's class is private
            for (String pkg : candidateCallingPackages(effectiveUid(), pb)) {
                Object[] args = switchArguments(m.getParameterTypes(), subscription, on, pkg);
                if (args == null) break;
                try {
                    Object done = m.invoke(service, args);
                    if (!Boolean.FALSE.equals(done)) return true;
                } catch (Throwable e) {
                    Log.w("iDroid", name, e.getCause() != null ? e.getCause() : e);
                }
            }
        }
        return false;
    }

    /**
     * The arguments of one of Android's switches, whose list changes with its version: the
     * subscription and then the reason (0: the user) as int, on or off, the caller's package.
     * Null for a list that is none of these.
     */
    static Object[] switchArguments(Class<?>[] types, int subscription, boolean on, String pkg) {
        Object[] args = new Object[types.length];
        int ints = 0, switches = 0;
        for (int i = 0; i < types.length; i++) {
            if (types[i] == int.class) args[i] = ints++ == 0 ? subscription : 0;
            else if (types[i] == boolean.class) { args[i] = on; switches++; }
            else if (types[i] == String.class) args[i] = pkg;
            else return null;
        }
        return switches == 1 && ints <= 2 ? args : null;
    }

    static boolean startWifiScan() {
        Tier t = activeTier();
        if (t == Tier.DIRECT_ROOT) {
            IBinder rb = directRootBinder;
            if (rb == null) return false;
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(PrivilegeRootServer.DESCRIPTOR);
                if (!rb.transact(PrivilegeRootServer.CODE_WIFI_SCAN, data, reply, 0)) return false;
                reply.readException();
                return reply.readInt() != 0;
            } catch (Throwable ignored) {
                return false;
            } finally {
                reply.recycle();
                data.recycle();
            }
        }
        IBinder wb = wrapShizukuService(Context.WIFI_SERVICE);
        if (wb == null) return false;
        try {
            IWifiManager svc = IWifiManager.Stub.asInterface(wb);
            if (svc == null) return false;
            IBinder pb = wrapShizukuService("package");
            for (String pkg : candidateCallingPackages(effectiveUid(), pb)) {
                try {
                    boolean ok = (Build.VERSION.SDK_INT >= 30)
                            ? svc.startScan(pkg, null)
                            : svc.startScan(pkg);
                    if (ok) return true;
                } catch (Throwable err) {
                    try {
                        if (svc.startScan(pkg)) return true;
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    static List<ScanResult> getPrivilegedWifiScanResults() {
        Tier t = activeTier();
        if (t == Tier.DIRECT_ROOT) {
            IBinder rb = directRootBinder;
            if (rb == null) return null;
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(PrivilegeRootServer.DESCRIPTOR);
                if (!rb.transact(PrivilegeRootServer.CODE_WIFI_SCAN_RESULTS, data, reply, 0)) return null;
                reply.readException();
                if (reply.readInt() != 0) {
                    return reply.createTypedArrayList(ScanResult.CREATOR);
                }
                return null;
            } catch (Throwable ignored) {
                return null;
            } finally {
                reply.recycle();
                data.recycle();
            }
        }
        IBinder wb = wrapShizukuService(Context.WIFI_SERVICE);
        if (wb == null) return null;
        try {
            IWifiManager svc = IWifiManager.Stub.asInterface(wb);
            if (svc == null) return null;
            IBinder pb = wrapShizukuService("package");
            Method m2 = findMethod(svc.getClass(), "getScanResults", String.class, String.class);
            Method m2b = findMethod(svc.getClass(), "getScanResults", String.class, Bundle.class);
            Method m1 = findMethod(svc.getClass(), "getScanResults", String.class);
            for (String pkg : candidateCallingPackages(effectiveUid(), pb)) {
                Object res = null;
                try {
                    if (m2 != null) res = m2.invoke(svc, pkg, null);
                    else if (m2b != null) res = m2b.invoke(svc, pkg, null);
                    else if (m1 != null) res = m1.invoke(svc, pkg);
                } catch (Throwable ignored) {
                    try {
                        if (m1 != null) res = m1.invoke(svc, pkg);
                    } catch (Throwable ignored2) {
                    }
                }
                if (res instanceof List) {
                    return (List<ScanResult>) res;
                }
                if (res != null) {
                    Method getList = findMethod(res.getClass(), "getList");
                    if (getList != null) {
                        Object list = getList.invoke(res);
                        if (list instanceof List) return (List<ScanResult>) list;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    static WifiInfo getPrivilegedConnectionInfo() {
        Tier t = activeTier();
        if (t == Tier.DIRECT_ROOT) {
            IBinder rb = directRootBinder;
            if (rb == null) return null;
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(PrivilegeRootServer.DESCRIPTOR);
                if (!rb.transact(PrivilegeRootServer.CODE_WIFI_CONNECTION_INFO, data, reply, 0)) return null;
                reply.readException();
                return reply.readParcelable(WifiInfo.class.getClassLoader());
            } catch (Throwable ignored) {
                return null;
            } finally {
                reply.recycle();
                data.recycle();
            }
        }
        IBinder wb = wrapShizukuService(Context.WIFI_SERVICE);
        if (wb == null) return null;
        try {
            IWifiManager svc = IWifiManager.Stub.asInterface(wb);
            if (svc == null) return null;
            IBinder pb = wrapShizukuService("package");
            for (String pkg : candidateCallingPackages(effectiveUid(), pb)) {
                try {
                    WifiInfo info = (Build.VERSION.SDK_INT >= 30)
                            ? svc.getConnectionInfo(pkg, null)
                            : svc.getConnectionInfo(pkg);
                    if (info != null) return info;
                } catch (Throwable err) {
                    try {
                        WifiInfo info = svc.getConnectionInfo(pkg);
                        if (info != null) return info;
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

}
