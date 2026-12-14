package cn.helpolder.family;

/** Observing the VoIP screen says nothing about whether the recipient answered. */
final class WechatVoip {
    private long firstWindowAt = -1;
    private boolean returnedToChat;
    private int generation;

    int generation() { return generation; }

    boolean canCancelDial(int launch) { return launch == generation && !observed(); }

    static boolean isCallWindow(String cls) {
        return cls != null && (cls.startsWith("com.tencent.mm.plugin.voip.")
                || cls.contains("VoipActivity") || cls.contains("MultiTalkMainUI"));
    }

    void window(String cls, long now) {
        if (isCallWindow(cls)) {
            if (!observed()) firstWindowAt = now;
        } else if (observed() && ("com.tencent.mm.ui.chatting.ChattingUI".equals(cls)
                || "com.tencent.mm.ui.LauncherUI".equals(cls))) {
            returnedToChat = true;
        }
    }

    boolean observed() { return firstWindowAt >= 0; }

    boolean releaseUnreadable(long now) {
        return observed() && (returnedToChat || now - firstWindowAt >= 1500);
    }

    void reset() {
        generation++;
        firstWindowAt = -1;
        returnedToChat = false;
    }
}
