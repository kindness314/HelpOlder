package cn.helpolder.family;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

final class SplashRules {
    static final String SPORTS = "com.zjwh.android_wh_physicalfitness";
    static final String SPORTS_SPLASH = SPORTS + ".mvi.splash.SplashActivity";
    static final String SPORTS_HOME = SPORTS + ".mvi.home.HomeActivity";
    static final long MAX_EVENT_AGE_MS = 1200;
    static final long CLICK_COOLDOWN_MS = 2200;
    static final long SPLASH_RECHECK_MS = 400;
    private static final long SPORTS_SPLASH_LIMIT_MS = 15000;

    private static final Set<String> SUPPORTED_APPS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "com.ss.android.ugc.aweme",        // 抖音
            "com.smile.gifmaker",              // 快手
            "com.qiyi.video",                  // 爱奇艺
            SPORTS,                            // 运动世界
            "tv.danmaku.bili",                 // 哔哩哔哩
            "com.xingin.xhs",                  // 小红书
            "com.zhihu.android",               // 知乎
            "com.dragon.read",                 // 番茄小说
            "com.netease.cloudmusic"           // 网易云音乐
    )));

    private static final Set<String> SPLASH_CONTAINER_IDS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "splash_ad_container",
            "splash_layout",
            "splash_container",
            "splash_button_container",
            "launch_ad_layout",
            "launch_ad_view",
            "third_sdk_content_layout",
            "open_ad_container",
            "tt_splash_container",
            "ksad_splash_root_container",
            "gdt_splash_container"
    )));

    private static final Set<String> SKIP_BUTTON_IDS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "btn_skip",
            "btn_skip_hot_zone",
            "skip_btn",
            "skip_view",
            "tv_skip",
            "count_down",
            "countdown",
            "tev_countdown",
            "splash_skip",
            "tt_splash_skip_btn",
            "ksad_splash_skip_view",
            "ksad_skip_view_skip",
            "ksad_skip_view_timer"
    )));

    // 匹配真机常见的跳过与倒计时格式：
    // "跳过"、"跳过广告"、"点击跳过"、"跳过 5"、"跳过3"、"跳过 3s"、"跳过3秒"、"跳过 | 5"、
    // "5 跳过"、"5s 跳过"、"5S | 跳过"、"3秒跳过"、"5 | 跳过广告"、"Skip"、"Skip 5s"、"5s Skip"
    private static final Pattern SKIP = Pattern.compile(
            "(?i)(?:(?:点击)?跳过(?:广告)?(?:\\s*[|｜·]?\\s*[0-9]{1,2}\\s*(?:s|秒)?)?"
                    + "|[0-9]{1,2}\\s*(?:s|秒)?\\s*[|｜·]?\\s*(?:点击)?跳过(?:广告)?"
                    + "|skip(?:\\s*[|｜·]?\\s*[0-9]{1,2}\\s*s?)?"
                    + "|[0-9]{1,2}\\s*s?\\s*[|｜·]?\\s*skip)");
    private static final Pattern COUNTDOWN_DIGIT = Pattern.compile(".*[0-9].*");
    private static final Pattern PURE_COUNTDOWN = Pattern.compile("(?i)[0-9]{1,2}\\s*(?:s|秒)?");
    private static final Pattern SPORTS_COUNTDOWN = Pattern.compile(
            "(?:[1-5] ?(?:[sS]|秒) ?[|｜·]? ?跳过(?:广告)?|跳过(?:广告)? ?[|｜·]? ?[1-5] ?(?:[sS]|秒))");
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\p{Z}]+");
    private static final int ICON_NAME = 1, DESCRIPTION = 2, LOGO = 4, IMAGE = 8, VIDEO = 16, BLUR = 32;

    private final Map<String, Integer> attempted = new HashMap<>();
    private final Map<String, Long> lastAttemptAt = new HashMap<>();
    private long retriedSplashStart = -1;

    static boolean supports(String app) {
        return app != null && SUPPORTED_APPS.contains(app);
    }

    /** 像运动世界这类多广告联盟聚合工具 App，全程无正当跳购物/内容/下载落地页需求，需全程防跳转。 */
    static boolean isAlwaysAdRisk(String app) {
        return SPORTS.equals(app);
    }

    /** 识别运动世界内部由 9 家广告联盟 SDK 拉起的全屏广告/落地页 Activity（不匹配其自身业务包）。 */
    static boolean isEmbeddedAdActivity(String app, CharSequence className) {
        if (!isAlwaysAdRisk(app) || className == null || className.length() == 0) return false;
        String name = className.toString();
        if (name.startsWith(app + ".")) return false;
        return name.startsWith("com.bytedance.sdk.openadsdk.")
                || name.startsWith("com.byazt.")
                || name.contains("Stub_Standard_")
                || name.startsWith("com.qq.e.ads.")
                || name.startsWith("com.kwad.sdk.")
                || name.startsWith("com.baidu.mobads.")
                || name.startsWith("com.huawei.openalliance.ad.")
                || name.startsWith("com.jd.ad.sdk.")
                || name.startsWith("com.yfanads.")
                || name.startsWith("com.tianmu.")
                || name.startsWith("com.adgain.")
                || name.startsWith("com.acse.ottn.");
    }

    static final long STARTUP_WINDOW_MS = 15_000;

    static boolean newSplashWindow(CharSequence activity, int window, int previous, boolean confirmed) {
        return confirmed && window >= 0 && window != previous && activity != null && isSportsSplash(activity.toString());
    }

    static long startupTimeout(long original, long entered, long now) {
        return now >= entered && now - entered < STARTUP_WINDOW_MS ? Math.min(5, original) : original;
    }

    static final long EMBEDDED_AD_COOLDOWN_MS = 2200;

    static boolean immediateAdExit(String activity, int window, int previous, long eventAt, long now, long lastFastExit) {
        return "com.adgain.sdk.base.activity.AdActivity".equals(activity) && window >= 0 && window != previous
                && eventAt > 0 && now >= eventAt && now - eventAt <= 100
                && (lastFastExit == 0 || now - lastFastExit >= EMBEDDED_AD_COOLDOWN_MS);
    }

    static int embeddedWindow(String activity, int window, int pending, boolean confirmedState) {
        // Content events can keep an existing delay, but cannot identify a new ad window.
        if (window < 0 || (!confirmedState && window != pending)) return -1;
        return isEmbeddedAdActivity(SPORTS, activity) ? window : -1;
    }

    static boolean isBackPrompt(CharSequence text, CharSequence description) {
        String label = normalize(text);
        if (label.isEmpty()) label = normalize(description);
        return "点击跳转详情或第三方应用".equals(label) || "跳转详情或第三方应用".equals(label);
    }

    static boolean canBackInterstitial(String activity, int originalWindow, int window, long eventTime, long now) {
        return originalWindow >= 0 && window == originalWindow && freshEvent(eventTime, now)
                && !activity.isEmpty() && !isSplashActivity(activity) && !isRunResult(activity);
    }

    static boolean isInterstitialAdPrompt(CharSequence text) {
        if (text == null || text.length() == 0) return false;
        String s = normalize(text);
        if (s.length() > 30) return false;
        return s.contains("点击跳转详情或第三方应用") || s.contains("跳转详情或第三方应用")
                || s.contains("跳转至第三方") || s.contains("打开第三方应用")
                || s.equals("点击查看详情") || s.equals("立即查看详情")
                || s.equals("立即下载体验");
    }

    static boolean isGenericAdCloseButton(String app, String id, CharSequence text, CharSequence description) {
        String t = normalize(text);
        String d = normalize(description);
        if (!t.isEmpty() && !"关闭".equals(t) && !"关闭广告".equals(t) && !"跳过".equals(t)) return false;
        if (!d.isEmpty() && !"关闭".equals(d) && !"关闭广告".equals(d) && !"跳过".equals(d)
                && !"Close Button".equalsIgnoreCase(d) && !"close".equalsIgnoreCase(d)) return false;
        if ("关闭".equals(t) || "关闭广告".equals(t) || "关闭".equals(d) || "关闭广告".equals(d)
                || "Close Button".equalsIgnoreCase(d)) {
            return true;
        }
        String entry = entryName(app, id);
        if (entry == null) return false;
        String lower = entry.toLowerCase(Locale.ROOT);
        return lower.equals("ad_close") || lower.equals("iv_close") || lower.equals("close_iv")
                || lower.equals("btn_close") || lower.equals("close_btn") || lower.equals("splash_close")
                || lower.equals("tt_insert_dislike_icon_img") || lower.equals("insert_close")
                || lower.equals("end_close") || lower.equals("close_icon");
    }

    // Worker-owned. A recorded attempt alone is not evidence that a close menu opened.
    static final class AdConfirmation {
        private int window = -1;
        private long openedAt;

        void record(int sourceWindow, long at, boolean acceptedClose) {
            window = acceptedClose ? sourceWindow : -1;
            openedAt = at;
        }

        boolean allows(int currentWindow, long lastAction, long now) {
            return window >= 0 && window == currentWindow && lastAction == openedAt
                    && now >= openedAt && now - openedAt <= 2500;
        }

        void removed(int removedWindow, long at) {
            if (window == removedWindow && at >= openedAt) clear();
        }

        void clear() { window = -1; }
    }

    static boolean isDislikeConfirmOption(CharSequence text, CharSequence description) {
        String t = normalize(text);
        String d = normalize(description);
        if (!t.isEmpty() && !d.isEmpty() && !t.equals(d)) return false;
        String label = !t.isEmpty() ? t : d;
        return "不感兴趣".equals(label) || "关闭此广告".equals(label)
                || "关闭广告".equals(label);
    }

    static boolean bannerId(String id) {
        return resource(SPORTS, id, "home_banner") || resource(SPORTS, id, "fl_banner_native");
    }

    static boolean bannerClose(String id, CharSequence text, CharSequence description, int width, int height,
                               int bannerWidth, int bannerHeight) {
        if (width <= 0 || height <= 0 || width > bannerWidth / 3 || height > bannerHeight / 2
                || !isGenericAdCloseButton(SPORTS, id, text, description)) return false;
        return isSquareIcon(width, height) || "关闭广告".equals(normalize(text))
                || "关闭广告".equals(normalize(description));
    }

    static boolean isSquareIcon(int width, int height) {
        if (width < 28 || height < 28 || width > 150 || height > 150) return false;
        float ratio = (float) width / (float) height;
        return ratio >= 0.72f && ratio <= 1.38f;
    }

    private static final Pattern DOWNLOAD_PROGRESS = Pattern.compile(
            "(?:(?:正在下载|下载中) ?)?(?:(?:0|[1-9][0-9]?)(?:\\.[0-9]+)?|100(?:\\.0+)?) ?%");

    /** 只接受明确的暂停、取消动作或完整的下载进度。 */
    static boolean isMarketDownloadCancelControl(String id, CharSequence text, CharSequence description) {
        String t = normalize(text);
        String d = normalize(description);
        if (!t.isEmpty() || !d.isEmpty()) {
            return (t.isEmpty() || isMarketCancelLabel(t)) && (d.isEmpty() || isMarketCancelLabel(d));
        }
        if (id != null && id.startsWith(SplashRedirect.SportsMarket.PACKAGE + ":id/")) {
            String entry = id.substring((SplashRedirect.SportsMarket.PACKAGE + ":id/").length())
                    .toLowerCase(Locale.ROOT);
            return entry.equals("cancel") || entry.equals("pause") || entry.equals("btn_cancel")
                    || entry.equals("cancel_download") || entry.equals("download_cancel")
                    || entry.equals("iv_cancel") || entry.equals("close_download");
        }
        return false;
    }

    private static boolean isMarketCancelLabel(String label) {
        return label.equals("暂停") || label.equals("暂停下载") || label.equals("取消")
                || label.equals("取消下载") || label.equals("停止") || label.equals("停止下载")
                || (label.length() <= 14 && DOWNLOAD_PROGRESS.matcher(label).matches());
    }

    /** 识别系统应用安装器（packageinstaller）中的取消/拒绝按钮。 */
    static boolean isInstallerCancelButton(CharSequence text, CharSequence description) {
        String t = normalize(text);
        String d = normalize(description);
        String label = !t.isEmpty() ? t : d;
        return label.equals("取消") || label.equals("取消安装")
                || label.equals("拒绝") || label.equals("不允许") || label.equals("不同意");
    }

    static boolean isSplashActivity(CharSequence className) {
        if (className == null) return false;
        String name = className.toString();
        int dot = name.lastIndexOf('.');
        String simple = (dot >= 0 ? name.substring(dot + 1) : name).toLowerCase(Locale.ROOT);
        if (simple.isEmpty()) return false;
        return simple.contains("splash") || simple.contains("launcheractivity")
                || simple.contains("welcome") || simple.contains("iconchange")
                || simple.contains("openad") || simple.equals("adactivity");
    }

    static boolean isSplash(String app, String id, CharSequence description) {
        if (description != null && "开屏广告".contentEquals(normalize(description))) return true;
        if (app == null || id == null) return false;
        String entry = entryName(app, id);
        return entry != null && SPLASH_CONTAINER_IDS.contains(entry);
    }

    static boolean isSkipResourceId(String app, String id) {
        if (app == null || id == null) return false;
        String entry = entryName(app, id);
        return entry != null && SKIP_BUTTON_IDS.contains(entry);
    }

    static String entryName(String app, String id) {
        if (app == null || id == null) return null;
        int prefix = app.length() + 4;
        if (id.length() <= prefix || !id.startsWith(app) || !id.startsWith(":id/", app.length())) return null;
        return id.substring(prefix);
    }

    static boolean resource(String app, String id, String entry) {
        return id != null && app != null && entry != null
                && id.length() == app.length() + 4 + entry.length()
                && id.startsWith(app) && id.startsWith(":id/", app.length()) && id.endsWith(entry);
    }

    static boolean freshEvent(long eventTime, long now) {
        return eventTime > 0 && eventTime <= now && now - eventTime <= MAX_EVENT_AGE_MS;
    }

    static boolean sportsScanEvent(int window, String eventApp, int eventWindow, long eventTime, long now,
                                   boolean awaitingWindow) {
        return !awaitingWindow && SPORTS.equals(eventApp) && window >= 0 && window == eventWindow
                && freshEvent(eventTime, now);
    }

    static boolean sportsActivityEvent(int window, int eventWindow, CharSequence activity, long eventTime, long now) {
        return window >= 0 && window == eventWindow && freshEvent(eventTime, now)
                && !SplashRedirect.isTransientClass(activity);
    }

    static final class SportsSplash {
        final int window;
        final long started;
        private volatile boolean clicked;

        SportsSplash(int window, long started) {
            this.window = window;
            this.started = started;
        }

        void clicked(int eventWindow) {
            if (eventWindow < 0 || window == eventWindow) clicked = true;
        }

        boolean needsStructure(int currentWindow, long now, long lastEvent) {
            return allows(currentWindow, now) && now - Math.max(started, lastEvent) >= 3 * SPLASH_RECHECK_MS;
        }

        boolean allows(int currentWindow, long now) {
            return !clicked && window == currentWindow && now >= started && now - started < SPORTS_SPLASH_LIMIT_MS;
        }
    }

    static boolean isRunResult(String activity) {
        return (SPORTS + ".mvi.run.RunEndActivity").equals(activity)
                || (SPORTS + ".mvi.run.RunHistoryDetailActivity").equals(activity)
                || (SPORTS + ".mvi.indoor.ExerciseDetailActivity").equals(activity);
    }

    static boolean adPage(String activity) {
        return SPORTS_HOME.equals(activity) || isRunResult(activity);
    }

    static boolean quietAdPage(String activity, long entered, long lastEvent, long lastAction, long now) {
        return adPage(activity) && now - entered <= (isRunResult(activity) ? 9000 : 5000)
                && now - Math.max(entered, Math.max(lastEvent, lastAction)) >= 500;
    }

    static boolean isSportsSplash(String activity) {
        return SPORTS_SPLASH.equals(activity) || (SPORTS + ".mvi.splash.AdActivity").equals(activity);
    }

    enum Recheck { STOP, RETRY, SCAN }

    static Recheck recheckSportsSplash(String activity, int originalWindow, int window, long elapsed) {
        if (originalWindow < 0 || elapsed < 0 || elapsed >= SPORTS_SPLASH_LIMIT_MS
                || !isSportsSplash(activity)) return Recheck.STOP;
        if (window == -1) return Recheck.RETRY;
        return originalWindow == window ? Recheck.SCAN : Recheck.STOP;
    }

    static boolean sportsEventAfter(long eventTime, long lastEvent, long lastAction) {
        return eventTime >= lastEvent && eventTime > lastAction;
    }

    static boolean resultClose(String id, CharSequence text, CharSequence description) {
        return (resource(SPORTS, id, "over_ad_close") || resource(SPORTS, id, "ad_close"))
                && closeLabel(text, description);
    }

    static boolean sportsClose(String id, CharSequence text, CharSequence description) {
        return resource(SPORTS, id, "ad_close") && closeLabel(text, description);
    }

    private static boolean closeLabel(CharSequence text, CharSequence description) {
        String t = normalize(text), d = normalize(description);
        return (t.isEmpty() || t.equals("关闭") || t.equals("关闭广告"))
                && (d.equals("关闭") || d.equals("关闭广告") || (d.isEmpty() && t.equals("关闭广告")));
    }

    static boolean skipContainer(String id, int children, CharSequence text, CharSequence description) {
        return children == 1 && resource(SPORTS, id, "ad_close_area")
                && (text == null || text.length() == 0) && (description == null || description.length() == 0);
    }

    static boolean countdownTick(String id, String text, String description, String nextText, String nextDescription) {
        return sportsCountdown(id, text, description) && sportsCountdown(id, nextText, nextDescription)
                && tickLabel(text, nextText) && tickLabel(description, nextDescription);
    }

    private static boolean tickLabel(String before, String after) {
        if (before.length() != after.length()) return false;
        for (int i = 0; i < before.length(); i++) {
            char c = before.charAt(i);
            if (c >= '0' && c <= '9') {
                return c == after.charAt(i) + 1 && before.regionMatches(i + 1, after, i + 1, before.length() - i - 1);
            }
            if (c != after.charAt(i)) return false;
        }
        return true;
    }

    static boolean sportsCountdown(String id, CharSequence text, CharSequence description) {
        if (!resource(SPORTS, id, "tev_countdown")) return false;
        String t = normalize(text), d = normalize(description);
        return (SPORTS_COUNTDOWN.matcher(t).matches() || SPORTS_COUNTDOWN.matcher(d).matches())
                && normalizedSkip(t, d);
    }

    static int sportsMarker(String id) {
        if (resource(SPORTS, id, "ad_icon_name")) return ICON_NAME;
        if (resource(SPORTS, id, "ad_desc")) return DESCRIPTION;
        if (resource(SPORTS, id, "ad_log")) return LOGO;
        if (resource(SPORTS, id, "media_view_frame")) return VIDEO;
        if (resource(SPORTS, id, "ad_image_blur")) return BLUR;
        return resource(SPORTS, id, "ad_image") ? IMAGE : 0;
    }

    static boolean sportsStrip(int markers) {
        int expected = ICON_NAME | DESCRIPTION | LOGO;
        return (markers & expected) == expected;
    }

    static boolean videoCard(int markers) {
        int required = VIDEO | BLUR | LOGO | DESCRIPTION;
        return (markers & required) == required;
    }

    static boolean bannerImage(int w, int h, int areaWidth, int areaHeight, int bottomGap) {
        return w == h && w >= 40 && w <= 150 && areaWidth >= 3 * areaHeight
                && h * 2 <= areaHeight && h * 5 >= areaHeight && bottomGap >= 0 && bottomGap <= h / 2;
    }

    static boolean sportsCard(int markers) {
        int expected = IMAGE | LOGO;
        return (markers & expected) == expected;
    }

    static boolean adClose(String app, String id, CharSequence text, CharSequence description,
            boolean splash, boolean toponContainer, boolean csjSibling, boolean qiyiParent) {
        if (!splash) return false;
        if (skip(text, description)) return true;
        if (!closeLabel(text) || !closeLabel(description)) return false;
        if (toponContainer && resource(app, id, "topon_btn_close")) return true;
        if (csjSibling && resource(app, id, "csj_btn_close")) return true;
        return qiyiParent && "com.qiyi.video".equals(app)
                && ("关闭".contentEquals(text == null ? "" : text)
                || "关闭".contentEquals(description == null ? "" : description));
    }

    private static boolean closeLabel(CharSequence label) {
        return label == null || label.length() == 0 || "关闭".contentEquals(label)
                || "关闭广告".contentEquals(label);
    }

    static boolean isAdBadge(CharSequence text, CharSequence description) {
        return matchesBadge(text) || matchesBadge(description);
    }

    private static boolean matchesBadge(CharSequence raw) {
        if (raw == null || raw.length() == 0) return false;
        String s = normalize(raw);
        return s.equals("广告") || s.equals("开屏广告") || s.equals("运营推广")
                || s.equals("品牌广告") || s.equals("推广");
    }

    static boolean shake(CharSequence text) {
        if (text == null || text.length() == 0) return false;
        String label = normalize(text);
        if (label.length() > 26) return false;
        if (label.equals("摇一摇") || label.startsWith("摇一摇打开") || label.startsWith("摇一摇跳转")
                || label.startsWith("摇一摇了解") || label.startsWith("摇一摇或") || label.startsWith("摇动")) {
            return true;
        }
        return label.contains("摇一摇") || label.contains("扭动手机") || label.contains("摇动手机")
                || label.contains("翻转进入") || label.contains("翻转或点击") || label.contains("倾斜手机")
                || label.contains("跳转至第三方") || label.contains("前往第三方应用")
                || label.contains("进入详情页或第三方") || label.equals("向上滑动")
                || label.equals("滑动或点击") || label.startsWith("上滑跳转") || label.startsWith("上滑打开");
    }

    static boolean skip(CharSequence text, CharSequence description) {
        return normalizedSkip(normalize(text), normalize(description));
    }

    private static boolean normalizedSkip(String t, String d) {
        boolean hasText = !t.isEmpty();
        boolean hasDesc = !d.isEmpty();
        if (!hasText && !hasDesc) return false;
        if (t.length() > 14 || d.length() > 14) return false;
        boolean textMatches = hasText && SKIP.matcher(t).matches();
        boolean descMatches = hasDesc && SKIP.matcher(d).matches();
        if (!textMatches && !descMatches) return false;
        if (hasText && !textMatches && !PURE_COUNTDOWN.matcher(t).matches()) return false;
        if (hasDesc && !descMatches && !PURE_COUNTDOWN.matcher(d).matches()) return false;
        if (!hasText || !hasDesc || t.equals(d)) return true;
        int seconds = countdownSeconds(t), spoken = countdownSeconds(d);
        return seconds < 0 || spoken < 0 || seconds == spoken;
    }

    private static int countdownSeconds(String label) {
        int value = -1;
        for (int i = 0; i < label.length(); i++) {
            int digit = label.charAt(i) - '0';
            if (digit >= 0 && digit <= 9) value = value < 0 ? digit : value * 10 + digit;
        }
        return value;
    }

    static boolean hasCountdown(CharSequence text, CharSequence description) {
        String t = normalize(text);
        String d = normalize(description);
        return COUNTDOWN_DIGIT.matcher(t).matches() || COUNTDOWN_DIGIT.matcher(d).matches();
    }

    static boolean compactControl(int left, int top, int right, int bottom,
            int screenLeft, int screenTop, int screenRight, int screenBottom) {
        return left >= screenLeft && top >= screenTop && right <= screenRight && bottom <= screenBottom
                && right > left && bottom > top && right - left <= (screenRight - screenLeft) * .45f
                && bottom - top <= (screenBottom - screenTop) * .15f;
    }

    static boolean isCornerControl(int left, int top, int right, int bottom,
            int screenLeft, int screenTop, int screenRight, int screenBottom) {
        int sw = screenRight - screenLeft;
        int sh = screenBottom - screenTop;
        if (!compactControl(left, top, right, bottom, screenLeft, screenTop, screenRight, screenBottom)) return false;
        int cx = (left + right) / 2 - screenLeft;
        int cy = (top + bottom) / 2 - screenTop;
        boolean topOrBottom = cy <= sh * 0.28f || cy >= sh * 0.72f;
        boolean leftOrRight = cx <= sw * 0.40f || cx >= sw * 0.60f;
        return topOrBottom && leftOrRight;
    }

    static String normalize(CharSequence raw) {
        if (raw == null || raw.length() == 0) return "";
        return WHITESPACE.matcher(raw).replaceAll(" ").trim();
    }

    synchronized boolean seen(String app, int window) {
        Integer previous = attempted.get(app);
        return previous != null && previous == window;
    }

    synchronized boolean seen(String app, int window, long now) {
        Integer previous = attempted.get(app);
        if (previous == null || previous != window) return false;
        Long at = lastAttemptAt.get(app);
        return at == null || now - at < CLICK_COOLDOWN_MS;
    }

    synchronized boolean claim(String app, int window, boolean insideSplash, int count) {
        if (!supports(app) || window < 0 || !eligible(insideSplash, count) || seen(app, window)) return false;
        attempted.put(app, window);
        return true;
    }

    synchronized boolean claim(String app, int window, boolean insideSplash, int count, long now) {
        if (!supports(app) || window < 0 || !eligible(insideSplash, count) || seen(app, window, now)) return false;
        attempted.put(app, window);
        lastAttemptAt.put(app, now);
        return true;
    }

    // Both scan paths keep the original reservation until the final click check.
    synchronized boolean claimSplashRetry(String activity, int window, long started, long attempt, long now) {
        if (!isSportsSplash(activity) || !canRetrySplash(window, started, attempt, now)) return false;
        retriedSplashStart = started;
        lastAttemptAt.put(SPORTS, now);
        return true;
    }

    enum RetryCheck { STOP, RETRY, NORMAL }

    synchronized RetryCheck retryCheck(int window, long started, long attempt, long now) {
        if (window < 0 || started > attempt || started == retriedSplashStart
                || now - started >= SPORTS_SPLASH_LIMIT_MS || now - attempt < SPLASH_RECHECK_MS
                || !seen(SPORTS, window)) return RetryCheck.STOP;
        Long reserved = lastAttemptAt.get(SPORTS);
        if (reserved == null || reserved != attempt) return RetryCheck.STOP;
        return now - attempt < CLICK_COOLDOWN_MS ? RetryCheck.RETRY : RetryCheck.NORMAL;
    }

    synchronized boolean canRetrySplash(int window, long started, long attempt, long now) {
        return retryCheck(window, started, attempt, now) == RetryCheck.RETRY;
    }

    static boolean eligible(boolean insideSplash, int count) {
        return insideSplash && count == 1;
    }

    synchronized void reset() {
        attempted.clear();
        lastAttemptAt.clear();
        retriedSplashStart = -1;
    }
}
