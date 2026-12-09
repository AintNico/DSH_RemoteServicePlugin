package com.aint.dshremote.ui.widget;

import android.graphics.Path;
import android.graphics.RectF;

/**
 * A rounded rectangle whose corners follow a superellipse instead of a circular arc.
 *
 * A circular corner (what {@code <shape>} draws) changes curvature abruptly at the tangent
 * point, which reads as a slightly “cut” edge on small buttons. A superellipse eases into the
 * edge, the same trick as a squircle / continuous-corner radius in design tools.
 *
 * Two details matter for the outline to look right:
 * - corners are walked clockwise, alternating their sweep direction, otherwise a corner is
 *   crossed diagonally and leaves a notch;
 * - points are sampled by angle, because the superellipse parameter is very uneven near the
 *   tangent points and would produce a visible chamfer there.
 */
public final class SquirclePath {

    private static final int STEPS = 20;

    private SquirclePath() {
    }

    public static void build(Path path, RectF rect, float radius, float smoothing) {
        path.reset();

        float maxRadius = Math.min(rect.width(), rect.height()) / 2f;
        float r = Math.max(0f, Math.min(radius, maxRadius));
        if (r <= 0.5f) {
            path.addRect(rect, Path.Direction.CW);
            return;
        }

        // 2 = circle, larger = closer to a square.
        float smooth = Math.max(0f, Math.min(1f, smoothing));
        float n = 2f + 8f * smooth;

        path.moveTo(rect.left + r, rect.top);
        path.lineTo(rect.right - r, rect.top);

        // Top-right: up -> right.
        appendCorner(path, rect.right - r, rect.top + r, r, n, 1f, -1f, true);
        // Bottom-right: right -> down.
        appendCorner(path, rect.right - r, rect.bottom - r, r, n, 1f, 1f, false);
        // Bottom-left: down -> left.
        appendCorner(path, rect.left + r, rect.bottom - r, r, n, -1f, 1f, true);
        // Top-left: left -> up.
        appendCorner(path, rect.left + r, rect.top + r, r, n, -1f, -1f, false);

        path.close();
    }

    /**
     * Walks one corner at a constant angular step.
     *
     * @param signX     which way the corner bulges horizontally
     * @param signY     which way the corner bulges vertically (screen coordinates)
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
