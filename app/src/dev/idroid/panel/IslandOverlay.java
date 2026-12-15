// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/**
 * The Dynamic Island's hardware: on an iPhone 14 Pro the idle island is the black housing of
 * the front camera, which iOS does not draw (screenshots show none), and an active island
 * grows out of it. iOS here draws only the active part, so with the option on this view
 * draws the housing, a black pill where SpringBoard places the island: 125 x 37 points,
 * 11 points from the top, centred, on the 393-point-wide iPhone 14 Pro. Above the panel and
 * below the overlays; it takes no touches.
 */
final class IslandOverlay extends View {
    static final float WIDTH_PT = 125f, HEIGHT_PT = 37f, TOP_PT = 11f;
    private final PanelView panel;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF screen = new RectF();
    private final RectF pill = new RectF();
    private final int[] here = new int[2], there = new int[2];

    IslandOverlay(Context c, PanelView panel) {
        super(c);
        this.panel = panel;
        paint.setColor(0xFF000000);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setWillNotDraw(false);
        panel.onIsland(this::invalidate);
    }

    static boolean enabled(Context c) {
        return c.getSharedPreferences("panel", Context.MODE_PRIVATE).getBoolean(DynamicIsland.ENABLED, false);
    }

    @Override
    protected void onDraw(Canvas c) {
        panel.screen(screen);
        if (screen.width() <= 0) return;
        int points = getContext().getSharedPreferences(PhoneDisplay.PREFS, Context.MODE_PRIVATE)
                .getInt(PhoneDisplay.WIDTH, 390);
        if (points <= 0) points = 390;
        float s = screen.width() / points;
        getLocationInWindow(here);
        panel.getLocationInWindow(there);
        float dx = there[0] - here[0], dy = there[1] - here[1];
        float cx = screen.centerX() + dx, top = screen.top + dy + TOP_PT * s;
        pill.set(cx - WIDTH_PT * s / 2, top, cx + WIDTH_PT * s / 2, top + HEIGHT_PT * s);
        float r = pill.height() / 2;
        c.drawRoundRect(pill, r, r, paint);
    }
}
