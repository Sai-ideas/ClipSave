package dev.local.clipvault;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;

import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;

final class SwipeClipCard extends LinearLayout {
    private static final float DIRECTION_RATIO = 1.8f;
    private static final float COMMIT_DISTANCE = .35f;

    private final BooleanSupplier enabled;
    private final IntFunction<String> destination;
    private final BiConsumer<SwipeClipCard, Integer> onSwipe;
    private final int slop, previewColor, accent, onAccent, ink;
    private final float inset, radius;
    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private View lastContent;
    private ValueAnimator animation;
    private float startX, startY, offset;
    private int direction;
    private boolean tracking, swiping, armed, committing;
    private String label = "";

    SwipeClipCard(Context context, BooleanSupplier enabled, IntFunction<String> destination,
                  BiConsumer<SwipeClipCard, Integer> onSwipe) {
        super(context);
        setOrientation(VERTICAL);
        this.enabled = enabled;
        this.destination = destination;
        this.onSwipe = onSwipe;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        previewColor = context.getColor(R.color.vault_surface_soft);
        accent = context.getColor(R.color.vault_accent);
        onAccent = context.getColor(R.color.vault_on_accent);
        ink = context.getColor(R.color.vault_text);
        float density = getResources().getDisplayMetrics().density;
        inset = 10 * density;
        radius = 18 * density;
        paint.setTextSize(14 * density);
    }

    void swipeThrough(View content) { lastContent = content; }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                if (committing) return true;
                startX = event.getRawX();
                startY = event.getRawY();
                tracking = !committing && enabled.getAsBoolean() && lastContent != null
                        && event.getY() <= lastContent.getBottom();
            }
            case MotionEvent.ACTION_MOVE -> {
                if (tracking && !swiping && enabled.getAsBoolean()) {
                    float dx = event.getRawX() - startX;
                    float dy = event.getRawY() - startY;
                    if (Math.abs(dy) > slop && Math.abs(dy) >= Math.abs(dx)) tracking = false;
                    if (Math.abs(dx) > slop && horizontal(dx, dy)) {
                        if (animation != null) animation.cancel();
                        direction = dx < 0 ? -1 : 1;
                        label = destination.apply(direction);
                        swiping = true;
                        getParent().requestDisallowInterceptTouchEvent(true);
                        preview(dx, dy);
                        return true;
                    }
                }
            }
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_DOWN -> tracking = false;
            default -> {}
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (committing) return true;
        if (!swiping && tracking && event.getActionMasked() == MotionEvent.ACTION_MOVE) onInterceptTouchEvent(event);
        if (!swiping) return tracking || super.onTouchEvent(event);
        float dx = event.getRawX() - startX;
        float dy = event.getRawY() - startY;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE -> preview(dx, dy);
            case MotionEvent.ACTION_UP -> {
                preview(dx, dy);
                finishGesture();
                if (armed && enabled.getAsBoolean()) onSwipe.accept(this, direction);
                else reset();
            }
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                finishGesture();
                reset();
            }
            default -> {}
        }
        return true;
    }

    private static boolean horizontal(float dx, float dy) {
        return Math.abs(dx) > Math.abs(dy) * DIRECTION_RATIO;
    }

    private void preview(float dx, float dy) {
        float distance = Math.max(0, dx * direction);
        armed = horizontal(dx, dy) && distance >= Math.max(slop * 4f, getWidth() * COMMIT_DISTANCE);
        offset = Math.min(distance, getWidth() * .80f) * direction;
        invalidate();
    }

    private void finishGesture() {
        tracking = false;
        swiping = false;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
    }

    void exit(Runnable done) {
        committing = true;
        settle(getWidth() * direction, 160, done);
    }

    void reset() {
        committing = false;
        armed = false;
        settle(0, 130, () -> {});
    }

    private void settle(float target, long duration, Runnable done) {
        if (animation != null) animation.cancel();
        ValueAnimator next = ValueAnimator.ofFloat(offset, target);
        animation = next;
        next.addUpdateListener(value -> {
            offset = (float) value.getAnimatedValue();
            invalidate();
        });
        next.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator animator) {
                if (animation != next) return;
                animation = null;
                if (offset == target && isAttachedToWindow()) done.run();
            }
        });
        next.setDuration(duration).start();
    }

    @Override public void draw(Canvas canvas) {
        if (offset == 0) {
            super.draw(canvas);
            return;
        }
        canvas.save();
        canvas.clipRect(0, 0, getWidth(), getHeight());
        paint.setColor(armed ? accent : previewColor);
        float revealed = Math.abs(offset);
        // The hint underlaps the moving card, including its rounded corners.
        bounds.set(direction > 0 ? 0 : Math.max(0, getWidth() - revealed - radius),
                0, direction > 0 ? Math.min(getWidth(), revealed + radius) : getWidth(), getHeight());
        canvas.drawRoundRect(bounds, radius, radius, paint);
        if (revealed > inset * 4) {
            CharSequence hint = TextUtils.ellipsize(label, paint, revealed - inset * 2, TextUtils.TruncateAt.END);
            paint.setColor(armed ? onAccent : ink);
            float x = direction > 0 ? inset : getWidth() - inset - paint.measureText(hint, 0, hint.length());
            float y = (getHeight() - paint.ascent() - paint.descent()) / 2;
            canvas.drawText(hint, 0, hint.length(), x, y, paint);
        }
        canvas.translate(offset, 0);
        super.draw(canvas);
        canvas.restore();
    }
}
