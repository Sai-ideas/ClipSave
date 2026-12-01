package dev.local.clipvault;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

record ClipBoard(List<Column> columns, Map<String, String> assignments) {
    static final int MAX_COLUMNS = 5;
    static final int MAX_NAME = 24;

    record Column(String id, String name) {}

    ClipBoard {
        columns = Collections.unmodifiableList(new ArrayList<>(columns));
        assignments = Collections.unmodifiableMap(new HashMap<>(assignments));
    }

    static ClipBoard initial() {
        return new ClipBoard(List.of(new Column("inbox", "待處理")), Collections.emptyMap());
    }

    Column first() { return columns.get(0); }

    int index(String columnId) {
        for (int index = 0; index < columns.size(); index++) {
            if (columns.get(index).id().equals(columnId)) return index;
        }
        return -1;
    }

    Column adjacent(String columnId, int direction) {
        int current = index(columnId);
        if (current < 0) return null;
        int destination = current + direction;
        return destination >= 0 && destination < columns.size() ? columns.get(destination) : null;
    }

    String columnOf(String clipId) {
        String assigned = assignments.get(clipId);
        return index(assigned) >= 0 ? assigned : first().id();
    }

    ClipBoard withEntries(List<Vault.Entry> entries) {
        Map<String, String> assigned = new HashMap<>();
        for (Vault.Entry entry : entries) assigned.put(entry.id(), columnOf(entry.id()));
        return new ClipBoard(columns, assigned);
    }

    ClipBoard move(String clipId, String columnId) {
        Map<String, String> next = new HashMap<>(assignments);
        next.put(clipId, columnId);
        return new ClipBoard(columns, next);
    }

    ClipBoard add(String name) throws Vault.Limit {
        if (columns.size() >= MAX_COLUMNS) throw new Vault.Limit("最多可設定 5 個狀態欄。");
        List<Column> next = new ArrayList<>(columns);
        next.add(new Column(UUID.randomUUID().toString(), validateName(name, "")));
        return new ClipBoard(next, assignments);
    }

    ClipBoard rename(Column column, String name) throws Vault.Limit {
        List<Column> next = new ArrayList<>(columns);
        next.set(index(column.id()), new Column(column.id(), validateName(name, column.id())));
        return new ClipBoard(next, assignments);
    }

    private String validateName(String input, String replacing) throws Vault.Limit {
        String name = input.trim();
        if (name.isEmpty() || name.length() > MAX_NAME) throw new Vault.Limit("請輸入 1–24 字的欄名。");
        for (Column column : columns) {
            if (!column.id().equals(replacing) && column.name().equals(name)) {
                throw new Vault.Limit("已有相同的欄名。");
            }
        }
        return name;
    }

    ClipBoard reorder(Column column, int direction) {
        List<Column> next = new ArrayList<>(columns);
        Collections.swap(next, index(column.id()), index(column.id()) + direction);
        return new ClipBoard(next, assignments);
    }

    ClipBoard remove(Column removed, Column replacement) {
        List<Column> next = new ArrayList<>(columns);
        next.remove(removed);
        Map<String, String> moved = new HashMap<>(assignments);
        moved.replaceAll((clip, column) -> column.equals(removed.id()) ? replacement.id() : column);
        return new ClipBoard(next, moved);
    }

    JSONObject toJson() throws Exception {
        JSONArray ordered = new JSONArray();
        for (Column column : columns) {
            ordered.put(new JSONObject().put("id", column.id()).put("name", column.name()));
        }
        return new JSONObject().put("columns", ordered).put("assignments", new JSONObject(assignments));
    }

    static ClipBoard fromJson(JSONObject json) throws Exception {
        if (json == null) return initial();
        List<Column> ordered = new ArrayList<>();
        JSONArray array = json.getJSONArray("columns");
        if (array.length() == 0 || array.length() > MAX_COLUMNS) throw new Vault.Limit("無法讀取狀態欄。");
        for (int i = 0; i < array.length(); i++) {
            JSONObject column = array.getJSONObject(i);
            ordered.add(new Column(column.getString("id"), column.getString("name")));
        }
        JSONObject object = json.getJSONObject("assignments");
        Map<String, String> assigned = new HashMap<>();
        var keys = object.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            assigned.put(key, object.getString(key));
        }
        return new ClipBoard(ordered, assigned);
    }
}
