// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Text copied in Android can be pasted in iOS, and the other way around. Android's goes over when
 * iDroid comes to the front, the only time Android lets it be read; iOS's when iDroid is left, so
 * that Android's note of a copy does not come up over iOS at each. iOS's side is idroid-daemon's
 * clipboard.get and clipboard.set. The text itself is never logged or kept.
 */
final class ClipboardSync {
    static final String PREF = "clipboard_sync";
    private static final String SEEN = "clipboard_seen";  // when Android's last clip seen was made
    private static final int TIMEOUT_MS = 3000;
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> new Thread(r, "clipboard"));
    private static final ClipboardRule rule = new ClipboardRule();  // on WORK, as the next
    private static int boot = -1;
    private static final int MAX_TRIES = 8, RETRY_MS = 5000;
    private static final android.os.Handler MAIN = new android.os.Handler(android.os.Looper.getMainLooper());
    private static volatile int asked;  // raised on the main thread alone

    static boolean on(Context c) {
        return prefs(c).getBoolean(PREF, true);
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("panel", Context.MODE_PRIVATE);
    }

    /** iDroid's window is in front, or iOS is up: Android's newest text to iOS. Main thread. */
    static void entered(MainActivity a) {
        if (Device.current(a) != Device.PHONE || !on(a) || !a.hasWindowFocus()) return;
        Context app = a.getApplicationContext();
        String text = null;
        long made = 0;
        try {
            ClipboardManager board = app.getSystemService(ClipboardManager.class);
            ClipDescription about = board.getPrimaryClipDescription();
            if (about != null) made = about.getTimestamp();
            // Android tells its user of each reading, so a clip is read once.
            if (made != 0 && made != prefs(app).getLong(SEEN, 0)) {
                ClipData clip = board.getPrimaryClip();
                CharSequence said = clip != null && clip.getItemCount() > 0 ? clip.getItemAt(0).getText() : null;
                text = said == null ? "" : said.toString();
            }
        } catch (RuntimeException e) {
            Log.w("iDroid", "Android's clipboard", e);
        }
        toIos(app, text, made, ++asked, Kernel.generation(), 0);
    }

    // iOS's side answers some seconds after its screen is up: asked again until then.
    private static void toIos(Context app, String clip, long at, int ask, int generation, int tries) {
        WORK.execute(() -> {
            // A try again is of the newest text alone, and of the iOS it was asked for.
            if (tries > 0 && (ask != asked || generation != Kernel.generation())) return;
            try {
                restarted();
                if (rule.unseen()) look(app);  // what iOS has already is no copy
                if (clip == null) return;
                if (rule.toIos(clip)) {
                    Map<String, Object> now = daemon(app).call("clipboard.set",
                            Collections.<String, Object>singletonMap("text", clip), TIMEOUT_MS);
                    rule.shared(clip, count(now));
                    Log.w("iDroid", "clipboard: Android's text to iOS");
                }
                prefs(app).edit().putLong(SEEN, at).apply();
            } catch (IOException | RuntimeException e) {
                Log.w("iDroid", "clipboard to iOS: " + e.getClass().getSimpleName());
                if (clip != null && tries < MAX_TRIES)
                    MAIN.postDelayed(() -> toIos(app, clip, at, ask, generation, tries + 1), RETRY_MS);
            }
        });
    }

    /** iDroid is no longer in front: what was copied in iOS to Android. */
    static void left(Context c) {
        if (Device.current(c) != Device.PHONE || !on(c)) return;
        Context app = c.getApplicationContext();
        WORK.execute(() -> {
            try {
                restarted();
                String text = look(app);
                if (text == null) return;
                ClipboardManager board = app.getSystemService(ClipboardManager.class);
                board.setPrimaryClip(ClipData.newPlainText("iOS", text));
                Log.w("iDroid", "clipboard: iOS's text to Android");
            } catch (IOException | RuntimeException e) {
                Log.w("iDroid", "clipboard from iOS: " + e.getClass().getSimpleName());
            }
        });
    }

    /** iOS's text where it is news to Android, or null. */
    private static String look(Context app) throws IOException {
        Map<String, Object> now = daemon(app).call("clipboard.get", Collections.<String, Object>emptyMap(), TIMEOUT_MS);
        String text = now.get("text") instanceof String ? (String) now.get("text") : "";
        long count = count(now);
        if (!rule.toAndroid(text, count)) return null;
        rule.shared(text, count);
        return text;
    }

    private static void restarted() {
        if (boot == Kernel.generation()) return;
        boot = Kernel.generation();
        rule.restarted();
    }

    private static long count(Map<String, Object> reply) throws IOException {
        if (reply.get("change_count") instanceof Number) return ((Number) reply.get("change_count")).longValue();
        throw new IOException("no change count");
    }

    private static DaemonClient daemon(Context app) {
        return DaemonClient.forRoot(new File(Kernel.home(app), "root"));
    }

    private ClipboardSync() {
    }
}
