package com.aint.dshremote.ui.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.widget.Button;

import com.aint.dshremote.R;

/**
 * Button that paints its own continuous-curvature face.
 *
 * The shape is derived from the view's own size in {@link #onSizeChanged}, so it always covers
 * exactly the button. A background drawable was tried first and rendered at the wrong size:
 * the custom drawable was laid out inside the button's padding box (36dp on a 60dp button), so
 * the label appeared to overflow the chip.
 *
 * Label, padding, text colour and pressed state still come from the normal Button behaviour;
 * only the face is drawn here.
 */
public class SquircleButton extends Button {

    private final Path path = new Path();
    private final RectF rect = new RectF();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int fill = Color.TRANSPARENT;
    private int fillPressed = Color.TRANSPARENT;
    private float ratio = 0.25f;
    private float smoothing = 0.6f;
    private int corners = SquirclePath.ALL;

    public SquircleButton(Context context) {
        super(context);
        setBackground(null);
    }

    public SquircleButton(Context context, AttributeSet attrs) {
        super(context, attrs);
        setBackground(null);
        readAttributes(context, attrs);
    }

    public SquircleButton(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setBackground(null);
        readAttributes(context, attrs, defStyleAttr, 0);
    }

    /** Used when a button is built in code with a style resource instead of an XML tag. */
    public SquircleButton(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        setBackground(null);
        readAttributes(context, attrs, defStyleAttr, defStyleRes);
    }

    private void readAttributes(Context context, AttributeSet attrs) {
        readAttributes(context, attrs, 0, 0);
    }

    private void readAttributes(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        if (attrs == null && defStyleAttr == 0 && defStyleRes == 0) {
            return;
        }
        TypedArray values = context.obtainStyledAttributes(
                attrs, R.styleable.SquircleButton, defStyleAttr, defStyleRes);
        try {
            fill = values.getColor(R.styleable.SquircleButton_sbFill, Color.TRANSPARENT);
            fillPressed = values.getColor(R.styleable.SquircleButton_sbFillPressed, 0);
            if (fillPressed == 0) {
                fillPressed = fill;
            }
            ratio = values.getFloat(R.styleable.SquircleButton_sbRatio, 0.25f);
            smoothing = values.getFloat(R.styleable.SquircleButton_sbSmoothing, 0.6f);
            corners = SquirclePath.ALL;
        } finally {
            values.recycle();
        }
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        rebuild(width, height);
    }

    private void rebuild(int width, int height) {
        rect.set(0, 0, width, height);
        SquirclePath.build(path, rect, height * ratio, smoothing, corners);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (!path.isEmpty()) {
            paint.setColor(isPressed() ? fillPressed : fill);
            canvas.drawPath(path, paint);
        }
        super.onDraw(canvas);
    }

    /**
     * Recolours the face. Callers used to swap the background drawable; with the face drawn
     * here, a background would sit behind it and be covered, so they recolour instead.
     */
    public void setFillColor(int color) {
        fill = color;
        fillPressed = color;
        invalidate();
    }

    public void setFillColors(int normal, int pressed) {
        fill = normal;
        fillPressed = pressed;
        invalidate();
    }
}
