package dev.local.clipvault;

import android.text.TextUtils;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

final class ListCards {
    private ListCards() {}

    static void edit(MainActivity activity, String content, Checklist.Style style, boolean sensitive,
                     BiConsumer<String, Checklist.Style> save) {
        List<Checklist.Item> original = Checklist.items(content);
        ChecklistInput input = new ChecklistInput(activity, style);
        ArrayList<String> labels = new ArrayList<>();
        for (Checklist.Item item : original) labels.add(item.text());
        ContentEditor editor = new ContentEditor(activity, input, TextUtils.join("\n", labels), true);
        input.trackRows(original);
        RadioGroup styles = new RadioGroup(activity);
        styles.setOrientation(LinearLayout.HORIZONTAL);
        int[] ids = new int[Checklist.Style.values().length];
        for (Checklist.Style choice : Checklist.Style.values()) {
            RadioButton button = new RadioButton(activity);
            ids[choice.ordinal()] = View.generateViewId();
            button.setId(ids[choice.ordinal()]);
            button.setText(choice.label);
            button.setMinHeight(activity.dp(48));
            styles.addView(button, new RadioGroup.LayoutParams(0, -2, 1));
        }
        styles.check(ids[style.ordinal()]);
        styles.setOnCheckedChangeListener((group, id) -> {
            for (Checklist.Style choice : Checklist.Style.values()) {
                if (id == ids[choice.ordinal()]) input.setStyle(choice);
            }
        });
        editor.trackChanges(() -> input.style() != style || !input.items().equals(original));
        editor.body.addView(styles, 0);
        editor.show("清單", true, () -> sensitive, value -> {
            String normalized;
            try {
                normalized = Checklist.normalize(input.items());
            } catch (IllegalArgumentException error) {
                editor.input.setError(error.getMessage());
                return;
            }
            save.accept(normalized, input.style());
        });
    }

    static LinearLayout preview(MainActivity activity, List<Checklist.Item> items, Checklist.Style style,
                                boolean expanded, boolean checkable, Runnable edit, Runnable tap, Runnable longPress,
                                BiConsumer<String, Runnable> save) {
        LinearLayout list = activity.column();
        boolean tasks = style == Checklist.Style.TASKS;
        int completed = 0;
        for (Checklist.Item item : items) if (item.checked()) completed++;
        int savedCount = completed;
        TextView progress = tasks ? activity.text(progressLabel(savedCount, items.size()), 13,
                activity.getColor(R.color.vault_secondary_text), false) : null;
        if (progress != null) {
            progress.setMaxLines(1);
            progress.setEllipsize(TextUtils.TruncateAt.END);
            list.addView(progress, activity.margins(-1, -2, 0, 4));
        }
        int count = expanded ? items.size() : Math.min(3, items.size());
        for (int index = 0; index < count; index++) {
            Checklist.Item item = items.get(index);
            int position = index;
            String marker = tasks ? "" : style == Checklist.Style.ORDERED ? (index + 1) + ". " : "• ";
            TextView label = activity.text(marker + item.text(), 16, activity.getColor(R.color.vault_text), false);
            label.setGravity(android.view.Gravity.CENTER_VERTICAL);
            if (!expanded) {
                label.setMaxLines(1);
                label.setEllipsize(TextUtils.TruncateAt.END);
            }
            LinearLayout row = activity.row();
            if (edit != null || tap != null) label.setMinimumHeight(activity.dp(48));
            if (tasks) {
                CheckBox check = activity.checkbox("", item.checked());
                check.setContentDescription(item.text());
                check.setPadding(0, 0, 0, 0);
                if (checkable) {
                    check.setOnClickListener(view -> {
                        if (!activity.canAct()) {
                            check.setChecked(item.checked());
                            return;
                        }
                        ArrayList<Checklist.Item> changed = new ArrayList<>(items);
                        boolean checked = check.isChecked();
                        changed.set(position, new Checklist.Item(item.text(), checked));
                        progress.setText(progressLabel(savedCount + (checked ? 1 : -1), items.size()));
                        save.accept(Checklist.render(changed, true), () -> {
                            check.setChecked(item.checked());
                            progress.setText(progressLabel(savedCount, items.size()));
                        });
                    });
                    bindGestures(check, null, longPress);
                } else {
                    check.setClickable(false);
                    check.setFocusable(false);
                    check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                }
                row.addView(check, new LinearLayout.LayoutParams(activity.dp(48), -2));
            }
            row.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
            bindGestures(label, edit != null ? edit : tap, longPress);
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        return list;
    }

    private static String progressLabel(int completed, int total) {
        return "已完成 " + completed + "／" + total;
    }

    private static void bindGestures(View view, Runnable click, Runnable longPress) {
        if (click != null) view.setOnClickListener(ignored -> click.run());
        if (longPress != null) view.setOnLongClickListener(ignored -> {
            longPress.run();
            return true;
        });
    }
}
