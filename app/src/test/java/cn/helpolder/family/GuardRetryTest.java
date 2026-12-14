package cn.helpolder.family;

public final class GuardRetryTest {
    public static void main(String[] args) {
        GuardRetry guard = new GuardRetry();
        if (guard.update(true, true) != 0 || guard.beginRetry())
            throw new AssertionError("healthy guard scheduled work");
        if (guard.update(false, true) != 1000 || guard.update(false, true) != 0)
            throw new AssertionError("duplicate startup failures must share one timer");
        if (!guard.beginRetry() || guard.beginRetry() || guard.update(true, false) != 4000)
            throw new AssertionError("partial recovery lost remaining retry");
        if (!guard.beginRetry() || guard.update(false, false) != 0 || guard.beginRetry())
            throw new AssertionError("persistent failure caused unbounded retries");
        guard.attached(1000);
        guard.detached(60999);
        if (guard.update(true, false) != 0 || guard.beginRetry())
            throw new AssertionError("repeated short attachments bypassed retry limit");
        guard.attached(70000);
        guard.detached(130000);
        if (guard.update(true, false) != 1000 || !guard.beginRetry())
            throw new AssertionError("stable attachment did not restore recovery budget");
        guard.attached(131000);
        guard.detached(131500);
        if (guard.update(true, false) != 4000 || guard.update(true, false) != 0)
            throw new AssertionError("repeated detach lost backoff or queued twice");
        guard.reset();
        if (guard.update(true, false) != 1000 || guard.update(true, true) != 0 || guard.beginRetry())
            throw new AssertionError("manual recovery left a pending retry");
        guard.reset();
        guard.update(false, false);
        guard.reset();
        if (guard.beginRetry() || guard.update(false, false) != 1000)
            throw new AssertionError("unbind did not cancel and reset the retry budget");
        System.out.println("GuardRetryTest passed");
    }
}
