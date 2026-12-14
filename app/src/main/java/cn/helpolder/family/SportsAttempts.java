package cn.helpolder.family;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

/** Worker-owned records for preventing repeated clicks on the same ad control. */
final class SportsAttempts<T> {
    private final Map<T, Long> attempts = new HashMap<>();
    private final ToIntFunction<T> windowId;
    private final Consumer<T> release;

    SportsAttempts(ToIntFunction<T> windowId, Consumer<T> release) {
        this.windowId = windowId;
        this.release = release;
    }

    boolean full() { return attempts.size() >= 128; }
    boolean contains(T node) { return attempts.containsKey(node); }
    void add(T node, long at) { attempts.put(node, at); }

    static boolean validRemoval(int window, long removedAt, long now) {
        return window >= 0 && removedAt > 0 && removedAt <= now;
    }

    void removed(int window, long removedAt) {
        // A delayed removal can predate a new use of the same window ID.
        Iterator<Map.Entry<T, Long>> it = attempts.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<T, Long> entry = it.next();
            T node = entry.getKey();
            if (entry.getValue() < removedAt && windowId.applyAsInt(node) == window) {
                it.remove();
                release.accept(node);
            }
        }
    }

    void clear() {
        for (T node : attempts.keySet()) release.accept(node);
        attempts.clear();
    }
}
