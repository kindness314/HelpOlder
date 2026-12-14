package cn.helpolder.family;

public final class WechatVoipTest {
    private static final String CALL = "com.tencent.mm.plugin.voip.ui.VideoActivity";
    private static final String CHAT = "com.tencent.mm.ui.chatting.ChattingUI";

    public static void main(String[] args) {
        WechatVoip state = new WechatVoip();
        int first = state.generation();
        if (!state.canCancelDial(first)) throw new AssertionError("unconfirmed dial ignored cancellation");
        if (state.observed() || state.releaseUnreadable(10000)) throw new AssertionError("no call window");
        state.window(CHAT, 10);
        state.window("com.tencent.mm.gallery.VideoActivity", 20);
        if (state.observed()) throw new AssertionError("video player mistaken for VoIP");
        state.window(CALL, 100);
        if (state.canCancelDial(first)) throw new AssertionError("cancellation overrode call window");
        state.window(CALL, 1000);
        if (!state.observed() || state.releaseUnreadable(1599) || !state.releaseUnreadable(1600))
            throw new AssertionError("repeated events delayed handoff or overlay lost its grace period");
        state.reset();
        if (state.canCancelDial(first) || !state.canCancelDial(state.generation()))
            throw new AssertionError("old cancellation affected new launch");
        if (state.observed() || state.releaseUnreadable(20000)) throw new AssertionError("stale previous call");
        state.window(CALL, 3000);
        state.window(CHAT, 3200);
        if (state.canCancelDial(state.generation())) throw new AssertionError("late cancellation after quick call");
        if (!state.observed() || !state.releaseUnreadable(3200)) throw new AssertionError("quick return to chat");
        if (!WechatVoip.isCallWindow("com.tencent.mm.plugin.voip.FixtureVoiceActivity")
                || !WechatVoip.isCallWindow("com.tencent.mm.plugin.multitalk.ui.MultiTalkMainUI")
                || WechatVoip.isCallWindow("") || WechatVoip.isCallWindow(null))
            throw new AssertionError("unexpected call window classification");
        System.out.println("WechatVoipTest passed");
    }
}
