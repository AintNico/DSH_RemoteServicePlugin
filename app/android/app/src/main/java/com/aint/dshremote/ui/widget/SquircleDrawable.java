package com.aint.dshremote.ui.widget;

import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

import com.aint.dshremote.R;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;

/**
 * Drawable that paints a continuous-curvature rounded rectangle.
 *
 * A custom drawable is instantiated by reflection with a <b>no-argument constructor</b> (unlike
 * a View, which gets a Context), and its XML attributes arrive through {@link #inflate}. Getting
 * this wrong crashes at inflation time with NoSuchMethodException.
 *
 * The corner radius follows the design rule “radius scales with height” (r = h × 0.25), so a
 * single drawable serves every control size instead of a hand-tuned number per component.
 */
public class SquircleDrawable extends Drawable {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path strokePath = new Path();
    private final RectF rect = new RectF();

    private float radius;
    private float ratio;
    private float smoothing = 0.6f;
    private int corners = SquirclePath.ALL;
    private float strokeWidth;

    public SquircleDrawable() {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.TRANSPARENT);
        strokePaint.setStyle(Paint.Style.STROKE);
    }

    @Override
    public void inflate(Resources resources, XmlPullParser parser, AttributeSet attrs,
                        Resources.Theme theme) throws XmlPullParserException, IOException {
        super.inflate(resources, parser, attrs, theme);

        TypedArray values = resources.obtainAttributes(attrs, R.styleable.SquircleDrawable);
        try {
            int fill = values.getColor(R.styleable.SquircleDrawable_squircleFill, Color.TRANSPARENT);
            int stroke = values.getColor(R.styleable.SquircleDrawable_squircleStroke, Color.TRANSPARENT);
            strokeWidth = values.getDimension(R.styleable.SquircleDrawable_squircleStrokeWidth, 0f);
            radius = values.getDimension(R.styleable.SquircleDrawable_squircleRadius, 0f);
            ratio = values.getFloat(R.styleable.SquircleDrawable_squircleRatio, 0f);
            smoothing = values.getFloat(R.styleable.SquircleDrawable_squircleSmoothing, 0.6f);
            int which = values.getInt(R.styleable.SquircleDrawable_squircleCorners, 0);
            switch (which) {
                case 1:
                    corners = SquirclePath.LEFT;
                    break;
                case 2:
                    corners = SquirclePath.RIGHT;
                    break;
                case 3:
                    corners = 0;
                    break;
                default:
                    corners = SquirclePath.ALL;
                    break;
            }
            paint.setColor(fill);
            strokePaint.setColor(stroke);
            strokePaint.setStrokeWidth(strokeWidth);
        } finally {
            values.recycle();
        }
        rebuild();
    }

    @Override
    public void draw(Canvas canvas) {
        if (path.isEmpty()) {
            return;
        }
        canvas.drawPath(path, paint);
        if (strokeWidth > 0f) {
            canvas.drawPath(strokePath, strokePaint);
        }
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        rebuild();
    }

    private void rebuild() {
        if (getBounds().isEmpty()) {
            path.reset();
            strokePath.reset();
            return;
        }
        rect.set(getBounds());
        float r = ratio > 0f ? rect.height() * ratio : radius;
        SquirclePath.build(path, rect, r, smoothing, corners);

        // The border sits fully inside the bounds: build it on an inset rectangle so its
        // outer edge is not clipped by the drawable's bounds.
        if (strokeWidth > 0f) {
            float half = strokeWidth / 2f;
            rect.set(getBounds());
            rect.inset(half, half);
            SquirclePath.build(strokePath, rect, Math.max(0f, r - half), smoothing, corners);
        } else {
            strokePath.reset();
        }
        invalidateSelf();
    }

    /** Lets elevation shadows follow the squircle instead of a rectangle. */
    @Override
    public void getOutline(Outline outline) {
        if (!path.isEmpty()) {
            try {
                outline.setConvexPath(path);
                return;
            } catch (IllegalArgumentException ignored) {
                // Fall through to the platform default.
            }
        }
        super.getOutline(outline);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        strokePaint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        strokePaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
