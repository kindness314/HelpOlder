package cn.helpolder.family;

/** One window, one writer per path. Read after the worker has finished its current scan. */
final class SplashStats {
    enum Result { UNVERIFIED, BLOCKED, REJECTED, ACCEPTED }
    enum Destination { NO_ACCEPTED_CLICK, UNKNOWN, HOME, NEXT_AD, OTHER_APP, SAME_WINDOW }
    enum NativeOutcome { ABSENT_TWICE, HOME_RESTORED_TWICE, WINDOW_GONE_TWICE, STILL_PRESENT, UNKNOWN }

    static final int VERIFY_MS = 2000;
    enum Sample { ABSENT, HOME_RESTORED, PRESENT, INCOMPLETE, REFRESH_FAILED, PARENT_CHANGED, MISSING_CHILD,
        SCAN_LIMIT, NO_HOME_MARKER, UNAVAILABLE, WINDOW_CHANGED, WINDOW_GONE, INTERRUPTED, EXPIRED }

    // Only a separate overlay can legitimately expose a different underlying window.
    static final class WindowCheck {
        private final int source;
        private final boolean overlay;
        private int observed = -1;
        private int cardWindow = -1;
        private long overlayAt;
        private Sample previousCard, lastCard;

        void trackCard(int window, long clickedAt, long overlayClick) {
            if (overlayClick < clickedAt || overlayClick - clickedAt > 2000) return;
            cardWindow = window;
            overlayAt = overlayClick;
        }

        boolean canReadCard(int window, long now) {
            return overlay && cardWindow >= 0 && window == cardWindow && window != source
                    && now >= overlayAt && now - overlayAt <= 2000;
        }

        void observeCard(Sample sample) {
            previousCard = lastCard;
            lastCard = sample;
        }

        NativeOutcome cardOutcome() { return nativeOutcome(previousCard, lastCard); }

        WindowCheck(int source, boolean overlay) {
            this.source = source;
            this.overlay = overlay;
        }

        boolean accept(int window, boolean sports) {
            if (!sports || window < 0 || (!overlay && window != source)) return false;
            if (observed < 0) observed = window;
            return window == observed;
        }

        boolean separateOverlay() { return overlay && observed >= 0 && observed != source; }
        boolean isSource(int window) { return source == window; }

        Sample windowEvidence(boolean sourcePresent, boolean focusedHome) {
            return separateOverlay() && !sourcePresent && focusedHome ? Sample.WINDOW_GONE : Sample.MISSING_CHILD;
        }

        Sample classify(Sample sample) {
            return sample == Sample.ABSENT && observed >= 0 && observed != source ? Sample.HOME_RESTORED : sample;
        }
    }

    static Sample noPlacementFound(boolean homeMarker) {
        return homeMarker ? Sample.ABSENT : Sample.NO_HOME_MARKER;
    }

    private static boolean transientGap(Sample sample) {
        return sample == Sample.INCOMPLETE || sample == Sample.REFRESH_FAILED || sample == Sample.PARENT_CHANGED
                || sample == Sample.MISSING_CHILD || sample == Sample.UNAVAILABLE || sample == Sample.NO_HOME_MARKER;
    }

    static boolean needsFinalObservation(Sample first, Sample second) {
        return (second == Sample.ABSENT || second == Sample.HOME_RESTORED || second == Sample.WINDOW_GONE)
                && (first == Sample.PRESENT || transientGap(first)
                || (first == Sample.WINDOW_GONE && second == Sample.HOME_RESTORED)
                || (first == Sample.HOME_RESTORED && second == Sample.WINDOW_GONE));
    }

    static int followUp(boolean overlay, int reads, Sample previous, Sample current, long elapsed) {
        if (current == Sample.INTERRUPTED || current == Sample.EXPIRED || current == Sample.SCAN_LIMIT
                || current == Sample.WINDOW_CHANGED) return 0;
        int delay = 0;
        if (reads == 1) delay = 550;
        else if (reads == 2 && needsFinalObservation(previous, current)) delay = 450;
        else if (overlay && reads == 2 && transientGap(current)
                && (transientGap(previous) || previous == Sample.ABSENT || previous == Sample.HOME_RESTORED
                || previous == Sample.WINDOW_GONE || previous == Sample.PRESENT)) delay = 200;
        else if (overlay && reads == 3 && transientGap(previous) && needsFinalObservation(previous, current)) delay = 250;
        return elapsed + delay < VERIFY_MS ? delay : 0;
    }

    static NativeOutcome nativeOutcome(Sample first, Sample second) {
        if (second == Sample.PRESENT) return NativeOutcome.STILL_PRESENT;
        if (first == Sample.WINDOW_GONE && second == Sample.WINDOW_GONE) return NativeOutcome.WINDOW_GONE_TWICE;
        if (first == Sample.HOME_RESTORED && second == Sample.HOME_RESTORED) return NativeOutcome.HOME_RESTORED_TWICE;
        return first == Sample.ABSENT && second == Sample.ABSENT ? NativeOutcome.ABSENT_TWICE : NativeOutcome.UNKNOWN;
    }

    private Destination destination = Destination.UNKNOWN;
    private final long started;

    SplashStats(long started) { this.started = started; }

    private long exitAt;
    private int expectedWindow;
    private long waitingSince;

    final Counts ordinary = new Counts();
    final Counts structure = new Counts();

    static final class Counts {
        private int unavailable, incomplete, missing, ambiguous, unverified, blocked, rejected, accepted;
        private long lastAcceptedAt;
        private long firstCandidate = Long.MAX_VALUE;

        void candidate(long at) { firstCandidate = Math.min(firstCandidate, at); }

        void unavailable() { unavailable++; }

        void record(boolean complete, int candidates, Result result, long clickAt) {
            if (!complete) incomplete++;
            else if (candidates == 0) missing++;
            else if (candidates > 1) ambiguous++;
            else if (result == Result.UNVERIFIED) unverified++;
            else if (result == Result.BLOCKED) blocked++;
            else if (result == Result.REJECTED) rejected++;
            else {
                accepted++;
                lastAcceptedAt = clickAt;
            }
        }

        @Override public String toString() {
            return "[unavailable=" + unavailable + " incomplete=" + incomplete + " missing=" + missing + " ambiguous=" + ambiguous
                    + " unverified=" + unverified + " blocked=" + blocked + " rejected=" + rejected
                    + " accepted=" + accepted + "]";
        }
    }

    void awaitWindow(int window, long since) {
        expectedWindow = window;
        waitingSince = since;
    }

    boolean clickedInNewWindow(String app, int window, long eventTime) {
        return window == expectedWindow && eventTime >= waitingSince && SplashRules.SPORTS.equals(app);
    }

    // A content update can identify the next window before its activity is known.
    boolean finishWindow(String app, int window, String eventApp, int eventWindow, CharSequence activity,
                         long eventTime, long now) {
        if (window != expectedWindow || !SplashRules.SPORTS.equals(app)
                || now - waitingSince >= SplashRules.MAX_EVENT_AGE_MS) return true;
        if (eventTime < waitingSince || !app.equals(eventApp)
                || !SplashRules.sportsActivityEvent(window, eventWindow, activity, eventTime, now)) return false;
        observeExit(app, window, eventApp, eventWindow, activity, eventTime, now);
        return true;
    }

    void observeExit(String app, int window, String eventApp, int eventWindow, CharSequence activity,
                     long eventTime, long now) {
        destination = Destination.UNKNOWN;
        if (window < 0 || window != eventWindow || app.isEmpty() || !app.equals(eventApp)
                || !SplashRules.freshEvent(eventTime, now) || SplashRedirect.isTransientClass(activity)) return;
        exitAt = eventTime;
        destination = classify(app, activity);
    }

    private static Destination classify(String app, CharSequence activity) {
        if (!SplashRules.SPORTS.equals(app)) return Destination.OTHER_APP;
        if (SplashRules.SPORTS_HOME.contentEquals(activity)) return Destination.HOME;
        return SplashRules.isEmbeddedAdActivity(app, activity) ? Destination.NEXT_AD : Destination.UNKNOWN;
    }

    // A new window can be reported before the gesture completion callback arrives.
    static final class Dismissal {
        final int window;
        final long started;
        boolean completed;
        private Destination exit;

        Dismissal(int window, long started) {
            this.window = window;
            this.started = started;
        }

        void observe(String app, int current, CharSequence activity, long eventAt, long now) {
            if (exit != null || current < 0 || current == window || app.isEmpty()
                    || eventAt <= started || !SplashRules.freshEvent(started, eventAt)
                    || !SplashRules.freshEvent(eventAt, now) || SplashRedirect.isTransientClass(activity)) return;
            exit = classify(app, activity);
        }

        Destination outcome(boolean sameWindow) {
            if (!completed) return Destination.UNKNOWN;
            if (exit != null) return exit;
            return sameWindow ? Destination.SAME_WINDOW : Destination.UNKNOWN;
        }
    }

    // Resolve after the worker finishes. A transition alone does not prove the click caused it.
    private Destination afterClick() {
        long clickAt = Math.max(ordinary.lastAcceptedAt, structure.lastAcceptedAt);
        if (clickAt == 0) return Destination.NO_ACCEPTED_CLICK;
        if (exitAt <= clickAt || !SplashRules.freshEvent(clickAt, exitAt)) return Destination.UNKNOWN;
        return destination;
    }

    String summary() {
        long first = Math.min(ordinary.firstCandidate, structure.firstCandidate);
        long accepted = Math.max(ordinary.lastAcceptedAt, structure.lastAcceptedAt);
        return "sports splash ordinary" + ordinary + " structure" + structure
                + " firstCandidateMs=" + (first == Long.MAX_VALUE ? -1 : first - started)
                + " toClickMs=" + (accepted < first ? -1 : accepted - first) + " afterClick=" + afterClick();
    }
}
