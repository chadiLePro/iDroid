// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * iOS 16's own passcode, which the kernel keeps and checks (kernel/passcode.h), and the phone's
 * fingerprint or face as another way to enter it. iOS is never told that a face was seen: when
 * Android says that its owner is there, the passcode, kept under a key of the Android Keystore, is
 * typed into iOS's own keypad, and iOS checks it as any other. Never logged.
 */
final class IosPasscode {
    private static final String TAG = "iDroidPasscode";
    private static final String WANTED = "ios_passcode", SAVED = "ios_passcode_saved";
    private static final String KEY = "ios-passcode";
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> new Thread(r, "ios-passcode"));

    // Main thread.
    private static boolean offered;  // once for each time that iOS's screen comes on
    private static CancellationSignal prompt;

    static boolean available(Context c) {
        return Device.current(c) == Device.PHONE && Gpu.cpuOnlySystem(c);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("panel", Context.MODE_PRIVATE);
    }

    /** iOS may have a passcode, from its next start on. */
    static boolean wanted(Context c) {
        return prefs(c).getBoolean(WANTED, false) && available(c);
    }

    static void want(Context c, boolean on) {
        prefs(c).edit().putBoolean(WANTED, on).commit();
    }

    /** iOS locks itself: asked for by itself, or because a passcode is nothing without it. */
    static boolean lockScreen(Context c) {
        return prefs(c).getBoolean(LockScreen.LOCK_PREF, false) || wanted(c);
    }

    private static File record(Context c) {
        return new File(Kernel.home(c), "passcode.key");
    }

    /** iOS has a passcode. */
    static boolean set(Context c) {
        return wanted(c) && record(c).exists();
    }

    private static boolean locked(Context c) {
        try {
            byte[] state = Files.readAllBytes(new File(Kernel.home(c), "passcode.state").toPath());
            return state.length == 1 && state[0] == '1';
        } catch (IOException e) {
            return false;
        }
    }

    /** Before a boot: tells the kernel whether iOS may have a passcode this time (not in a safe boot). */
    static void prepare(Context c, File home, boolean allowed) {
        File on = new File(home, "passcode.on");
        try {
            if (!allowed) {
                Files.deleteIfExists(on.toPath());
                return;
            }
            backUp(new File(home, "root/private/var/keybags"), new File(home, "keybags.before-passcode"));
            if (!on.exists()) Files.write(on.toPath(), new byte[0]);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "no passcode in this boot", e);
            on.delete();
        }
    }

    /** iOS's keybag files as they were before the first passcode, once. */
    private static void backUp(File from, File to) throws IOException {
        File[] files = from.listFiles();
        if (files == null || to.exists()) return;
        File fresh = new File(to.getPath() + ".new");
        if (!fresh.isDirectory() && !fresh.mkdir()) throw new IOException("no backup folder");
        for (File f : files)
            if (f.isFile()) Files.copy(f.toPath(), new File(fresh, f.getName()).toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        if (!fresh.renameTo(to)) throw new IOException("no backup");
    }

    /** iOS has stopped: takes its passcode away. Its data stays. */
    static boolean remove(Context c) {
        forget(c);
        new File(Kernel.home(c), "passcode.state").delete();
        File record = record(c);
        return record.delete() || !record.exists();
    }

    // The phone's fingerprint or face.

    static boolean saved(Context c) {
        return prefs(c).getString(SAVED, null) != null;
    }

    static void forget(Context c) {
        prefs(c).edit().remove(SAVED).commit();
        try {
            KeyStore store = KeyStore.getInstance("AndroidKeyStore");
            store.load(null);
            store.deleteEntry(KEY);
        } catch (GeneralSecurityException | IOException e) {
            Log.w(TAG, "the key stays: " + e.getClass().getSimpleName());
        }
    }

    /** Whether `code` is iOS's passcode; then it is kept, for the sensor. Slow, not on the main thread. */
    static boolean save(Context c, String code) {
        try {
            if (!PasscodeRecord.matches(Files.readAllBytes(record(c).toPath()), code)) return false;
            KeyGenerator maker = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            maker.init(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
            SecretKey key = maker.generateKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] sealed = cipher.doFinal(code.getBytes(StandardCharsets.UTF_8));
            prefs(c).edit().putString(SAVED, Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(sealed, Base64.NO_WRAP)).commit();
            return true;
        } catch (GeneralSecurityException | IOException | RuntimeException e) {
            Log.w(TAG, "the passcode cannot be kept: " + e.getClass().getSimpleName());
            return false;
        }
    }

    private static String open(Context c) throws GeneralSecurityException, IOException {
        String[] kept = prefs(c).getString(SAVED, "").split(":");
        if (kept.length != 2) throw new GeneralSecurityException("nothing kept");
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey key = (SecretKey) store.getKey(KEY, null);
        if (key == null) throw new GeneralSecurityException("no key");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, Base64.decode(kept[0], Base64.NO_WRAP)));
        return new String(cipher.doFinal(Base64.decode(kept[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
    }

    /** iOS's screen went on or off, or iDroid is in front again. Main thread. */
    static void screen(MainActivity a, boolean on, boolean appLocked) {
        if (!on) {
            left();
            return;
        }
        if (offered || prompt != null || appLocked || !saved(a) || !set(a) || !a.hasWindowFocus() || !locked(a)
                || !AppLock.biometricReady(a)) return;
        offered = true;
        Context app = a.getApplicationContext();
        if (AppLock.sensorSaidYes(SystemClock.elapsedRealtime())) {  // just now, for iDroid itself
            unlock(app);
            return;
        }
        CancellationSignal mine = prompt = new CancellationSignal();
        AppLock.ask(a, R.string.ios_passcode_prompt, false, mine, () -> {
            if (prompt == mine) prompt = null;
            unlock(app);
        }, () -> { if (prompt == mine) prompt = null; });
    }

    /** iOS's screen is off, or iDroid is left: the next look asks again. */
    static void left() {
        offered = false;
        if (prompt != null) prompt.cancel();
        prompt = null;
    }

    private static void unlock(Context app) {
        WORK.execute(() -> {
            try {
                String code = open(app);
                // Changed in iOS since: not tried there, where a wrong one counts.
                if (!PasscodeRecord.matches(Files.readAllBytes(record(app).toPath()), code)) {
                    forget(app);
                    Log.w(TAG, "iOS has another passcode now: the sensor is off until it is given again");
                    return;
                }
                long began = SystemClock.elapsedRealtime();
                DaemonClient.forRoot(new File(Kernel.home(app), "root")).call("screen.unlock",
                        Collections.<String, Object>singletonMap("passcode", code), 12_000);
                Log.w(TAG, "iOS unlocked in " + (SystemClock.elapsedRealtime() - began) + " ms");
            } catch (GeneralSecurityException | IOException | RuntimeException e) {
                Log.w(TAG, "iOS not unlocked: " + e.getClass().getSimpleName());
            }
        });
    }

    /** The phone's own PIN, pattern or password, before what only its owner may do. */
    static void owner(Activity a, Runnable yes, Runnable no) {
        AppLock.ask(a, R.string.ios_passcode_owner, true, new CancellationSignal(), yes, no);
    }

    private IosPasscode() {
    }
}
