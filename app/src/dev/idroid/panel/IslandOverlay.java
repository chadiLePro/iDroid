// SPDX-License-Identifier: GPL-3.0-or-later
package dev.idroid.panel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/**
 * The iPhone's glass, drawn over the panel where iOS leaves it to the hardware: the rounded
 * corners of the display, and with the Dynamic Island on, the island's housing (the black
 * front camera that iOS never draws; screenshots show none, and an active island grows out of
 * it). Both are placed on the panel as the phone holds it, in its own portrait points, and
 * turned with the picture (PanelView.quarterTurns), so that in landscape the island stays on
 * the side the iPhone's top went to. Island: 125 x 37 points, 11 points from the top, centred,
 * on the iPhone 14 Pro. Corners: 55 points (iPhone 14 Pro) with the island, 47.33 (iPhone 14)
 * without. Above the panel and below the overlays; it takes no touches.
 */
final class IslandOverlay extends View {
    static final String CORNERS = "rounded_corners";
    static final float WIDTH_PT = 125f, HEIGHT_PT = 37f, TOP_PT = 11f;
    static final float CORNER_PRO_PT = 55f, CORNER_PT = 47.33f;
    private final PanelView panel;
    private final boolean island, corners;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF screen = new RectF();
    private final RectF rect = new RectF();
    private final RectF near2 = new RectF();
    private final android.graphics.Matrix turn = new android.graphics.Matrix();
    private final Path path = new Path();
    private final int[] here = new int[2], there = new int[2];

    IslandOverlay(Context c, PanelView panel, boolean island, boolean corners) {
        super(c);
        this.panel = panel;
        this.island = island;
        this.corners = corners;
        paint.setColor(0xFF000000);
        path.setFillType(Path.FillType.EVEN_ODD);
        setClickable(false);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setWillNotDraw(false);
        panel.onIsland(this::invalidate);
    }

    static boolean island(Context c) {
        return c.getSharedPreferences("panel", Context.MODE_PRIVATE).getBoolean(DynamicIsland.ENABLED, false);
    }

    static boolean corners(Context c) {
        return c.getSharedPreferences("panel", Context.MODE_PRIVATE).getBoolean(CORNERS, true);
    }

    @Override
    protected void onDraw(Canvas c) {
        panel.screen(screen);
        if (screen.width() <= 0 || screen.height() <= 0) return;
        int q = panel.quarterTurns();
        boolean sideways = (q & 1) != 0;
        // The panel as the phone holds it: portrait width and height on the view.
        float pw = sideways ? screen.height() : screen.width();
        float ph = sideways ? screen.width() : screen.height();
        int points = getContext().getSharedPreferences(PhoneDisplay.PREFS, Context.MODE_PRIVATE)
                .getInt(PhoneDisplay.WIDTH, 390);
        if (points <= 0) points = 390;
        float s = pw / points;
        getLocationInWindow(here);
        panel.getLocationInWindow(there);
        c.save();
        c.translate(screen.centerX() + there[0] - here[0], screen.centerY() + there[1] - here[1]);
        // As the picture is turned (PanelView's frameMatrix): quarter turns 1 = 270 degrees.
        if (q != 0) c.rotate(q == 1 ? 270f : (q == 2 ? 180f : 90f));
        float left = -pw / 2, top = -ph / 2;
        if (corners) {
            float r = (island ? CORNER_PRO_PT : CORNER_PT) * s;
            path.reset();
            rect.set(left, top, left + pw, top + ph);
            path.addRect(rect, Path.Direction.CW);
            path.addRoundRect(rect, r, r, Path.Direction.CW);
            c.drawPath(path, paint);
        }
        c.restore();
        if (island) {
            // Where iOS puts its island, on the view: turned as the picture is.
            float y = top + TOP_PT * s;
            rect.set(-WIDTH_PT * s / 2, y, WIDTH_PT * s / 2, y + HEIGHT_PT * s);
            turn.reset();
            if (q != 0) turn.postRotate(q == 1 ? 270f : (q == 2 ? 180f : 90f));
            turn.postTranslate(screen.centerX() + there[0] - here[0], screen.centerY() + there[1] - here[1]);
            turn.mapRect(rect);
            coverCamera(rect, Math.min(rect.width(), rect.height()));
            float r = Math.min(rect.width(), rect.height()) / 2;
            c.drawRoundRect(rect, r, r, paint);
        }
    }

    /**
     * The phone's own front camera, where its hole in the display (DisplayCutout) is beside the
     * island: the housing grows to cover it, as an iPhone's island is around its camera. Only a
     * hole within one island height of the housing is taken, so a cutout elsewhere changes
     * nothing; the housing keeps iOS's place, which an active island grows out of.
     */
    private void coverCamera(RectF pill, float near) {
        android.view.WindowInsets insets = getRootWindowInsets();
        android.view.DisplayCutout cutout = insets != null ? insets.getDisplayCutout() : null;
        if (cutout == null) return;
        for (android.graphics.Rect hole : cutout.getBoundingRects()) {
            if (hole.isEmpty()) continue;
            near2.set(hole);
            near2.offset(-here[0], -here[1]);  // the window's coordinates, on this view
            float cx = near2.centerX(), cy = near2.centerY();
            if (cx < pill.left - near || cx > pill.right + near || cy < pill.top - near || cy > pill.bottom + near)
                continue;
            float m = Math.max(near2.width(), near2.height()) * 0.15f;  // a margin round the lens
            near2.inset(-m, -m);
            pill.union(near2);
        }
    }
}
