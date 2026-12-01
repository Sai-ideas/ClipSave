package dev.local.clipvault;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.DragEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.Button;
import android.widget.ScrollView;

import java.util.ArrayList;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

final class DraftReorder {
    private final ScrollView scroll;
    private final View page;
    private final BooleanSupplier canStart;
    private final BiConsumer<Integer, Integer> move;
    private final ArrayList<View> cards = new ArrayList<>();
    private final int[] scrollLocation = new int[2];
    private final int[] scopeLocation = new int[2];
    private final GradientDrawable insertionLine = new GradientDrawable();
    private final int slop;
    private final int edge;
    private final int step;
    private final int halfGap;
    private final int lineHeight;
    private int origin = -1;
    private int target = -1;
    private float pointerX;
    private float pointerY;
    private final Runnable autoScroll = this::scrollTowardPointer;

    private record Drag(DraftReorder owner, View card, Runnable clearReady) {}

    DraftReorder(ScrollView scroll, View page, BooleanSupplier canStart, BiConsumer<Integer, Integer> move,
                 int cardGap, int accent) {
        this.page = page;
        this.scroll = scroll;
        this.canStart = canStart;
        this.move = move;
        float density = page.getResources().getDisplayMetrics().density;
        edge = Math.round(density * 60);
        step = Math.round(density * 9);
        halfGap = cardGap / 2;
        lineHeight = Math.round(density * 5);
        insertionLine.setColor(accent);
        insertionLine.setCornerRadius(lineHeight / 2f);
        slop = ViewConfiguration.get(scroll.getContext()).getScaledTouchSlop();
    }

    static void routeEvents(ScrollView scroll) {
        scroll.setOnDragListener((view, event) -> event.getLocalState() instanceof Drag drag
                && drag.owner().scroll == scroll && drag.owner().handleDrag(event, drag));
    }

    void addCard(View card, Button handle) {
        cards.add(card);
        DragGesture gesture = new DragGesture(handle, card);
        handle.setOnTouchListener(gesture);
        handle.setOnLongClickListener(view -> gesture.arm());
    }

    View moveRegisteredCard(int from, int to) {
        View card = cards.remove(from);
        cards.add(to, card);
        return card;
    }

    private final class DragGesture implements View.OnTouchListener {
        private final Button handle;
        private final View card;
        private final Drawable background;
        private final ColorStateList textColors;
        private float startX;
        private float startY;
        private boolean touching;
        private boolean ready;
        private boolean dragging;

        DragGesture(Button handle, View card) {
            this.handle = handle;
            this.card = card;
            background = handle.getBackground();
            textColors = handle.getTextColors();
        }

        boolean arm() {
            if (!touching || cards.size() < 2 || !canStart.getAsBoolean()) return false;
            ready = true;
            GradientDrawable highlight = new GradientDrawable();
            highlight.setColor(handle.getContext().getColor(R.color.pinbao_drag_ready));
            highlight.setCornerRadius(handle.getResources().getDisplayMetrics().density * 8);
            handle.setBackground(highlight);
            handle.setTextColor(Color.WHITE);
            handle.getParent().requestDisallowInterceptTouchEvent(true);
            return true;
        }

        private void clearReady() {
            if (ready) {
                handle.setBackground(background);
                handle.setTextColor(textColors);
                handle.setPressed(false);
                if (handle.getParent() != null) handle.getParent().requestDisallowInterceptTouchEvent(false);
            }
            ready = false;
            touching = false;
            dragging = false;
        }

        @Override public boolean onTouch(View view, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    clearReady();
                    startX = event.getX();
                    startY = event.getY();
                    touching = true;
                }
                case MotionEvent.ACTION_MOVE -> {
                    float dx = Math.abs(event.getX() - startX);
                    float dy = Math.abs(event.getY() - startY);
                    if (!ready && Math.max(dx, dy) > slop) touching = false;
                    if (ready && !dragging && canStart.getAsBoolean() && dy > slop && dy >= dx) {
                        view.setPressed(false);
                        dragging = true;
                        if (view.startDragAndDrop(null, new View.DragShadowBuilder(view),
                                new Drag(DraftReorder.this, card, this::clearReady), 0)) return true;
                        clearReady();
                    }
                }
                case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_DOWN -> {
                    boolean consume = ready;
                    if (!dragging) clearReady();
                    return consume;
                }
                default -> {}
            }
            return false;
        }
    }

    private boolean handleDrag(DragEvent event, Drag drag) {
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED -> {
                origin = cards.indexOf(drag.card());
                drag.card().setAlpha(0.55f);
            }
            case DragEvent.ACTION_DRAG_LOCATION -> {
                pointerX = event.getX();
                pointerY = event.getY();
                showInsertionLine(slotAt(pointerX, pointerY));
                scroll.removeCallbacks(autoScroll);
                if (scrollDirection() != 0) scroll.postOnAnimation(autoScroll);
            }
            case DragEvent.ACTION_DRAG_EXITED -> {
                scroll.removeCallbacks(autoScroll);
                showInsertionLine(-1);
            }
            case DragEvent.ACTION_DROP -> {
                int slot = slotAt(event.getX(), event.getY());
                scroll.removeCallbacks(autoScroll);
                showInsertionLine(-1);
                if (slot < 0) return false;
                // Removing the source shifts every slot after it one position earlier.
                int destination = slot <= origin ? slot : slot - 1;
                if (origin >= 0 && origin != destination && canStart.getAsBoolean()) move.accept(origin, destination);
            }
            case DragEvent.ACTION_DRAG_ENDED -> {
                scroll.removeCallbacks(autoScroll);
                showInsertionLine(-1);
                drag.card().setAlpha(1f);
                origin = -1;
                drag.clearReady().run();
            }
            default -> {}
        }
        return true;
    }

    private int slotAt(float x, float y) {
        scroll.getLocationInWindow(scrollLocation);
        page.getLocationInWindow(scopeLocation);
        float pageX = x + scrollLocation[0] - scopeLocation[0];
        float pageY = y + scrollLocation[1] - scopeLocation[1];
        View first = cards.get(0);
        View last = cards.get(cards.size() - 1);
        if (pageX < first.getLeft() || pageX >= first.getRight()
                || pageY < first.getTop() - halfGap || pageY > last.getBottom() + halfGap) return -1;
        for (int index = 0; index < cards.size(); index++) {
            View card = cards.get(index);
            if (pageY < card.getTop() + card.getHeight() / 2f) return index;
        }
        return cards.size();
    }

    private int scrollDirection() {
        int threshold = Math.min(edge, scroll.getHeight() / 3);
        if (pointerY < threshold && scroll.canScrollVertically(-1)) return -1;
        if (pointerY > scroll.getHeight() - threshold && scroll.canScrollVertically(1)) return 1;
        return 0;
    }

    private void scrollTowardPointer() {
        int direction = scrollDirection();
        if (origin < 0 || direction == 0 || !scroll.isAttachedToWindow()) return;
        scroll.scrollBy(0, step * direction);
        showInsertionLine(slotAt(pointerX, pointerY));
        if (scrollDirection() != 0) scroll.postOnAnimation(autoScroll);
    }

    private void showInsertionLine(int slot) {
        if (slot == target) return;
        page.getOverlay().remove(insertionLine);
        target = slot;
        if (slot < 0 || slot == origin || slot == origin + 1) return;

        View before = slot == 0 ? null : cards.get(slot - 1);
        View after = slot == cards.size() ? null : cards.get(slot);
        int center;
        if (before == null) center = after.getTop() - halfGap;
        else if (after == null) center = before.getBottom() + halfGap;
        else center = (before.getBottom() + after.getTop()) / 2;
        int top = center - lineHeight / 2;
        View first = cards.get(0);
        insertionLine.setBounds(first.getLeft(), top, first.getRight(), top + lineHeight);
        page.getOverlay().add(insertionLine);
    }
}
