package cn.helpolder.family;

/** Only lives from the explicit shortcut launch until the dial action is dispatched. */
final class WechatPending {
    final String id;
    private final String target;
    private final CallMode mode;
    private boolean entered;

    WechatPending(String id, String target, CallMode mode) {
        this.id = id;
        this.target = target;
        this.mode = mode;
    }

    static boolean screenReady(boolean interactive, boolean keyguardLocked) {
        return interactive && !keyguardLocked;
    }

    void enterWechat() { entered = true; }

    boolean interrupted(boolean anotherAppFocused) { return entered && anotherAppFocused; }

    boolean affectedBy(String key) { return key == null || id.equals(key); }

    boolean changed(String currentTarget, CallMode currentMode) {
        return mode != currentMode || !target.equals(currentTarget);
    }
}
