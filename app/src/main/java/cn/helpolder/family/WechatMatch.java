package cn.helpolder.family;

import java.util.List;

final class WechatMatch {
    private WechatMatch() {}

    static boolean searchField(int top, int bottom, int centerY, boolean password) {
        return !password && centerY >= top && centerY < bottom;
    }

    static boolean emptyQuery(CharSequence text, boolean hint) {
        return hint || text == null || text.length() == 0;
    }

    static boolean sameQuery(String name, CharSequence text, boolean hint) {
        return !hint && text != null && name.contentEquals(text);
    }

    static boolean canLeaveSearch(String name, CharSequence text) {
        return text != null && (text.length() == 0 || name.contentEquals(text));
    }

    static final String HOME_PAGE = "com.tencent.mm.ui.LauncherUI";
    static final String SEARCH_PAGE = "com.tencent.mm.plugin.fts.ui.FTSMainUI";
    static final String CHAT_PAGE = "com.tencent.mm.ui.chatting.ChattingUI";

    static Step entry(String page) {
        if (HOME_PAGE.equals(page)) return Step.HOME;
        if (SEARCH_PAGE.equals(page)) return Step.RESUME_SEARCH;
        if (CHAT_PAGE.equals(page)) return Step.RESUME_CHAT;
        if (page == null) return null;
        switch (page) {
            case "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI":
            case "com.tencent.mm.plugin.sns.ui.SnsUserUI":
            case "com.tencent.mm.plugin.setting.ui.setting_new.MainSettingsUI":
            case "com.tencent.mm.plugin.setting.ui.setting_new.CommonSettingsUI":
            case "com.tencent.mm.plugin.setting.ui.setting.SettingsAboutMicroMsgUI":
            case "com.tencent.mm.plugin.fav.ui.FavoriteIndexUI":
            case "com.tencent.mm.plugin.profile.ui.ContactInfoUI":
            case "com.tencent.mm.chatroom.ui.ChatroomInfoUI":
            case "com.tencent.mm.ui.SingleChatInfoUI":
            case "com.tencent.mm.ui.chatting.gallery.ImageGalleryUI":
            case "com.tencent.mm.plugin.brandservice.ui.BrandServiceIndexUI":
            case "com.tencent.mm.plugin.finder.ui.FinderHomeUI":
            case "com.tencent.mm.plugin.subapp.ui.pluginapp.AddMoreFriendsUI":
            case "com.tencent.mm.ui.contact.AddressUI":
            case "com.tencent.mm.plugin.appbrand.ui.AppBrandUI":
            case "com.tencent.mm.plugin.appbrand.ui.AppBrandUI00":
            case "com.tencent.mm.plugin.appbrand.ui.AppBrandUI01":
            case "com.tencent.mm.plugin.appbrand.ui.AppBrandUI02":
            case "com.tencent.mm.plugin.appbrand.ui.AppBrandUI03":
            case "com.tencent.mm.plugin.appbrand.ui.AppBrandUI04":
            case "com.tencent.mm.plugin.appbrand.ui.AppBrandUI1":
            case "com.tencent.mm.plugin.appbrand.ui.AppBrandUI2":
            case "com.tencent.mm.plugin.appbrand.ui.AppBrandUI3":
            case "com.tencent.mm.plugin.appbrand.ui.AppBrandUI4": return Step.RETURNING;
            default: return null;
        }
    }

    static final class ReturnPath {
        private final String[] pages = new String[4];
        private int count;
        private boolean selected;

        boolean leave(String page) {
            if (count == pages.length || entry(page) == null || HOME_PAGE.equals(page)) return false;
            for (int i = 0; i < count; i++) if (pages[i].equals(page)) return false;
            pages[count++] = page;
            return true;
        }

        boolean selectChats() {
            if (selected) return false;
            selected = true;
            return true;
        }
    }

    enum Step {
        IDLE, HOME, RETURNING, RESUME_CHAT, RESUME_SEARCH, SEARCH, RESULTS, CHAT, PANEL, CHOICE, DIALING, CALL;

        String failure(CallMode mode, boolean unreadableHome) {
            switch (this) {
                case HOME: return unreadableHome ? "未能识别微信首页，未拨出。请在微信中手动拨打。"
                        : "未能打开微信搜索。请回到有“通讯录”的微信首页再试。";
                case RETURNING:
                case RESUME_CHAT:
                case RESUME_SEARCH: return "未能从当前页面继续拨号，请回到微信首页再试。";
                case SEARCH: return "未能在微信搜索框输入备注，请手动搜索。";
                case RESULTS: return "未能选中唯一联系人，请核对微信备注是否一致、有无重名。";
                case CHAT: return "未能确认聊天对象或打开更多功能，请核对聊天页。";
                case PANEL: return "未能确认通话入口。请在聊天页手动选择“" + mode.action + "”。";
                case CHOICE: return "未能确认“" + mode.action + "”选项，请在微信中手动选择。";
                default: return "请查看微信是否已拨出，避免重复拨号。";
            }
        }
    }

    static final class Navigation {
        final Step source;
        private final long expires;
        private boolean completed, pageReady;

        Navigation(Step source, long started) {
            this.source = source;
            expires = started + Transition.TIMEOUT_MS;
        }

        boolean completed(long now) {
            completed = true;
            return pageReady && now < expires;
        }

        boolean pageReady(long now) {
            pageReady = true;
            return completed && now < expires;
        }
    }

    /** One navigation gesture, followed by at most one inspection of its destination. */
    static final class Transition {
        static final long CANCEL = -1, WAIT = 0, TIMEOUT_MS = 2200;
        private final String source;
        private String destination;
        private final int sourceWindow;
        private final long started;
        private int targetWindow = -1;
        private long readyAt;

        Transition(String source, int sourceWindow, String destination, long started) {
            this.source = source;
            this.sourceWindow = sourceWindow;
            this.destination = destination;
            this.started = started;
        }

        static Transition back(String source, int window, long now) {
            return new Transition(source, window, null, now);
        }

        long observe(String page, int window, long now) {
            if (window < 0 || now - started >= TIMEOUT_MS) return CANCEL;
            if (targetWindow >= 0) return window == targetWindow && destination.equals(page) ? WAIT : CANCEL;
            if (source.equals(page) && sourceWindow == window) return WAIT;
            if (destination == null) {
                if (source.equals(page) || entry(page) == null) return CANCEL;
                if (entry(source) != Step.RETURNING && !HOME_PAGE.equals(page)
                        && !(CHAT_PAGE.equals(source) && SEARCH_PAGE.equals(page))) return CANCEL;
                destination = page;
            } else if (!destination.equals(page)) return CANCEL;
            // Keep the original animation delay and give a late page time to render.
            readyAt = Math.max(started + 850, now + 250);
            if (readyAt - started >= TIMEOUT_MS) return CANCEL;
            targetWindow = window;
            return readyAt - now;
        }

        boolean ready(int window, long now) {
            return targetWindow >= 0 && window == targetWindow && now >= readyAt && now - started < TIMEOUT_MS;
        }
    }

    enum Frame {
        MISMATCH, BLANK_SEARCH, MATCH, SAME_CHAT, OTHER_CHAT, OTHER_TAB,
        CONTACT_GROUPS, CONTACT_HISTORY, FREQUENT_GROUPS, FREQUENT_HISTORY;

        boolean requiresBack() { return this == SAME_CHAT || this == OTHER_CHAT; }
    }

    static Frame chatFrame(Step stage, boolean sameTitle) {
        // Preserve the title check across both frames, but never dial a resumed conversation.
        if (stage == Step.RESUME_CHAT) return sameTitle ? Frame.SAME_CHAT : Frame.OTHER_CHAT;
        return stage == Step.CHAT && sameTitle ? Frame.MATCH : Frame.MISMATCH;
    }

    static final class FramePair {
        static final int DELAY_MS = 450;
        private static final int FRAME_MS = 450;
        private int firstWindow = -1;
        private long started, requested = -1;
        private Frame first;
        private int blankFrames;

        boolean interrupted(int window, boolean samePage) {
            return firstWindow >= 0 && (window != firstWindow || !samePage);
        }

        boolean request(int window, long now) {
            if (window < 0 || requested >= 0) return false;
            if (firstWindow < 0) {
                firstWindow = window;
                started = now;
            } else if (window != firstWindow || now - started > 2 * FRAME_MS + DELAY_MS) return false;
            if (blankFrames > 0) started = now;
            requested = now;
            return true;
        }

        boolean repeats(Frame frame) {
            return first != null && first == frame;
        }

        enum Result { REJECT, WAIT, READY }

        Result confirm(int window, long now, Frame frame) {
            if (frame == Frame.MISMATCH || requested < 0 || window != firstWindow || now - requested > FRAME_MS
                    || now - started > 2 * FRAME_MS + DELAY_MS) return Result.REJECT;
            requested = -1;
            if (frame == Frame.BLANK_SEARCH) {
                if (first != null || blankFrames >= 2) return Result.REJECT;
                blankFrames++;
                return Result.WAIT;
            }
            if (first == null) {
                blankFrames = 0;
                first = frame;
                return Result.WAIT;
            }
            if (!repeats(frame)) return Result.REJECT;
            first = null;
            firstWindow = -1;
            return Result.READY;
        }
    }

    static final class StableResult<Bounds> {
        private static final long STABLE_MS = 450;
        private List<String> row;
        private Bounds label, target;
        private int window;
        private long since, lastScan;

        void position(Bounds currentLabel, Bounds currentTarget) {
            if (!currentLabel.equals(label) || !currentTarget.equals(target)) {
                clear();
                label = currentLabel;
                target = currentTarget;
            }
        }

        void clear() { row = null; }

        // Each scan owns a fresh row list. Never retain accessibility nodes between scans.
        boolean ready(int currentWindow, List<String> current, long now) {
            boolean stale = now - lastScan > 2 * STABLE_MS;
            lastScan = now;
            if (stale || window != currentWindow || !current.equals(row)) {
                window = currentWindow;
                row = current;
                since = now;
                return false;
            }
            return now - since >= STABLE_MS;
        }
    }

    static boolean isSectionTerminator(String label) {
        return "群聊".equals(label) || "聊天记录".equals(label)
                || "公众号".equals(label) || "小程序".equals(label)
                || "最常使用".equals(label) || "功能".equals(label)
                || "搜一搜".equals(label) || "朋友圈".equals(label)
                || "视频号".equals(label) || "服务".equals(label)
                || "收藏".equals(label) || "企业微信联系人".equals(label);
    }

    /** 识别微信联系人搜索行中的副标题（如“昵称: xxx”“微信号: xxx”），不因副标题丢弃整行。 */
    static boolean isContactSubtitle(String text) {
        if (text == null || text.isEmpty()) return false;
        return text.startsWith("昵称:") || text.startsWith("昵称：")
                || text.startsWith("微信号:") || text.startsWith("微信号：")
                || text.startsWith("包含:") || text.startsWith("包含：")
                || text.startsWith("手机号:") || text.startsWith("手机号：")
                || text.startsWith("标签:") || text.startsWith("标签：")
                || text.startsWith("描述:") || text.startsWith("描述：")
                || text.startsWith("来自:") || text.startsWith("来自：");
    }

    /** 根据搜索行内的文本序列提取主联系人名（过滤副标题，多主标题则返回空串防误匹配）。 */
    static String extractPrimaryLabel(List<String> rowTexts) {
        String primary = "";
        for (String raw : rowTexts) {
            if (raw == null) continue;
            String text = raw.trim();
            if (text.isEmpty() || isContactSubtitle(text)) continue;
            if (!primary.isEmpty()) return "";
            primary = text;
        }
        return primary;
    }

    // Inputs are top-level result rows. Only non-actionable headings are supplied
    // as section names. Ambiguous lists (duplicate matches or "查看更多联系人") are rejected.
    static int contactRow(String remark, List<String> rows) {
        boolean contacts = false;
        boolean seenContacts = false;
        int result = -1;
        for (int i = 0; i < rows.size(); i++) {
            String label = rows.get(i);
            if ("联系人".equals(label)) {
                if (seenContacts) return -1;
                seenContacts = contacts = true;
            } else if (isSectionTerminator(label)) {
                contacts = false;
            } else if (contacts) {
                if (!remark.equals(label) || result >= 0) return -1;
                result = i;
            }
        }
        return result;
    }
}
