package cn.helpolder.family;

import java.util.Arrays;
import cn.helpolder.family.WechatMatch.FramePair.Result;
import cn.helpolder.family.WechatMatch.Frame;
import cn.helpolder.family.WechatMatch.Step;

/** Standalone JVM check. No device, WeChat installation or outgoing calls. */
public final class WechatMatchTest {
    private static void expect(int expected, String... rows) {
        int actual = WechatMatch.contactRow("妈妈", Arrays.asList(rows));
        if (actual != expected) throw new AssertionError(Arrays.toString(rows) + " -> " + actual);
    }

    private static void resultStability() {
        WechatMatch.StableResult<String> result = new WechatMatch.StableResult<>();
        java.util.List<String> first = Arrays.asList("妈妈", "微信号：alpha");
        java.util.List<String> other = Arrays.asList("妈妈", "微信号：beta");
        if (result.ready(7, first, 1000) || result.ready(7, first, 1449)
                || result.ready(7, other, 1450) || result.ready(7, other, 1899)
                || !result.ready(7, Arrays.asList("妈妈", "微信号：beta"), 1900))
            throw new AssertionError("replacement inherited the previous contact's timer");
        if (result.ready(8, other, 2000) || result.ready(8, Arrays.asList("妈妈"), 2450))
            throw new AssertionError("changed window or missing subtitle reused timer");
        result.clear();
        if (result.ready(8, Arrays.asList("妈妈"), 3000) || !result.ready(8, Arrays.asList("妈妈"), 3450))
            throw new AssertionError("interrupted results must stabilize again");
        if (result.ready(8, Arrays.asList("妈妈", "昵称：小王"), 3500)
                || result.ready(8, Arrays.asList("妈妈", "昵称：小李"), 3950))
            throw new AssertionError("nickname change ignored");
        result.position("label", "row");
        if (result.ready(8, first, 4000) || result.ready(8, first, 4901)
                || result.ready(8, first, 5350) || !result.ready(8, first, 5351))
            throw new AssertionError("stalled scan inherited an old contact observation");
        result.position("label", "expanded row");
        if (result.ready(8, first, 5601)) throw new AssertionError("moved button kept the old timer");
        result.position("label", "expanded row");
        if (!result.ready(8, first, 6501)) throw new AssertionError("stable button lost its timer");
        result.position("moved label", "expanded row");
        if (result.ready(8, first, 6751)) throw new AssertionError("moved label kept the old timer");
    }

    private static void visualStability() {
        WechatMatch.FramePair pair = new WechatMatch.FramePair();
        if (pair.interrupted(8, false) || !pair.request(7, 1000)
                || !pair.interrupted(8, true) || !pair.interrupted(7, false)
                || pair.interrupted(7, true) || !pair.interrupted(-1, true))
            throw new AssertionError("first capture did not pin its window and page");
        if (pair.confirm(7, 1050, Frame.MATCH) != Result.WAIT || !pair.interrupted(7, false)
                || !pair.interrupted(8, true) || pair.request(8, 1500))
            throw new AssertionError("replacement window inherited confirmation");
        pair = new WechatMatch.FramePair();
        if (!pair.request(7, 1000) || pair.confirm(7, 1450, Frame.MATCH) != Result.WAIT
                || !pair.request(7, 1900) || pair.confirm(7, 2350, Frame.MATCH) != Result.READY
                || pair.interrupted(9, false) || !pair.request(9, 2500)
                || pair.confirm(9, 2700, Frame.MATCH) != Result.WAIT || pair.request(9, 3851))
            throw new AssertionError("frame pair deadline or stage reset");
        pair = new WechatMatch.FramePair();
        if (!pair.request(7, 1000) || pair.confirm(8, 1010, Frame.MATCH) != Result.REJECT)
            throw new AssertionError("window replaced before callback");
        pair = new WechatMatch.FramePair();
        if (!pair.request(7, 1000) || pair.confirm(7, 1200, Frame.MATCH) != Result.WAIT
                || !pair.request(7, 1650) || pair.confirm(7, 2101, Frame.MATCH) != Result.REJECT)
            throw new AssertionError("late final frame accepted");
    }

    private static void searchFrames() {
        WechatMatch.FramePair pair = new WechatMatch.FramePair();
        if (!pair.request(7, 1000) || pair.confirm(7, 1100, Frame.BLANK_SEARCH) != Result.WAIT
                || !pair.interrupted(8, true) || pair.request(8, 1550)
                || !pair.request(7, 1550) || pair.confirm(7, 1700, Frame.CONTACT_GROUPS) != Result.WAIT
                || !pair.request(7, 2150) || pair.confirm(7, 2400, Frame.CONTACT_GROUPS) != Result.READY)
            throw new AssertionError("blank frame must not count as a matching result");
        for (Frame second : new Frame[]{Frame.BLANK_SEARCH, Frame.MISMATCH, Frame.FREQUENT_GROUPS, Frame.CONTACT_HISTORY}) {
            pair = new WechatMatch.FramePair();
            if (!pair.request(7, 1000) || pair.confirm(7, 1100, Frame.CONTACT_GROUPS) != Result.WAIT
                    || !pair.request(7, 1550) || pair.confirm(7, 1600, second) != Result.REJECT)
                throw new AssertionError("unstable search accepted: " + second);
        }
        pair = new WechatMatch.FramePair();
        if (!pair.request(7, 1000) || pair.confirm(7, 1100, Frame.BLANK_SEARCH) != Result.WAIT
                || !pair.request(7, 1550) || pair.confirm(7, 1600, Frame.BLANK_SEARCH) != Result.WAIT
                || pair.request(8, 2050) || !pair.request(7, 2050)
                || pair.confirm(7, 2150, Frame.CONTACT_HISTORY) != Result.WAIT
                || !pair.request(7, 2600) || pair.confirm(7, 2700, Frame.CONTACT_HISTORY) != Result.READY)
            throw new AssertionError("slow search needs two real matches in its original window");
        for (Frame last : new Frame[]{Frame.BLANK_SEARCH, Frame.MISMATCH}) {
            pair = new WechatMatch.FramePair();
            if (!pair.request(7, 1000) || pair.confirm(7, 1100, Frame.BLANK_SEARCH) != Result.WAIT
                    || !pair.request(7, 1550) || pair.confirm(7, 1600, Frame.BLANK_SEARCH) != Result.WAIT
                    || !pair.request(7, 2050) || pair.confirm(7, 2100, last) != Result.REJECT)
                throw new AssertionError("unresolved slow search retried: " + last);
        }
        pair = new WechatMatch.FramePair();
        if (!pair.request(7, 1000) || pair.confirm(7, 1100, Frame.MISMATCH) != Result.REJECT)
            throw new AssertionError("wrong contact retried");
    }

    private static void resumeWechat() {
        if (!WechatMatch.canLeaveSearch("妈妈", "") || !WechatMatch.canLeaveSearch("妈妈", "妈妈")
                || WechatMatch.canLeaveSearch("妈妈", null) || WechatMatch.canLeaveSearch("妈妈", "妈妈同事")
                || WechatMatch.canLeaveSearch("妈妈", " "))
            throw new AssertionError("unreadable or edited search dismissed");
        String chat = "com.tencent.mm.ui.chatting.ChattingUI";
        String search = "com.tencent.mm.plugin.fts.ui.FTSMainUI";
        String home = "com.tencent.mm.ui.LauncherUI";
        if (WechatMatch.entry(chat) != Step.RESUME_CHAT || WechatMatch.entry(search) != Step.RESUME_SEARCH
                || WechatMatch.entry(home) != Step.HOME || WechatMatch.entry("other") != null)
            throw new AssertionError("unexpected shortcut entry");
        Frame same = WechatMatch.chatFrame(WechatMatch.entry(chat), true);
        Frame different = WechatMatch.chatFrame(WechatMatch.entry(chat), false);
        if (!same.requiresBack() || !different.requiresBack() || same == different)
            throw new AssertionError("a resumed chat must return to search even when its title matches");
        if (WechatMatch.chatFrame(Step.CHAT, true) != Frame.MATCH
                || WechatMatch.chatFrame(Step.CHAT, false) != Frame.MISMATCH)
            throw new AssertionError("a contact selected from search still requires a matching chat title");
        WechatMatch.Transition back = WechatMatch.Transition.back(chat, 7, 1000);
        if (back.observe(chat, 7, 1050) != 0 || back.observe(search, 8, 1100) != 750
                || back.ready(7, 1850) || !back.ready(8, 1850) || back.observe(home, 9, 1900) != -1)
            throw new AssertionError("chat return must pin the first destination");
        back = WechatMatch.Transition.back(search, 8, 2000);
        if (back.observe(chat, 9, 2100) != -1 || back.observe(search, 9, 2100) != -1
                || back.observe("other", 10, 2100) != -1 || back.observe(home, 10, 2150) != 700
                || !back.ready(10, 2850) || back.ready(10, 4200))
            throw new AssertionError("search may only return to home within the deadline");
        if (WechatMatch.Transition.back(chat, 7, 1000).observe(home, 9, 1050) != 800)
            throw new AssertionError("direct return to home rejected");
        WechatMatch.FramePair pair = new WechatMatch.FramePair();
        if (!pair.request(7, 1000) || pair.confirm(7, 1100, different) != Result.WAIT
                || !pair.request(7, 1550) || pair.confirm(7, 1600, same) != Result.REJECT)
            throw new AssertionError("different chat inherited confirmation");
    }

    private static void otherPages() {
        String moments = "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI";
        String settings = "com.tencent.mm.plugin.setting.ui.setting_new.MainSettingsUI";
        String profile = "com.tencent.mm.plugin.profile.ui.ContactInfoUI";
        String mini = "com.tencent.mm.plugin.appbrand.ui.AppBrandUI02";
        String favorites = "com.tencent.mm.plugin.fav.ui.FavoriteIndexUI";
        for (String page : new String[]{moments, settings, profile, mini, favorites}) {
            if (WechatMatch.entry(page) != Step.RETURNING
                    || WechatMatch.Transition.back(page, 3, 100).observe(WechatMatch.HOME_PAGE, 4, 200) != 750)
                throw new AssertionError("cannot recover from " + page);
        }
        for (String unsafe : new String[]{"com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI",
                "com.tencent.mm.plugin.voip.ui.VideoActivity", "com.tencent.mm.ui.LoginUI",
                "com.tencent.mm.ui.widget.dialog.MMAlert", mini + "Login", "other"}) {
            if (WechatMatch.entry(unsafe) != null
                    || WechatMatch.Transition.back(moments, 3, 100).observe(unsafe, 4, 200) != -1)
                throw new AssertionError("unsafe return accepted: " + unsafe);
        }
        WechatMatch.Transition nested = WechatMatch.Transition.back(profile, 3, 100);
        if (nested.observe(profile, 3, 150) != 0 || nested.observe(moments, 4, 300) != 650
                || !nested.ready(4, 950) || nested.observe(moments, 5, 1000) != -1)
            throw new AssertionError("nested return lost destination window");
        if (WechatMatch.Transition.back(profile, 3, 100).observe(profile, 4, 300) != -1
                || WechatMatch.Transition.back(profile, 3, 100).observe(WechatMatch.CHAT_PAGE, 4, 300) != 650)
            throw new AssertionError("invalid return to chat or repeated page");
        WechatMatch.ReturnPath path = new WechatMatch.ReturnPath();
        if (!path.leave(profile) || !path.leave(moments) || path.leave(profile) || !path.leave(settings)
                || !path.leave(mini) || path.leave(favorites)) throw new AssertionError("return loop or depth limit");
        if (!path.selectChats() || path.selectChats()) throw new AssertionError("repeated tab switch");
        WechatMatch.FramePair pair = new WechatMatch.FramePair();
        if (!pair.request(1, 0) || pair.confirm(1, 50, Frame.OTHER_TAB) != Result.WAIT
                || !pair.request(1, 500) || pair.confirm(1, 550, Frame.MATCH) != Result.REJECT)
            throw new AssertionError("tab switched while confirming");
    }

    private static void pageTransitions() {
        WechatMatch.Navigation pageFirst = new WechatMatch.Navigation(Step.HOME, 1000);
        if (pageFirst.pageReady(1850) || pageFirst.pageReady(1900) || !pageFirst.completed(3199))
            throw new AssertionError("delayed gesture must wait for both signals");
        WechatMatch.Navigation gestureFirst = new WechatMatch.Navigation(Step.CHAT, 1000);
        if (gestureFirst.completed(1060) || !gestureFirst.pageReady(1850))
            throw new AssertionError("early gesture bypassed page delay");
        WechatMatch.Navigation expired = new WechatMatch.Navigation(Step.PANEL, 1000);
        if (expired.pageReady(1850) || expired.completed(3200))
            throw new AssertionError("late callback extended navigation timeout");
        WechatMatch.Navigation latePage = new WechatMatch.Navigation(Step.RESULTS, 1000);
        if (latePage.completed(1060) || latePage.pageReady(3201))
            throw new AssertionError("late page extended navigation timeout");
        WechatMatch.Transition slow = new WechatMatch.Transition("search", 7, "chat", 1000);
        if (slow.observe("search", 7, 1850) != WechatMatch.Transition.WAIT
                || slow.observe("chat", 8, 2600) != 250
                || slow.observe("chat", 8, 2700) != WechatMatch.Transition.WAIT
                || slow.ready(7, 2850) || slow.ready(8, 2849) || !slow.ready(8, 2850))
            throw new AssertionError("slow chat must settle once in the observed window");
        if (slow.observe("chat", 9, 2800) != WechatMatch.Transition.CANCEL
                || slow.observe("search", 7, 2800) != WechatMatch.Transition.CANCEL)
            throw new AssertionError("replaced page inherited pending action");
        WechatMatch.Transition fast = new WechatMatch.Transition("home", 3, "search", 1000);
        if (fast.observe("search", 4, 1100) != 750 || !fast.ready(4, 1850) || fast.ready(4, 3200))
            throw new AssertionError("fast transition timing or timeout");
        WechatMatch.Transition missing = new WechatMatch.Transition("home", 3, "search", 1000);
        if (missing.ready(3, 1850) || missing.observe("other", 3, 1100) != WechatMatch.Transition.CANCEL
                || missing.observe("home", 5, 1200) != WechatMatch.Transition.CANCEL
                || missing.observe("search", -1, 1300) != WechatMatch.Transition.CANCEL
                || missing.observe("search", 4, 3200) != WechatMatch.Transition.CANCEL)
            throw new AssertionError("unexpected or late page accepted");
        WechatMatch.Transition edge = new WechatMatch.Transition("home", 3, "search", 1000);
        if (missing.observe("search", 4, 2950) != WechatMatch.Transition.CANCEL
                || edge.observe("search", 4, 2949) != 250 || !edge.ready(4, 3199) || edge.ready(4, 3200))
            throw new AssertionError("render delay extended the transition deadline");
    }

    private static void dialingFeedback() {
        if (!Step.HOME.failure(CallMode.VOICE, true).contains("微信首页")
                || !Step.SEARCH.failure(CallMode.VOICE, true).contains("搜索框")
                || !Step.RESULTS.failure(CallMode.VOICE, true).contains("重名")
                || !Step.CHAT.failure(CallMode.VOICE, true).contains("聊天"))
            throw new AssertionError("unreadable home hid the later failure stage");
        for (CallMode mode : new CallMode[]{CallMode.VOICE, CallMode.VIDEO}) {
            if (!Step.PANEL.failure(mode, true).contains("通话入口")
                    || !Step.CHOICE.failure(mode, true).contains(mode.action))
                throw new AssertionError("missing call menu or selected mode guidance");
            String sent = Step.DIALING.failure(mode, true);
            if (!sent.contains("避免重复拨号") || sent.contains("未拨出"))
                throw new AssertionError("uncertain dispatch encouraged a second call");
        }
    }

    private static void searchInput() {
        String name = "妈妈";
        if (!WechatMatch.emptyQuery(null, false) || !WechatMatch.emptyQuery("搜索", true)
                || !WechatMatch.emptyQuery("", false) || WechatMatch.emptyQuery(" ", false)
                || WechatMatch.emptyQuery("爸爸", false) || WechatMatch.emptyQuery(name, false))
            throw new AssertionError("existing search text could be overwritten");
        if (!WechatMatch.sameQuery(name, new StringBuilder(name), false)
                || WechatMatch.sameQuery(name, name, true) || WechatMatch.sameQuery(name, null, false)
                || WechatMatch.sameQuery(name, "妈妈 ", false) || WechatMatch.sameQuery(name, " 妈妈", false)
                || WechatMatch.sameQuery(name, "妈妈同事", false) || WechatMatch.sameQuery(name, "爸爸", false))
            throw new AssertionError("stale results survived an edited search");
        if (!WechatMatch.searchField(100, 300, 150, false) || WechatMatch.searchField(100, 300, 99, false)
                || WechatMatch.searchField(100, 300, 300, false) || WechatMatch.searchField(100, 300, 150, true))
            throw new AssertionError("non-search editor accepted");
    }

    public static void main(String[] args) {
        searchInput();
        dialingFeedback();
        resumeWechat();
        otherPages();
        pageTransitions();
        resultStability();
        visualStability();
        searchFrames();
        if (!CallMode.menuLabel("音视频通话", "") || !CallMode.menuLabel("", "视频或语音通话")
                || CallMode.menuLabel("音视频通话", "视频通话") || CallMode.menuLabel("语音通话", ""))
            throw new AssertionError("mixed menu and direct dial labels");
        if (!CallMode.menuContainer("", "") || !CallMode.menuContainer("", "音视频通话")
                || CallMode.menuLabel("", "") || CallMode.menuContainer("取消", "")
                || CallMode.menuContainer("音视频通话", "语音通话")
                || CallMode.menuContainer("视频通话", "") || CallMode.menuContainer("", "拍摄"))
            throw new AssertionError("unsafe shared menu target");
        if (CallMode.fromFlags(false, false) != CallMode.PHONE || CallMode.fromFlags(true, false) != CallMode.VOICE
                || CallMode.fromFlags(true, true) != CallMode.VIDEO) throw new AssertionError("contact mode lost");
        if (!CallMode.VIDEO.acceptsLabel("视频通话", "") || !CallMode.VIDEO.acceptsLabel("", "视频通话")
                || CallMode.VIDEO.acceptsLabel("语音通话", "视频通话") || CallMode.VIDEO.acceptsLabel("语音通话", "")
                || CallMode.VIDEO.acceptsLabel("音视频通话", "") || CallMode.VIDEO.acceptsContainer("取消", "")
                || CallMode.VOICE.acceptsLabel("视频通话", "")) throw new AssertionError("voice/video confusion");
        expect(1, "联系人", "妈妈", "群聊", "妈妈交流群");
        expect(1, "联系人", "妈妈", "最常使用", "妈妈");
        expect(1, "联系人", "妈妈", "搜一搜", "妈妈");
        expect(1, "联系人", "妈妈", "视频号", "妈妈的日常");
        expect(-1, "联系人", "妈妈", "妈妈");
        expect(-1, "群聊", "妈妈");
        expect(-1, "联系人", "妈妈", "查看更多联系人");
        expect(-1, "联系人", "妈妈的朋友");
        expect(-1, "联系人", "妈妈", "群聊", "妈妈", "联系人", "妈妈");
        expect(-1, "联系人", "妈妈", "");

        if (!"妈妈".equals(WechatMatch.extractPrimaryLabel(Arrays.asList("妈妈", "昵称: 王阿姨")))) {
            throw new AssertionError("should ignore nickname subtitle");
        }
        if (!"妈妈".equals(WechatMatch.extractPrimaryLabel(Arrays.asList("妈妈", "微信号：wxid_123")))) {
            throw new AssertionError("should ignore wechat id subtitle");
        }
        if (!"".equals(WechatMatch.extractPrimaryLabel(Arrays.asList("妈妈", "爸爸")))) {
            throw new AssertionError("should reject two primary labels in one row");
        }
        if (!CallMode.VOICE.acceptsLabel("语音通话", "") || !CallMode.VOICE.acceptsLabel("", "音频通话")
                || !CallMode.VOICE.acceptsLabel("语音通话", "音频通话"))
            throw new AssertionError("valid voice control rejected");
        if (CallMode.VOICE.acceptsLabel("", "") || CallMode.VOICE.acceptsLabel("语音通话", "视频通话")
                || CallMode.VOICE.acceptsLabel("取消", "语音通话") || CallMode.VOICE.acceptsLabel("语音通话记录", "")
                || CallMode.VOICE.acceptsLabel("音视频通话", "音频通话"))
            throw new AssertionError("ambiguous voice control accepted");
        if (!CallMode.VOICE.acceptsContainer("", "") || !CallMode.VOICE.acceptsContainer("", "语音通话")
                || CallMode.VOICE.acceptsContainer("视频通话", "") || CallMode.VOICE.acceptsContainer("", "取消"))
            throw new AssertionError("voice parent mismatch");
        System.out.println("WechatMatchTest passed");
    }
}
