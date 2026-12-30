// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/**
 * What of Android's clipboard and iOS's goes to the other (ClipboardSync): each text once, what one
 * side was given by the other not back again, and nothing iOS had copied before the first look at it.
 */
final class ClipboardRule {
    static final int LIMIT = 200_000;  // characters: a clip is one Binder transaction, of 1 MB at most

    private String shared;     // the text both sides have
    private Long iosCount;     // iOS's change count when last seen; null: not yet since it started

    static boolean fits(String text) {
        return text != null && !text.isEmpty() && text.length() <= LIMIT;
    }

    /** Whether Android's text is news to iOS. */
    boolean toIos(String text) {
        return fits(text) && !text.equals(shared);
    }

    /** iOS took Android's text, or Android iOS's. */
    void shared(String text, long count) {
        shared = text;
        iosCount = count;
    }

    /** iOS's clipboard as it is now. Whether its text is news to Android. */
    boolean toAndroid(String text, long count) {
        boolean changed = iosCount != null && iosCount != count;
        iosCount = count;
        return changed && fits(text) && !text.equals(shared);
    }

    /** Whether iOS's clipboard was not looked at since it started. */
    boolean unseen() {
        return iosCount == null;
    }

    /** iOS starts anew. */
    void restarted() {
        iosCount = null;
    }
}
