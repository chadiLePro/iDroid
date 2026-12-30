// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.app.Activity;
import android.app.Dialog;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.security.GeneralSecurityException;

/**
 * The lock on iDroid's window: a code of iDroid's own, and the phone's fingerprint or face.
 *
 * It is Android's side alone; iOS's own passcode is another (IosPasscode). The window is a
 * dialog over the panel, so touches, keys and focus stop at it, and it is put up as the user
 * leaves, so that the way back never shows iOS first. Who forgets the code has the phone's own
 * lock: iOS's data is never at stake.
 */
final class AppLock {
    private static final String TAG = "iDroidLock";
    private static final String FILE = "app_lock";
    private static final String CODE = "code", BIOMETRIC = "biometric", WRONG = "wrong", WRONG_AT = "wrong_at";

    // This process's: a new one starts locked.
    private static boolean open;
    private static long sensorAt;  // when the sensor last opened the window
    private static long leftAt;
    private static boolean screenWentOff;

    private final Activity activity;
    private Pad pad;
    private CancellationSignal prompt;
    private boolean offered;  // the sensor was offered on this visit

    private final Runnable changed;

    /** `changed` runs when the user has unlocked the window. */
    AppLock(Activity activity, Runnable changed) {
        this.activity = activity;
        this.changed = changed;
    }

    /** The sensor opened the window a moment ago. */
    static boolean sensorSaidYes(long now) {
        return sensorAt != 0 && now - sensorAt < 5000;
    }

    boolean locked() {
        return pad != null;
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) {
        return prefs(c).getString(CODE, null) != null;
    }

    static boolean biometricWanted(Context c) {
        return prefs(c).getBoolean(BIOMETRIC, true);
    }

    static void setBiometric(Context c, boolean on) {
        prefs(c).edit().putBoolean(BIOMETRIC, on).apply();
    }

    static void disable(Context c) {
        prefs(c).edit().clear().commit();
    }

    /** The phone's own lock is what a forgotten code falls back on. */
    static boolean phoneSecure(Context c) {
        KeyguardManager keyguard = c.getSystemService(KeyguardManager.class);
        return keyguard != null && keyguard.isDeviceSecure();
    }

    @SuppressWarnings("deprecation")
    static boolean biometricReady(Context c) {
        if (Build.VERSION.SDK_INT < 29) return false;
        BiometricManager manager = c.getSystemService(BiometricManager.class);
        if (manager == null) return false;
        int can = Build.VERSION.SDK_INT >= 30
                ? manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) : manager.canAuthenticate();
        return can == BiometricManager.BIOMETRIC_SUCCESS;
    }

    // The window's life, from MainActivity.

    void started() {
        offered = false;
        privateRecents();
        if (!enabled(activity)) { hide(); return; }
        if (open && leftAt != 0 && LockCode.asksAgain(screenWentOff, leftAt, SystemClock.elapsedRealtime())) open = false;
        leftAt = 0;
        screenWentOff = false;
        if (open) hide();
        else show();
    }

    void resumed() {
        if (pad != null && !offered) pad.root.post(() -> {
            if (pad != null && !offered && !activity.isFinishing()) askSensor();
        });
    }

    void stopped() {
        cancelPrompt();
        if (!enabled(activity) || activity.isChangingConfigurations() || activity.isFinishing()) return;
        leftAt = SystemClock.elapsedRealtime();
        android.os.PowerManager power = activity.getSystemService(android.os.PowerManager.class);
        screenWentOff = power != null && !power.isInteractive();
        show();
    }

    void destroyed() {
        cancelPrompt();
        hide();
    }

    /** iOS stays out of Android's list of recent apps while the lock is on. */
    private void privateRecents() {
        if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(!enabled(activity));
    }

    private void show() {
        if (pad != null || activity.isFinishing() || activity.isDestroyed()) return;
        pad = new Pad(activity, R.string.app_lock_enter, false) {
            @Override void entered(String code) { check(this, code, AppLock.this::unlocked); }
            @Override void left() { activity.moveTaskToBack(true); }
        };
        pad.link(R.string.app_lock_forgot, v -> forgotten(activity, this::cancelPrompt, this::unlocked));
        if (biometricWanted(activity) && biometricReady(activity)) pad.sensor(v -> askSensor());
        pad.show();
    }

    private void hide() {
        if (pad == null) return;
        Pad old = pad;
        pad = null;
        old.close();
    }

    private void unlocked() {
        open = true;
        leftAt = 0;
        prefs(activity).edit().remove(WRONG).remove(WRONG_AT).apply();
        cancelPrompt();
        hide();
        changed.run();
    }

    private void cancelPrompt() {
        if (prompt != null) prompt.cancel();
        prompt = null;
    }

    private void askSensor() {
        offered = true;
        if (prompt != null || !biometricWanted(activity) || !biometricReady(activity)) return;
        prompt = new CancellationSignal();
        CancellationSignal mine = prompt;
        ask(activity, R.string.app_lock_prompt, false, mine, () -> {
            if (prompt == mine) prompt = null;
            sensorAt = SystemClock.elapsedRealtime();
            unlocked();
        },
                () -> { if (prompt == mine) prompt = null; });
    }

    /** The phone's fingerprint or face, or (credential) its own PIN, pattern or password. */
    @SuppressWarnings("deprecation")
    static void ask(Activity a, int title, boolean credential, CancellationSignal cancel, Runnable yes, Runnable no) {
        if (Build.VERSION.SDK_INT < 29) { no.run(); return; }
        try {
            BiometricPrompt.Builder b = new BiometricPrompt.Builder(a).setTitle(a.getString(title))
                    .setConfirmationRequired(false);
            if (credential) {
                if (Build.VERSION.SDK_INT >= 30)
                    b.setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL);
                else b.setDeviceCredentialAllowed(true);
            } else {
                if (Build.VERSION.SDK_INT >= 30)
                    b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK);
                b.setNegativeButton(a.getString(R.string.app_lock_use_code), a.getMainExecutor(), (d, w) -> no.run());
            }
            b.build().authenticate(cancel, a.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) { yes.run(); }
                @Override public void onAuthenticationError(int code, CharSequence text) {
                    Log.i(TAG, "not unlocked by the phone: " + code);
                    no.run();
                }
            });
        } catch (RuntimeException e) {
            Log.w(TAG, "the phone cannot ask", e);
            no.run();
        }
    }

    private static void forgotten(Activity a, Runnable before, Runnable yes) {
        before.run();
        // Taking the phone's lock away asked for it: with none left there is nothing to ask.
        if (!phoneSecure(a)) yes.run();
        else ask(a, R.string.app_lock_prompt, true, new CancellationSignal(), yes, () -> { });
    }

    /** Tries a code off the main thread (it is stretched), counting the wrong ones. */
    private static void check(Pad pad, String code, Runnable yes) {
        SharedPreferences p = prefs(pad.activity);
        int wrong = p.getInt(WRONG, 0);
        long wait = LockCode.remaining(wrong, p.getLong(WRONG_AT, 0), System.currentTimeMillis());
        if (wait > 0) { pad.wrong(waiting(pad.activity, wait)); return; }
        pad.busy = true;
        String sealed = p.getString(CODE, null);
        new Thread(() -> {
            boolean right = false;
            try { right = LockCode.matches(code, sealed); }
            catch (GeneralSecurityException e) { Log.w(TAG, "cannot check the code", e); }
            boolean ok = right;
            // Counted before the answer shows: ending the app does not take a try back.
            if (!ok) p.edit().putInt(WRONG, wrong + 1).putLong(WRONG_AT, System.currentTimeMillis()).commit();
            pad.activity.runOnUiThread(() -> {
                pad.busy = false;
                if (!pad.dialog.isShowing()) return;
                if (ok) {
                    p.edit().remove(WRONG).remove(WRONG_AT).apply();
                    yes.run();
                } else {
                    long next = LockCode.delay(wrong + 1);
                    pad.wrong(next > 0 ? waiting(pad.activity, next) : pad.activity.getString(R.string.app_lock_wrong));
                }
            });
        }, "app-lock").start();
    }

    private static String waiting(Context c, long ms) {
        return c.getString(R.string.app_lock_wait, (int) ((ms + 59_999) / 60_000));
    }

    // Settings.

    /** Asks for a new code twice, and turns the lock on with it. `done` runs however it ends. */
    static void choose(Activity a, Runnable done) {
        new Pad(a, R.string.app_lock_new, true) {
            private String first;
            @Override void entered(String code) {
                if (first == null) {
                    first = code;
                    ask(R.string.app_lock_again);
                    return;
                }
                if (!first.equals(code)) {
                    first = null;
                    ask(R.string.app_lock_new);
                    wrong(a.getString(R.string.app_lock_differs));
                    return;
                }
                busy = true;
                new Thread(() -> {
                    String sealed = null;
                    try { sealed = LockCode.seal(code); }
                    catch (GeneralSecurityException e) { Log.w(TAG, "cannot keep the code", e); }
                    if (sealed != null)
                        prefs(a).edit().putString(CODE, sealed).remove(WRONG).remove(WRONG_AT).commit();
                    a.runOnUiThread(() -> {
                        open = true;
                        leftAt = SystemClock.elapsedRealtime();  // from the settings back to iOS
                        close();
                        done.run();
                    });
                }, "app-lock").start();
            }
            @Override void left() { close(); done.run(); }
        }.show();
    }

    /** The code, or the phone's own lock, before the lock changes. `no` runs when the user goes back. */
    static void confirm(Activity a, Runnable yes, Runnable no) {
        Pad pad = new Pad(a, R.string.app_lock_enter, true) {
            @Override void entered(String code) { check(this, code, () -> { close(); yes.run(); }); }
            @Override void left() { close(); no.run(); }
        };
        pad.link(R.string.app_lock_forgot, v -> forgotten(a, () -> { }, () -> { pad.close(); yes.run(); }));
        pad.show();
    }

    /** The keypad, over the whole window: a title, six dots, and iOS's ten round keys. */
    private abstract static class Pad {
        private static final String[] LETTERS = {"", "", "A B C", "D E F", "G H I", "J K L", "M N O", "P Q R S", "T U V", "W X Y Z"};
        final Activity activity;
        final Dialog dialog;
        final FrameLayout root;
        boolean busy;
        private final boolean cancels;
        private final StringBuilder typed = new StringBuilder();
        private final View[] dots = new View[LockCode.DIGITS];
        private TextView title, note, erase;
        private int titleText;
        private CharSequence noteText = "";
        private int linkText;
        private View.OnClickListener link, sensor;
        private int builtWidth, builtHeight;

        Pad(Activity activity, int titleText, boolean cancels) {
            this.activity = activity;
            this.titleText = titleText;
            this.cancels = cancels;
            dialog = new Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
            root = new FrameLayout(activity);
            root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[] {0xFF1B2A4A, 0xFF101423, 0xFF2B1736}));
            root.setFitsSystemWindows(true);
            root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (r - l != builtWidth || b - t != builtHeight) root.post(this::build);
            });
            dialog.setContentView(root);
            dialog.setCanceledOnTouchOutside(false);
            // Back leaves, and never takes the window away by itself: iOS would show for a frame.
            dialog.setCancelable(false);
            dialog.setOnKeyListener((d, code, e) -> key(code, e));
            if (Build.VERSION.SDK_INT >= 33) dialog.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::left);
            Window w = dialog.getWindow();
            if (w != null) {
                w.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
                w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
                w.setWindowAnimations(0);
                if (Build.VERSION.SDK_INT >= 28)
                    w.getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            }
        }

        abstract void entered(String code);
        abstract void left();

        void link(int text, View.OnClickListener click) { linkText = text; link = click; }
        void sensor(View.OnClickListener click) { sensor = click; }
        void show() { dialog.show(); }
        void close() {
            try { dialog.dismiss(); }
            catch (IllegalArgumentException gone) { Log.i(TAG, "the window went first"); }
        }

        void ask(int text) {
            titleText = text;
            noteText = "";
            clear();
        }

        void wrong(CharSequence why) {
            noteText = why;
            clear();
            root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            View row = (View) dots[0].getParent();
            android.animation.ObjectAnimator.ofFloat(row, View.TRANSLATION_X,
                    0, dp(18), -dp(18), dp(12), -dp(12), dp(6), 0).setDuration(380).start();
        }

        private void clear() {
            typed.setLength(0);
            refresh();
        }

        private boolean key(int code, KeyEvent e) {
            if (code == KeyEvent.KEYCODE_BACK) {
                if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) left();
                return true;
            }
            int digit = code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9 ? code - KeyEvent.KEYCODE_0
                    : code >= KeyEvent.KEYCODE_NUMPAD_0 && code <= KeyEvent.KEYCODE_NUMPAD_9
                    ? code - KeyEvent.KEYCODE_NUMPAD_0 : -1;
            if (digit < 0 && code != KeyEvent.KEYCODE_DEL) return false;
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                if (digit >= 0) type(digit);
                else erase();
            }
            return true;
        }

        private void type(int digit) {
            if (busy || typed.length() >= LockCode.DIGITS) return;
            typed.append((char) ('0' + digit));
            noteText = "";
            refresh();
            if (typed.length() < LockCode.DIGITS) return;
            String code = typed.toString();
            // The sixth dot is seen filled before the answer comes.
            root.postDelayed(() -> {
                if (!dialog.isShowing()) return;
                clear();
                entered(code);
            }, 90);
        }

        private void erase() {
            if (busy) return;
            if (typed.length() > 0) typed.setLength(typed.length() - 1);
            refresh();
        }

        private int dp(float v) {
            return Math.round(v * activity.getResources().getDisplayMetrics().density);
        }

        private void refresh() {
            if (title == null) return;
            title.setText(titleText);
            note.setText(noteText);
            for (int i = 0; i < dots.length; i++) {
                GradientDrawable d = new GradientDrawable();
                d.setShape(GradientDrawable.OVAL);
                d.setStroke(dp(1.3f), Color.WHITE);
                if (i < typed.length()) d.setColor(Color.WHITE);
                dots[i].setBackground(d);
            }
            erase.setText(typed.length() == 0 && cancels ? R.string.app_lock_cancel : R.string.app_lock_erase);
            erase.setVisibility(typed.length() == 0 && !cancels ? View.INVISIBLE : View.VISIBLE);
        }

        private TextView text(float size) {
            TextView t = new TextView(activity);
            t.setTextColor(Color.WHITE);
            t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, size);
            t.setGravity(Gravity.CENTER);
            return t;
        }

        /** Laid out for the size there is: a phone turned on its side gets smaller keys. */
        private void build() {
            builtWidth = root.getWidth();
            builtHeight = root.getHeight();
            if (builtWidth == 0 || builtHeight == 0) return;
            root.removeAllViews();
            boolean low = builtHeight < dp(560);
            int around = low ? dp(130) : dp(270);
            int gap = low ? dp(6) : dp(16);
            int size = Math.max(dp(38), Math.min(dp(78), Math.min((builtHeight - around) / 4 - gap, builtWidth / 4)));

            LinearLayout column = new LinearLayout(activity);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setGravity(Gravity.CENTER_HORIZONTAL);
            title = text(low ? 16 : 20);
            column.addView(title);
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER);
            for (int i = 0; i < dots.length; i++) {
                dots[i] = new View(activity);
                LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(dp(13), dp(13));
                at.leftMargin = at.rightMargin = dp(11);
                row.addView(dots[i], at);
            }
            LinearLayout.LayoutParams rowAt = new LinearLayout.LayoutParams(-2, -2);
            rowAt.topMargin = low ? dp(8) : dp(22);
            rowAt.leftMargin = rowAt.rightMargin = dp(20);
            column.addView(row, rowAt);
            note = text(14);
            note.setTextColor(0xFFFFB4AB);
            LinearLayout.LayoutParams noteAt = new LinearLayout.LayoutParams(-1, -2);
            noteAt.topMargin = low ? dp(4) : dp(14);
            noteAt.bottomMargin = low ? dp(4) : dp(22);
            column.addView(note, noteAt);

            for (int line = 0; line < 4; line++) {
                LinearLayout keys = new LinearLayout(activity);
                keys.setGravity(Gravity.CENTER);
                for (int i = 0; i < 3; i++) {
                    View key;
                    if (line < 3) key = digit(line * 3 + i + 1, size);
                    else if (i == 1) key = digit(0, size);
                    else if (i == 0) {
                        TextView t = text(low ? 10 : 14);
                        t.setMaxLines(1);
                        if (sensor != null) {
                            t.setText(R.string.app_lock_sensor);
                            t.setOnClickListener(sensor);
                        } else t.setVisibility(View.INVISIBLE);
                        key = t;
                    } else {
                        erase = text(low ? 10 : 14);
                        erase.setMaxLines(1);
                        erase.setOnClickListener(v -> {
                            if (typed.length() == 0 && cancels) left();
                            else erase();
                        });
                        key = erase;
                    }
                    LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(size, size);
                    at.leftMargin = at.rightMargin = dp(11);
                    at.topMargin = at.bottomMargin = gap / 2;
                    keys.addView(key, at);
                }
                column.addView(keys);
            }
            if (link != null) {
                TextView t = text(14);
                t.setText(linkText);
                t.setPadding(dp(20), dp(10), dp(20), dp(10));
                t.setOnClickListener(link);
                column.addView(t);
            }
            root.addView(column, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
            refresh();
        }

        private View digit(int n, int size) {
            LinearLayout key = new LinearLayout(activity);
            key.setOrientation(LinearLayout.VERTICAL);
            key.setGravity(Gravity.CENTER);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(0x33FFFFFF);
            key.setBackground(new RippleDrawable(ColorStateList.valueOf(0x66FFFFFF), circle, null));
            float unit = size / activity.getResources().getDisplayMetrics().density;
            TextView number = text(unit * 0.44f);
            number.setIncludeFontPadding(false);
            number.setText(String.valueOf(n));
            key.addView(number);
            if (!LETTERS[n].isEmpty() && unit > 60) {
                TextView letters = text(unit * 0.12f);
                letters.setText(LETTERS[n]);
                letters.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                key.addView(letters);
            }
            key.setContentDescription(String.valueOf(n));
            key.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                type(n);
            });
            return key;
        }
    }
}
