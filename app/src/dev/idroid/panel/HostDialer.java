// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.nio.charset.StandardCharsets;

/**
 * Calls from iOS 16 (kernel/dial.h): Android's own dialer opens with the number, and the call
 * starts once the user presses its button there. No permission is needed for that, and iDroid
 * places no call itself. The number is never logged.
 */
final class HostDialer {
    private static final long AGAIN_MS = 1500;
    private static String last;  // on the main thread, as the next
    private static long lastTime;

    private HostDialer() {}

    /** The digits of a record of kernel/wifi.h's kCmdDial; null where there is no number in it. */
    static String number(byte[] record) {
        int n = 0;
        boolean digit = false;
        while (n < record.length && record[n] != 0) {
            char c = (char) record[n++];
            if (c >= '0' && c <= '9') digit = true;
            else if ("+*#,;".indexOf(c) < 0) return null;
        }
        return digit && n < record.length ? new String(record, 0, n, StandardCharsets.US_ASCII) : null;
    }

    static void open(byte[] record) {
        String number = number(record);
        java.util.Arrays.fill(record, (byte) 0);
        if (number != null) new Handler(Looper.getMainLooper()).post(() -> dial(number));
    }

    private static void dial(String number) {
        long now = SystemClock.elapsedRealtime();
        if (number.equals(last) && now - lastTime < AGAIN_MS) return;  // one tap can ask twice
        MainActivity panel = MainActivity.shown();
        if (panel == null || !panel.onScreen() || panel.isFinishing()) {
            Log.w("iDroid", "a call from iOS, with iDroid not in front");
            return;
        }
        last = number;
        lastTime = now;
        // A pinned screen lets nothing else open. It is pinned again when iDroid is back in front.
        panel.unpinIfPinned();
        try {
            panel.startActivity(new Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)));
            Log.i("iDroid", "a call from iOS: asked for Android's dialer");
        } catch (RuntimeException e) {  // a tablet without a dialer
            Log.w("iDroid", "no dialer: " + e.getClass().getSimpleName());
        }
    }
}
