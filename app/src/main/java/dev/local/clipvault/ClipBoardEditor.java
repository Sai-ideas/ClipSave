package dev.local.clipvault;

import android.app.AlertDialog;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.ArrayList;
import java.util.List;

final class ClipBoardEditor {
    private final MainActivity activity;
    private final ClipBoard board;

    ClipBoardEditor(MainActivity activity, ClipBoard board) {
        this.activity = activity;
        this.board = board;
    }

    void show() {
        List<ClipBoard.Column> columns = board.columns();
        LinearLayout rows = activity.dialogBody();
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(rows);
        DraftReorder.routeEvents(scroll);
        int gap = activity.dp(8);
        DraftReorder reorder = new DraftReorder(scroll, rows, activity::canAct,
                (from, to) -> activity.changeBoard(board, () -> board.reorderTo(from, to)),
                gap, activity.getColor(R.color.vault_accent));
        for (ClipBoard.Column column : columns) {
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
        AlertDialog.Builder editor = new AlertDialog.Builder(activity).setTitle("管理狀態欄")
                .setView(scroll).setNegativeButton("完成", null);
        if (columns.size() < ClipBoard.MAX_COLUMNS) {
            editor.setNeutralButton("新增狀態欄", (dialog, which) -> editName(null));
        }
        activity.show(editor);
    }

    private void editColumn(ClipBoard.Column column) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        labels.add("重新命名");
        actions.add(() -> editName(column));
        if (!column.id().equals(board.defaultId())) {
            labels.add("設為預設收錄欄");
            actions.add(() -> activity.changeBoard(board, () -> board.withDefault(column)));
        }
        labels.add("卡片排序");
        actions.add(() -> pickSort(column));
        int index = board.index(column.id());
        if (index > 0) {
            labels.add("上移");
            actions.add(() -> activity.changeBoard(board, () -> board.reorder(column, -1)));
        }
        if (index + 1 < board.columns().size()) {
            labels.add("下移");
            actions.add(() -> activity.changeBoard(board, () -> board.reorder(column, 1)));
        }
        if (board.columns().size() > 1) {
            labels.add("移除欄位");
            actions.add(() -> pickReplacement(column));
        }
        activity.show(new AlertDialog.Builder(activity).setTitle(column.name())
                .setItems(labels.toArray(new String[0]), (dialog, which) -> actions.get(which).run())
                .setNegativeButton("返回", (dialog, which) -> show()));
    }

    private void pickSort(ClipBoard.Column column) {
        ClipBoard.Sort[] sorts = ClipBoard.Sort.values();
        String[] labels = new String[sorts.length];
        for (int i = 0; i < sorts.length; i++) labels[i] = sorts[i].label;
        activity.show(new AlertDialog.Builder(activity).setTitle("卡片排序")
                .setSingleChoiceItems(labels, column.sort().ordinal(), (dialog, which) ->
                        activity.changeBoard(board, () -> board.sortBy(column, sorts[which])))
                .setNegativeButton("返回", (dialog, which) -> editColumn(column)));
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
                .setNegativeButton("返回", (dialog, which) -> editColumn(column)));
    }
}
