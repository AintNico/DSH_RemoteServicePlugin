package com.aint.dshremote.ui.widget;

import android.content.res.Resources;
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
 * Declared in XML so a ripple can wrap it, which keeps the existing `bg_button_*` names (and
 * therefore the `Widget.Btn` style) unchanged:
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
    private float smoothing = 0.6f;

    public SquircleDrawable() {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.TRANSPARENT);
    }

    @Override
    public void inflate(Resources resources, XmlPullParser parser, AttributeSet attrs,
                        Resources.Theme theme) throws XmlPullParserException, IOException {
        super.inflate(resources, parser, attrs, theme);

        TypedArray values = resources.obtainAttributes(attrs, R.styleable.SquircleDrawable);
        try {
            int fill = values.getColor(R.styleable.SquircleDrawable_squircleFill, Color.TRANSPARENT);
            radius = values.getDimension(R.styleable.SquircleDrawable_squircleRadius, 0f);
            smoothing = values.getFloat(R.styleable.SquircleDrawable_squircleSmoothing, 0.6f);
            paint.setColor(fill);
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
    }

    @Override
    protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        rebuild();
    }

    private void rebuild() {
        if (getBounds().isEmpty()) {
            path.reset();
            return;
        }
        rect.set(getBounds());
        SquirclePath.build(path, rect, radius, smoothing);
        invalidateSelf();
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
