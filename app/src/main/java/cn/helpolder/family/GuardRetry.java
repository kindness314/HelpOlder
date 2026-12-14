package cn.helpolder.family;

/** Main-thread retry budget for one accessibility binding. */
final class GuardRetry {
    private static final int[] DELAYS_MS = {1000, 4000};
    private int attempts;
    private boolean pending;
    private long attachedAt = -1;

    void attached(long now) { attachedAt = now; }

    void detached(long now) {
        // A short-lived replacement must not restart a failing attach loop.
        if (attachedAt >= 0 && now - attachedAt >= 60_000) attempts = 0;
        attachedAt = -1;
    }

    int update(boolean foreground, boolean anchor) {
        if (foreground && anchor) {
            pending = false;
            return 0;
        }
        if (pending || attempts == DELAYS_MS.length) return 0;
        pending = true;
        return DELAYS_MS[attempts];
    }

    boolean beginRetry() {
        if (!pending) return false;
        pending = false;
        attempts++;
        return true;
    }

    void reset() {
        attachedAt = -1;
        attempts = 0;
        pending = false;
    }
}
