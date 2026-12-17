// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

/** The phone's logical size and the pixels drawn per point, fixed for one boot. */
final class PhoneDisplay {
    static final String PREFS = "phone-display", WIDTH = "points", SCALE = "scale";
    static final String PIXEL_PERFECT = "pixel-perfect";
    static final int AUTO = -1;
    static final int[] WIDTHS = {320, 346, 390, 406, 460, 520};
    // The iPhone 14 Pro's logical size (393 x 852 points) at @3x: 1179 x 2556 pixels. iOS derives
    // ArtworkDeviceSubType from the main screen's pixel height, so a panel exactly this tall makes
    // the system identify a 14 Pro-class display and draw the real Dynamic Island itself.
    static final int ISLAND_POINTS_W = 393, ISLAND_POINTS_H = 852;
    private final int shortSide, longSide;
    final boolean island;
    final int points, quality, scale, width, height;

    /** The fixed 14 Pro display that turns the Dynamic Island on; always @3x and 1179 x 2556. */
    static PhoneDisplay island() {
        return new PhoneDisplay();
    }

    private PhoneDisplay() {
        this.island = true;
        this.shortSide = 0;
        this.longSide = 0;
        this.points = ISLAND_POINTS_W;
        this.quality = 3;
        this.scale = 3;
        this.width = ISLAND_POINTS_W * 3;   // 1179
        this.height = ISLAND_POINTS_H * 3;  // 2556
    }

    PhoneDisplay(int requested, int quality) {
        this(requested, quality, false);
    }

    PhoneDisplay(int requested, int quality, boolean saving) {
        this(requested, quality, saving, 0, 0);
    }

    PhoneDisplay(int requested, int quality, boolean saving, int shortSide, int longSide) {
        this.island = false;
        this.shortSide = shortSide;
        this.longSide = longSide;
        int valid = 390;
        for (int w : WIDTHS) if (w == requested) valid = w;
        points = valid;
        this.quality = quality == AUTO || quality == 2 ? quality : 3;
        scale = this.quality == AUTO ? (saving ? 2 : 3) : this.quality;
        width = points * scale;
        // Round in points first so both backing scales have the same layout and even pixels.
        // Extend the iPhone layout on tall phones, up to 21:9. Keep the stock
        // layout on tablets, foldable inner displays and unusually long screens.
        float ratio = shortSide > 0 ? (float) longSide / shortSide : 0;
        if (ratio < 844f / 390 || ratio > 21f / 9) ratio = 844f / 390;
        height = 2 * Math.round(points * ratio / 2) * scale;
    }

    String spec() { return mode() + "@" + scale; }

    /** Snap an initial contact at the host rim to the corresponding edge of a 1:1 frame. */
    static float snapToHostRim(float y, int hostHeight, float top, float bottom, float band) {
        if (y >= hostHeight - band) return bottom;
        if (y <= band) return top;
        return y;
    }

    PhoneDisplay effective(java.util.List<String> args) {
        int i = args.lastIndexOf("--phone-display");
        if (i < 0 && args.contains("--panel")) return null;
        if (i < 0) return standard() ? null : this;
        if (i + 1 < args.size()) {
            if (island().spec().equals(args.get(i + 1))) return island();
            for (int w : WIDTHS) for (int s = 2; s <= 3; s++) {
                PhoneDisplay candidate = new PhoneDisplay(w, s);
                if (candidate.spec().equals(args.get(i + 1))) return candidate;
                candidate = new PhoneDisplay(w, s, false, shortSide, longSide);
                if (candidate.spec().equals(args.get(i + 1))) return candidate;
            }
        }
        throw new IllegalArgumentException("Invalid --phone-display");
    }

    // MobileGestalt saves values derived from the panel (/chosen's scale, and the main screen's
    // pixel height, which is ArtworkDeviceSubType) across boots, even when the panel has changed.
    // Drop its generated cache before launchd starts any clients, so they are recomputed.
    static boolean dropGestaltCache(java.io.File root) {
        java.io.File cache = new java.io.File(root, "private/var/containers/Shared/SystemGroup/"
                + "systemgroup.com.apple.mobilegestaltcache/Library/Caches/com.apple.MobileGestalt.plist");
        return cache.delete() || !cache.exists();
    }

    static boolean refreshScale(java.io.File root, int previous, int scale) {
        if (previous == scale) return true;
        return dropGestaltCache(root);
    }

    boolean standard() { return width == 1170 && height == 2532; }
    String mode() { return width + "x" + height; }
}
