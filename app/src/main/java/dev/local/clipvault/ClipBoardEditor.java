package dev.local.clipvault;

import android.app.AlertDialog;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.ArrayList;
import java.util.List;

final class ClipBoardEditor {
    private final MainActivity activity;
    private final ClipBoard board;
    private ClipBoard staged;
    private ScrollView scroll;
    private LinearLayout rows;
    private DraftReorder reorder;
    private AlertDialog editor;
    private boolean saving;

    ClipBoardEditor(MainActivity activity, ClipBoard board) {
        this.activity = activity;
        this.board = board;
        staged = board;
    }

    void show() {
        rows = activity.dialogBody();
        scroll = new ScrollView(activity);
        scroll.addView(rows);
        DraftReorder.routeEvents(scroll);
        bindRows();
        AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle("管理狀態欄")
                .setView(scroll).setNegativeButton("取消", null).setPositiveButton("確認", null)
                .setNeutralButton("新增狀態欄", null);
        editor = activity.show(builder);
        editor.setCanceledOnTouchOutside(false);
        editor.setOnKeyListener((dialog, key, event) -> {
            if (key != KeyEvent.KEYCODE_BACK) return false;
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) back();
            return true;
        });
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            editor.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        }
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> saveOrder());
        editor.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> editName(null));
        updateButtons();
    }

    private void bindRows() {
        rows.removeAllViews();
        int gap = activity.dp(8);
        reorder = new DraftReorder(scroll, rows, this::canEdit,
                this::move, gap, activity.getColor(R.color.vault_accent));
        for (ClipBoard.Column column : staged.columns()) {
            LinearLayout card = activity.row();
            card.setBackground(activity.panel(14));
            Button handle = activity.toolbarControl("☰", "拖曳排序 " + column.name(), () -> {});
            handle.setClickable(false);
            card.addView(handle);
            LinearLayout labels = activity.column();
            labels.addView(activity.text(column.name(),
                    15, activity.getColor(R.color.vault_text), true));
            labels.addView(activity.text(column.sort().label, 13, activity.getColor(R.color.vault_secondary_text), false));
            card.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            card.addView(activity.toolbarControl("選項", "欄位選項 " + column.name(), () -> editColumn(column)));
            rows.addView(card, activity.margins(-1, -2, 0, 8));
            reorder.addCard(card, handle);
        }
    }

    private boolean hasChanges() {
        return !staged.columns().equals(board.columns()) || !staged.assignments().equals(board.assignments());
    }

    private boolean canEdit() {
        return !saving && activity.canAct();
    }

    private void move(int from, int to) {
        if (!canEdit()) return;
        staged = staged.reorderTo(from, to);
        View card = reorder.moveRegisteredCard(from, to);
        rows.removeView(card);
        rows.addView(card, to);
        updateButtons();
    }

    private void updateButtons() {
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(hasChanges() && !saving);
        editor.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(!saving);
        Button add = editor.getButton(AlertDialog.BUTTON_NEUTRAL);
        add.setEnabled(!saving && staged.columns().size() < ClipBoard.MAX_COLUMNS);
    }

    private void saveOrder() {
        if (!canEdit() || !hasChanges()) return;
        saving = true;
        updateButtons();
        activity.saveColumnManagement(board, staged, editor::dismiss, () -> {
            saving = false;
            if (editor.isShowing()) updateButtons();
        });
    }

    private void back() {
        if (saving) return;
        if (!hasChanges()) {
            editor.dismiss();
            return;
        }
        AlertDialog confirmation = new AlertDialog.Builder(activity).setTitle("放棄欄位變更？")
                .setNegativeButton("繼續編輯", null)
                .setPositiveButton("放棄", (dialog, which) -> editor.dismiss())
                .create();
        activity.showAbove(confirmation);
    }

    private void editColumn(ClipBoard.Column column) {
        if (!canEdit()) return;
        List<String> labels = new ArrayList<>(List.of("重新命名", "卡片排序"));
        if (staged.columns().size() > 1) labels.add("移除欄位");
        showOption(new AlertDialog.Builder(activity).setTitle(column.name())
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    switch (which) {
                        case 0 -> editName(column);
                        case 1 -> pickSort(column);
                        case 2 -> pickReplacement(column);
                        default -> {}
                    }
                }).setNegativeButton("返回", null));
    }

    private void pickSort(ClipBoard.Column column) {
        ClipBoard.Sort[] sorts = ClipBoard.Sort.values();
        String[] labels = new String[sorts.length];
        for (int i = 0; i < sorts.length; i++) labels[i] = sorts[i].label;
        showOption(new AlertDialog.Builder(activity).setTitle("卡片排序")
                .setSingleChoiceItems(labels, column.sort().ordinal(), (dialog, which) -> {
                    stage(staged.sortBy(column, sorts[which]));
                    dialog.dismiss();
                }).setNegativeButton("返回", null));
    }

    private void editName(ClipBoard.Column column) {
        if (!canEdit()) return;
        boolean adding = column == null;
        LinearLayout body = activity.dialogBody();
        EditText input = activity.edit("欄名", ClipBoard.MAX_NAME, false);
        input.setText(adding ? "" : column.name());
        body.addView(input);
        AlertDialog field = showOption(new AlertDialog.Builder(activity)
                .setTitle(adding ? "新增狀態欄" : "重新命名狀態欄")
                .setView(body).setNegativeButton("取消", null).setPositiveButton("完成", null));
        field.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (!canEdit()) return;
            String value = input.getText().toString();
            try {
                stage(adding ? staged.add(value) : staged.rename(column, value));
                field.dismiss();
            } catch (Vault.Limit error) {
                input.setError(error.getMessage());
            }
        });
    }

    private void pickReplacement(ClipBoard.Column column) {
        List<ClipBoard.Column> otherColumns = new ArrayList<>(staged.columns());
        otherColumns.remove(column);
        showOption(new AlertDialog.Builder(activity).setTitle("移除「" + column.name() + "」並移動卡片")
                .setItems(otherColumns.stream().map(ClipBoard.Column::name).toArray(String[]::new),
                        (dialog, which) -> stage(staged.remove(column, otherColumns.get(which))))
                .setNegativeButton("返回", null));
    }

    private void stage(ClipBoard changed) {
        if (!canEdit()) return;
        staged = changed;
        bindRows();
        updateButtons();
    }

    private AlertDialog showOption(AlertDialog.Builder builder) {
        AlertDialog option = builder.create();
        option.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        activity.showAbove(option);
        option.setCanceledOnTouchOutside(false);
        return option;
    }
}
