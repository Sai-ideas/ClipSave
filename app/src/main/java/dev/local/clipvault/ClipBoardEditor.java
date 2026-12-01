package dev.local.clipvault;

import android.app.AlertDialog;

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
        AlertDialog.Builder editor = new AlertDialog.Builder(activity).setTitle("管理狀態欄")
                .setItems(columns.stream().map(ClipBoard.Column::name).toArray(String[]::new),
                        (dialog, index) -> editColumn(columns.get(index)))
                .setNegativeButton("完成", null);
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
        int index = board.index(column.id());
        if (index > 0) {
            labels.add("向左移");
            actions.add(() -> activity.changeBoard(board, () -> board.reorder(column, -1)));
        }
        if (index + 1 < board.columns().size()) {
            labels.add("向右移");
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
                                    "「" + column.name() + "」內的卡片會移到「" + replacement.name() + "」。",
                                    "移動並移除", () -> activity.changeBoard(board,
                                            () -> board.remove(column, replacement)));
                        })
                .setNegativeButton("返回", (dialog, which) -> editColumn(column)));
    }
}
