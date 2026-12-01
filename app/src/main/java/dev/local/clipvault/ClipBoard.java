package dev.local.clipvault;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

record ClipBoard(List<Column> columns, Map<String, String> assignments, String defaultId, Map<String, Times> times) {
    static final int MAX_COLUMNS = 5;
    static final int MAX_NAME = 24;

    enum Sort {
        CREATED_NEW("建立時間・新到舊", false, true),
        CREATED_OLD("建立時間・舊到新", false, false),
        ARRIVAL_NEW("移入時間・新到舊", true, true),
        ARRIVAL_OLD("移入時間・舊到新", true, false);

        final String label;
        final boolean byArrival;
        final boolean newestFirst;

        Sort(String label, boolean byArrival, boolean newestFirst) {
            this.label = label;
            this.byArrival = byArrival;
            this.newestFirst = newestFirst;
        }

        static Sort stored(String value) {
            for (Sort sort : values()) if (sort.name().equals(value)) return sort;
            return CREATED_NEW;
        }
    }

    record Column(String id, String name, Sort sort) {}
    record Times(long created, long arrived) {}

    ClipBoard {
        columns = Collections.unmodifiableList(new ArrayList<>(columns));
        assignments = Collections.unmodifiableMap(new HashMap<>(assignments));
        times = Collections.unmodifiableMap(new HashMap<>(times));
    }

    static ClipBoard initial() {
        return new ClipBoard(List.of(new Column("inbox", "待處理", Sort.CREATED_NEW)),
                Collections.emptyMap(), "inbox", Collections.emptyMap());
    }

    Column first() { return columns.get(0); }

    Column defaultColumn() {
        int index = index(defaultId);
        return index >= 0 ? columns.get(index) : first();
    }

    ClipBoard withDefault(Column column) {
        return new ClipBoard(columns, assignments, column.id(), times);
    }

    ClipBoard sortBy(Column column, Sort sort) {
        List<Column> next = new ArrayList<>(columns);
        next.set(index(column.id()), new Column(column.id(), column.name(), sort));
        return new ClipBoard(next, assignments, defaultId, times);
    }

    void sortEntries(List<Vault.Entry> entries, String columnId) {
        Sort sort = columns.get(index(columnId)).sort();
        Comparator<Vault.Entry> time = Comparator.comparingLong(entry -> {
            Times stamp = times.get(entry.id());
            if (stamp == null) return entry.savedAt();
            return sort.byArrival ? stamp.arrived() : stamp.created();
        });
        if (sort.newestFirst) time = time.reversed();
        entries.sort(Comparator.comparing(Vault.Entry::pinned).reversed().thenComparing(time));
    }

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
        return index(assigned) >= 0 ? assigned : defaultColumn().id();
    }

    ClipBoard withEntries(List<Vault.Entry> entries) {
        Map<String, String> assigned = new HashMap<>();
        Map<String, Times> keptTimes = new HashMap<>();
        for (Vault.Entry entry : entries) {
            assigned.put(entry.id(), columnOf(entry.id()));
            keptTimes.put(entry.id(), times.getOrDefault(entry.id(), new Times(entry.savedAt(), entry.savedAt())));
        }
        return new ClipBoard(columns, assigned, defaultColumn().id(), keptTimes);
    }

    ClipBoard move(String clipId, String columnId) {
        Map<String, String> next = new HashMap<>(assignments);
        next.put(clipId, columnId);
        Map<String, Times> updated = new HashMap<>(times);
        Times existing = times.get(clipId);
        if (existing != null && !columnOf(clipId).equals(columnId)) {
            updated.put(clipId, new Times(existing.created(), System.currentTimeMillis()));
        }
        return new ClipBoard(columns, next, defaultId, updated);
    }

    ClipBoard add(String name) throws Vault.Limit {
        if (columns.size() >= MAX_COLUMNS) throw new Vault.Limit("最多可設定 5 個狀態欄。");
        List<Column> next = new ArrayList<>(columns);
        next.add(new Column(UUID.randomUUID().toString(), validateName(name, ""), Sort.CREATED_NEW));
        return new ClipBoard(next, assignments, defaultId, times);
    }

    ClipBoard rename(Column column, String name) throws Vault.Limit {
        List<Column> next = new ArrayList<>(columns);
        next.set(index(column.id()), new Column(column.id(), validateName(name, column.id()), column.sort()));
        return new ClipBoard(next, assignments, defaultId, times);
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
        return reorderTo(index(column.id()), index(column.id()) + direction);
    }

    ClipBoard reorderTo(int from, int to) {
        List<Column> next = new ArrayList<>(columns);
        next.add(to, next.remove(from));
        return new ClipBoard(next, assignments, defaultId, times);
    }

    ClipBoard remove(Column removed, Column replacement) {
        List<Column> next = new ArrayList<>(columns);
        next.remove(removed);
        Map<String, String> moved = new HashMap<>(assignments);
        Map<String, Times> updated = new HashMap<>(times);
        long now = System.currentTimeMillis();
        for (var assignment : moved.entrySet()) {
            if (!assignment.getValue().equals(removed.id())) continue;
            assignment.setValue(replacement.id());
            Times existing = times.get(assignment.getKey());
            if (existing != null) updated.put(assignment.getKey(), new Times(existing.created(), now));
        }
        return new ClipBoard(next, moved, defaultId.equals(removed.id()) ? replacement.id() : defaultId, updated);
    }

    ClipBoard applyManagement(ClipBoard staged) {
        Map<String, Times> stamps = new HashMap<>(times);
        long now = System.currentTimeMillis();
        // A removal is only effective when the user confirms the entire edit.
        for (var assignment : staged.assignments().entrySet()) {
            String id = assignment.getKey();
            Times previous = stamps.get(id);
            if (previous != null && !columnOf(id).equals(assignment.getValue())) {
                stamps.put(id, new Times(previous.created(), now));
            }
        }
        return new ClipBoard(staged.columns(), staged.assignments(), staged.first().id(), stamps);
    }

    JSONObject toJson() throws Exception {
        JSONArray ordered = new JSONArray();
        for (Column column : columns) {
            ordered.put(new JSONObject().put("id", column.id()).put("name", column.name()).put("sort", column.sort().name()));
        }
        JSONObject dates = new JSONObject();
        for (var entry : times.entrySet()) {
            dates.put(entry.getKey(), new JSONObject().put("created", entry.getValue().created())
                    .put("arrived", entry.getValue().arrived()));
        }
        return new JSONObject().put("columns", ordered).put("assignments", new JSONObject(assignments))
                .put("defaultColumn", defaultId).put("times", dates);
    }

    static ClipBoard fromJson(JSONObject json) throws Exception {
        if (json == null) return initial();
        List<Column> ordered = new ArrayList<>();
        JSONArray array = json.getJSONArray("columns");
        if (array.length() == 0 || array.length() > MAX_COLUMNS) throw new Vault.Limit("無法讀取狀態欄。");
        for (int i = 0; i < array.length(); i++) {
            JSONObject column = array.getJSONObject(i);
            ordered.add(new Column(column.getString("id"), column.getString("name"), Sort.stored(column.optString("sort"))));
        }
        JSONObject object = json.getJSONObject("assignments");
        Map<String, String> assigned = new HashMap<>();
        var keys = object.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            assigned.put(key, object.getString(key));
        }
        Map<String, Times> times = new HashMap<>();
        JSONObject dates = json.optJSONObject("times");
        if (dates != null) {
            var ids = dates.keys();
            while (ids.hasNext()) {
                String id = ids.next();
                JSONObject values = dates.getJSONObject(id);
                times.put(id, new Times(values.getLong("created"), values.getLong("arrived")));
            }
        }
        return new ClipBoard(ordered, assigned, json.optString("defaultColumn", ordered.get(0).id()), times);
    }
}
