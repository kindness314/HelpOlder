package cn.helpolder.family;

public final class SplashRulesTest {
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }

    public static void main(String[] args) throws InterruptedException {
        concurrentRetry();
        String app = "com.ss.android.ugc.aweme";
        SplashRules rules = new SplashRules();
        check(!SplashRules.supports(app + ".lite"), "lite app");
        check(SplashRules.supports("tv.danmaku.bili"), "bilibili supported");
        check(SplashRules.supports("com.zhihu.android"), "zhihu supported");
        check(SplashRules.supports("com.xingin.xhs"), "xhs supported");
        check(SplashRules.supports("com.dragon.read"), "dragon read supported");
        check(SplashRules.supports("com.netease.cloudmusic"), "cloudmusic supported");
        check(SplashRules.supports(SplashRules.SPORTS), "sportsworld supported");
        String sportsSplash = SplashRules.SPORTS + ".mvi.splash.SplashActivity";
        SplashRules.SportsSplash session = new SplashRules.SportsSplash(8, 1000);
        check(session.allows(8, 15999), "last valid millisecond");
        check(!session.allows(8, 16000), "event-driven scan crossed deadline");
        check(!session.allows(9, 1400), "new window cannot use old splash");
        session.clicked(9);
        check(session.allows(8, 1500), "unrelated click suppressed current splash");
        session.clicked(8);
        check(!session.allows(8, 1501) && !session.allows(8, 5000), "content refresh rearmed clicked splash");
        check(new SplashRules.SportsSplash(8, 6000).allows(8, 6001), "next launch inherited cancellation");
        SplashRules.SportsSplash unknown = new SplashRules.SportsSplash(8, 1000);
        unknown.clicked(-1);
        check(!unknown.allows(8, 1500), "unidentified sports click left automation active");
        String sports = SplashRules.SPORTS;
        String runEnd = sports + ".mvi.run.RunEndActivity";
        long finished = 3_600_000L;
        for (String result : new String[]{runEnd, sports + ".mvi.run.RunHistoryDetailActivity",
                sports + ".mvi.indoor.ExerciseDetailActivity"}) {
            check(SplashRules.quietAdPage(result, finished, finished, 0, finished + 8000), "late ad after long run");
            check(!SplashRules.quietAdPage(result, finished, finished + 7800, 0, finished + 8000)
                    && !SplashRules.quietAdPage(result, finished, 0, 0, finished + 9001), "busy or expired result");
            check(!SplashRules.canBackInterstitial(result, 9, 9, finished, finished + 10), "never back out of results");
        }
        check(!SplashRules.quietAdPage(sports + ".mvi.run.OutdoorRunActivity", finished, 0, 0, finished + 1200)
                && !SplashRules.quietAdPage(sports + ".mvi.indoor.ExerciseRunActivity", finished, 0, 0, finished + 1200),
                "no scheduled scans while running");
        String overClose = sports + ":id/over_ad_close";
        check(SplashRules.resultClose(overClose, "", "关闭广告")
                && !SplashRules.resultClose(sports + ":id/run_finish", "关闭广告", ""), "ad-specific result button");
        for (String action : new String[]{"分享", "保存成绩", "领取奖励", "完成", "跳过", "立即下载"})
            check(!SplashRules.resultClose(overClose, action, "关闭广告"), "protect result action " + action);
        check(SplashRules.sportsScanEvent(9, sports, 9, 800, 2000, false), "current content at age limit");
        check(!SplashRules.sportsScanEvent(9, sports, 8, 800, 2000, false), "old activity cannot trigger new window");
        check(!SplashRules.sportsScanEvent(9, sports, -1, 800, 2000, false), "unknown event window");
        check(!SplashRules.sportsScanEvent(-1, sports, -1, 800, 2000, false), "missing window ids cannot match");
        check(!SplashRules.sportsScanEvent(9, "other", 9, 800, 2000, false), "foreign event cannot trigger skip");
        check(!SplashRules.sportsScanEvent(9, sports, 9, 800, 2000, true), "unconfirmed replacement window");
        check(!SplashRules.sportsScanEvent(9, sports, 9, 0, 2000, false), "missing event timestamp");
        check(!SplashRules.sportsScanEvent(9, sports, 9, 2001, 2000, false), "future event timestamp");
        check(!SplashRules.sportsScanEvent(9, sports, 9, 800, 2001, false), "expired before click");
        check(SplashRules.sportsActivityEvent(9, 9, sportsSplash, 1100, 1150), "confirmed splash window");
        check(!SplashRules.sportsActivityEvent(9, 8, sportsSplash, 1100, 1150), "previous window event");
        check(!SplashRules.sportsActivityEvent(9, 9, sportsSplash, 100, 1500), "expired splash state");
        check(!SplashRules.sportsActivityEvent(9, 9, null, 1100, 1150), "content update cannot start splash");
        check(SplashRules.recheckSportsSplash(sportsSplash, 8, -1, 400) == SplashRules.Recheck.RETRY, "missing root never clicked");
        check(SplashRules.recheckSportsSplash(sportsSplash, 8, 8, 800) == SplashRules.Recheck.SCAN, "original window recovered");
        check(SplashRules.recheckSportsSplash(sportsSplash, 8, 8, 14999) == SplashRules.Recheck.SCAN, "late ad in original splash");
        check(SplashRules.recheckSportsSplash(sportsSplash, 8, 9, 9000) == SplashRules.Recheck.STOP, "window replaced");
        for (int window : new int[]{-1, 8}) {
            check(SplashRules.recheckSportsSplash(sportsSplash, 8, window, 15000) == SplashRules.Recheck.STOP, "bounded splash scan");
            check(SplashRules.recheckSportsSplash(SplashRules.SPORTS + ".mvi.home.HomeActivity", 8, window, 9000) == SplashRules.Recheck.STOP, "home never polled");
        }
        structuralRetryCases();
        SplashRules sportsClaims = new SplashRules();
        check(sportsClaims.claim(SplashRules.SPORTS, 8, true, 1, 10000), "first sports path claims skip");
        check(!sportsClaims.claim(SplashRules.SPORTS, 8, true, 1, 10001), "other sports path blocked 1ms later");
        check(!sportsClaims.canRetrySplash(8, 9900, 10000, 10399), "no immediate retry");
        check(!sportsClaims.canRetrySplash(9, 9900, 10000, 10400), "other window cannot release claim");
        check(!sportsClaims.canRetrySplash(8, 10001, 10000, 10400), "reused window cannot release old claim");
        check(sportsClaims.canRetrySplash(8, 9900, 10000, 10400), "rejected click can be rechecked");
        check(!sportsClaims.claim(SplashRules.SPORTS, 8, true, 1, 10400), "background cannot take pending retry");
        check(sportsClaims.canRetrySplash(8, 9900, 10000, 10800), "missing root did not consume retry");
        check(sportsClaims.claimSplashRetry(sportsSplash, 8, 9900, 10000, 10800), "verified retry after root recovered");
        check(!sportsClaims.canRetrySplash(8, 9900, 10000, 10801), "duplicate failure callback");
        check(!sportsClaims.canRetrySplash(8, 9900, 10800, 11200), "no second early retry");
        check(sportsClaims.seen(SplashRules.SPORTS, 8, 10800), "retry keeps normal cooldown");
        check(sportsClaims.claim(SplashRules.SPORTS, 8, true, 1, 14000), "new launch");
        check(!sportsClaims.canRetrySplash(8, 13500, 13999, 14400), "stale rejection cannot cancel newer claim");
        check(sportsClaims.canRetrySplash(8, 13500, 14000, 14400), "new launch gets own retry");
        check(sportsClaims.claim(SplashRules.SPORTS, 8, true, 1, 29000), "late claim");
        check(!sportsClaims.canRetrySplash(8, 14400, 29000, 29400), "deadline cancels retry");
        sportsClaims.reset();
        check(!sportsClaims.canRetrySplash(8, 28800, 29000, 29400), "reset discards delayed rejection");
        check(sportsClaims.claim(SplashRules.SPORTS, 8, true, 1, 30000), "claim after reset");
        check(!sportsClaims.canRetrySplash(8, 29900, 30000, 32200), "no early retry after cooldown expires");
        check(sportsClaims.retryCheck(8, 29900, 30000, 32199) == SplashRules.RetryCheck.RETRY, "last early retry instant");
        check(sportsClaims.retryCheck(8, 29900, 30000, 32200) == SplashRules.RetryCheck.NORMAL, "resume ordinary checks after cooldown");
        check(sportsClaims.retryCheck(8, 29900, 30000, 44900) == SplashRules.RetryCheck.STOP, "never extend splash deadline");
        check(sportsClaims.claim(SplashRules.SPORTS, 8, true, 1, 32500), "later scan reserves click");
        check(sportsClaims.retryCheck(8, 29900, 30000, 35000) == SplashRules.RetryCheck.STOP, "obsolete retry cannot restart polling");

        check(!SplashRules.isSplash(app, "other:id/splash_ad_container", null), "foreign ID");
        check(!SplashRules.isSplash(app, app + ":id/video", "广告"), "ordinary sponsored video");
        check(SplashRules.isSplash(app, app + ":id/splash_ad_container", null), "splash container");
        check(SplashRules.isSplash("tv.danmaku.bili", "tv.danmaku.bili:id/splash_layout", null), "bilibili splash");
        check(SplashRules.isSplash("com.zhihu.android", "com.zhihu.android:id/launch_ad_layout", null), "zhihu splash");
        check(SplashRules.isSkipResourceId("com.zhihu.android", "com.zhihu.android:id/btn_skip"), "zhihu skip id");
        check(SplashRules.isSkipResourceId("tv.danmaku.bili", "tv.danmaku.bili:id/count_down"), "bilibili countdown id");

        check(!SplashRules.skip("点击跳过查看详情", null), "body copy");
        check(!SplashRules.skip("跳过", "打开链接"), "conflicting action");
        check(SplashRules.skip("跳过 3s", null), "countdown s");
        check(SplashRules.skip("跳过 5", null), "bilibili skip 5");
        check(SplashRules.skip("跳过3", null), "zhihu skip3");
        check(SplashRules.skip("5S | 跳过", null), "leading countdown pipe");
        check(SplashRules.skip("3秒跳过", null), "leading countdown cn");
        check(SplashRules.skip("Skip 4s", null), "english skip");
        check(SplashRules.skip("跳过", "3"), "skip text with numeric countdown desc");
        check(SplashRules.hasCountdown("跳过3", null), "has countdown digit");
        check(!SplashRules.hasCountdown("跳过", null), "bare skip has no countdown");

        check(SplashRules.isCornerControl(993, 133, 1171, 216, 0, 0, 1220, 2656), "top right zhihu skip");
        check(SplashRules.isCornerControl(896, 2383, 1168, 2519, 0, 0, 1220, 2656), "bottom right bilibili skip");
        check(!SplashRules.isCornerControl(0, 0, 1220, 2344, 0, 0, 1220, 2656), "reject fullscreen ad");
        check(!SplashRules.isCornerControl(400, 1200, 800, 1350, 0, 0, 1220, 2656), "reject center screen button");

        check(SplashRules.shake("翻转进入详情页或第三方应用"), "zhihu flip prompt");
        check(SplashRules.shake("向上滑动"), "bilibili swipe prompt");
        check(SplashRules.shake("滑动或点击"), "cloudmusic swipe prompt");
        check(!SplashRules.shake("这是一段很长的新闻正文里面提到了摇一摇抽奖活动规则详情说明"), "reject long article text");

        check(!rules.claim(app, 5, true, 2), "ambiguous controls");
        check(!rules.claim(app, 5, false, 1), "normal skip control");
        check(!rules.claim(app, 5, true, 0), "vanished control");
        check(rules.claim(app, 5, true, 1), "unique splash control");
        check(!rules.claim(app, 5, true, 1), "duplicate event");
        check(rules.claim(app, 8, true, 1), "new splash window");

        SplashRules cooldownRules = new SplashRules();
        check(cooldownRules.claim("tv.danmaku.bili", 10, true, 1, 1000), "first bilibili skip");
        check(!cooldownRules.claim("tv.danmaku.bili", 10, true, 1, 2000), "blocked during cooldown");
        check(cooldownRules.claim("tv.danmaku.bili", 10, true, 1, 3500), "allowed on later relaunch in same window");

        String qiyi = "com.qiyi.video";
        check(SplashRules.adClose(app, app + ":id/topon_btn_close", null, null, true, true, false, false), "TopOn enclosing container");
        check(!SplashRules.adClose(app, app + ":id/topon_btn_close", null, null, false, true, false, false), "inline TopOn ad");
        check(!SplashRules.adClose(app, app + ":id/topon_btn_close", null, null, true, false, false, false), "unpaired TopOn control");
        check(SplashRules.adClose(app, app + ":id/csj_btn_close", null, null, true, false, true, false), "CSJ paired sibling");
        check(!SplashRules.adClose(app, "other:id/csj_btn_close", null, null, true, false, true, false), "foreign close ID");
        check(!SplashRules.adClose(app, app + ":id/csj_btn_close", "打开链接", null, true, false, true, false), "conflicting close label");
        check(SplashRules.adClose(qiyi, null, "关闭", null, true, false, false, true), "iQIYI contextual direct close");
        check(!SplashRules.adClose(qiyi, null, "关闭", null, true, false, false, false), "iQIYI unrelated close");

        sportsCases();
        redirectCases(app);
        wakePromptCases();
        sportsPromptCases();
        sportsMarketCases();
        System.out.println("SplashRulesTest passed");
    }

    private static void concurrentRetry() throws InterruptedException {
        SplashRules rules = new SplashRules();
        check(rules.claim(SplashRules.SPORTS, 8, true, 1, 10000), "first attempt");
        check(rules.canRetrySplash(8, 9900, 10000, 10400), "retry eligible");
        boolean[] won = new boolean[2];
        Thread worker = new Thread(() -> won[0] = rules.claimSplashRetry(SplashRules.SPORTS_SPLASH, 8, 9900, 10000, 10400));
        worker.start();
        won[1] = rules.claimSplashRetry(SplashRules.SPORTS_SPLASH, 8, 9900, 10000, 10400);
        worker.join();
        check(won[0] != won[1], "only one verified scan may click");
        check(!rules.claim(SplashRules.SPORTS, 8, true, 1, 12599), "winner keeps full cooldown");
    }
    private static void structuralRetryCases() {
        String warm = SplashRules.SPORTS + ".mvi.splash.AdActivity";
        SplashRules hot = new SplashRules();
        check(SplashRules.recheckSportsSplash(warm, 9, 9, 400) == SplashRules.Recheck.SCAN
                && SplashRules.recheckSportsSplash(warm, 9, -1, 800) == SplashRules.Recheck.RETRY
                && SplashRules.recheckSportsSplash(warm, 9, 10, 800) == SplashRules.Recheck.STOP
                && SplashRules.recheckSportsSplash(warm, 9, 9, 15000) == SplashRules.Recheck.STOP,
                "warm splash recheck respects window and deadline");
        check(!SplashRules.isSportsSplash("com.other.mvi.splash.AdActivity")
                && !SplashRules.isSportsSplash(SplashRules.SPORTS + ".mvi.home.AdActivity")
                && !SplashRules.canBackInterstitial(warm, 9, 9, 10000, 10400), "warm splash exact match and no back");
        check(hot.claim(SplashRules.SPORTS, 9, true, 1, 10000)
                && hot.claimSplashRetry(warm, 9, 9900, 10000, 10400)
                && !hot.claimSplashRetry(warm, 9, 9900, 10400, 10800), "one warm splash retry");
        SplashRules rules = new SplashRules();
        String app = SplashRules.SPORTS, splash = SplashRules.SPORTS_SPLASH;
        check(rules.claim(app, 8, true, 1, 10000), "structural skip reserved");
        check(!rules.claimSplashRetry("HomeActivity", 8, 9900, 10000, 10400), "activity changed");
        check(!rules.claimSplashRetry(splash, 9, 9900, 10000, 10400), "other window");
        check(!rules.claimSplashRetry(splash, 8, 9900, 10000, 10399), "too early");
        check(!rules.claim(app, 8, true, 1, 10400), "ordinary path cannot steal retry");
        check(rules.claimSplashRetry(splash, 8, 9900, 10000, 10400), "verified structural retry");
        check(!rules.claim(app, 8, true, 1, 10401), "retry remains reserved");
        check(!rules.claimSplashRetry(splash, 8, 9900, 10400, 10800), "single retry only");
        check(!rules.claim(app, 8, true, 1, 12599), "cooldown starts at retry");
        check(rules.claim(app, 8, true, 1, 12600), "cooldown expires");
        check(!rules.claimSplashRetry(splash, 8, 12500, 10000, 13000), "obsolete callback");
        rules.reset();
        check(rules.claim(app, 8, true, 1, 24000), "late initial scan");
        check(!rules.claimSplashRetry(splash, 8, 9500, 24000, 24500), "deadline crossed during verification");
    }
    private static void sportsCases() {
        String id = "com.zjwh.android_wh_physicalfitness:id/";
        String countdown = id + "tev_countdown";
        String five = "5S | 跳过", four = "4S | 跳过";
        String area = id + "ad_close_area";
        check(SplashRules.skipContainer(area, 1, null, ""), "dedicated unlabelled parent");
        check(!SplashRules.skipContainer(area, 2, null, "")
                && !SplashRules.skipContainer(area, 1, "", "下载")
                && !SplashRules.skipContainer(id + "ad_container", 1, null, null)
                && !SplashRules.skipContainer("other:id/ad_close_area", 1, null, null), "untrusted click area");
        check(SplashRules.sportsCountdown(countdown, "跳过 5秒", "跳过")
                && SplashRules.countdownTick(countdown, "跳过 5秒", "跳过", "跳过 4秒", "跳过")
                && SplashRules.countdownTick(countdown, "5S | 跳过", "5秒", "4S | 跳过", "4秒"),
                "consistent spoken and visible countdown");
        check(!SplashRules.countdownTick(countdown, "跳过 5秒", "跳过", "跳过 4秒", "打开")
                && !SplashRules.sportsCountdown(countdown, "跳过 5秒", "4秒")
                && !SplashRules.sportsCountdown(countdown, "5秒", null), "conflict or timer alone");
        check(SplashRules.sportsCountdown(countdown, "5s｜跳过", null), "lowercase full-width separator");
        check(SplashRules.countdownTick(countdown, "5秒 | 跳过", "", "4秒 | 跳过", ""), "localized countdown tick");
        check(!SplashRules.sportsCountdown(countdown, five, four), "conflicting countdown seconds");
        check(!SplashRules.skip(five, four) && !SplashRules.skip(five, "3秒"), "ordinary path rejects timing conflict");
        check(SplashRules.skip(five, "5秒") && SplashRules.skip("跳过", "3"), "compatible accessibility labels");
        for (String unsafe : new String[]{"6S | 跳过", "4S | 下载", "4秒后跳过", "跳过并安装", "4S | 跳过详情"})
            check(!SplashRules.sportsCountdown(countdown, unsafe, null), "unsafe countdown " + unsafe);
        check(SplashRules.compactControl(400, 400, 650, 510, 0, 0, 1080, 2400), "moved compact skip");
        check(!SplashRules.compactControl(0, 0, 1080, 2400, 0, 0, 1080, 2400)
                && !SplashRules.compactControl(-5, 10, 200, 90, 0, 0, 1080, 2400), "oversized or clipped skip");
        SplashRules.SportsSplash delayed = new SplashRules.SportsSplash(8, 1000);
        check(!delayed.needsStructure(8, 1800, 1300) && delayed.needsStructure(8, 2500, 1300), "quiet opening");
        check(!delayed.needsStructure(9, 4000, 1300) && !delayed.needsStructure(8, 16000, 1300), "expired scan");
        delayed.clicked(8);
        check(!delayed.needsStructure(8, 4100, 1300), "manual click stops scheduled scans");
        check(SplashRules.countdownTick(countdown, five, "", four, ""), "text tick");
        check(SplashRules.countdownTick(countdown, "", five, "", four), "description tick");
        check(SplashRules.countdownTick(countdown, five, five, four, four), "consistent tick");
        check(!SplashRules.countdownTick(countdown, five, five, four, five), "conflicting description");
        check(!SplashRules.countdownTick(countdown, five, "", "", four), "label moved to description");
        check(!SplashRules.countdownTick(id + "ad_close", five, "", four, ""), "wrong control");
        check(!SplashRules.countdownTick(countdown, four, "", five, ""), "countdown restarted");
        for (String changed : new String[]{"3S | 跳过", "4S|跳过", "4S | 下载", "跳过", ""}) {
            check(!SplashRules.countdownTick(countdown, five, "", changed, ""), "unexpected label: " + changed);
        }
        check(!SplashRules.freshEvent(100, 2000), "old event rejected");
        check(!SplashRules.freshEvent(2001, 2000), "future event rejected");
        check(SplashRules.freshEvent(800, 2000), "fresh event at expiry boundary");
        check(!SplashRules.sportsEventAfter(910, 920, 900), "out-of-order sports event");
        check(!SplashRules.sportsEventAfter(920, 910, 920), "queued event from previous sports action");
        check(SplashRules.sportsEventAfter(921, 910, 920), "new event can dismiss next sports ad");
        check(SplashRules.sportsClose(id + "ad_close", null, "关闭"), "exact sports close description");
        check(SplashRules.sportsClose(id + "ad_close", "关闭广告", null)
                && SplashRules.sportsClose(id + "ad_close", null, "关闭广告"), "explicit ad close text or description");
        check(!SplashRules.sportsClose(id + "ad_close", "关闭", null)
                && !SplashRules.sportsClose(id + "ad_close", "关闭广告", "立即领取")
                && !SplashRules.sportsClose(id + "ad_close", null, "关闭广告后下载"), "ambiguous or conflicting close");
        check(!SplashRules.sportsClose(id + "ad_close", "打开链接", "关闭"), "conflicting sports close text");
        check(!SplashRules.sportsClose(id + "normal_close", null, "关闭"), "ordinary sports close ID");
        check(!SplashRules.sportsClose("other:id/ad_close", null, "关闭"), "foreign sports close ID");
        int name = SplashRules.sportsMarker(id + "ad_icon_name");
        int description = SplashRules.sportsMarker(id + "ad_desc");
        int logo = SplashRules.sportsMarker(id + "ad_log");
        int image = SplashRules.sportsMarker(id + "ad_image");
        int foreignLogo = SplashRules.sportsMarker("other:id/ad_log");
        check(SplashRules.sportsStrip(name | description | logo | image), "top strip with additional image");
        check(!SplashRules.sportsStrip(name | description | foreignLogo), "top strip requires local logo");
        check(!SplashRules.sportsStrip(name | logo | image), "top strip requires description");
        check(!SplashRules.sportsStrip(description | logo | image), "top strip requires icon name");
        check(SplashRules.sportsCard(image | logo), "large card with image and logo");
        int video = SplashRules.sportsMarker(id + "media_view_frame") | SplashRules.sportsMarker(id + "ad_image_blur");
        check(SplashRules.videoCard(video | logo | description), "wrapped native video with ad label");
        check(!SplashRules.videoCard(video | logo) && !SplashRules.videoCard(video | description)
                && !SplashRules.videoCard(logo | description | SplashRules.sportsMarker(id + "media_view_frame")),
                "incomplete video evidence");
        check(SplashRules.bannerImage(81, 81, 1116, 254, 16), "native banner image control");
        check(!SplashRules.bannerImage(124, 81, 1116, 254, 16) && !SplashRules.bannerImage(81, 81, 1116, 254, 120)
                && !SplashRules.bannerImage(81, 81, 1116, 800, 16), "feedback and creative rejected");
        check(!SplashRules.sportsCard(image | foreignLogo), "large card requires local logo");
        check(!SplashRules.sportsCard(name | description | logo), "large card requires image");

        // 运动世界全程高危广告源、内嵌广告 SDK Activity、通用插屏关闭按钮校验
        check(SplashRules.isAlwaysAdRisk(SplashRules.SPORTS), "sportsworld is always-ad-risk");
        check(!SplashRules.isAlwaysAdRisk("com.zhihu.android"), "zhihu is not always-ad-risk");
        String embedded = "com.qq.e.ads.PortraitADActivity";
        check(SplashRules.startupTimeout(50, 1000, 1001) == 5 && SplashRules.startupTimeout(50, 1000, 15999) == 5
                && SplashRules.startupTimeout(50, 1000, 16000) == 50 && SplashRules.startupTimeout(0, 1000, 1010) == 0
                && SplashRules.startupTimeout(50, 1000, 990) == 50, "bounded launch notification delay");
        check(SplashRules.newSplashWindow(SplashRules.SPORTS_SPLASH, 8, 7, true)
                && SplashRules.newSplashWindow(SplashRules.SPORTS + ".mvi.splash.AdActivity", 9, 8, true)
                && !SplashRules.newSplashWindow(SplashRules.SPORTS_SPLASH, 8, 8, true)
                && !SplashRules.newSplashWindow(SplashRules.SPORTS_SPLASH, 8, 7, false)
                && !SplashRules.newSplashWindow(SplashRules.SPORTS_HOME, 8, 7, true), "rapid sports reentry");
        String redirectAd = "com.adgain.sdk.base.activity.AdActivity";
        check(SplashRules.immediateAdExit(redirectAd, 9, 8, 5000, 5016, 0), "new redirect page during prior ad cooldown");
        check(!SplashRules.immediateAdExit(redirectAd, 8, 8, 5000, 5016, 0)
                && !SplashRules.immediateAdExit(redirectAd, 9, 8, 5000, 5016, 4900)
                && !SplashRules.immediateAdExit(redirectAd, 9, 8, 5000, 5200, 0)
                && !SplashRules.immediateAdExit(redirectAd, 9, 8, 5020, 5016, 0)
                && !SplashRules.immediateAdExit(redirectAd + "Detail", 9, 8, 5000, 5016, 0)
                && !SplashRules.immediateAdExit(SplashRules.SPORTS_HOME, 9, 8, 5000, 5016, 0),
                "fast back crossed window, timing or activity boundary");
        check(SplashRules.embeddedWindow(embedded, 8, -1, true) == 8, "confirmed ad starts delay");
        check(SplashRules.embeddedWindow(embedded, 8, 8, false) == 8, "same-window content keeps delay");
        check(SplashRules.embeddedWindow(embedded, 9, 8, false) == -1, "new window cannot inherit ad identity");
        check(SplashRules.embeddedWindow(embedded, 8, -1, false) == -1, "content cannot rearm cancelled back");
        check(SplashRules.embeddedWindow(embedded, 9, 8, true) == 9, "independently confirmed replacement ad");
        check(SplashRules.embeddedWindow(SplashRules.SPORTS_SPLASH, 8, 8, true) == -1, "same-window non-ad cancels back");
        check(SplashRules.isEmbeddedAdActivity(SplashRules.SPORTS, "com.bytedance.sdk.openadsdk.stub.activity.Stub_Standard_Portrait_Activity"), "csj embedded ad");
        check(SplashRules.isEmbeddedAdActivity(SplashRules.SPORTS, "com.qq.e.ads.PortraitADActivity"), "gdt embedded ad");
        check(SplashRules.isEmbeddedAdActivity(SplashRules.SPORTS, "com.kwad.sdk.api.proxy.app.KsRewardVideoActivity"), "kwad embedded ad");
        check(SplashRules.isEmbeddedAdActivity(SplashRules.SPORTS, "com.yfanads.android.adx.AdWebActivity"), "yfan embedded ad");
        check(!SplashRules.isEmbeddedAdActivity(SplashRules.SPORTS, "com.zjwh.android_wh_physicalfitness.mvi.home.HomeActivity"), "own business activity never treated as embedded ad");
        check(!SplashRules.isEmbeddedAdActivity("com.zhihu.android", "com.bytedance.sdk.openadsdk.stub.activity.Stub_Standard_Portrait_Activity"), "embedded ad activity scoped to high-risk apps");

        check(SplashRules.isInterstitialAdPrompt("点击跳转详情或第三方应用"), "meituan interstitial prompt");
        check(SplashRules.isBackPrompt("点击跳转详情或第三方应用", null), "explicit redirect notice");
        check(SplashRules.isBackPrompt(null, "跳转详情或第三方应用"), "redirect description");
        for (String weak : new String[]{"点击查看详情", "立即查看详情", "立即下载体验", "打开第三方应用", "不允许跳转详情或第三方应用"}) {
            check(!SplashRules.isBackPrompt(weak, null), "ordinary text cannot trigger back: " + weak);
        }
        String home = SplashRules.SPORTS + ".HomeActivity";
        check(SplashRules.canBackInterstitial(home, 8, 8, 800, 2000), "fresh same window");
        check(!SplashRules.canBackInterstitial(home, 8, 9, 800, 2000), "window changed during scan");
        check(!SplashRules.canBackInterstitial(home, 8, 8, 800, 2001), "expired during scan");
        check(!SplashRules.canBackInterstitial(home, 8, 8, 2001, 2000), "future back request");
        check(!SplashRules.canBackInterstitial(SplashRules.SPORTS_SPLASH, 8, 8, 800, 2000), "no back on splash");
        check(!SplashRules.canBackInterstitial("", 8, 8, 800, 2000), "unknown activity");
        check(SplashRules.isGenericAdCloseButton(SplashRules.SPORTS, id + "tt_insert_dislike_icon_img", null, null), "csj dislike icon");
        check(SplashRules.isGenericAdCloseButton(SplashRules.SPORTS, null, null, "关闭"), "explicit close desc");
        check(!SplashRules.isGenericAdCloseButton(SplashRules.SPORTS, id + "iv_close", "打开美团", null), "conflicting text rejected");

        // 运动世界额外拦截跳往小红书/抖音/小米浏览器等常见导流目标，普通 App 不受影响
        check(SplashRedirect.isRedirectTargetForSource(SplashRules.SPORTS, "com.xingin.xhs", null), "sportsworld->xhs blocked");
        check(SplashRedirect.isRedirectTargetForSource(SplashRules.SPORTS, "com.android.browser", null), "sportsworld->browser blocked");
        check(!SplashRedirect.isRedirectTargetForSource("com.zhihu.android", "com.xingin.xhs", null), "zhihu->xhs untouched");

        SplashRules.AdConfirmation confirmation = new SplashRules.AdConfirmation();
        check(!confirmation.allows(8, 0, 500), "no action after boot");
        confirmation.record(8, 1000, false);
        check(!confirmation.allows(8, 1000, 1200), "rejected close cannot confirm");
        confirmation.record(8, 2000, true);
        check(!confirmation.allows(9, 2000, 2100), "other window cannot inherit confirmation");
        check(!confirmation.allows(8, 2200, 2300), "newer back or skip supersedes close");
        check(!confirmation.allows(8, 2000, 1999), "future close");
        check(confirmation.allows(8, 2000, 4500), "same window at confirmation deadline");
        check(!confirmation.allows(8, 2000, 4501), "expired during second scan");
        confirmation.record(8, 3000, false);
        check(!confirmation.allows(8, 3000, 3100), "confirmation cannot chain");
        confirmation.record(8, 4000, true);
        confirmation.removed(8, 3900);
        check(confirmation.allows(8, 4000, 4100), "stale removal cannot cancel new close");
        confirmation.removed(8, 4200);
        check(!confirmation.allows(8, 4000, 4300), "reused window after removal");
        check(!SplashRules.isDislikeConfirmOption("不再显示", null), "generic suppression is not an ad action");
        check(SplashRules.isDislikeConfirmOption("不感兴趣", null), "dislike option");
        check(SplashRules.isDislikeConfirmOption(null, "关闭此广告"), "close this ad option");
        check(!SplashRules.isDislikeConfirmOption("立即查看", null), "non-dislike rejected");
        check(SplashRules.isSquareIcon(81, 81), "81x81 banner close icon");
        check(SplashRules.bannerId(id + "home_banner") && SplashRules.bannerId(id + "fl_banner_native")
                && !SplashRules.bannerId("other:id/home_banner") && !SplashRules.bannerId(id + "home_banner_detail")
                && !SplashRules.bannerId(null), "only sports banner containers isolate descendants");
        check(SplashRules.bannerClose(id + "ad_close", "", "", 81, 81, 1116, 254), "named banner close");
        check(SplashRules.bannerClose(null, "关闭广告", null, 205, 72, 1116, 254), "explicit close label");
        check(!SplashRules.bannerClose(null, null, null, 81, 81, 1116, 254)
                && !SplashRules.bannerClose(null, null, null, 124, 81, 1116, 254)
                && !SplashRules.bannerClose(id + "ad_close", "", "", 1116, 254, 1116, 254)
                && !SplashRules.bannerClose(id + "iv_close", "打开", "关闭", 81, 81, 1116, 254)
                && !SplashRules.bannerClose(id + "iv_close", "", "", 81, 81, 120, 100), "banner body or ambiguous child");
        check(!SplashRules.isSquareIcon(600, 120), "wide rectangle rejected");

        // 运动世界持续停留超过 20 秒依然保持防跳转警戒（不受 10s MAX_SOURCE_MS 截断）
        SplashRedirect longSw = new SplashRedirect();
        longSw.source(SplashRules.SPORTS, 10, 1000, true);
        longSw.source(SplashRules.SPORTS, 10, 15000, true);
        longSw.source(SplashRules.SPORTS, 10, 26000, true);
        check(longSw.foreground("com.sankuai.meituan", null, 20, 27500, true), "sportsworld stays protected past 25s");

        // 运动世界即使误触点击后，依然拦截 HyperOS 跨应用弹窗（除微信/支付宝等安全目标外）
        SplashRedirect.WakePrompt swWp = new SplashRedirect.WakePrompt();
        swWp.source(SplashRules.SPORTS, 10, 1000, 1000, false);
        swWp.click(SplashRules.SPORTS, 1200, 1200, false);
        check(swWp.dialog(true, SECURITY_CENTER, CONFIRM_START, 15, 15, 1500, 1500, "美团"), "sportsworld misclick still intercepts meituan");
        swWp.reset();
        swWp.source(SplashRules.SPORTS, 10, 1000, 1000, false);
        check(!swWp.dialog(true, SECURITY_CENTER, CONFIRM_START, 15, 15, 1500, 1500, "微信"), "sportsworld never intercepts wechat");
    }

    private static final String SECURITY_CENTER = "com.miui.securitycenter";
    private static final String CONFIRM_START = "com.miui.wakepath.ui.ConfirmStartActivity";
    private static final String EVENT_TITLE = "com.miui.securitycenter:id/event_title";
    private static final String SPORTS_PROMPT = "运动世界 想要打开 美团，是否允许？";

    private static void wakePromptCases() {
        check("美团".equals(SplashRedirect.WakePrompt.parseTargetLabel("运动世界 想要打开 美团，是否允许？")), "parse meituan");
        check("京东".equals(SplashRedirect.WakePrompt.parseTargetLabel("知乎 想要打开 京东, 是否允许?")), "parse jd halfwidth");
        check("淘宝".equals(SplashRedirect.WakePrompt.parseTargetLabel("哔哩哔哩\u00a0想要启动\n淘宝，是否允许？")), "parse taobao whitespace");
        check(SplashRedirect.WakePrompt.parseTargetLabel("未知弹窗内容") == null, "reject non-wake title");

        check(SplashRedirect.WakePrompt.isSafeTarget("微信"), "wechat is safe");
        check(SplashRedirect.WakePrompt.isSafeTarget("支付宝"), "alipay is safe");
        check(SplashRedirect.WakePrompt.isSafeTarget("中国工商银行"), "bank is safe");
        check(!SplashRedirect.WakePrompt.isSafeTarget("淘宝"), "taobao is not safe");
        check(SplashRedirect.WakePrompt.isAdTarget("京东"), "jd is ad target");
        check(SplashRedirect.WakePrompt.isNegativeButton("拒绝", null), "deny button");
        check(SplashRedirect.WakePrompt.isNegativeButton("不允许", null), "disallow button");
        check(!SplashRedirect.WakePrompt.isNegativeButton("允许", null), "allow is not negative");

        SplashRedirect.WakePrompt wp = new SplashRedirect.WakePrompt();
        // 开屏高风险期：知乎弹起京东 -> 立即拦截
        wp.source("com.zhihu.android", 10, 1000, 1000, true);
        check(wp.dialog(true, SECURITY_CENTER, CONFIRM_START, 15, 15, 1500, 1500, "京东"), "intercept zhihu->jd in splash");
        check(!wp.takeDismiss(true, 15, 1600, true), "wait settle");
        check(wp.takeDismiss(true, 15, 1700, true), "dismiss after settle");
        check(!wp.takeDismiss(true, 15, 1710, true), "single dismiss only");

        for (long at : new long[]{9000, 9001}) {
            wp.reset();
            wp.source("com.zhihu.android", 10, 1000, 1000, true);
            wp.source("com.zhihu.android", 10, 8900, 8900, true);
            wp.click("com.zhihu.android", at, at, false);
            check(wp.dialog(true, SECURITY_CENTER, CONFIRM_START, 15, 15, at, at, "京东") == (at == 9000),
                    "fixed splash deadline at " + at);
        }
        wp.reset();
        wp.source("com.zhihu.android", 10, 1000, 1000, true);
        wp.source("com.dragon.read", 11, 1100, 1100, false);
        wp.click("com.dragon.read", 1200, 1200, false);
        check(!wp.dialog(true, SECURITY_CENTER, CONFIRM_START, 15, 15, 1300, 1300, "京东"), "risk stays with source");
        // 安全目标（微信）绝不拦截，即便处于开屏期
        wp.reset();
        wp.source("com.zhihu.android", 10, 1000, 1000, true);
        check(!wp.dialog(true, SECURITY_CENTER, CONFIRM_START, 15, 15, 1500, 1500, "微信"), "never intercept wechat");

        // 非开屏期用户主动点击后再跳淘宝 -> 放行
        wp.reset();
        wp.source("com.ss.android.ugc.aweme", 10, 1000, 1000, false);
        wp.click("com.ss.android.ugc.aweme", 1200, 1200, false);
        check(!wp.dialog(true, SECURITY_CENTER, CONFIRM_START, 15, 15, 1500, 1500, "淘宝"), "allow deliberate non-splash click");

        // 开屏期误触点击后再跳淘宝 -> 依然拦截
        wp.reset();
        wp.source("com.ss.android.ugc.aweme", 10, 1000, 1000, true);
        wp.click("com.ss.android.ugc.aweme", 1200, 1200, true);
        check(wp.dialog(true, SECURITY_CENTER, CONFIRM_START, 15, 15, 1500, 1500, "淘宝"), "splash misclick still intercepted");

        // 非开屏期无点击直接弹美团 -> 拦截
        wp.reset();
        wp.source(SplashRules.SPORTS, 10, 1000, 1000, false);
        check(wp.dialog(true, SECURITY_CENTER, CONFIRM_START, 15, 15, 1600, 1600, "美团"), "non-click ad target intercepted");
    }

    private static void sportsPromptCases() {
        check(SplashRedirect.SportsPrompt.title(SECURITY_CENTER, EVENT_TITLE, SPORTS_PROMPT),
                "observed Sportsworld and Meituan title");
        check(SplashRedirect.SportsPrompt.title(SECURITY_CENTER, EVENT_TITLE,
                " \t运动世界\u00a0想要打开\n美团，是否允许？\u3000"), "normalized title whitespace");
        check(!SplashRedirect.SportsPrompt.title(SECURITY_CENTER, EVENT_TITLE, SPORTS_PROMPT + " 请确认"),
                "title must match in full");
        check(!SplashRedirect.SportsPrompt.title("android", EVENT_TITLE, SPORTS_PROMPT), "foreign title node package");

        SplashRedirect.SportsPrompt state = new SplashRedirect.SportsPrompt();
        state.source(42, 1000, 1000);
        check(state.dialog(true, SECURITY_CENTER, CONFIRM_START, 47, 47, 2200, 2400, true), "exact fresh dialog enters AUTO");
        check(!state.takeBack(true, 47, 2600, true), "wait for settle");
        check(state.takeBack(true, 47, 2700, true), "issue one Back after live revalidation");
        check(!state.takeBack(true, 47, 2710, true), "suppress repeated Back");
    }

    private static final String MARKET = "com.xiaomi.market";
    private static final String JOIN = "com.xiaomi.market.ui.JoinActivity";
    private static final String SEARCH = "com.xiaomi.market.ui.SearchActivityPhone";
    private static final String THIRD_PART = "com.xiaomi.market.ui.ThirdPartAppDetailActivity";

    private static SplashRedirect.SportsMarket sportsSource() {
        SplashRedirect.SportsMarket state = new SplashRedirect.SportsMarket();
        state.observe(true, SplashRules.SPORTS, 42, SplashRules.SPORTS, "fixture.Sports", 42, 1000, 1000);
        return state;
    }

    private static boolean market(SplashRedirect.SportsMarket state, CharSequence activity, int window, long at) {
        return state.observe(true, MARKET, window, MARKET, activity, window, at, at);
    }

    private static void sportsMarketCases() {
        check(SplashRedirect.isMarketLanding(MARKET, JOIN), "join is market landing");
        check(SplashRedirect.isMarketLanding(MARKET, SEARCH), "search is market landing");
        check(SplashRedirect.isMarketLanding(MARKET, THIRD_PART), "third part detail is market landing");
        check(!SplashRedirect.isMarketLanding(MARKET, "com.xiaomi.market.ui.MarketTabActivity"), "market home excluded");
        check(!SplashRedirect.isMarketLanding(MARKET, "com.xiaomi.market.ui.HomeActivity"), "home activity excluded");

        check(!market(new SplashRedirect.SportsMarket(), JOIN, 47, 1500), "Market alone does not offer return");
        check(!sportsSource().observe(false, MARKET, 47, MARKET, JOIN, 47, 1500, 1500), "OFF disables Market return");
        check(!market(sportsSource(), JOIN, 42, 1500), "Market must have different window");
        check(!market(sportsSource(), "com.xiaomi.market.ui.HomeActivity", 45, 1200), "wrong Market activity breaks direct transition");

        SplashRedirect.SportsMarket state = sportsSource();
        check(market(state, THIRD_PART, 47, 1500), "ThirdPartAppDetailActivity stages automatic return");
        check(!state.take(MARKET, 47, 1600), "Market action waits for settle");
        check(state.take(MARKET, 47, 1800), "Market action fires after settle");
        check(!state.take(MARKET, 47, 1810), "second callback cannot relaunch");

        // 非运动世界（如知乎）跳转小米应用商店也支持，且允许先到达 FrameLayout 过渡事件再到达真实落地页
        state = new SplashRedirect.SportsMarket();
        state.observe(true, "com.zhihu.android", 12, "com.zhihu.android", "LauncherActivity", 12, 1000, 1000);
        check(!market(state, "android.widget.FrameLayout", 18, 1200), "transient FrameLayout does not cancel market source");
        check(market(state, "com.xiaomi.market.ui.detail.AppDetailActivityInner", 18, 1500), "zhihu to AppDetailActivityInner stages return");
        check("com.zhihu.android".equals(state.sourceApp()), "preserves original source app");
        check(state.take(MARKET, 18, 1800), "takes return for zhihu");

        // SplashRedirect 主链路同样容忍小米应用商店过渡 FrameLayout 后命中 AppDetailActivityInner
        SplashRedirect mainMarket = new SplashRedirect();
        mainMarket.source("com.zhihu.android", 12, 1000, true);
        check(!mainMarket.foreground(MARKET, "android.widget.FrameLayout", 18, 1200, true), "transient class keeps source");
        check(mainMarket.foreground(MARKET, "com.xiaomi.market.ui.detail.AppDetailActivityInner", 18, 1400, true), "detail landing triggers return");
        check("com.zhihu.android".equals(mainMarket.pendingSource()), "source kept across transient class");

        // Join -> Search handoff
        state = sportsSource();
        check(market(state, JOIN, 47, 1500), "stage Join landing");
        check(market(state, SEARCH, 48, 1700), "Search handoff preserves return");
        check(state.take(MARKET, 48, 2000), "Search takes over from Join after settling");
    }

    private static void redirectCases(String app) {
        String shop = "com.taobao.taobao";
        check(SplashRules.isEmbeddedAdActivity(SplashRules.SPORTS, "com.byazt.cef.Stub_Standard_Portrait_Activity"),
                "recognizes obfuscated CSJ stub ad activity in sportsworld");
        check(!SplashRules.isEmbeddedAdActivity(SplashRules.SPORTS, SplashRules.SPORTS + ".mvi.home.HomeActivity"),
                "does not treat sportsworld own home activity as embedded ad");
        check(!SplashRules.isGenericAdCloseButton(SplashRules.SPORTS, null, null, null), "anonymous banner icon rejected");
        check(!SplashRules.isGenericAdCloseButton(SplashRules.SPORTS, SplashRules.SPORTS + ":id/ad_close_download", null, null), "partial close id rejected");
        check(!SplashRules.isDislikeConfirmOption("关闭广告", "下载"), "contradictory action rejected");
        // 小米应用商店自动下载取消/暂停按钮识别（绝不误点安装/继续/下载/打开）
        check(SplashRules.isMarketDownloadCancelControl(null, "暂停", null), "market pause button");
        check(SplashRules.isMarketDownloadCancelControl(null, "取消下载", null), "market cancel download");
        for (String ambiguous : new String[]{"好评率98%", "优惠50%", "101%", "100.1%", "-5%", "下载中有优惠", "等待下载", "连接中"}) {
            check(!SplashRules.isMarketDownloadCancelControl(null, ambiguous, null), ambiguous);
        }
        check(!SplashRules.isMarketDownloadCancelControl(MARKET + ":id/pause", "下载", "18%"), "conflicting action");
        for (String progress : new String[]{"0%", "下载中 99.5%", "100%"}) {
            check(SplashRules.isMarketDownloadCancelControl(null, null, progress), progress);
        }
        check(SplashRules.isSplashActivity("com.example.AdActivity"), "explicit ad activity");
        check(!SplashRules.isSplashActivity("com.example.ReadActivity")
                && !SplashRules.isSplashActivity("DownloadActivity"), "ordinary activity suffix");
        check(SplashRules.isMarketDownloadCancelControl(null, "18%", null), "market percentage progress button");
        check(SplashRules.isMarketDownloadCancelControl(null, "正在下载 35%", null), "market downloading progress");
        check(SplashRules.isMarketDownloadCancelControl("com.xiaomi.market:id/cancel_download", null, null), "market cancel id");
        check(!SplashRules.isMarketDownloadCancelControl(null, "安装", null), "never click install");
        check(!SplashRules.isMarketDownloadCancelControl(null, "继续", null), "never click resume");
        check(!SplashRules.isMarketDownloadCancelControl(null, "免费下载", null), "never click free download");
        check(!SplashRules.isMarketDownloadCancelControl(null, "打开", null), "never click open");
        // 系统安装器取消按钮与广告源拦截边界
        check(SplashRules.isInstallerCancelButton("取消", null), "installer cancel");
        check(SplashRules.isInstallerCancelButton("取消安装", null), "installer cancel install");
        check(!SplashRules.isInstallerCancelButton("继续安装", null), "never click continue install");
        check(SplashRedirect.isPackageInstaller("com.miui.packageinstaller"), "miui packageinstaller recognized");
        SplashRedirect inst = new SplashRedirect();
        check(!inst.foreground("com.miui.packageinstaller", 90, 1000, true), "manual installer from idle not intercepted");
        inst.source(SplashRules.SPORTS, 10, 2000, true);
        check(inst.foreground("com.miui.packageinstaller", 91, 2300, true), "ad-triggered packageinstaller intercepted");
        // 运动世界静止超过 10 秒后跳转仍保持有效，但回桌面立刻失效
        SplashRedirect idleSw = new SplashRedirect();
        idleSw.source(SplashRules.SPORTS, 10, 1000, true);
        check(idleSw.foreground(MARKET, THIRD_PART, 20, 25000, true), "sportsworld still intercepts after 24s stillness");
        idleSw.cancel();
        idleSw.source(SplashRules.SPORTS, 10, 30000, true);
        check(!idleSw.foreground("com.miui.home", 5, 31000, true), "launcher clears sportsworld source");
        check(!idleSw.foreground(MARKET, THIRD_PART, 20, 31500, true), "market after launcher not intercepted");
        check(SplashRedirect.shopping("com.sankuai.meituan"), "meituan is redirect target");
        check(SplashRedirect.shopping("com.taobao.idlefish"), "idlefish is redirect target");
        check(SplashRedirect.shopping("com.miui.hybrid"), "miui quickapp is redirect target");

        SplashRedirect state = new SplashRedirect();
        check(!state.foreground(shop, 4, 150, true), "missing splash source");
        state.source(app, 3, 200, true);
        state.cancel();
        check(!state.foreground(shop, 4, 300, true), "manual cancel clears source");
        state.source(app, 3, 400, true);
        state.source(app, 3, 450, false);
        check(!state.foreground(shop, 4, 500, true), "normal video page invalidates source");
        state.source(app, 3, 700, true);
        check(!state.foreground("com.miui.home", 7, 750, true), "launcher breaks direct transition");
        check(!state.foreground(shop, 4, 800, true), "user opening taobao from launcher is never pulled back");

        state.source(app, 3, 1200, true);
        check(!state.foreground(shop, 4, 6300, true), "expired transition");
        state.source(app, 3, 2200, true);
        check(state.foreground(shop, 4, 2300, true), "direct eligible landing");
        check(app.equals(state.pendingSource()), "pending source exposed for relaunch");
        check(state.pendingTarget(shop, 8, 2400), "same target app changing window during cold launch stays pending");
        check(!state.pendingTarget("com.miui.home", 9, 2450), "leaving target app cancels pending");
        check(!state.beginAutomaticBack("com.miui.home", 9, 2600), "cannot back out of non-target app");

        state.source(app, 3, 2500, true);
        check(state.foreground(shop, 4, 2600, true), "fresh eligible landing");
        check(!state.beginAutomaticBack(shop, 4, 2750), "wait settle");
        check(state.beginAutomaticBack(shop, 4, 2900), "one automatic return");
        check(!state.beginAutomaticBack(shop, 4, 2901), "no repeated back");
        check(!state.observeReturn(shop, 4, 3000), "shopping screen is not confirmed return");
        check(state.observeReturn(app, 3, 3050), "actual source foreground confirms return");

        // 多层链式跳转接力：运动世界 -> 小米应用商店详情页 -> 淘宝 -> 拼多多，全部归集到 unwantedTargets 并拉回运动世界
        String lite = MARKET + ".ui.LiteWebActivity";
        String hybrid = "com.miui.hybrid";
        SplashRedirect bridge = new SplashRedirect();
        String suspended = "com.android.internal.app.SuspendedAppActivity";
        String message = "快应用服务框架目前无法使用。该应用是由Shell所管理。";
        SplashRedirect.Notice notice = new SplashRedirect.Notice();
        for (int delay : new int[]{259, 128}) {
            notice.sports(1000);
            notice.transit(MARKET, JOIN, 1013);
            check(notice.prompt(1000 + delay, 1100 + delay, -1), "join survives missing LiteWeb event");
            check(!notice.prompt(1000 + delay, 1764, -1), "prompt cannot extend transit");
            notice.clear();
            check(!notice.prompt(1300, 1400, 22), "manual launch after desktop");
        }
        notice.sports(3000);
        check(!notice.prompt(3200, 3300, -1) && notice.prompt(3200, 3300, 22),
                "missing market event needs a store window behind the prompt");
        notice.transit(MARKET, lite, 3350);
        check(!notice.prompt(3300, 3400, 22), "old prompt cannot use a new bridge");
        notice.clear();
        notice.transit(MARKET, lite, 3500);
        check(!notice.prompt(3600, 3700, 22), "user interruption drops sports source");
        notice.enter(1000);
        check(notice.modal(42, 3340) && notice.sameModal(42, 3340, 3700)
                && !notice.sameModal(43, 3340, 3700) && !notice.sameModal(42, 3340, 4091),
                "direct sports to modal transition must stay in the same window");
        notice.clear();
        check(!notice.sameModal(42, 3340, 3700) && !notice.modal(43, 3800), "manual interruption invalidates modal");
        notice.enter(1000);
        check(!notice.modal(42, 16000) && !notice.modal(-1, 1100), "startup and valid window required");
        notice.sports(4000);
        check(!notice.prompt(9001, 9100, 22), "stale sports source");
        check(SplashRedirect.frameworkNotice("应用无法使用", message, "确定")
                && !SplashRedirect.frameworkNotice("应用无法使用", "其他应用目前无法使用。该应用是由Shell所管理。", "确定")
                && !SplashRedirect.frameworkNotice("应用无法使用", message, "解除暂停")
                && !SplashRedirect.frameworkNotice("权限申请", message, "确定"), "only dismiss exact framework notice");
        bridge.source(SplashRules.SPORTS, 10, 100, true);
        check(!bridge.suspendedPrompt(suspended, 150, 160), "manual launch without market bridge");
        check(bridge.waitForQuickApp(MARKET, lite, 200)
                && !bridge.suspendedPrompt(suspended, 199, 205)
                && !bridge.suspendedPrompt("android.app.AlertDialog", 210, 215)
                && bridge.suspendedPrompt(suspended, 210, 950)
                && !bridge.suspendedPrompt(suspended, 210, 951), "suspension limited to live market transition");
        bridge.cancel();
        check(!bridge.suspendedPrompt(suspended, 210, 220), "cancelled bridge cannot close prompt");
        bridge.source(SplashRules.SPORTS, 10, 300, true);
        check(!bridge.marketEvent(MARKET, lite, 299, 360) && !bridge.marketEvent(MARKET, lite, 350, 1100)
                && !bridge.marketEvent("other", lite, 350, 360)
                && bridge.marketEvent(MARKET, lite, 350, 500), "market event without a readable root");
        bridge.source(SplashRules.SPORTS, 10, 510, true);
        check(bridge.suspendedPrompt(suspended, 520, 650) && !bridge.suspendedPrompt(suspended, 520, 1101),
                "stale root must not erase or extend quick app evidence");
        bridge.cancel();
        bridge.source(SplashRules.SPORTS, 10, 1000, true);
        check(bridge.foreground(MARKET, SplashRedirect.SportsMarket.JOIN, 20, 1032, true), "quick app market join");
        check(bridge.waitForQuickApp(MARKET, lite, 1096) && !bridge.beginAutomaticBack(MARKET, 21, 1300), "never act on web bridge");
        check(bridge.foreground(hybrid, 22, 1301, true) && bridge.waitForQuickApp(MARKET, lite, 1347)
                && bridge.foreground(hybrid, 23, 1547, true) && bridge.beginAutomaticBack(hybrid, 23, 1797),
                "market bounce lost sports source");
        check(bridge.observeReturn(SplashRules.SPORTS, 10, 1900), "quick app returned to sports");
        bridge.source(SplashRules.SPORTS, 10, 2000, true);
        check(bridge.waitForQuickApp(MARKET, lite, 2100) && !bridge.foreground("com.eg.android.AlipayGphone", 24, 2200, true),
                "bridge cannot authorize payment return");
        bridge.source(SplashRules.SPORTS, 10, 3000, true);
        check(bridge.waitForQuickApp(MARKET, lite, 3100) && bridge.waitForQuickApp(MARKET, lite, 3520)
                && !bridge.foreground(hybrid, 24, 3900, true), "web updates must not extend bridge timeout");
        bridge.source(SplashRules.SPORTS, 10, 10000, true);
        check(bridge.waitForQuickApp(MARKET, lite, 12827) && bridge.foreground(hybrid, 31, 12898, true)
                && bridge.waitForQuickApp(MARKET, lite, 12909) && bridge.foreground(hybrid, 32, 12963, true)
                && bridge.beginAutomaticBack(hybrid, 32, 13213), "sparse warm-launch events lost quick app");
        bridge.cancel();
        bridge.source(SplashRules.SPORTS, 10, 14000, true);
        check(!bridge.waitForQuickApp(MARKET, lite, 19001), "old sports session captured ordinary web activity");
        bridge.cancel();
        bridge.source("com.zhihu.android", 10, 4000, true);
        check(!bridge.waitForQuickApp(MARKET, lite, 4050), "unrelated source must not track web bridge");
        String xiaomi = "com.miui.systemAdSolution", deepLink = "com.miui.app.deeplink.DeepLinkActivity";
        String yfan = "com.yfanads.android.adx.core.TransparentActivity", taobao = "com.taobao.taobao";
        SplashRedirect relay = new SplashRedirect();
        relay.source(SplashRules.SPORTS, 10, 900, true);
        check(relay.startAdBridge(SplashRules.SPORTS, yfan, 1000, 1008), "Yfan transition");
        check(!relay.startAdBridge(xiaomi, deepLink, 1015, 1029)
                && !relay.foreground(xiaomi, deepLink, 11, 1029, true) && relay.hasActiveSource(1030),
                "Xiaomi bridge must preserve source without becoming a return target");
        relay.source(SplashRules.SPORTS, 10, 1042, true);
        check(relay.bridgeLanding(taobao, 12, 1400) && !relay.bridgeLanding(taobao, 12, 1401)
                && !relay.beginAutomaticBack(taobao, 12, 1649) && relay.beginAutomaticBack(taobao, 12, 1650)
                && relay.observeReturn(SplashRules.SPORTS, 10, 1700), "missed Taobao event after brief home");
        relay.source(SplashRules.SPORTS, 10, 2000, true);
        check(relay.startAdBridge(xiaomi, deepLink, 2015, 2029)
                && !relay.foreground(xiaomi, deepLink, 11, 2029, true)
                && relay.foreground(taobao, 12, 2193, true), "193ms redirect without home event");
        check(relay.bridgeInProgress(2250), "user must be able to interrupt pending return");
        relay.cancel();
        check(!relay.beginAutomaticBack(taobao, 12, 2500) && !relay.bridgeLanding(taobao, 12, 2500),
                "manual click cancelled both pending and delayed actions");
        for (String other : new String[]{"com.miui.home", "com.tencent.mm", "com.eg.android.AlipayGphone"}) {
            relay.source(SplashRules.SPORTS, 10, 3000, true);
            check(relay.startAdBridge(xiaomi, deepLink, 3015, 3029)
                    && !relay.bridgeLanding(other, 12, 3400) && !relay.foreground(other, 12, 3400, true)
                    && !relay.bridgeLanding(taobao, 13, 3450), "unrelated foreground " + other);
        }
        relay.source(SplashRules.SPORTS, 10, 4000, true);
        check(!relay.startAdBridge(xiaomi, deepLink + "Detail", 4010, 4020)
                && !relay.startAdBridge("other", deepLink, 4010, 4020)
                && !relay.startAdBridge(xiaomi, deepLink, 4010, 4800)
                && !relay.bridgeLanding(taobao, 12, 4100), "unverified ad bridge");
        check(relay.startAdBridge(xiaomi, deepLink, 4100, 4110)
                && !relay.bridgeLanding(taobao, 12, 4851), "expired delayed check");
        relay.cancel();
        relay.source("com.zhihu.android", 10, 5000, true);
        check(!relay.startAdBridge(xiaomi, deepLink, 5100, 5110), "unrelated ad source");
        SplashRedirect chain = new SplashRedirect();
        chain.source(SplashRules.SPORTS, 10, 1000, true);
        check(chain.foreground(MARKET, THIRD_PART, 20, 1200, true), "hop 1 market");
        check(chain.chainTarget("com.taobao.taobao", null, 21, 1350), "hop 2 taobao chained from pending");
        check(SplashRules.SPORTS.equals(chain.pendingSource()), "original source preserved across chain");
        check(chain.unwantedTargets().contains(MARKET) && chain.unwantedTargets().contains("com.taobao.taobao"),
                "both chained unwanted targets recorded");
        check(chain.beginAutomaticBack("com.taobao.taobao", 21, 1700), "begin return after chain settle");
        check(chain.chainTarget("com.xunmeng.pinduoduo", null, 22, 1800), "hop 3 pdd chained during returning");
        check(chain.unwantedTargets().contains("com.xunmeng.pinduoduo"), "third unwanted target recorded");
        check(chain.beginAutomaticBack("com.xunmeng.pinduoduo", 22, 2100), "begin second return for hop 3");
        check(chain.observeReturn(SplashRules.SPORTS, 10, 2300), "confirmed return to sportsworld");

        // 有上限连续拉回（最多 3 次防死循环，但允许第 2、3 次余震跳转）
        SplashRedirect bounded = new SplashRedirect();
        for (int attempt = 1; attempt <= SplashRedirect.MAX_CHAIN_RETURNS; attempt++) {
            long base = 5000L + attempt * 600L;
            bounded.source(app, 30, base, true);
            check(bounded.foreground(shop, 40 + attempt, base + 100, true), "bounded hop " + attempt);
            check(bounded.beginAutomaticBack(shop, 40 + attempt, base + 400), "bounded return " + attempt);
            check(bounded.observeReturn(app, 30, base + 500), "bounded confirm " + attempt);
        }
        bounded.source(app, 30, 7500, true);
        check(!bounded.foreground(shop, 50, 7600, true), "4th immediate loop blocked by cap");
        bounded.normalPage(app);
        bounded.source(app, 30, 7700, true);
        check(bounded.foreground(shop, 51, 7800, true), "normal page resets chain cap");

        SplashRedirect alternating = new SplashRedirect();
        alternating.source(app, 30, 1000, true);
        String otherShop = "com.xunmeng.pinduoduo";
        check(alternating.foreground(shop, 40, 1100, true), "start alternating chain");
        check(alternating.beginAutomaticBack(shop, 40, 1350), "first return");
        check(alternating.chainTarget(otherShop, null, 41, 1400)
                && alternating.beginAutomaticBack(otherShop, 41, 1650), "second return");
        check(alternating.chainTarget(shop, null, 42, 1700)
                && alternating.beginAutomaticBack(shop, 42, 1950), "third return");
        check(!alternating.chainTarget(otherShop, null, 43, 2000)
                && !alternating.beginAutomaticBack(otherShop, 43, 2250), "fourth return blocked without source event");
        for (long at : new long[]{4600, 4601}) {
            SplashRedirect late = new SplashRedirect();
            late.source(app, 30, 1000, true);
            check(late.foreground(shop, 40, 1100, true) && late.chainTarget(otherShop, null, 41, 4350), "late handoff");
            check(late.beginAutomaticBack(otherShop, 41, at) == (at == 4600), "original action deadline " + at);
        }
        // 冷却自动过期（无需显式 normalPage）
        state.source(app, 14, 12000, true);
        check(state.foreground("com.sankuai.meituan", 18, 12500, true), "meituan landing after cooldown expiry");
        check(!state.beginAutomaticBack("com.sankuai.meituan", 18, 16500), "late callback expired");
    }
}
