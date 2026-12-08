package com.aint.dshremote.ui;

import android.content.Context;
import android.os.Build;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * Left-edge drawer without AndroidX.
 *
 * Closed by default and with no visible button: a rightward drag that starts anywhere in the
 * left half of the screen pulls the panel out, and releasing past half way (or flicking)
 * settles it open. The scrim takes taps to close.
 *
 * The gesture is only intercepted once it is clearly horizontal and longer than the touch
 * slop, so vertical list scrolling and taps on rows keep working.
 */
public final class EdgeDrawer extends FrameLayout {

    private static final int SETTLE_MS = 180;

    private final int panelWidth;
    /** Half the screen: a rightward drag may start anywhere on the left side. */
    private final int triggerWidth;
    private final int touchSlop;

    private View scrim;
    private View panel;

    private boolean dragging;
    private float downX;
    private float downY;
    private VelocityTracker velocity;

    public EdgeDrawer(Context context, int panelWidthPx) {
        super(context);
        this.panelWidth = panelWidthPx;
        this.triggerWidth = context.getResources().getDisplayMetrics().widthPixels / 2;
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setClipChildren(true);
    }

    /** Content goes in first; the scrim and the panel are stacked above it. */
    public void setContent(View content) {
        addView(content, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    public void setPanel(View panelView) {
        this.panel = panelView;

        scrim = new View(getContext());
        scrim.setBackgroundColor(0x66000000);
        scrim.setAlpha(0f);
        scrim.setVisibility(INVISIBLE);
        scrim.setOnClickListener(v -> close());
        addView(scrim, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LayoutParams params = new LayoutParams(panelWidth, ViewGroup.LayoutParams.MATCH_PARENT);
        params.gravity = android.view.Gravity.START;
        panel.setLayoutParams(params);
        panel.setTranslationX(-panelWidth);
        panel.setVisibility(INVISIBLE);
        addView(panel);
    }

    public boolean isOpen() {
        return panel != null && panel.getTranslationX() > -panelWidth / 2f;
    }

    public void close() {
        if (panel == null || !isOpen()) {
            return;
        }
        panel.animate().translationX(-panelWidth).setDuration(SETTLE_MS)
                .withEndAction(() -> panel.setVisibility(INVISIBLE)).start();
        scrim.animate().alpha(0f).setDuration(SETTLE_MS)
                .withEndAction(() -> scrim.setVisibility(INVISIBLE)).start();
    }

    private void showPanelForDrag() {
        if (panel.getVisibility() != VISIBLE) {
            panel.setTranslationX(-panelWidth);
            scrim.setAlpha(0f);
            panel.setVisibility(VISIBLE);
            scrim.setVisibility(VISIBLE);
        }
        panel.animate().cancel();
        scrim.animate().cancel();
    }

    private void applyDrag(float dx) {
        float offset = Math.max(-panelWidth, Math.min(0f, -panelWidth + dx));
        panel.setTranslationX(offset);
        scrim.setAlpha(1f + offset / (float) panelWidth);
    }

    private void settle(float dx) {
        boolean open = dx > panelWidth / 2f || velocityExceedsFling();
        panel.animate().translationX(open ? 0f : -panelWidth).setDuration(SETTLE_MS)
                .withEndAction(() -> {
                    if (!open) {
                        panel.setVisibility(INVISIBLE);
                    }
                }).start();
        scrim.animate().alpha(open ? 1f : 0f).setDuration(SETTLE_MS)
                .withEndAction(() -> {
                    if (!open) {
                        scrim.setVisibility(INVISIBLE);
                    }
                }).start();
    }

    private boolean velocityExceedsFling() {
        if (velocity == null) {
            return false;
        }
        velocity.computeCurrentVelocity(1000);
        return velocity.getXVelocity() > 800;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        if (panel == null || isOpen()) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // A pull may start anywhere in the left half; anywhere else is left alone.
                downX = event.getX();
                downY = event.getY();
                dragging = false;
                trackVelocity(event);
                return false;
            case MotionEvent.ACTION_MOVE: {
                float dx = event.getX() - downX;
                float dy = Math.abs(event.getY() - downY);
                if (downX <= triggerWidth && dx > touchSlop && dx > dy * 1.5f) {
                    dragging = true;
                    showPanelForDrag();
                    return true;
                }
                return false;
            }
            default:
                return false;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!dragging || panel == null) {
            return super.onTouchEvent(event);
        }
        trackVelocity(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                applyDrag(event.getX() - downX);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                settle(event.getX() - downX);
                dragging = false;
                releaseVelocity();
                return true;
            default:
                return true;
        }
    }

    private void trackVelocity(MotionEvent event) {
        if (velocity == null) {
            velocity = VelocityTracker.obtain();
        }
        velocity.addMovement(event);
    }

    private void releaseVelocity() {
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        releaseVelocity();
        super.onDetachedFromWindow();
    }

    /** Kept for older callers that only need the API-agnostic check. */
    @SuppressWarnings("unused")
    private static boolean atLeastO() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O;
    }
}
