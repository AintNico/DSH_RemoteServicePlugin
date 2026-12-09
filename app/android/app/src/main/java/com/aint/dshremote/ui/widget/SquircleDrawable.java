package com.aint.dshremote.ui.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

import com.aint.dshremote.R;

/**
 * Drawable that paints a continuous-curvature rounded rectangle.
 *
 * Declared in XML as its own drawable so a ripple can wrap it, which keeps the existing
 * `bg_button_*` names (and therefore the `Widget.Btn` style) unchanged:
 *
 * <pre>
 *   &lt;ripple color="#33FFFFFF"&gt;
 *       &lt;item android:drawable="@drawable/squircle_button_accent" /&gt;
 *   &lt;/ripple&gt;
 * </pre>
 */
public class SquircleDrawable extends Drawable {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    private float radius;
    private float smoothing;
    private int fillColor = Color.TRANSPARENT;

    public SquircleDrawable(Context context, AttributeSet attrs) {
        TypedArray values = context.obtainStyledAttributes(attrs, R.styleable.SquircleDrawable);
        try {
            fillColor = values.getColor(R.styleable.SquircleDrawable_squircleFill, Color.TRANSPARENT);
            radius = values.getDimension(R.styleable.SquircleDrawable_squircleRadius, 0f);
            smoothing = values.getFloat(R.styleable.SquircleDrawable_squircleSmoothing, 0.6f);
        } finally {
            values.recycle();
        }
        paint.setColor(fillColor);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override
    public void draw(Canvas canvas) {
        if (path.isEmpty()) {
            return;
        }
        canvas.drawPath(path, paint);
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        rect.set(bounds);
        SquirclePath.build(path, rect, radius, smoothing);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
