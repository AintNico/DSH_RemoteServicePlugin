package com.aint.dshremote.ui.widget;

import android.graphics.Path;
import android.graphics.RectF;

/**
 * Rounded rectangle with continuous curvature (squircle) and optional per-corner rounding.
 *
 * Two things make the outline look right:
 * - corners are walked clockwise, alternating their sweep direction, otherwise a corner is
 *   crossed diagonally and leaves a notch;
 * - points are sampled by angle, because the superellipse parameter is very uneven near the
 *   tangent points and would produce a visible chamfer there.
 *
 * The exponent follows the design note this app is built to: plain arcs (G1) read as “dirty”
 * on small controls, so the corner eases into the edge (G2). `smoothing` 0 is a plain arc.
 */
public final class SquirclePath {

    /** Bit flags for which corners are rounded. */
    public static final int TOP_LEFT = 1;
    public static final int TOP_RIGHT = 2;
    public static final int BOTTOM_RIGHT = 4;
    public static final int BOTTOM_LEFT = 8;
    public static final int ALL = TOP_LEFT | TOP_RIGHT | BOTTOM_RIGHT | BOTTOM_LEFT;
    public static final int LEFT = TOP_LEFT | BOTTOM_LEFT;
    public static final int RIGHT = TOP_RIGHT | BOTTOM_RIGHT;

    private static final int STEPS = 20;

    private SquirclePath() {
    }

    public static void build(Path path, RectF rect, float radius, float smoothing, int corners) {
        path.reset();

        float maxRadius = Math.min(rect.width(), rect.height()) / 2f;
        float r = Math.max(0f, Math.min(radius, maxRadius));
        if (r <= 0.5f || corners == 0) {
            path.addRect(rect, Path.Direction.CW);
            return;
        }

        // 2 = circle, larger = closer to a square. A mild value is what reads as “soft”。
        float smooth = Math.max(0f, Math.min(1f, smoothing));
        float n = 2f + 4f * smooth;

        boolean tl = (corners & TOP_LEFT) != 0;
        boolean tr = (corners & TOP_RIGHT) != 0;
        boolean br = (corners & BOTTOM_RIGHT) != 0;
        boolean bl = (corners & BOTTOM_LEFT) != 0;

        path.moveTo(rect.left + (tl ? r : 0f), rect.top);
        // Top edge -> top-right corner.
        path.lineTo(rect.right - (tr ? r : 0f), rect.top);
        if (tr) {
            appendCorner(path, rect.right - r, rect.top + r, r, n, 1f, -1f, true);
        }

        // Right edge -> bottom-right corner.
        path.lineTo(rect.right, rect.bottom - (br ? r : 0f));
        if (br) {
            appendCorner(path, rect.right - r, rect.bottom - r, r, n, 1f, 1f, false);
        }

        // Bottom edge -> bottom-left corner.
        path.lineTo(rect.left + (bl ? r : 0f), rect.bottom);
        if (bl) {
            appendCorner(path, rect.left + r, rect.bottom - r, r, n, -1f, 1f, true);
        }

        // Left edge -> back to the start.
        path.lineTo(rect.left, rect.top + (tl ? r : 0f));
        if (tl) {
            appendCorner(path, rect.left + r, rect.top + r, r, n, -1f, -1f, false);
        }

        path.close();
    }

    /**
     * Walks one corner at a constant angular step.
     *
     * @param signX      which way the corner bulges horizontally
     * @param signY      which way the corner bulges vertically (screen coordinates)
     * @param descending true when the angle shrinks as the outline advances
     */
    private static void appendCorner(Path path, float centerX, float centerY, float r, float n,
                                     float signX, float signY, boolean descending) {
        for (int i = 0; i <= STEPS; i++) {
            double progress = i / (double) STEPS;
            double angle = Math.PI / 2 * (descending ? 1 - progress : progress);
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);

            // Distance from the centre to the outline along this ray.
            double norm = Math.pow(Math.pow(Math.abs(cos), n) + Math.pow(Math.abs(sin), n), 1.0 / n);
            double rho = norm <= 0 ? 0 : r / norm;

            float x = (float) (centerX + signX * rho * cos);
            float y = (float) (centerY + signY * rho * sin);
            path.lineTo(x, y);
        }
    }
}
