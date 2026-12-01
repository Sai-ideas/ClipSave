package dev.local.clipvault;

import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;

import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;

final class SwipeClipCard extends LinearLayout {
    private final BooleanSupplier enabled;
    private final IntConsumer onSwipe;
    private final int slop;
    private View lastContent;
    private float startX;
    private float startY;
    private boolean tracking;
    private boolean swiping;

    SwipeClipCard(Context context, BooleanSupplier enabled, IntConsumer onSwipe) {
        super(context);
        setOrientation(VERTICAL);
        this.enabled = enabled;
        this.onSwipe = onSwipe;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    void swipeThrough(View content) { lastContent = content; }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                startX = event.getRawX();
                startY = event.getRawY();
                swiping = false;
                tracking = enabled.getAsBoolean() && lastContent != null && event.getY() <= lastContent.getBottom();
            }
            case MotionEvent.ACTION_MOVE -> {
                if (!tracking || !enabled.getAsBoolean()) return false;
                float x = Math.abs(event.getRawX() - startX);
                float y = Math.abs(event.getRawY() - startY);
                if (y > slop && y >= x) tracking = false;
                if (tracking && x > slop && x > y * 1.4f) {
                    swiping = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    setTranslationX((event.getRawX() - startX) * .22f);
                    return true;
                }
            }
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_DOWN -> tracking = false;
            default -> {}
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        // Blank space in the heading may have no clickable child.
        if (!swiping && tracking && event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            onInterceptTouchEvent(event);
        }
        if (!swiping) return tracking || super.onTouchEvent(event);
        float dx = event.getRawX() - startX;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE -> setTranslationX(dx * .22f);
            case MotionEvent.ACTION_UP -> {
                resetSwipe();
                float dy = event.getRawY() - startY;
                if (enabled.getAsBoolean() && Math.abs(dx) > Math.abs(dy) * 1.4f
                        && Math.abs(dx) >= Math.max(slop * 4f, getWidth() * .24f)) {
                    onSwipe.accept(dx < 0 ? -1 : 1);
                }
            }
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> resetSwipe();
            default -> {}
        }
        return true;
    }

    private void resetSwipe() {
        tracking = false;
        swiping = false;
        setTranslationX(0);
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
    }
}
