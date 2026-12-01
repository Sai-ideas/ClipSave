package dev.local.clipvault;

import android.app.AlertDialog;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.ArrayList;
import java.util.List;

final class ClipBoardEditor {
    private final MainActivity activity;
    private final ClipBoard board;
    private final List<ClipBoard.Column> order;
    private LinearLayout rows;
    private DraftReorder reorder;
    private AlertDialog editor;
    private boolean saving;

    ClipBoardEditor(MainActivity activity, ClipBoard board) {
        this.activity = activity;
        this.board = board;
        order = new ArrayList<>(board.columns());
    }

    void show() {
        rows = activity.dialogBody();
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(rows);
        DraftReorder.routeEvents(scroll);
        int gap = activity.dp(8);
        reorder = new DraftReorder(scroll, rows, this::canEdit,
                this::move, gap, activity.getColor(R.color.vault_accent));
        for (ClipBoard.Column column : order) {
            LinearLayout card = activity.row();
            card.setBackground(activity.panel(14));
            Button handle = activity.toolbarControl("☰", "拖曳排序 " + column.name(), () -> editColumn(column));
            card.addView(handle);
            LinearLayout labels = activity.column();
            boolean isDefault = column.id().equals(board.defaultId());
            labels.addView(activity.text(column.name() + (isDefault ? " · 預設收錄" : ""),
                    15, activity.getColor(R.color.vault_text), true));
            labels.addView(activity.text(column.sort().label, 13, activity.getColor(R.color.vault_secondary_text), false));
            card.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
            card.addView(activity.toolbarControl("選項", "欄位選項 " + column.name(), () -> editColumn(column)));
            rows.addView(card, activity.margins(-1, -2, 0, 8));
            reorder.addCard(card, handle);
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(activity).setTitle("管理狀態欄")
                .setView(scroll).setNegativeButton("取消", null).setPositiveButton("確認", null);
        if (order.size() < ClipBoard.MAX_COLUMNS) {
            builder.setNeutralButton("新增狀態欄", (dialog, which) -> editName(null));
        }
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
        updateButtons();
    }

    private boolean hasChanges() {
        return !order.equals(board.columns());
    }

    private boolean canEdit() {
        return !saving && activity.canAct();
    }

    private void move(int from, int to) {
        if (!canEdit()) return;
        order.add(to, order.remove(from));
        View card = reorder.moveRegisteredCard(from, to);
        rows.removeView(card);
        rows.addView(card, to);
        updateButtons();
    }

    private void updateButtons() {
        editor.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(hasChanges() && !saving);
        editor.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(!saving);
        Button add = editor.getButton(AlertDialog.BUTTON_NEUTRAL);
        if (add != null) add.setEnabled(!hasChanges() && !saving);
    }

    private void saveOrder() {
        if (!canEdit() || !hasChanges()) return;
        saving = true;
        updateButtons();
        ClipBoard updated = new ClipBoard(order, board.assignments(), board.defaultId(), board.times());
        activity.saveColumnOrder(board, updated, editor::dismiss, () -> {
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
        AlertDialog confirmation = new AlertDialog.Builder(activity).setTitle("放棄欄位排序？")
                .setNegativeButton("繼續編輯", null)
                .setPositiveButton("放棄", (dialog, which) -> editor.dismiss())
                .create();
        activity.showAbove(confirmation);
    }

    private void editColumn(ClipBoard.Column column) {
        if (!canEdit()) return;
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (!hasChanges()) {
            labels.add("重新命名");
            actions.add(() -> editName(column));
            if (!column.id().equals(board.defaultId())) {
                labels.add("設為預設收錄欄");
                actions.add(() -> activity.changeBoard(board, () -> board.withDefault(column)));
            }
            labels.add("卡片排序");
            actions.add(() -> pickSort(column));
        }
        int index = order.indexOf(column);
        if (index > 0) {
            labels.add("上移");
            actions.add(() -> move(index, index - 1));
        }
        if (index + 1 < order.size()) {
            labels.add("下移");
            actions.add(() -> move(index, index + 1));
        }
        if (!hasChanges() && order.size() > 1) {
            labels.add("移除欄位");
            actions.add(() -> pickReplacement(column));
        }
        AlertDialog menu = new AlertDialog.Builder(activity).setTitle(column.name())
                .setItems(labels.toArray(new String[0]), (dialog, which) -> actions.get(which).run())
                .setNegativeButton("返回", null).create();
        menu.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        activity.showAbove(menu);
    }

    private void pickSort(ClipBoard.Column column) {
        ClipBoard.Sort[] sorts = ClipBoard.Sort.values();
        String[] labels = new String[sorts.length];
        for (int i = 0; i < sorts.length; i++) labels[i] = sorts[i].label;
        activity.show(new AlertDialog.Builder(activity).setTitle("卡片排序")
                .setSingleChoiceItems(labels, column.sort().ordinal(), (dialog, which) ->
                        activity.changeBoard(board, () -> board.sortBy(column, sorts[which])))
                .setNegativeButton("返回", (dialog, which) -> { show(); editColumn(column); }));
    }

    private void editName(ClipBoard.Column column) {
        boolean adding = column == null;
        ContentEditor editor = new ContentEditor(activity, "欄名", adding ? "" : column.name(),
                ClipBoard.MAX_NAME, false);
        editor.show(adding ? "新增狀態欄" : "重新命名狀態欄", false, () -> false,
                value -> activity.changeBoard(board, () -> adding ? board.add(value) : board.rename(column, value)));
    }

    private void pickReplacement(ClipBoard.Column column) {
        List<ClipBoard.Column> otherColumns = new ArrayList<>(board.columns());
        otherColumns.remove(column);
        activity.show(new AlertDialog.Builder(activity).setTitle("移除「" + column.name() + "」並移動卡片")
                .setItems(otherColumns.stream().map(ClipBoard.Column::name).toArray(String[]::new),
                        (dialog, which) -> {
                            ClipBoard.Column replacement = otherColumns.get(which);
                            activity.confirm("移除狀態欄",
                                    "「" + column.name() + "」內的卡片會移到「" + replacement.name() + "」。"
                                            + (column.id().equals(board.defaultId())
                                            ? "這也會成為新的預設收錄欄。" : ""),
                                    "移動並移除", () -> activity.changeBoard(board,
                                            () -> board.remove(column, replacement)));
                        })
                .setNegativeButton("返回", (dialog, which) -> { show(); editColumn(column); }));
    }
}
