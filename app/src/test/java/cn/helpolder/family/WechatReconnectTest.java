package cn.helpolder.family;

public final class WechatReconnectTest {
    private static void pendingDial() {
        if (WechatPending.screenReady(false, false) || WechatPending.screenReady(true, true)
                || WechatPending.screenReady(false, true) || !WechatPending.screenReady(true, false))
            throw new AssertionError("dialing requires an interactive, unlocked phone");
        WechatPending pending = new WechatPending("contact-a", "妈妈", CallMode.VOICE);
        if (pending.interrupted(true)) throw new AssertionError("launcher blocked WeChat startup");
        pending.enterWechat();
        if (pending.interrupted(false) || !pending.interrupted(true))
            throw new AssertionError("keyboard and switching apps must be distinguished");
        if (pending.affectedBy("contact-b")) throw new AssertionError("unrelated edit interrupted launch");
        if (!pending.affectedBy("contact-a") || !pending.affectedBy(null))
            throw new AssertionError("missed contact edit or store clear");
        if (!pending.changed(null, null) || !pending.changed("爸爸", CallMode.VOICE)
                || !pending.changed("妈妈", CallMode.VIDEO) || !pending.changed("妈妈", CallMode.PHONE)
                || pending.changed("妈妈", CallMode.VOICE))
            throw new AssertionError("wrong cancellation on contact update");
    }

    public static void main(String[] args) {
        pendingDial();
        WechatReconnect wait = new WechatReconnect("妈妈", CallMode.VOICE, 100);
        if (wait.check(101, false, "妈妈", CallMode.VOICE) != WechatReconnect.Result.WAIT
                || wait.check(2099, true, "妈妈", CallMode.VOICE) != WechatReconnect.Result.READY
                || wait.check(2099, true, "妈妈", CallMode.VOICE) != WechatReconnect.Result.CANCELLED)
            throw new AssertionError("reconnect must launch once");
        for (boolean connected : new boolean[]{true, false}) {
            wait = new WechatReconnect("妈妈", CallMode.VOICE, 100);
            if (wait.check(2100, connected, "妈妈", CallMode.VOICE) != WechatReconnect.Result.TIMEOUT
                    || wait.check(2101, true, "妈妈", CallMode.VOICE) != WechatReconnect.Result.CANCELLED)
                throw new AssertionError("late connection launched");
        }
        for (String changed : new String[]{null, "爸爸"}) {
            wait = new WechatReconnect("妈妈", CallMode.VOICE, 100);
            if (wait.check(200, true, changed, CallMode.VOICE) != WechatReconnect.Result.CHANGED
                    || wait.check(201, true, "妈妈", CallMode.VOICE) != WechatReconnect.Result.CANCELLED)
                throw new AssertionError("changed or deleted contact launched");
        }
        wait = new WechatReconnect("妈妈", CallMode.VOICE, 100);
        wait.cancel();
        if (wait.check(101, true, "妈妈", CallMode.VOICE) != WechatReconnect.Result.CANCELLED)
            throw new AssertionError("launch after leaving shortcut");
        wait = new WechatReconnect("妈妈", CallMode.VIDEO, 100);
        if (wait.check(150, true, "妈妈", CallMode.VOICE) != WechatReconnect.Result.CHANGED)
            throw new AssertionError("mode changed while waiting");
        wait = new WechatReconnect("妈妈", CallMode.VIDEO, 100);
        if (wait.check(150, true, "妈妈", CallMode.VIDEO) != WechatReconnect.Result.READY)
            throw new AssertionError("video reconnect lost");
        System.out.println("WechatReconnectTest passed");
    }
}
