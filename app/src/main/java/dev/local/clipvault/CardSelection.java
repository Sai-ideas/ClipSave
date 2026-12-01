package dev.local.clipvault;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

final class CardSelection {
    private final Set<String> ids = new LinkedHashSet<>();
    private boolean active;

    boolean active() { return active; }

    void toggle(String id) {
        active = true;
        if (!ids.add(id)) ids.remove(id);
    }

    boolean contains(String id) { return ids.contains(id); }

    int count(Collection<String> members) {
        int count = 0;
        for (String id : members) if (ids.contains(id)) count++;
        return count;
    }

    void toggleGroup(Collection<String> members) {
        active = true;
        if (ids.containsAll(members)) ids.removeAll(members);
        else ids.addAll(members);
    }

    Set<String> snapshot() { return new LinkedHashSet<>(ids); }

    void selectAll(Collection<String> relevant) { ids.addAll(relevant); }

    void retain(Collection<String> relevant) { ids.retainAll(relevant); }

    void clear() { ids.clear(); }

    void exit() {
        clear();
        active = false;
    }

    int size() { return ids.size(); }
}
