package dev.local.clipvault;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Editable;
import android.text.Layout;
import android.text.TextWatcher;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.List;

/** Edits item labels as plain lines. The gutter and checked states stay outside the editable text. */
final class ChecklistInput extends EditText {
    private final ArrayList<Boolean> checked = new ArrayList<>();
    private final Paint markerPaint = new Paint();
    private final int gutterLeft;
    private Checklist.Style style;

    ChecklistInput(MainActivity activity, Checklist.Style style) {
        super(activity);
        activity.configureEdit(this, "每行輸入一個項目", Vault.MAX_TEXT, true);
        gutterLeft = getPaddingLeft();
        markerPaint.setColor(activity.getColor(R.color.vault_secondary_text));
        int markerWidth = (int) Math.ceil(getPaint().measureText("- [x]"));
        setPadding(gutterLeft + markerWidth + activity.dp(8), getPaddingTop(), getPaddingRight(), getPaddingBottom());
        this.style = style;
    }

    void trackRows(List<Checklist.Item> items) {
        for (Checklist.Item item : items) checked.add(item.checked());
        if (checked.isEmpty()) checked.add(false);
        addTextChangedListener(new RowChanges());
    }

    Checklist.Style style() {
        return style;
    }

    void setStyle(Checklist.Style style) {
        this.style = style;
        invalidate();
    }

    List<Checklist.Item> items() {
        ArrayList<Checklist.Item> items = new ArrayList<>();
        String[] rows = getText().toString().split("\n", -1);
        for (int row = 0; row < rows.length; row++) {
            String label = rows[row].trim();
            if (!label.isEmpty()) items.add(new Checklist.Item(label, checked.get(row)));
        }
        return items;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Layout layout = getLayout();
        if (layout == null) return;
        CharSequence text = getText();
        markerPaint.setTypeface(getTypeface());
        markerPaint.setTextSize(getTextSize());
        canvas.save();
        canvas.clipRect(getScrollX(), getScrollY() + getTotalPaddingTop(),
                getScrollX() + getWidth(), getScrollY() + getHeight() - getTotalPaddingBottom());
        int row = 0;
        for (int offset = 0; offset <= text.length(); offset++) {
            if (offset > 0 && text.charAt(offset - 1) != '\n') continue;
            String marker = switch (style) {
                case ORDERED -> (row + 1) + ".";
                case BULLETS -> "-";
                case TASKS -> checked.get(row) ? "- [x]" : "- [ ]";
            };
            int line = layout.getLineForOffset(offset);
            int baseline = getTotalPaddingTop() + layout.getLineBaseline(line);
            canvas.drawText(marker, getScrollX() + gutterLeft, baseline, markerPaint);
            row++;
        }
        canvas.restore();
    }

    private final class RowChanges implements TextWatcher {
        private int firstChangedRow;
        private int lastChangedRow;
        private boolean keepLastState;
        private boolean keepFirstState;

        @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {
            int end = start + count;
            firstChangedRow = newlineCount(text, 0, start);
            lastChangedRow = firstChangedRow + newlineCount(text, start, end);
            boolean atStart = start == 0 || text.charAt(start - 1) == '\n';
            boolean suffix = end < text.length() && text.charAt(end) != '\n';
            keepLastState = atStart && suffix && (count == 0 || lastChangedRow > firstChangedRow);
            keepFirstState = !atStart || lastChangedRow == firstChangedRow;
        }

        @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
            boolean first = checked.get(firstChangedRow);
            boolean last = checked.get(lastChangedRow);
            int insertedRows = newlineCount(text, start, start + count);
            checked.subList(firstChangedRow, lastChangedRow + 1).clear();
            for (int row = 0; row <= insertedRows; row++) {
                boolean state = row == insertedRows && keepLastState ? last
                        : row == 0 && keepFirstState && !(keepLastState && firstChangedRow == lastChangedRow) && first;
                checked.add(firstChangedRow + row, state);
            }
        }

        @Override public void afterTextChanged(Editable text) {
            invalidate();
        }
    }

    private static int newlineCount(CharSequence text, int start, int end) {
        int count = 0;
        for (int offset = start; offset < end; offset++) if (text.charAt(offset) == '\n') count++;
        return count;
    }
}
