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
 * The exponent is derived from `smoothing` (0 = plain arc, 1 = nearly square).
 */
public final class SquirclePath {

    private static final int STEPS = 18;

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

        // 2 = circle, larger = closer to a square. Clamp so the corner never overshoots.
        float smooth = Math.max(0f, Math.min(1f, smoothing));
        float n = 2f + 8f * smooth;
        float exp = 2f / n;

        path.moveTo(rect.left + r, rect.top);

        // Top edge, then the top-right corner (right edge tangent at the end).
        path.lineTo(rect.right - r, rect.top);
        appendCorner(path, rect.right - r, rect.top + r, r, exp, 0);
        appendCorner(path, rect.right - r, rect.bottom - r, r, exp, 1);
        appendCorner(path, rect.left + r, rect.bottom - r, r, exp, 2);
        appendCorner(path, rect.left + r, rect.top + r, r, exp, 3);

        path.close();
    }

    /**
     * Appends one quarter of the superellipse, walking clockwise from the current tangent
     * point. Trailing endpoints are dropped because the next straight edge already starts
     * exactly there.
     */
    private static void appendCorner(Path path, float centerX, float centerY, float r,
                                     float exp, int corner) {
        for (int i = 1; i <= STEPS; i++) {
            double t = (Math.PI / 2) * (i / (double) STEPS);
            float du = (float) (r * Math.pow(Math.cos(t), exp));
            float dv = (float) (r * Math.pow(Math.sin(t), exp));
            float x;
            float y;
            switch (corner) {
                case 0: // top-right: from (right, top) to (right-r, top-r) in screen space
                    x = centerX + du;
                    y = centerY - dv;
                    break;
                case 1: // bottom-right
                    x = centerX + dv;
                    y = centerY + du;
                    break;
                case 2: // bottom-left
                    x = centerX - du;
                    y = centerY + dv;
                    break;
                default: // top-left
                    x = centerX - dv;
                    y = centerY - du;
                    break;
            }
            path.lineTo(x, y);
        }
    }
}
