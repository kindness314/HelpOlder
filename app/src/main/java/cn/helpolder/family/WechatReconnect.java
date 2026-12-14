package cn.helpolder.family;

final class WechatReconnect {
    enum Result { WAIT, READY, TIMEOUT, CHANGED, CANCELLED }
    final long deadline;
    private String target;

    private final CallMode mode;

    WechatReconnect(String target, CallMode mode, long now) {
        this.mode = mode;
        this.target = target;
        deadline = now + 2000;
    }

    void cancel() { target = null; }

    Result check(long now, boolean connected, String currentTarget, CallMode currentMode) {
        if (target == null) return Result.CANCELLED;
        Result result;
        if (now >= deadline) result = Result.TIMEOUT;
        else if (mode != currentMode || !target.equals(currentTarget)) result = Result.CHANGED;
        else if (!connected) return Result.WAIT;
        else result = Result.READY;
        cancel();
        return result;
    }
}
