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
import java.util.function.Consumer;

final class ListCards {
    private ListCards() {}

    static void edit(MainActivity activity, String content, Checklist.Style style, boolean sensitive,
                     BiConsumer<String, Checklist.Style> save) {
        ContentEditor editor = new ContentEditor(activity, "每行輸入一個項目", content, Vault.MAX_TEXT, true);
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
        editor.body.addView(styles, 0);
        editor.show("清單", true, () -> sensitive, value -> {
            String normalized;
            try {
                normalized = Checklist.normalize(value);
            } catch (IllegalArgumentException error) {
                editor.input.setError(error.getMessage());
                return;
            }
            for (Checklist.Style choice : Checklist.Style.values()) {
                if (styles.getCheckedRadioButtonId() == ids[choice.ordinal()]) {
                    save.accept(normalized, choice);
                    return;
                }
            }
        });
    }

    static LinearLayout preview(MainActivity activity, List<Checklist.Item> items, Checklist.Style style,
                                boolean expanded, boolean editing, Runnable longPress,
                                BiConsumer<String, Runnable> save) {
        LinearLayout list = activity.column();
        int count = expanded ? items.size() : Math.min(3, items.size());
        for (int index = 0; index < count; index++) {
            Checklist.Item item = items.get(index);
            int position = index;
            TextView row;
            if (style == Checklist.Style.TASKS) {
                CheckBox check = activity.checkbox(item.text(), item.checked());
                check.setClickable(editing);
                check.setFocusable(editing);
                if (editing) check.setOnClickListener(view -> {
                    if (!activity.canAct()) {
                        check.setChecked(item.checked());
                        return;
                    }
                    ArrayList<Checklist.Item> changed = new ArrayList<>(items);
                    changed.set(position, new Checklist.Item(item.text(), check.isChecked()));
                    save.accept(Checklist.render(changed, true), () -> check.setChecked(item.checked()));
                });
                row = check;
            } else {
                String marker = style == Checklist.Style.ORDERED ? (index + 1) + ". " : "• ";
                row = activity.text(marker + item.text(), 16, activity.getColor(R.color.vault_text), false);
            }
            if (editing && longPress != null) row.setOnLongClickListener(view -> {
                longPress.run();
                return true;
            });
            if (!expanded) {
                row.setMaxLines(1);
                row.setEllipsize(TextUtils.TruncateAt.END);
            }
            list.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        return list;
    }
}
