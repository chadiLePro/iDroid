// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.DisplayCutout;
import android.view.View;
import android.view.WindowInsets;

/**
 * Draws over the phone's panel to make iOS's Dynamic Island sit flush with the Android display.
 * iOS itself renders the island once {@link DynamicIsland} has told it the panel is 14 Pro-class;
 * this view only paints a static black pill where the island lives so that the Android camera
 * cut-out disappears beneath it, and, optionally, rounds the screen's corners to match iOS's.
 *
 * <p>Everything is measured in iOS display points and scaled by how many of this screen's pixels
 * one point is, so the pill matches the island at any display size and in any orientation. The
 * pill is always drawn, so it never flickers away between the system's own island animations.
 */
public final class IslandOverlay extends View {
    static final String CORNERS = "rounded_corners";

    // The 14 Pro's geometry, in display points: the pill, and the corner radii (a touch larger
    // when the island is on, matching the Pro's rounder corners).
    private static final float PILL_WIDTH_PT = 125f;
    private static final float PILL_HEIGHT_PT = 37f;
    private static final float PILL_TOP_PT = 11f;
    private static final float CORNER_ISLAND_PT = 55f;
    private static final float CORNER_PLAIN_PT = 47.33f;

    private final PanelView panel;
    private final boolean island;
    private final boolean corners;

    private final Paint black = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF screen = new RectF();
    private final RectF rect = new RectF();
    private final RectF cut = new RectF();
    private final Path mask = new Path();
    private final Matrix turn = new Matrix();
    private final int[] hereInWindow = new int[2];
    private final int[] panelInWindow = new int[2];

    IslandOverlay(Context context, PanelView panel, boolean island, boolean corners) {
        super(context);
        this.panel = panel;
        this.island = island;
        this.corners = corners;
        black.setColor(0xFF000000);
        mask.setFillType(Path.FillType.EVEN_ODD);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setWillNotDraw(false);
        panel.onIsland(this::invalidate);
    }

    /** Whether the user has asked for the island (off by default). */
    static boolean island(Context context) {
        return context.getSharedPreferences("panel", Context.MODE_PRIVATE)
                .getBoolean(DynamicIsland.ENABLED, false);
    }

    /** Whether to round the screen's corners (on by default). */
    static boolean corners(Context context) {
        return context.getSharedPreferences("panel", Context.MODE_PRIVATE).getBoolean(CORNERS, true);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        panel.screen(screen);
        if (screen.width() <= 0f || screen.height() <= 0f) return;

        int q = panel.quarterTurns();
        boolean sideways = (q & 1) != 0;
        // The panel's portrait dimensions, whichever way it is turned now.
        float portraitW = sideways ? screen.height() : screen.width();
        float portraitH = sideways ? screen.width() : screen.height();
        int points = getContext().getSharedPreferences("phone-display", Context.MODE_PRIVATE)
                .getInt("points", 390);
        float pxPerPoint = portraitW / (points > 0 ? points : 390);

        // This view and the panel may not share an origin; line our canvas up with the panel's.
        getLocationInWindow(hereInWindow);
        panel.getLocationInWindow(panelInWindow);
        float dx = screen.centerX() + panelInWindow[0] - hereInWindow[0];
        float dy = screen.centerY() + panelInWindow[1] - hereInWindow[1];
        float rotation = q == 1 ? 270f : q == 2 ? 180f : q == 3 ? 90f : 0f;

        if (corners) {
            canvas.save();
            canvas.translate(dx, dy);
            if (q != 0) canvas.rotate(rotation);
            float radius = (island ? CORNER_ISLAND_PT : CORNER_PLAIN_PT) * pxPerPoint;
            float left = -portraitW / 2f, top = -portraitH / 2f;
            rect.set(left, top, left + portraitW, top + portraitH);
            // A filled rectangle minus a rounded one, under the even-odd rule, leaves just the
            // four corner slivers painted black so the live corners read as rounded.
            mask.reset();
            mask.addRect(rect, Path.Direction.CW);
            mask.addRoundRect(rect, radius, radius, Path.Direction.CW);
            canvas.drawPath(mask, black);
            canvas.restore();
        }

        if (island) {
            // The pill, laid out in the portrait point frame, then turned and moved into place.
            float top = -portraitH / 2f + PILL_TOP_PT * pxPerPoint;
            rect.set(-PILL_WIDTH_PT * pxPerPoint / 2f, top,
                    PILL_WIDTH_PT * pxPerPoint / 2f, top + PILL_HEIGHT_PT * pxPerPoint);
            turn.reset();
            if (q != 0) turn.postRotate(rotation);
            turn.postTranslate(dx, dy);
            turn.mapRect(rect);
            coverCamera(rect);
            float r = Math.min(rect.width(), rect.height()) / 2f;
            canvas.drawRoundRect(rect, r, r, black);
        }
    }

    /** Grow the pill to swallow any display cut-out near it, so the camera hole hides underneath. */
    private void coverCamera(RectF pill) {
        WindowInsets insets = getRootWindowInsets();
        DisplayCutout cutout = insets != null ? insets.getDisplayCutout() : null;
        if (cutout == null) return;
        float reach = Math.min(pill.width(), pill.height());
        for (Rect bound : cutout.getBoundingRects()) {
            if (bound.isEmpty()) continue;
            cut.set(bound);
            cut.offset(-hereInWindow[0], -hereInWindow[1]);
            float cx = cut.centerX(), cy = cut.centerY();
            if (cx >= pill.left - reach && cx <= pill.right + reach
                    && cy >= pill.top - reach && cy <= pill.bottom + reach) {
                float grow = Math.max(cut.width(), cut.height()) * 0.15f;
                cut.inset(-grow, -grow);
                pill.union(cut);
            }
        }
    }
}
