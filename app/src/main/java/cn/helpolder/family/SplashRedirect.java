package cn.helpolder.family;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class SplashRedirect {
    static final long SOURCE_MS = 5000, RETURN_MS = 2200;
    static final long AUTO_SETTLE_MS = 250;
    static final long SPLASH_GRACE_MS = 8000;
    static final int MAX_CHAIN_RETURNS = 3;
    private static final long AUTO_ACTION_MS = 3500;
    private static final long MAX_SOURCE_MS = 10000;
    private static final long HIGH_RISK_SOURCE_MS = 600_000L;
    private static final long RETURN_COOLDOWN_MS = 4000;

    private static final String TAOBAO = "com.taobao.taobao";
    private static final Set<String> REDIRECT_TARGETS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            TAOBAO,
            "com.tmall.wireless",         // 天猫
            "com.jingdong.app.mall",      // 京东
            "com.xunmeng.pinduoduo",      // 拼多多
            "com.sankuai.meituan",        // 美团
            "com.taobao.idlefish",        // 闲鱼
            "com.achievo.vipshop",        // 唯品会
            "com.shizhuang.duapp",        // 得物
            "me.ele",                     // 饿了么
            "com.taobao.litetao",         // 淘特
            "com.miui.hybrid",            // 小米快应用
            "com.xiaomi.gamecenter"       // 小米游戏中心
    )));

    /** 仅针对运动世界等全程高危广告源，额外拦截的常见导流/下载/浏览器落地目标。 */
    private static final Set<String> EXTRA_AD_TARGETS_FOR_HIGH_RISK_SOURCE = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "com.xingin.xhs",             // 小红书
            "com.ss.android.ugc.aweme",   // 抖音
            "com.smile.gifmaker",         // 快手
            "com.baidu.searchbox",        // 百度
            "com.quark.browser",          // 夸克
            "com.dragon.read",            // 番茄小说
            "com.kmxs.reader",            // 七猫
            "ctrip.android.view",         // 携程
            "com.wuba",                   // 58同城
            "com.tencent.mtt",            // QQ浏览器
            "com.android.browser",        // 小米浏览器
            "com.mi.globalbrowser"        // 小米国际浏览器
    )));

    private enum Phase { IDLE, SOURCE, PENDING, RETURNING }
    private Phase phase = Phase.IDLE;
    private String automaticSource;
    private long automaticUntil;
    private int chainReturns;
    private String source, target;
    private final Set<String> unwantedTargets = new HashSet<>();
    private int sourceWindow, targetWindow;
    private static final String XIAOMI_AD = "com.miui.systemAdSolution";
    private static final long BRIDGE_MS = 750;
    private long bridgeUntil;

    boolean startAdBridge(String app, CharSequence activity, long at, long now) {
        if (activity == null || !SplashRules.SPORTS.equals(source) || !hasActiveSource(now)
                || quickAppUntil != 0 || at < observedAt || at - observedAt > SOURCE_MS
                || now < at || now - at >= BRIDGE_MS || now <= bridgeUntil) return false;
        if (!(SplashRules.SPORTS.equals(app) && "com.yfanads.android.adx.core.TransparentActivity".contentEquals(activity))
                && !(XIAOMI_AD.equals(app) && "com.miui.app.deeplink.DeepLinkActivity".contentEquals(activity))) return false;
        bridgeUntil = at + BRIDGE_MS;
        deadline = Math.min(deadline, bridgeUntil);
        return true;
    }

    boolean onAdBridge(String app, CharSequence activity, long now) {
        return XIAOMI_AD.equals(app) && bridgeUntil != 0 && now <= bridgeUntil && hasActiveSource(now)
                && (isTransientClass(activity) || "com.miui.app.deeplink.DeepLinkActivity".contentEquals(activity));
    }

    boolean bridgeLanding(String app, int window, long now) {
        return TAOBAO.equals(app) && bridgeUntil != 0 && now <= bridgeUntil && hasActiveSource(now)
                && foreground(app, window, now, true);
    }

    boolean bridgeInProgress(long now) {
        return bridgeUntil != 0 && ((hasActiveSource(now) && now <= bridgeUntil) || (pending() && TAOBAO.equals(target)));
    }

    private static final long QUICK_APP_MS = 750;

    // The store can finish before its root becomes readable. Keep only short-lived
    // evidence for the exact framework dialog, separate from ordinary app returns.
    static final class Notice {
        private long sportsAt, transitAt, entered, modalAt;
        private int modalWindow = -1;

        void clear() {
            sportsAt = transitAt = entered = modalAt = 0;
            modalWindow = -1;
        }

        void enter(long now) {
            clear();
            entered = now;
        }

        boolean modal(int window, long now) {
            if (window < 0 || entered == 0 || now < entered || now - entered >= SplashRules.STARTUP_WINDOW_MS) return false;
            modalWindow = window;
            modalAt = now;
            return true;
        }

        boolean sameModal(int window, long at, long now) {
            return window >= 0 && window == modalWindow && at == modalAt && now >= at && now - at <= QUICK_APP_MS;
        }

        void sports(long at) {
            if (at > sportsAt && (transitAt == 0 || at > transitAt + QUICK_APP_MS)) {
                sportsAt = at;
                transitAt = 0;
            }
        }

        void transit(String app, CharSequence activity, long at) {
            if (sportsAt > 0 && at >= sportsAt && at - sportsAt <= SOURCE_MS && transitAt == 0
                    && SportsMarket.PACKAGE.equals(app) && activity != null
                    && (SportsMarket.JOIN.contentEquals(activity) || "com.xiaomi.market.ui.LiteWebActivity".contentEquals(activity)))
                transitAt = at;
        }

        boolean prompt(long at, long now, int storeWindow) {
            if (sportsAt == 0 || at < sportsAt || now < at || now - at > QUICK_APP_MS) return false;
            return transitAt != 0 ? at >= transitAt && now - transitAt <= QUICK_APP_MS
                    : storeWindow >= 0 && at - sportsAt <= SOURCE_MS;
        }
    }
    private long firstObservedAt, observedAt, deadline, landedAt, quickAppUntil, chainUntil;

    // HyperOS may briefly resume LiteWebActivity between the dispatcher and the final quick app.
    boolean waitForQuickApp(String app, CharSequence activity, long now) {
        if (!SportsMarket.PACKAGE.equals(app) || !SplashRules.SPORTS.equals(source)
                || now < observedAt || now > deadline || now - observedAt > SOURCE_MS) return false;
        if (quickAppUntil != 0 && now > quickAppUntil) return false;
        if (isTransientClass(activity)) {
            if (quickAppUntil == 0) return false;
        } else if (!"com.xiaomi.market.ui.LiteWebActivity".contentEquals(activity)) return false;
        if (phase == Phase.PENDING && !SportsMarket.PACKAGE.equals(target) && !"com.miui.hybrid".equals(target)) return false;
        if (phase != Phase.PENDING && phase != Phase.SOURCE) return false;
        bridgeUntil = 0;
        if (quickAppUntil == 0) quickAppUntil = now + QUICK_APP_MS;
        phase = Phase.SOURCE;
        target = null;
        deadline = Math.min(deadline, quickAppUntil);
        return true;
    }

    boolean marketEvent(String app, CharSequence activity, long at, long now) {
        return now >= at && at > 0 && now - at < QUICK_APP_MS && !isTransientClass(activity)
                && waitForQuickApp(app, activity, at);
    }

    boolean awaitingQuickApp(long now) {
        return quickAppUntil != 0 && SplashRules.SPORTS.equals(source) && hasActiveSource(now);
    }

    boolean suspendedPrompt(CharSequence activity, long eventAt, long now) {
        return awaitingQuickApp(now) && eventAt >= quickAppUntil - QUICK_APP_MS
                && SplashRules.freshEvent(eventAt, now) && activity != null
                && "com.android.internal.app.SuspendedAppActivity".contentEquals(activity);
    }

    static boolean frameworkNotice(String title, String message, String action) {
        return "应用无法使用".equals(title) && "快应用服务框架目前无法使用。该应用是由Shell所管理。".equals(message)
                && "确定".equals(action);
    }

    static boolean shopping(String app) {
        return app != null && REDIRECT_TARGETS.contains(app);
    }

    static boolean isTransientClass(CharSequence activity) {
        if (activity == null || activity.length() == 0) return true;
        String name = activity.toString();
        return name.startsWith("android.widget.") || name.startsWith("android.view.")
                || name.startsWith("androidx.");
    }

    static boolean isMarketLanding(String app, CharSequence activity) {
        if (!SportsMarket.PACKAGE.equals(app) || isTransientClass(activity)) return false;
        String name = activity.toString();
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.contains("markettab") || lower.contains("homeactivity") || lower.contains("mainactivity")) {
            return false;
        }
        return SportsMarket.JOIN.contentEquals(activity)
                || SportsMarket.SEARCH.contentEquals(activity)
                || lower.contains("detail") || lower.contains("join") || lower.contains("search");
    }

    static boolean isPackageInstaller(String app) {
        return "com.miui.packageinstaller".equals(app)
                || "com.android.packageinstaller".equals(app)
                || "com.google.android.packageinstaller".equals(app);
    }

    static boolean isRedirectTarget(String app, CharSequence activity) {
        return shopping(app) || isMarketLanding(app, activity) || isPackageInstaller(app);
    }

    static boolean isRedirectTargetForSource(String sourceApp, String targetApp, CharSequence activity) {
        if (isRedirectTarget(targetApp, activity)) return true;
        return SplashRules.isAlwaysAdRisk(sourceApp) && targetApp != null
                && EXTRA_AD_TARGETS_FOR_HIGH_RISK_SOURCE.contains(targetApp);
    }

    void source(String app, int window, long now, boolean evidence) {
        if (phase == Phase.RETURNING) return;
        if (automaticSource != null && now > automaticUntil) {
            automaticSource = null;
            chainReturns = 0;
        }
        if (!evidence || window < 0 || !SplashRules.supports(app) || returnLimitReached(app, now)) {
            cancel();
            return;
        }
        if (app.equals(source) && awaitingQuickApp(now)) return;
        chainUntil = 0;
        quickAppUntil = 0;
        if (phase != Phase.SOURCE || !app.equals(source) || now > bridgeUntil) bridgeUntil = 0;
        if (phase != Phase.SOURCE || !app.equals(source) || sourceWindow != window) firstObservedAt = now;
        else if (now < observedAt) { cancel(); return; }
        source = app;
        sourceWindow = window;
        phase = Phase.SOURCE;
        observedAt = now;
        deadline = SplashRules.isAlwaysAdRisk(app)
                ? now + HIGH_RISK_SOURCE_MS
                : Math.min(now + SOURCE_MS, firstObservedAt + MAX_SOURCE_MS);
    }

    boolean foreground(String app, int window, long now, boolean direct) {
        return foreground(app, null, window, now, direct);
    }

    boolean foreground(String app, CharSequence activity, int window, long now, boolean direct) {
        if (direct && onAdBridge(app, activity, now)) return false;
        if (phase == Phase.SOURCE && direct && now >= observedAt && now <= deadline
                && window >= 0 && window != sourceWindow && !app.equals(source)) {
            if (SportsMarket.PACKAGE.equals(app) && isTransientClass(activity)) {
                return false;
            }
            if ((quickAppUntil == 0 || "com.miui.hybrid".equals(app)) && isRedirectTargetForSource(source, app, activity)) {
                if (chainUntil == 0) chainUntil = now + AUTO_ACTION_MS;
                return stageTarget(app, window, now);
            }
        }
        cancel();
        return false;
    }

    /**
     * 多层链式跳转接力：处于 PENDING 或 RETURNING 时若前一个广告目标又拉起了第二个广告目标
     * （例如 运动世界 -> 小米应用商店/快应用 -> 淘宝），保留最初 source 并接力拦截新目标。
     */
    boolean chainTarget(String app, CharSequence activity, int window, long now) {
        if ((phase != Phase.PENDING && phase != Phase.RETURNING) || source == null || app == null
                || window < 0 || app.equals(source) || app.equals(target) || now > deadline) {
            return false;
        }
        if (SportsMarket.PACKAGE.equals(app) && isTransientClass(activity)) {
            return false;
        }
        if (!isRedirectTargetForSource(source, app, activity)) return false;
        return stageTarget(app, window, now);
    }

    private boolean returnLimitReached(String app, long now) {
        return automaticSource != null && automaticSource.equals(app) && now <= automaticUntil
                && chainReturns >= MAX_CHAIN_RETURNS;
    }

    private boolean stageTarget(String app, int window, long now) {
        if (now > chainUntil || returnLimitReached(source, now)) return false;
        target = app;
        targetWindow = window;
        unwantedTargets.add(app);
        phase = Phase.PENDING;
        landedAt = now;
        deadline = chainUntil;
        return true;
    }

    Set<String> unwantedTargets() {
        return Collections.unmodifiableSet(new HashSet<>(unwantedTargets));
    }

    boolean hasActiveSource(long now) {
        return phase == Phase.SOURCE && now >= observedAt && now <= deadline;
    }

    String currentSource() {
        return source;
    }

    String pendingSource() {
        return phase == Phase.PENDING || phase == Phase.RETURNING ? source : null;
    }

    String pendingTargetPackage() {
        return phase == Phase.PENDING || phase == Phase.RETURNING ? target : null;
    }

    boolean pending() { return phase == Phase.PENDING; }

    boolean pendingTarget(String app, int window, long now) {
        if (!pending() || now > deadline || !target.equals(app) || window < 0) return false;
        targetWindow = window;
        return true;
    }

    boolean beginAutomaticBack(String app, int window, long now) {
        if (now - landedAt < AUTO_SETTLE_MS || !pending() || now > deadline
                || !target.equals(app) || window < 0 || returnLimitReached(source, now)) return false;
        if (source.equals(automaticSource) && now <= automaticUntil) {
            chainReturns++;
        } else {
            automaticSource = source;
            chainReturns = 1;
        }
        automaticUntil = now + RETURN_COOLDOWN_MS;
        phase = Phase.RETURNING;
        deadline = now + RETURN_MS;
        return true;
    }

    void normalPage(String app) {
        if (app != null && app.equals(automaticSource)) {
            automaticSource = null;
            chainReturns = 0;
        }
    }

    boolean returning() { return phase == Phase.RETURNING; }

    boolean observeReturn(String app, int window, long now) {
        if (!returning()) return false;
        if (now <= deadline && target.equals(app) && targetWindow == window) return false;
        boolean returned = now <= deadline && source.equals(app) && window >= 0;
        cancel();
        return returned;
    }

    void cancel() {
        phase = Phase.IDLE;
        source = target = null;
        chainUntil = 0;
        bridgeUntil = 0;
        quickAppUntil = 0;
        unwantedTargets.clear();
    }

    static final class SportsMarket {
        static final String PACKAGE = "com.xiaomi.market";
        static final long SETTLE_MS = 250;
        static final String JOIN = PACKAGE + ".ui.JoinActivity";
        static final String SEARCH = PACKAGE + ".ui.SearchActivityPhone";
        private static final long MARKET_ACTION_MS = 2500;

        private int sourceWindow = -1, targetWindow = -1;
        private String sourceApp;
        private long sourceAt, landedAt, readyAt, observedAt, clickedAt;
        private boolean targetJoin, recovering;

        boolean observe(boolean enabled, String app, int window, String eventApp, CharSequence activity,
                int eventWindow, long eventTime, long now) {
            if (!enabled) {
                cancel();
                return false;
            }
            if (window < 0 || window != eventWindow || (activity != null && !app.equals(eventApp))
                    || eventTime < observedAt || !SplashRules.freshEvent(eventTime, now)) return false;
            observedAt = eventTime;
            if (SplashRules.supports(app)) {
                if (window != sourceWindow || !app.equals(sourceApp)) {
                    cancel();
                    sourceWindow = window;
                    sourceApp = app;
                }
                sourceAt = eventTime;
                return false;
            }
            if (!PACKAGE.equals(app)) {
                cancel();
                return false;
            }

            boolean join = activity != null && JOIN.contentEquals(activity);
            boolean landing = isMarketLanding(app, activity);
            if (pending()) {
                boolean handoff = targetJoin && now - landedAt <= MARKET_ACTION_MS;
                if (landing && !join && handoff) {
                    targetJoin = false;
                    targetWindow = window;
                    readyAt = now + SETTLE_MS;
                    return true;
                }
                if (now - landedAt > MARKET_ACTION_MS || (activity == null ? window != targetWindow && !handoff
                        : window != targetWindow || !(targetJoin ? join : landing))) cancel();
                return false;
            }
            if (isTransientClass(activity)) return false;
            boolean highRiskSource = SplashRules.isAlwaysAdRisk(sourceApp);
            long maxGap = highRiskSource ? HIGH_RISK_SOURCE_MS : SOURCE_MS;
            boolean direct = !recovering && sourceWindow >= 0 && sourceApp != null && sourceWindow != window
                    && eventTime > sourceAt && eventTime - sourceAt <= maxGap
                    && (highRiskSource || clickedAt == 0 || eventTime - clickedAt > 2000);
            String capturedSource = sourceApp;
            cancel();
            if (!direct || !landing) return false;
            sourceApp = capturedSource;
            targetWindow = window;
            targetJoin = join;
            landedAt = eventTime;
            readyAt = now + SETTLE_MS;
            return true;
        }

        void click(String app, long eventTime, long now) {
            if (SplashRules.supports(app)) {
                if (eventTime <= 0 || eventTime > now || now - eventTime > SOURCE_MS) return;
                clickedAt = Math.max(clickedAt, eventTime);
            } else if (!SplashRules.freshEvent(eventTime, now)) return;
            recovering = false;
            cancel();
        }

        boolean pending() { return targetWindow >= 0; }

        String sourceApp() { return sourceApp; }

        boolean take(String app, int window, long now) {
            boolean sameTarget = pending() && PACKAGE.equals(app) && window == targetWindow
                    && now - landedAt <= MARKET_ACTION_MS;
            if (sameTarget && now < readyAt) return false;
            cancel();
            if (sameTarget) recovering = true;
            return sameTarget;
        }

        void cancel() { sourceWindow = targetWindow = -1; }

        void reset() {
            cancel();
            sourceApp = null;
            recovering = false;
            clickedAt = observedAt = 0;
        }
    }

    /**
     * 通用 HyperOS 跨应用拉起确认弹窗状态机：
     * 拦截 com.miui.securitycenter/.wakepath.ui.ConfirmStartActivity
     * 匹配“XX 想要打开 YY，是否允许？”并排除微信/支付宝/银行/电话等安全目标。
     */
    static final class WakePrompt {
        static final String PACKAGE = "com.miui.securitycenter";
        static final String TITLE_ID = PACKAGE + ":id/event_title";
        static final long PROMPT_SETTLE_MS = 150;
        private static final long PROMPT_ACTION_MS = 2500;
        private static final String ACTIVITY = "com.miui.wakepath.ui.ConfirmStartActivity";
        private static final Pattern TITLE_PATTERN = Pattern.compile(
                "^(.+?)\\s*想要(?:打开|启动)\\s*(.+?)[，,]\\s*是否允许[？?]$");
        private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+");

        private static final Set<String> SAFE_TARGETS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
                "微信", "QQ", "支付宝", "云闪付", "电话", "拨号", "短信", "信息", "联系人",
                "相机", "相册", "图库", "设置", "系统设置", "文件管理", "家人助手",
                "高德地图", "百度地图", "腾讯地图", "浏览器", "Chrome", "Edge"
        )));

        private static final Set<String> AD_TARGETS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
                "淘宝", "天猫", "京东", "拼多多", "美团", "闲鱼", "得物", "唯品会", "饿了么", "淘特",
                "小米应用商店", "应用商店", "快应用", "快应用服务框架", "游戏中心", "小红书", "抖音", "快手",
                "携程旅行", "去哪儿旅行", "飞猪旅行", "58同城", "转转", "安居客", "懂车帝", "瓜子二手车",
                "百度", "夸克", "UC浏览器", "七猫免费小说", "番茄免费小说"
        )));

        private String sourceApp;
        private int sourceWindow = -1, dialogWindow = -1;
        private long sourceAt, adRiskUntil, clickedAt, shownAt, readyAt;

        static boolean component(String app, CharSequence activity) {
            if (!PACKAGE.equals(app) || activity == null) return false;
            String name = activity.toString();
            return ACTIVITY.equals(name) || name.endsWith(".ConfirmStartActivity");
        }

        static String parseTargetLabel(CharSequence text) {
            if (text == null) return null;
            String normalized = WHITESPACE.matcher(text).replaceAll(" ").trim();
            Matcher m = TITLE_PATTERN.matcher(normalized);
            if (!m.matches()) return null;
            String src = m.group(1).trim();
            String dst = m.group(2).trim();
            if (src.isEmpty() || dst.isEmpty()) return null;
            return dst;
        }

        static boolean isSafeTarget(String targetLabel) {
            if (targetLabel == null || targetLabel.isEmpty()) return true;
            if (SAFE_TARGETS.contains(targetLabel)) return true;
            return targetLabel.contains("银行") || targetLabel.contains("医保")
                    || targetLabel.contains("政务") || targetLabel.contains("交管");
        }

        static boolean isAdTarget(String targetLabel) {
            return targetLabel != null && AD_TARGETS.contains(targetLabel);
        }

        static boolean isNegativeButton(CharSequence text, CharSequence desc) {
            String t = SplashRules.normalize(text);
            String d = SplashRules.normalize(desc);
            String label = !t.isEmpty() ? t : d;
            return "拒绝".equals(label) || "不允许".equals(label) || "取消".equals(label) || "禁止".equals(label);
        }

        void source(String app, int window, long eventTime, long now, boolean adRisk) {
            if (!SplashRules.supports(app) || window < 0 || eventTime < sourceAt
                    || !SplashRules.freshEvent(eventTime, now)) return;
            if (dialogWindow >= 0) cancel();
            if (!app.equals(sourceApp)) adRiskUntil = 0;
            sourceApp = app;
            sourceWindow = window;
            sourceAt = eventTime;
            if (adRisk && adRiskUntil == 0) adRiskUntil = eventTime + SPLASH_GRACE_MS;
        }

        void click(String app, long eventTime, long now, boolean inSplash) {
            // 开屏期里的误触或点击跳过不能屏蔽防跳转弹窗拦截
            if (SplashRules.supports(app) && !inSplash && eventTime > 0 && eventTime <= now) {
                clickedAt = Math.max(clickedAt, eventTime);
            }
            if (PACKAGE.equals(app)) cancel();
        }

        boolean dialog(boolean automatic, String app, CharSequence activity, int eventWindow, int activeWindow,
                long eventTime, long now, String targetLabel) {
            if (!automatic || sourceWindow < 0 || dialogWindow >= 0 || !component(app, activity)
                    || targetLabel == null || isSafeTarget(targetLabel)
                    || eventWindow < 0 || eventWindow != activeWindow || eventWindow == sourceWindow
                    || !SplashRules.freshEvent(eventTime, now) || eventTime < sourceAt
                    || eventTime - sourceAt > SOURCE_MS) return false;

            boolean highRiskSource = SplashRules.isAlwaysAdRisk(sourceApp);
            boolean inAdRisk = highRiskSource || eventTime <= adRiskUntil;
            boolean recentDeliberateClick = !highRiskSource && clickedAt > 0
                    && eventTime >= clickedAt && eventTime - clickedAt <= 1800;
            // 运动世界全程及普通 App 开屏期一律拦截非白名单跳转；普通 App 非开屏期拦截无点击的广告目标跳转
            if (!inAdRisk && (!isAdTarget(targetLabel) || recentDeliberateClick)) return false;

            sourceWindow = -1;
            dialogWindow = eventWindow;
            shownAt = eventTime;
            readyAt = now + PROMPT_SETTLE_MS;
            return true;
        }

        int pendingWindow() { return dialogWindow; }

        boolean takeDismiss(boolean automatic, int window, long now, boolean stillValidDialog) {
            boolean sameDialog = automatic && dialogWindow >= 0 && window == dialogWindow && stillValidDialog
                    && now - shownAt <= PROMPT_ACTION_MS;
            if (sameDialog && now < readyAt) return false;
            cancel();
            return sameDialog;
        }

        void cancel() {
            sourceWindow = dialogWindow = -1;
            sourceApp = null;
            sourceAt = 0;
        }

        void reset() {
            cancel();
            adRiskUntil = clickedAt = shownAt = readyAt = 0;
        }
    }

    /** 保留向后兼容的运动世界专项校验工具。 */
    static final class SportsPrompt {
        static final String PACKAGE = WakePrompt.PACKAGE;
        static final String TITLE_ID = WakePrompt.TITLE_ID;
        private static final String ACTIVITY = "com.miui.wakepath.ui.ConfirmStartActivity";
        private static final String TITLE = "运动世界 想要打开 美团，是否允许？";
        private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+");

        private int sourceWindow = -1, dialogWindow = -1;
        private long sourceAt, clickedAt, shownAt, readyAt;

        static boolean component(String app, CharSequence activity) {
            return PACKAGE.equals(app) && activity != null && ACTIVITY.contentEquals(activity);
        }

        static boolean title(String app, String id, CharSequence text) {
            return PACKAGE.equals(app) && TITLE_ID.equals(id) && text != null
                    && TITLE.equals(WHITESPACE.matcher(text).replaceAll(" ").trim());
        }

        void source(int window, long eventTime, long now) {
            if (window < 0 || eventTime < sourceAt || !SplashRules.freshEvent(eventTime, now)) return;
            cancel();
            sourceWindow = window;
            sourceAt = eventTime;
        }

        void click(String app, long eventTime, long now) {
            if (SplashRules.SPORTS.equals(app) && eventTime <= now) clickedAt = Math.max(clickedAt, eventTime);
            cancel();
        }

        boolean dialog(boolean automatic, String app, CharSequence activity, int eventWindow, int activeWindow,
                long eventTime, long now, boolean verifiedTitle) {
            if (!automatic || sourceWindow < 0 || dialogWindow >= 0 || !component(app, activity) || !verifiedTitle
                    || eventWindow < 0 || eventWindow != activeWindow || eventWindow == sourceWindow
                    || !SplashRules.freshEvent(eventTime, now) || eventTime <= sourceAt || eventTime - sourceAt > SOURCE_MS
                    || (clickedAt > 0 && eventTime - clickedAt <= SOURCE_MS)) return false;
            sourceWindow = -1;
            dialogWindow = eventWindow;
            shownAt = eventTime;
            readyAt = now + AUTO_SETTLE_MS;
            return true;
        }

        int pendingWindow() { return dialogWindow; }

        boolean takeBack(boolean automatic, int window, long now, boolean verifiedTitle) {
            boolean sameDialog = automatic && dialogWindow >= 0 && window == dialogWindow && verifiedTitle
                    && now - shownAt <= AUTO_ACTION_MS;
            if (sameDialog && now < readyAt) return false;
            cancel();
            return sameDialog;
        }

        void cancel() {
            sourceWindow = dialogWindow = -1;
            sourceAt = 0;
        }
    }
}
