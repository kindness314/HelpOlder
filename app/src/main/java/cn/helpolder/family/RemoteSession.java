package cn.helpolder.family;

// The service holds this object's monitor together with the session secret.
final class RemoteSession {
    private static final long IDLE_MS = 15000;
    private String pending, host, approved, cancelled;
    private long pendingUntil, idleUntil;

    boolean request(String client, String address, long now) {
        if (approved != null || client.equals(cancelled)) return false;
        if (pending == null || now >= pendingUntil) {
            pending = client;
            host = address;
            pendingUntil = now + 45000;
        }
        return client.equals(pending);
    }

    String label(long now) {
        return pending == null || now >= pendingUntil ? "" : host + " · " + pending.substring(0, 8);
    }

    boolean cancel(String client) {
        // A final pairing poll may arrive after the browser's stop notification.
        if (approved != null || (pending != null && !client.equals(pending))) return false;
        cancelled = client;
        if (pending == null) return false;
        pending = host = null;
        return true;
    }

    boolean approve(String label, long now) {
        if (label.isEmpty() || !label(now).equals(label)) return false;
        approved = pending;
        pending = host = null;
        idleUntil = now + IDLE_MS;
        return true;
    }

    boolean paired() { return approved != null; }
    boolean authorized(String client) { return client.equals(approved); }
    long remaining(long now) { return idleUntil - now; }

    boolean poll(String client, long now) {
        if (!authorized(client) || remaining(now) <= 0) return false;
        idleUntil = now + IDLE_MS;
        return true;
    }

    void clear() { pending = host = approved = cancelled = null; }

    static boolean fresh(int current, int requested, long captured, long now) {
        return requested == current && recent(captured, now);
    }

    static boolean recent(long captured, long now) {
        return now - captured < 3000;
    }
}
