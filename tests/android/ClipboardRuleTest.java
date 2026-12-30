// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

/** Each copy goes over once, and neither side's old text over the other's new one. */
public final class ClipboardRuleTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) {
        ClipboardRule rule = new ClipboardRule();
        check(rule.unseen(), "not looked at yet");
        check(!rule.toAndroid("left from last time", 7) && !rule.unseen(), "what iOS had before is no copy");
        check(!rule.toAndroid("left from last time", 7), "nor on a second look");
        check(rule.toAndroid("copied in iOS", 8), "a copy in iOS goes to Android");
        rule.shared("copied in iOS", 8);
        check(!rule.toIos("copied in iOS"), "and not back");
        check(rule.toIos("copied in Android"), "a copy in Android goes to iOS");
        rule.shared("copied in Android", 9);
        check(!rule.toAndroid("copied in Android", 9), "and not back either");
        check(!rule.toAndroid("copied in Android", 10), "the same text again is no news");
        check(!rule.toAndroid("", 11), "a picture has no text");
        check(rule.toAndroid("x", 12), "text after a picture");
        rule.restarted();
        check(rule.unseen(), "to be looked at again");
        check(!rule.toAndroid("y", 1), "a new start of iOS is no copy");
        check(rule.toAndroid("z", 2), "what is copied after it is");
        check(!rule.toIos(null) && !rule.toIos("") && !rule.toIos(new String(new char[ClipboardRule.LIMIT + 1])),
                "nothing, and too much");
        System.out.println("ClipboardRuleTest: ok");
    }
}
