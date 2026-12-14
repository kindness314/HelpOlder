package cn.helpolder.family;

public final class SplashStatsTest {
    private static void delayedExitCases() {
        String app = SplashRules.SPORTS;
        String home = app + ".mvi.home.HomeActivity";
        SplashStats stats = new SplashStats(0);
        stats.structure.record(true, 1, SplashStats.Result.ACCEPTED, 1000);
        stats.awaitWindow(9, 1050);
        if (stats.clickedInNewWindow(app, 8, 1100) || stats.clickedInNewWindow(app, 9, 1049)
                || stats.clickedInNewWindow("other", 9, 1100) || !stats.clickedInNewWindow(app, 9, 1100))
            throw new AssertionError("click attributed to wrong window");
        if (stats.finishWindow(app, 9, app, 9, null, 1080, 1080)
                || stats.finishWindow(app, 9, app, 8, home, 1100, 1100)
                || stats.finishWindow(app, 9, app, 9, "android.widget.FrameLayout", 1110, 1110)
                || stats.finishWindow(app, 9, app, 9, home, 1049, 1120))
            throw new AssertionError("unconfirmed state ended the wait");
        if (!stats.finishWindow(app, 9, app, 9, home, 1150, 1200)) throw new AssertionError("late home missed");
        expect(stats, "HOME");
        for (int scenario = 0; scenario < 4; scenario++) {
            SplashStats pending = new SplashStats(0);
            pending.ordinary.record(true, 1, SplashStats.Result.ACCEPTED, 1000);
            pending.awaitWindow(9, 1050);
            String active = scenario == 0 ? "other" : app;
            int window = scenario == 1 ? 10 : 9;
            long now = scenario == 2 ? 2250 : 1250;
            String activity = scenario == 3 ? SplashRules.SPORTS_SPLASH : home;
            if (!pending.finishWindow(active, window, active, window, activity, 1200, now))
                throw new AssertionError("pending observation survived boundary " + scenario);
            expect(pending, "UNKNOWN");
        }
    }

    private static void exitCases() {
        String app = SplashRules.SPORTS;
        String home = app + ".mvi.home.HomeActivity";
        SplashStats stats = new SplashStats(0);
        stats.ordinary.record(true, 1, SplashStats.Result.REJECTED, 900);
        stats.observeExit(app, 7, app, 7, home, 1200, 1300);
        expect(stats, "NO_ACCEPTED_CLICK");
        // A worker may complete the click after the main thread observes the transition.
        stats.structure.record(true, 1, SplashStats.Result.ACCEPTED, 1000);
        expect(stats, "HOME");
        stats.ordinary.record(true, 1, SplashStats.Result.ACCEPTED, 3400);
        expect(stats, "UNKNOWN");
        stats.observeExit(app, 7, app, 7, home, 3400, 3500);
        expect(stats, "UNKNOWN");
        stats.observeExit(app, 7, app, 7, home, 4600, 4600);
        expect(stats, "HOME");
        stats.observeExit(app, 7, app, 7, home, 4601, 4601);
        expect(stats, "UNKNOWN");
        stats.observeExit(app, 7, app, 8, home, 3500, 3501);
        expect(stats, "UNKNOWN");
        stats.observeExit(app, 7, "other", 7, home, 3500, 3501);
        expect(stats, "UNKNOWN");
        stats.observeExit(app, 7, app, 7, home, 3500, 3499);
        expect(stats, "UNKNOWN");
        stats.observeExit(app, 7, app, 7, home, 3500, 4800);
        expect(stats, "UNKNOWN");
        stats.observeExit(app, 7, app, 7, "android.widget.FrameLayout", 3500, 3501);
        expect(stats, "UNKNOWN");
        stats.observeExit(app, 7, app, 7, "other.HomeActivity", 3500, 3501);
        expect(stats, "UNKNOWN");
        stats.observeExit("other", 7, "other", 7, "other.MainActivity", 3500, 3501);
        expect(stats, "OTHER_APP");
        if (stats.summary().contains("other.MainActivity")) throw new AssertionError("activity leaked");
    }

    private static void videoExitCases() {
        String app = SplashRules.SPORTS, home = app + ".mvi.home.HomeActivity";
        String video = "com.baidu.mobads.sdk.api.MobRewardVideoActivity";
        SplashStats splash = new SplashStats(0);
        splash.ordinary.record(true, 1, SplashStats.Result.ACCEPTED, 1000);
        splash.observeExit(app, 8, app, 8, video, 1020, 1100);
        expect(splash, "NEXT_AD");
        SplashStats.Dismissal close = new SplashStats.Dismissal(8, 1000);
        close.observe(app, 9, home, 999, 1050);
        close.observe(app, 8, home, 1050, 1050);
        close.observe(app, 9, home, 1100, 1099);
        if (close.outcome(false) != SplashStats.Destination.UNKNOWN) throw new AssertionError("stale or same window");
        close.observe(app, 9, home, 1100, 1150);
        close.observe("other", 10, "other.MainActivity", 1200, 1250);
        if (close.outcome(false) != SplashStats.Destination.UNKNOWN) throw new AssertionError("unconfirmed gesture");
        close.completed = true;
        if (close.outcome(false) != SplashStats.Destination.HOME) throw new AssertionError("first exit lost");
        close = new SplashStats.Dismissal(8, 1000);
        close.completed = true;
        close.observe(app, 10, home, 2201, 2201);
        if (close.outcome(true) != SplashStats.Destination.SAME_WINDOW
                || close.outcome(false) != SplashStats.Destination.UNKNOWN) throw new AssertionError("late transition");
        close.observe(app, 10, "com.yfanads.android.custom.view.TopPushDialog", 2200, 2200);
        if (close.outcome(false) != SplashStats.Destination.NEXT_AD) throw new AssertionError("stacked video");
    }

    private static void expect(SplashStats stats, String outcome) {
        if (!stats.summary().endsWith(" afterClick=" + outcome)) throw new AssertionError(stats.summary());
    }

    public static void main(String[] args) {
        exitCases();
        delayedExitCases();
        videoExitCases();
        SplashStats.WindowCheck overlay = new SplashStats.WindowCheck(11, true);
        if (overlay.accept(12, false) || overlay.accept(-1, true) || !overlay.accept(12, true)
                || !overlay.accept(12, true) || overlay.accept(11, true) || overlay.accept(13, true))
            throw new AssertionError("overlay must pin one sports window");
        if (overlay.classify(SplashStats.Sample.NO_HOME_MARKER) != SplashStats.Sample.NO_HOME_MARKER
                || overlay.classify(SplashStats.Sample.PRESENT) != SplashStats.Sample.PRESENT
                || overlay.classify(SplashStats.Sample.ABSENT) != SplashStats.Sample.HOME_RESTORED)
            throw new AssertionError("overlay restoration requires the home marker and no overlay");
        if (!overlay.separateOverlay() || overlay.isSource(12) || !overlay.isSource(11)
                || overlay.windowEvidence(true, true) != SplashStats.Sample.MISSING_CHILD
                || overlay.windowEvidence(false, false) != SplashStats.Sample.MISSING_CHILD
                || overlay.windowEvidence(false, true) != SplashStats.Sample.WINDOW_GONE)
            throw new AssertionError("original window must disappear and home must have focus");
        SplashStats.WindowCheck inline = new SplashStats.WindowCheck(11, true);
        if (!inline.accept(11, true) || inline.separateOverlay()
                || inline.windowEvidence(false, true) != SplashStats.Sample.MISSING_CHILD)
            throw new AssertionError("inline content cannot be confirmed by window removal");
        if (SplashStats.nativeOutcome(SplashStats.Sample.WINDOW_GONE, SplashStats.Sample.WINDOW_GONE)
                != SplashStats.NativeOutcome.WINDOW_GONE_TWICE
                || SplashStats.nativeOutcome(SplashStats.Sample.MISSING_CHILD, SplashStats.Sample.WINDOW_GONE)
                != SplashStats.NativeOutcome.UNKNOWN)
            throw new AssertionError("single window observation counted as two");
        if (SplashStats.nativeOutcome(SplashStats.Sample.WINDOW_GONE, SplashStats.Sample.HOME_RESTORED)
                != SplashStats.NativeOutcome.UNKNOWN || SplashStats.followUp(true, 2, SplashStats.Sample.WINDOW_GONE,
                SplashStats.Sample.HOME_RESTORED, 1100) != 450)
            throw new AssertionError("mixed evidence needs confirmation");
        SplashStats.WindowCheck layered = new SplashStats.WindowCheck(12, true);
        layered.trackCard(11, 1000, 3001);
        if (layered.canReadCard(11, 3500)) throw new AssertionError("unrelated later overlay");
        layered.trackCard(11, 1000, 2224);
        if (layered.canReadCard(12, 2700) || layered.canReadCard(13, 2700) || layered.canReadCard(11, 4225)
                || !layered.canReadCard(11, 3381) || !layered.canReadCard(11, 4224) || layered.canReadCard(11, 2223))
            throw new AssertionError("only the original home within the overlapping overlay check");
        layered.observeCard(SplashStats.Sample.ABSENT);
        if (layered.cardOutcome() != SplashStats.NativeOutcome.UNKNOWN) throw new AssertionError("single absence");
        layered.observeCard(SplashStats.Sample.PRESENT);
        if (layered.cardOutcome() != SplashStats.NativeOutcome.STILL_PRESENT) throw new AssertionError("reappearing card");
        layered.observeCard(SplashStats.Sample.ABSENT);
        layered.observeCard(SplashStats.Sample.ABSENT);
        if (layered.cardOutcome() != SplashStats.NativeOutcome.ABSENT_TWICE) throw new AssertionError("restored card");
        SplashStats.WindowCheck card = new SplashStats.WindowCheck(11, false);
        if (card.accept(12, true) || !card.accept(11, true)
                || card.classify(SplashStats.Sample.ABSENT) != SplashStats.Sample.ABSENT)
            throw new AssertionError("inline ad verification crossed windows");
        if (SplashStats.nativeOutcome(SplashStats.Sample.HOME_RESTORED, SplashStats.Sample.HOME_RESTORED)
                != SplashStats.NativeOutcome.HOME_RESTORED_TWICE) throw new AssertionError("restored window not confirmed");
        String home = SplashRules.SPORTS_HOME;
        if (!SplashRules.quietAdPage(home, 1000, 1400, 1000, 1900)
                || SplashRules.quietAdPage(home, 1000, 1401, 1000, 1900)
                || SplashRules.quietAdPage(home, 1000, 1000, 1700, 1900)
                || SplashRules.quietAdPage(home, 1000, 1000, 1000, 6001)
                || SplashRules.quietAdPage(SplashRules.SPORTS_SPLASH, 1000, 1000, 1000, 1900))
            throw new AssertionError("home scan continued after activity, click or timeout");
        if (SplashStats.nativeOutcome(SplashStats.noPlacementFound(false), SplashStats.noPlacementFound(false))
                != SplashStats.NativeOutcome.UNKNOWN || SplashStats.nativeOutcome(SplashStats.noPlacementFound(true),
                SplashStats.noPlacementFound(true)) != SplashStats.NativeOutcome.ABSENT_TWICE)
            throw new AssertionError("missing activity event must still require two home markers");
        for (SplashStats.Sample sample : SplashStats.Sample.values()) {
            if (sample == SplashStats.Sample.ABSENT) continue;
            if (SplashStats.nativeOutcome(sample, SplashStats.Sample.ABSENT) != SplashStats.NativeOutcome.UNKNOWN
                    || SplashStats.nativeOutcome(SplashStats.Sample.ABSENT, sample) == SplashStats.NativeOutcome.ABSENT_TWICE)
                throw new AssertionError("unconfirmed disappearance: " + sample);
        }
        if (SplashStats.nativeOutcome(SplashStats.Sample.ABSENT, SplashStats.Sample.ABSENT) != SplashStats.NativeOutcome.ABSENT_TWICE
                || SplashStats.nativeOutcome(SplashStats.Sample.ABSENT, SplashStats.Sample.PRESENT) != SplashStats.NativeOutcome.STILL_PRESENT)
            throw new AssertionError("late appearance or stable absence");
        if (!SplashStats.needsFinalObservation(SplashStats.Sample.PRESENT, SplashStats.Sample.ABSENT)
                || !SplashStats.needsFinalObservation(SplashStats.Sample.INCOMPLETE, SplashStats.Sample.ABSENT)
                || SplashStats.needsFinalObservation(SplashStats.Sample.WINDOW_CHANGED, SplashStats.Sample.ABSENT)
                || SplashStats.needsFinalObservation(SplashStats.Sample.ABSENT, SplashStats.Sample.ABSENT)
                || SplashStats.needsFinalObservation(SplashStats.Sample.PRESENT, SplashStats.Sample.INCOMPLETE))
            throw new AssertionError("cross-window or unnecessary observation");
        for (SplashStats.Sample gap : new SplashStats.Sample[]{SplashStats.Sample.INCOMPLETE,
                SplashStats.Sample.REFRESH_FAILED, SplashStats.Sample.PARENT_CHANGED, SplashStats.Sample.MISSING_CHILD,
                SplashStats.Sample.UNAVAILABLE, SplashStats.Sample.NO_HOME_MARKER}) {
            if (SplashStats.followUp(true, 2, gap, gap, 1100) != 200
                    || SplashStats.followUp(true, 3, gap, SplashStats.Sample.HOME_RESTORED, 1470) != 250
                    || SplashStats.followUp(true, 3, gap, gap, 1470) != 0
                    || SplashStats.followUp(true, 4, gap, SplashStats.Sample.ABSENT, 1600) != 0
                    || SplashStats.followUp(false, 2, gap, gap, 1100) != 0
                    || SplashStats.followUp(true, 2, gap, gap, 1800) != 0)
                throw new AssertionError("overlay recovery exceeded its budget: " + gap);
        }
        for (SplashStats.Sample stop : new SplashStats.Sample[]{SplashStats.Sample.WINDOW_CHANGED,
                SplashStats.Sample.INTERRUPTED, SplashStats.Sample.EXPIRED, SplashStats.Sample.SCAN_LIMIT}) {
            if (SplashStats.followUp(true, 1, null, stop, 450) != 0
                    || SplashStats.followUp(true, 2, stop, SplashStats.Sample.INCOMPLETE, 1000) != 0
                    || SplashStats.followUp(true, 2, SplashStats.Sample.INCOMPLETE, stop, 1000) != 0)
                throw new AssertionError("unsafe retry after " + stop);
        }
        if (SplashStats.followUp(true, 1, null, SplashStats.Sample.INCOMPLETE, 450) != 550
                || SplashStats.followUp(true, 2, SplashStats.Sample.ABSENT, SplashStats.Sample.ABSENT, 1000) != 0
                || SplashStats.followUp(true, 2, SplashStats.Sample.PRESENT, SplashStats.Sample.ABSENT, 1000) != 450
                || SplashStats.followUp(true, 2, SplashStats.Sample.INCOMPLETE, SplashStats.Sample.PRESENT, 1000) != 0)
            throw new AssertionError("unnecessary overlay scan");
        SplashStats timed = new SplashStats(1000);
        timed.structure.candidate(5500);
        timed.ordinary.candidate(4800);
        timed.ordinary.candidate(5600);
        timed.structure.record(true, 1, SplashStats.Result.ACCEPTED, 5700);
        if (!timed.summary().contains("firstCandidateMs=3800 toClickMs=900"))
            throw new AssertionError(timed.summary());
        SplashStats missing = new SplashStats(1000);
        if (!missing.summary().contains("firstCandidateMs=-1 toClickMs=-1")) throw new AssertionError(missing.summary());
        missing.structure.candidate(1300);
        missing.structure.record(true, 1, SplashStats.Result.REJECTED, 1350);
        if (!missing.summary().contains("firstCandidateMs=300 toClickMs=-1")) throw new AssertionError(missing.summary());
        SplashStats first = new SplashStats(0);
        first.ordinary.unavailable();
        first.ordinary.record(false, 0, SplashStats.Result.UNVERIFIED, 0);
        first.ordinary.record(false, 1, SplashStats.Result.UNVERIFIED, 0);
        first.ordinary.record(true, 0, SplashStats.Result.UNVERIFIED, 0);
        first.ordinary.record(true, 2, SplashStats.Result.UNVERIFIED, 0);
        first.ordinary.record(true, 1, SplashStats.Result.UNVERIFIED, 0);
        first.ordinary.record(true, 1, SplashStats.Result.BLOCKED, 0);
        first.ordinary.record(true, 1, SplashStats.Result.REJECTED, 900);
        SplashStats next = new SplashStats(0);
        first.structure.record(true, 1, SplashStats.Result.ACCEPTED, 1000);
        expect(first, "UNKNOWN");
        String report = first.summary();
        if (!report.contains("ordinary[unavailable=1 incomplete=2 missing=1 ambiguous=1 unverified=1 blocked=1 rejected=1 accepted=0]"))
            throw new AssertionError(report);
        if (!report.contains("structure[unavailable=0 incomplete=0 missing=0 ambiguous=0 unverified=0 blocked=0 rejected=0 accepted=1]"))
            throw new AssertionError(report);
        if (next.summary().contains("accepted=1") || next.summary().contains("rejected=1"))
            throw new AssertionError("late completion leaked into next window");
        System.out.println("SplashStatsTest passed");
    }
}
