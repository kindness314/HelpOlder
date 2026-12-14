package cn.helpolder.family;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import cn.helpolder.family.SplashStats.Sample;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class SplashAds {
    private static final String TAG = "SplashAds";
    private static final int MAX_SCAN_NODES = 1200;
    private static final int MAX_SCAN_DEPTH = 56;
    private static final long AUTO_CLICK_IGNORE_MS = 450;
    private static final long BACK_FALLBACK_DELAY_MS = 750;
    private static final long EMBEDDED_AD_BACK_DELAY_MS = 450;
    private static final long RECENTS_OPEN_DELAY_MS = 820;
    private static final long RECENTS_AFTER_SWIPE_MS = 550;
    private static final long RECENTS_TIMEOUT_MS = 4800;
    private static final int MAX_RECENTS_SWIPES = 4;
    private static final Object SPORTS_SCAN = new Object();

    private final AccessibilityService service;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SplashRules rules = new SplashRules();
    private final SportsAttempts<AccessibilityNodeInfo> sportsAttempts = new SportsAttempts<>(
            AccessibilityNodeInfo::getWindowId, AccessibilityNodeInfo::recycle);
    private final SplashRules.AdConfirmation adConfirmation = new SplashRules.AdConfirmation();
    private HandlerThread sportsThread;
    private Handler sportsWorker;
    private FloatingAd floatingAd;
    private volatile int sportsGeneration;
    private volatile int sportsRevision;
    private volatile long lastSportsEvent, lastSportsAction;
    private final Runnable recheckSplash = () -> recheckSportsSplash(0);
    private volatile SplashRules.SportsSplash splash;
    private volatile SplashStats splashStats;
    private SplashStats pendingExit;
    private final Runnable exitTimeout = this::finishPendingExit;

    private final SplashRedirect redirect = new SplashRedirect();
    private final SplashRedirect.WakePrompt wakePrompt = new SplashRedirect.WakePrompt();
    private final SplashRedirect.SportsMarket sportsMarket = new SplashRedirect.SportsMarket();

    private final Runnable automaticMarketReturn = this::returnFromMarket;
    private final Runnable checkMarketReturn = this::confirmMarketReturn;
    private final Runnable dismissWakePromptTask = this::dismissWakePrompt;
    private final Runnable checkReturn = this::confirmReturn;
    private final Runnable fallbackBackTask = this::fallbackBackIfStillInTarget;
    private final Runnable automaticBack = this::returnToSource;
    private int stagedWindow = -1;
    private final Runnable bridgeCheck = this::checkAdBridge;
    private long dismissedFrameworkAt;
    private final SplashRedirect.Notice frameworkNotice = new SplashRedirect.Notice();
    private final Runnable closeEmbeddedAdTask = this::closeEmbeddedAdActivity;
    private final Runnable stepRecentsCleanupTask = this::stepRecentsCleanup;
    private final Runnable finishRecentsCleanupTask = this::finishRecentsCleanup;

    private boolean skipEnabled, cleanupEnabled;
    private volatile boolean returnEnabled;
    private volatile boolean bannerCloseEnabled;
    private long nextBannerCapture;
    // ServiceInfo changes share the scanner thread so restoring scan flags cannot overwrite the timeout.
    private long originalTimeout = -1;
    private final Runnable restoreTimeout = this::restoreNotificationTimeout;
    private final Runnable startupDeadline = this::restoreNotificationTimeout;
    private boolean cleaningRecents;
    private String cleanupSourceApp;
    private String cleanupSourceLabel;
    private final Set<String> cleanupLabels = new HashSet<>();
    private int cleanupSwipes, cleanupAttempts;
    private long cleanupDeadline;
    private int cleanupWindow = -1, cleanupGeneration;
    private String cleanupOrigin;
    private int cleanupOriginWindow;
    private String lastSwipedLabel;
    private int lastSwipedRetries;
    private String lastForegroundApp = "";
    private String activeSourceApp = "";
    private volatile String activeActivity = "";
    private String pendingMarketSource;
    private String returningTargetApp;
    private String wakeSource, wakeTarget;
    private int wakeSourceWindow = -1;
    private static final String WAKE_ACTIVITY = "com.miui.wakepath.ui.ConfirmStartActivity";
    private int returningWindow = -1, marketWindow = -1;
    private Runnable continueMarket, continueReturn;
    private long activeSourceEnteredAt;
    private volatile long lastAutoClickAt;
    private long lastEmbeddedAdBackAt;
    private long lastFastExit;
    private int lastBackWindow = -1;
    private int lastStartupWindow = -1;
    private int pendingEmbeddedWindow = -1;
    private int clickedWindow = -1;
    private String clickedSource;

    SplashAds(AccessibilityService service) { this.service = service; }

    void configure(boolean skip, boolean automatic, boolean cleanupRecent, boolean closeBanner) {
        if (skipEnabled != skip || bannerCloseEnabled != closeBanner) {
            rules.reset();
            resetSportsScans();
        }
        if (returnEnabled != automatic) {
            frameworkNotice.clear();
            dismissedFrameworkAt = 0;
            if (!automatic && sportsWorker != null) sportsWorker.post(restoreTimeout);
            sportsGeneration++;
            cancelEmbeddedBack();
            if (floatingAd != null) floatingAd.cancel();
            cancelMarketReturn();
            sportsMarket.reset();
            cancelRedirect();
            cancelRecentsCleanup();
            cancelWakePrompt();
            wakePrompt.reset();
        }
        skipEnabled = skip;
        returnEnabled = automatic;
        cleanupEnabled = automatic && cleanupRecent;
        bannerCloseEnabled = skip && closeBanner;
        if (!cleanupEnabled) cancelRecentsCleanup();
    }

    void reset() {
        rules.reset();
        resetSportsScans();
        clickedWindow = -1;
        clickedSource = null;
        lastForegroundApp = "";
        activeSourceApp = "";
        activeActivity = "";
        activeSourceEnteredAt = 0;
        lastAutoClickAt = 0;
        frameworkNotice.clear();
        dismissedFrameworkAt = 0;
        lastEmbeddedAdBackAt = 0;
        pendingMarketSource = null;
        returningTargetApp = null;
        handler.removeCallbacks(checkMarketReturn);
        cancelEmbeddedBack();
        cancelRecentsCleanup();
        cancelMarketReturn();
        sportsMarket.reset();
        cancelRedirect();
        cancelWakePrompt();
        wakePrompt.reset();
    }

    void shutdown() {
        configure(false, false, false, false);
        handler.removeCallbacksAndMessages(null);
        if (floatingAd != null) floatingAd.shutdown();
        if (sportsThread != null) sportsThread.quitSafely();
    }

    private void resetSportsScans() {
        if (floatingAd != null) floatingAd.cancel();
        stopSplashRechecks();
        finishPendingExit();
        sportsGeneration++;
        if (sportsWorker == null) return;
        sportsWorker.post(restoreTimeout);
        sportsWorker.removeCallbacksAndMessages(SPORTS_SCAN);
        sportsWorker.post(this::resetSportsAttempts);
    }

    // Worker only. An independent overlay can cover the original card during verification.
    private int cardWindow = -1;
    private long cardClickedAt;

    private final Set<Integer> legacyWindows = new HashSet<>();

    private void pruneLegacyWindows() {
        if (legacyWindows.isEmpty()) return;
        List<AccessibilityWindowInfo> windows = service.getWindows();
        try {
            if (windows.isEmpty()) return;
            legacyWindows.removeIf(id -> {
                for (AccessibilityWindowInfo window : windows) if (window.getId() == id) return false;
                forgetRemovedSportsWindow(id, Long.MAX_VALUE);
                return true;
            });
        } finally { for (AccessibilityWindowInfo window : windows) window.recycle(); }
    }

    private void resetSportsAttempts() {
        sportsAttempts.clear();
        legacyWindows.clear();
        cardWindow = -1;
        adConfirmation.clear();
        lastSportsEvent = lastSportsAction = 0;
    }

    private void forgetRemovedSportsWindow(AccessibilityEvent event) {
        if (sportsWorker == null) return;
        if (Build.VERSION.SDK_INT < 28) {
            sportsWorker.post(this::pruneLegacyWindows);
            return;
        }
        if ((event.getWindowChanges() & AccessibilityEvent.WINDOWS_CHANGE_REMOVED) == 0) return;
        int window = event.getWindowId();
        long removedAt = event.getEventTime();
        if (!SportsAttempts.validRemoval(window, removedAt, SystemClock.uptimeMillis())) return;
        sportsWorker.post(() -> forgetRemovedSportsWindow(window, removedAt));
    }

    private void forgetRemovedSportsWindow(int window, long removedAt) {
        adConfirmation.removed(window, removedAt);
        sportsAttempts.removed(window, removedAt);
    }

    private boolean inSplashGrace(String app, long now) {
        if (app == null || !SplashRules.supports(app)) return false;
        if (app.equals(activeSourceApp) && activeSourceEnteredAt > 0
                && now - activeSourceEnteredAt <= SplashRedirect.SPLASH_GRACE_MS) {
            return true;
        }
        return app.equals(lastForegroundApp) && SplashRules.isSplashActivity(activeActivity);
    }

    void event(AccessibilityEvent event) {
        if (!skipEnabled && !returnEnabled) return;
        int type = event.getEventType();
        long now = SystemClock.uptimeMillis();
        if (type == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            String app = value(event.getPackageName());
            if (cleaningRecents) cancelRecentsCleanup();
            if (marketWindow >= 0 && (!SplashRedirect.SportsMarket.PACKAGE.equals(app)
                    || marketWindow != event.getWindowId() || now - lastAutoClickAt > AUTO_CLICK_IGNORE_MS)) cancelMarketReturn();
            if (returningWindow >= 0 && (!app.equals(returningTargetApp) || returningWindow != event.getWindowId()
                    || now - lastAutoClickAt > AUTO_CLICK_IGNORE_MS)) cancelRedirect();
            if (pendingExit != null && pendingExit.clickedInNewWindow(app, event.getWindowId(), event.getEventTime()))
                finishPendingExit();
            if (SplashRules.SPORTS.equals(app)) {
                if (splash != null) splash.clicked(event.getWindowId());
                sportsGeneration++;
                handler.removeCallbacks(recheckSplash);
                cancelEmbeddedBack();
                if (floatingAd != null) floatingAd.cancel();
            }
            if (!"android".equals(app)) dismissedFrameworkAt = 0;
            if (!SplashRules.SPORTS.equals(app) || now - lastAutoClickAt > AUTO_CLICK_IGNORE_MS) frameworkNotice.clear();
            if (redirect.bridgeInProgress(now)) cancelRedirect();
            if (redirect.awaitingQuickApp(now) && (SplashRedirect.SportsMarket.PACKAGE.equals(app)
                    || "android".equals(app))) cancelRedirect();
            if (SplashRedirect.WakePrompt.PACKAGE.equals(app)) cancelWakePrompt();
            if (now - lastAutoClickAt <= AUTO_CLICK_IGNORE_MS) return;
            if (!returnEnabled || service.getPackageName().equals(app)) return;
            boolean inSplash = inSplashGrace(app, now);
            boolean alwaysRisk = SplashRules.isAlwaysAdRisk(app);
            wakePrompt.click(app, event.getEventTime(), now, inSplash || alwaysRisk);
            if (!inSplash && !alwaysRisk) {
                sportsMarket.click(app, event.getEventTime(), now);
                if (!sportsMarket.pending()) handler.removeCallbacks(automaticMarketReturn);
                if (SplashRules.supports(app)) {
                    clickedWindow = event.getWindowId();
                    clickedSource = app;
                }
            }
            return;
        }
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return;
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && redirect.bridgeInProgress(now)
                && "com.miui.home".equals(value(event.getPackageName())) && SplashRules.freshEvent(event.getEventTime(), now)) {
            cancelRedirect();
            return;
        }
        // These activities may finish before their accessibility root can be retrieved.
        if (returnEnabled && !cleaningRecents && type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            String eventApp = value(event.getPackageName());
            long at = event.getEventTime();
            if (SplashRules.freshEvent(at, now)) {
                if ("com.miui.home".equals(eventApp)) frameworkNotice.clear();
                frameworkNotice.transit(eventApp, event.getClassName(), at);
            }
            if (redirect.marketEvent(eventApp, event.getClassName(), at, now)) {
                handler.removeCallbacks(automaticBack);
                cancelMarketReturn();
            } else if ("android".equals(eventApp) && "com.android.internal.app.SuspendedAppActivity".equals(event.getClassName())
                    && SplashRules.freshEvent(at, now)) {
                int window = event.getWindowId();
                String activity = value(event.getClassName());
                handler.postDelayed(() -> retryFrameworkNotice(window, activity, at), 120);
            }
        }
        if (returnEnabled && !cleaningRecents && type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && redirect.startAdBridge(value(event.getPackageName()), event.getClassName(), event.getEventTime(), now)) {
            handler.removeCallbacks(bridgeCheck);
            handler.postDelayed(bridgeCheck, 400);
        }
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            forgetRemovedSportsWindow(event);
            if (!returnEnabled) return;
        }
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) {
            if (marketWindow >= 0 || sportsMarket.pending()) cancelMarketReturn();
            if (returningWindow >= 0 || redirect.pending()) cancelRedirect();
            if (cleanupWindow >= 0) cancelRecentsCleanup();
            if (wakePrompt.pendingWindow() >= 0) cancelWakePrompt();
            return;
        }
        try {
            inspect(root, event, type, now);
        } finally { root.recycle(); }
    }

    private void inspect(AccessibilityNodeInfo root, AccessibilityEvent event, int type, long now) {
        String app = value(root.getPackageName());
        int window = root.getWindowId();
        String eventApp = value(event.getPackageName());
        CharSequence eventClass = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ? event.getClassName() : null;

        if (cleaningRecents) {
            if (cleanupWindow < 0 && app.equals(cleanupOrigin) && window == cleanupOriginWindow) return;
            if (!LAUNCHER.equals(app) || !isFocusedAppWindow(root)
                    || (cleanupWindow >= 0 && cleanupWindow != window)) cancelRecentsCleanup();
            else if (now > cleanupDeadline) finishRecentsCleanup();
            else cleanupWindow = window;
            return;
        }
        if (dismissedFrameworkAt != 0 && !"android".equals(app) && !SplashRedirect.SportsMarket.PACKAGE.equals(app)) {
            dismissedFrameworkAt = 0;
        }
        if ((marketWindow >= 0 || sportsMarket.pending()) && ((marketWindow >= 0 && marketWindow != window)
                || !SplashRedirect.SportsMarket.PACKAGE.equals(app) || !isFocusedAppWindow(root))) cancelMarketReturn();
        if (returningWindow >= 0 && (returningWindow != window || !app.equals(returningTargetApp)
                || !isFocusedAppWindow(root))) {
            cancelRedirect();
            return;
        }
        long rawEventTime = event.getEventTime();
        long eventTime = rawEventTime > 0 ? Math.min(rawEventTime, now) : now;
        boolean activeApp = isActiveAppWindow(root);
        if (returnEnabled && activeApp && !cleaningRecents) {
            if (SplashRules.SPORTS.equals(app) && app.equals(eventApp) && window == event.getWindowId()
                    && SplashRules.freshEvent(rawEventTime, now)) frameworkNotice.sports(rawEventTime);
            else if (!SplashRules.SPORTS.equals(app) && !SplashRedirect.SportsMarket.PACKAGE.equals(app)
                    && !"android".equals(app)) frameworkNotice.clear();
        }
        if (floatingAd != null && activeApp && eventClass != null && window == event.getWindowId()
                && app.equals(eventApp)) floatingAd.observe(app, window, eventClass, rawEventTime, now);

        if (!app.isEmpty() && !app.equals(lastForegroundApp) && activeApp) {
            if (returnEnabled && !cleaningRecents && "android".equals(app)
                    && (SplashRules.SPORTS.equals(lastForegroundApp) || SplashRedirect.SportsMarket.PACKAGE.equals(lastForegroundApp))
                    && frameworkNotice.modal(window, now)) {
                handler.postDelayed(() -> inspectModal(window, now, false), 120);
            }
            if (SplashRules.SPORTS.equals(lastForegroundApp)) {
                sportsGeneration++;
                if (returnEnabled && (SplashRedirect.SportsMarket.PACKAGE.equals(app) || "com.miui.hybrid".equals(app))) {
                    int generation = sportsGeneration;
                    handler.postDelayed(() -> checkQuickApp(generation, now), 400);
                }
                if (sportsWorker != null) sportsWorker.post(restoreTimeout);
            }
            if (returnEnabled && SplashRules.SPORTS.equals(app)) {
                frameworkNotice.enter(now);
                lastStartupWindow = window;
                ensureSportsWorker();
                sportsWorker.post(() -> reduceStartupDelay(now));
            }
            boolean isRedirectFromCurrentSource = returnEnabled && redirect.hasActiveSource(eventTime)
                    && !app.equals(redirect.currentSource())
                    && SplashRedirect.isRedirectTargetForSource(redirect.currentSource(), app,
                            eventClass != null && app.equals(eventApp) ? eventClass : activeActivity);
            if (!isRedirectFromCurrentSource && SplashRules.supports(app)) {
                activeSourceApp = app;
                activeSourceEnteredAt = now;
                clickedWindow = -1;
                clickedSource = null;
                if (returnEnabled) {
                    redirect.source(app, window, now, true);
                }
            }
            lastForegroundApp = app;
            activeActivity = "";
        }
        boolean sportsApp = SplashRules.SPORTS.equals(app);
        boolean confirmedState = app.equals(eventApp) && (sportsApp
                ? activeApp && SplashRules.sportsActivityEvent(window, event.getWindowId(), eventClass, rawEventTime, now)
                : !SplashRedirect.isTransientClass(eventClass));
        if (activeApp && pendingExit != null) {
            if (pendingExit.finishWindow(app, window, eventApp, event.getWindowId(), eventClass, rawEventTime, now))
                finishPendingExit();
            else confirmedState = false;
        }
        if (activeApp && sportsApp && splash != null && window >= 0 && window != splash.window && !confirmedState) {
            sportsGeneration++;
            activeActivity = "";
            pendingExit = detachSplash();
            long since = window == event.getWindowId() && app.equals(eventApp) && SplashRules.freshEvent(rawEventTime, now)
                    ? rawEventTime : now;
            pendingExit.awaitWindow(window, since);
            handler.postAtTime(exitTimeout, since + SplashRules.MAX_EVENT_AGE_MS);
        }
        if (returnEnabled && sportsApp && SplashRules.newSplashWindow(eventClass, window, lastStartupWindow, confirmedState)) {
            lastStartupWindow = window;
            ensureSportsWorker();
            sportsWorker.post(() -> reduceStartupDelay(now));
        }
        boolean enteredAdPage = confirmedState && sportsApp && !activeActivity.contentEquals(eventClass)
                && SplashRules.adPage(eventClass.toString());
        if (enteredAdPage && returnEnabled && SplashRules.isRunResult(eventClass.toString())) frameworkNotice.enter(now);
        if (confirmedState) {
            if (sportsApp && !activeActivity.contentEquals(eventClass)) sportsGeneration++;
            activeActivity = eventClass.toString();
        }

        if (floatingAd != null && (!sportsApp || !floatingAd.matches(activeActivity)
                || pendingEmbeddedWindow != window)) floatingAd.cancel();
        if (skipEnabled && activeApp) {
            if (!SplashRules.SPORTS.equals(app) || !SplashRules.isSportsSplash(activeActivity) || window < 0) {
                if (splashStats != null && eventClass != null) {
                    splashStats.observeExit(app, window, eventApp, event.getWindowId(), eventClass, rawEventTime, now);
                }
                stopSplashRechecks();
            } else if (splash == null || splash.window != window) {
                stopSplashRechecks();
                sportsGeneration++;
                splashStats = new SplashStats(now);
                splash = new SplashRules.SportsSplash(window, now);
                handler.postDelayed(recheckSplash, SplashRules.SPLASH_RECHECK_MS);
            }
        }

        // Avoid extra window queries before the short AdGain hand-off. closeRedirectAd rechecks focus.
        if (returnEnabled && sportsApp && confirmedState && pendingEmbeddedWindow != window
                && SplashRules.immediateAdExit(activeActivity, window, lastBackWindow,
                        rawEventTime, SystemClock.uptimeMillis(), lastFastExit)) {
            cancelEmbeddedBack();
            pendingEmbeddedWindow = window;
            if (closeRedirectAd(rawEventTime)) return;
            pendingEmbeddedWindow = -1;
        }

        if (returnEnabled) {
            inspectWakePrompt(root, event, type, now, app, window);
            inspectMarketLanding(root, event, type, now, app, window);
        }

        // Redirect tracking accepts broader window notifications than an automatic click can use.
        boolean canSkip = skipEnabled && (!sportsApp || (activeApp && type != AccessibilityEvent.TYPE_WINDOWS_CHANGED
                && SplashRules.sportsScanEvent(window, eventApp, event.getWindowId(), rawEventTime, now, pendingExit != null)
                && (splash == null || splash.allows(window, now))));
        if (sportsApp && canSkip) queueSportsAds(window, rawEventTime, null);
        if (enteredAdPage && canSkip) {
            int generation = sportsGeneration;
            Runnable check = () -> {
                long at = SystemClock.uptimeMillis();
                if (generation == sportsGeneration && skipEnabled && pendingExit == null
                        && SplashRules.quietAdPage(activeActivity, now, lastSportsEvent, lastSportsAction, at)) {
                    int revision = sportsRevision;
                    sportsWorker.post(() -> inspectAdPage(window, generation, revision, at));
                }
            };
            handler.postDelayed(check, 1200);
            handler.postDelayed(check, 4000);
            if (SplashRules.isRunResult(activeActivity)) handler.postDelayed(check, 8000);
        }

        int embeddedWindow = returnEnabled && sportsApp && activeApp
                ? SplashRules.embeddedWindow(activeActivity, window, pendingEmbeddedWindow, confirmedState) : -1;
        if (embeddedWindow < 0) {
            cancelEmbeddedBack();
        } else if (pendingEmbeddedWindow != embeddedWindow) {
            cancelEmbeddedBack();
            pendingEmbeddedWindow = embeddedWindow;
            long due = Math.max(now + EMBEDDED_AD_BACK_DELAY_MS, lastEmbeddedAdBackAt + SplashRules.EMBEDDED_AD_COOLDOWN_MS);
            handler.postAtTime(closeEmbeddedAdTask, due);
        }


        if (returnEnabled && redirect.onAdBridge(app, activeActivity, now)) return;
        if (returnEnabled && "android".equals(app) && redirect.awaitingQuickApp(now)) {
            // Window creation can arrive before the activity class. Never act on that event alone.
            if (SplashRedirect.isTransientClass(eventClass)) return;
            if (app.equals(eventApp) && window >= 0 && window == event.getWindowId()
                    && redirect.suspendedPrompt(eventClass, rawEventTime, now)) {
                dismissFrameworkNotice(root, eventClass, rawEventTime);
                return;
            }
        }
        if (returnEnabled && activeApp && SplashRedirect.SportsMarket.PACKAGE.equals(app)
                && redirect.waitForQuickApp(app, activeActivity, now)) {
            handler.removeCallbacks(automaticBack);
            cancelMarketReturn();
            return;
        }
        if (returnEnabled && redirect.returning()) {
            redirect.observeReturn(app, window, now);
            if (!redirect.returning()) cancelRedirect();
            return;
        }
        if (returnEnabled && redirect.pending()) {
            CharSequence activity = eventClass != null && app.equals(eventApp) ? eventClass : activeActivity;
            if (activeApp && redirect.chainTarget(app, activity, window, eventTime)) {
                handler.removeCallbacks(automaticBack);
                stagedWindow = window;
                handler.postDelayed(automaticBack, SplashRedirect.AUTO_SETTLE_MS);
                return;
            }
            if (!isFocusedAppWindow(root) || stagedWindow != window || !redirect.pendingTarget(app, window, now)) cancelRedirect();
            return;
        }

        boolean fresh = SplashRules.freshEvent(eventTime, now);
        boolean matchesWindow = window >= 0 && (event.getWindowId() == window || event.getWindowId() < 0
                || type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED);
        boolean matchesApp = app.equals(eventApp);
        boolean windowChanged = type == AccessibilityEvent.TYPE_WINDOWS_CHANGED;
        if (!fresh || (!matchesWindow && !windowChanged) || (!matchesApp && !windowChanged)) return;

        CharSequence currentActivity = eventClass != null && app.equals(eventApp) ? eventClass : activeActivity;
        boolean targetedFromHighRiskSource = returnEnabled && redirect.hasActiveSource(eventTime)
                && !app.equals(redirect.currentSource())
                && SplashRedirect.isRedirectTargetForSource(redirect.currentSource(), app, currentActivity);

        if (!SplashRules.supports(app) || targetedFromHighRiskSource) {
            if (!returnEnabled) return;
            // HyperOS 跨应用确认弹窗由 wakePrompt 处理，不清除主防线来源，以便放行/绕过时仍可兜底拉回
            if (SplashRedirect.WakePrompt.PACKAGE.equals(app)) return;
            int windowType = activeWindowType(root);
            if (windowType == AccessibilityWindowInfo.TYPE_APPLICATION) {
                if (redirect.foreground(app, currentActivity, window, eventTime, true)) {
                    cancelMarketReturn();
                    handler.removeCallbacks(automaticBack);
                    stagedWindow = window;
                    handler.postDelayed(automaticBack, SplashRedirect.AUTO_SETTLE_MS);
                } else if (!SplashRedirect.SportsMarket.PACKAGE.equals(app)) {
                    activeSourceApp = "";
                    activeSourceEnteredAt = 0;
                }
                clickedWindow = -1;
            } else if (windowType == AccessibilityWindowInfo.TYPE_SYSTEM) {
                cancelRedirect();
                activeSourceApp = "";
                activeSourceEnteredAt = 0;
            }
            return;
        }

        boolean inGrace = inSplashGrace(app, now);
        boolean alwaysRisk = SplashRules.isAlwaysAdRisk(app);
        boolean wakeSourceEvent = returnEnabled && matchesApp && window >= 0 && event.getWindowId() == window
                && SplashRules.freshEvent(rawEventTime, now) && isFocusedAppWindow(root);

        boolean needSkip = canSkip && !rules.seen(app, window, now);
        boolean needRedirectScan = returnEnabled && isActiveAppWindow(root);
        if (!needSkip && !needRedirectScan) return;

        try (Scan first = new Scan(root, app, activeActivity, inGrace)) {
            boolean adRisk = alwaysRisk || inGrace || first.splashEvidence || first.shakeEvidence || first.adBadgeEvidence;
            if (needRedirectScan) {
                if (first.complete && !adRisk) {
                    redirect.normalPage(app);
                    if (clickedWindow == window) clickedWindow = -1;
                    if (app.equals(clickedSource)) clickedSource = null;
                }
                if (wakeSourceEvent) {
                    wakeSource = app;
                    wakeSourceWindow = window;
                    wakePrompt.source(app, window, rawEventTime, now, adRisk);
                }
                boolean allowRedirect = adRisk && (alwaysRisk || inGrace
                        || (clickedWindow != window && !app.equals(clickedSource)));
                redirect.source(app, window, eventTime, allowRedirect);
            }
            if (needSkip) trySkip(first, app, window, inGrace, rawEventTime, 0);
        }
    }

    private SplashStats detachSplash() {
        handler.removeCallbacks(recheckSplash);
        splash = null;
        SplashStats finished = splashStats;
        splashStats = null;
        return finished;
    }

    private void stopSplashRechecks() {
        if (splash != null) reportSplash(detachSplash());
    }

    private void finishPendingExit() {
        if (pendingExit == null) return;
        handler.removeCallbacks(exitTimeout);
        reportSplash(pendingExit);
        pendingExit = null;
    }

    private void reportSplash(SplashStats finished) {
        // Queue behind any in-flight structural scan without blocking accessibility events.
        if (sportsWorker == null) Log.i(TAG, finished.summary());
        else sportsWorker.post(() -> Log.i(TAG, finished.summary()));
    }

    private void scheduleSplashCheck(long rejectedAt) {
        if (rejectedAt == 0) {
            handler.postDelayed(recheckSplash, SplashRules.SPLASH_RECHECK_MS);
            return;
        }
        int generation = sportsGeneration;
        SplashRules.SportsSplash scheduled = splash;
        handler.removeCallbacks(recheckSplash);
        handler.postDelayed(() -> {
            if (generation == sportsGeneration && scheduled == splash && lastSportsAction < rejectedAt
                    && SplashRules.isSportsSplash(activeActivity)) recheckSportsSplash(rejectedAt);
        }, SplashRules.SPLASH_RECHECK_MS);
    }

    private void recheckSportsSplash(long rejectedAt) {
        long now = SystemClock.uptimeMillis();
        if (!skipEnabled || splash == null || !splash.allows(splash.window, now)) return;
        int splashWindow = splash.window;
        long splashStartedAt = splash.started;
        if (rejectedAt != 0) {
            SplashRules.RetryCheck check = rules.retryCheck(splashWindow, splashStartedAt, rejectedAt, now);
            if (check == SplashRules.RetryCheck.STOP) return;
            if (check == SplashRules.RetryCheck.NORMAL) rejectedAt = 0;
        } else if (rules.seen(SplashRules.SPORTS, splashWindow, now)) return;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        SplashRules.Recheck action = SplashRules.recheckSportsSplash(activeActivity, splashWindow,
                root == null ? -1 : root.getWindowId(), SystemClock.uptimeMillis() - splashStartedAt);
        if (action != SplashRules.Recheck.SCAN) {
            if (root != null) root.recycle();
            if (action == SplashRules.Recheck.RETRY) {
                splashStats.ordinary.unavailable();
                scheduleSplashCheck(rejectedAt);
            }
            return;
        }
        try {
            if (!SplashRules.SPORTS.equals(value(root.getPackageName())) || !isActiveAppWindow(root)) return;
            if (root.refresh()) {
                try (Scan scan = new Scan(root, SplashRules.SPORTS, activeActivity, true)) {
                    trySkip(scan, SplashRules.SPORTS, splashWindow, true, now, rejectedAt);
                    if (rejectedAt == 0 && scan.count == 0 && pendingExit == null
                            && splash.needsStructure(splashWindow, now, lastSportsEvent)) {
                        queueSportsAds(splashWindow, now, splash);
                    }
                }
            } else splashStats.ordinary.unavailable();
        } finally { root.recycle(); }
        long finished = SystemClock.uptimeMillis();
        if (rejectedAt != 0 ? rules.retryCheck(splashWindow, splashStartedAt, rejectedAt, finished) != SplashRules.RetryCheck.STOP
                : !rules.seen(SplashRules.SPORTS, splashWindow, finished)) scheduleSplashCheck(rejectedAt);
    }

    private void trySkip(Scan first, String app, int window, boolean inGrace, long scanSourceAt, long rejectedAt) {
        boolean sports = SplashRules.SPORTS.equals(app);
        if (sports && splash != null && window == splash.window) first.stats = splashStats.ordinary;
        if (!first.complete || !first.hasUniqueAction() || window < 0 || !isFocusedAppWindow(first.button)) return;
        if (first.stats != null && first.complete) first.stats.candidate(SystemClock.uptimeMillis());
        if (sports && scanSourceAt - lastSportsAction < 1800) {
            first.result = SplashStats.Result.BLOCKED;
            return;
        }

        AccessibilityNodeInfo current = service.getRootInActiveWindow();
        if (current == null) return;
        try {
            if (!current.refresh() || current.getWindowId() != window || !app.equals(value(current.getPackageName()))
                    || !isFocusedAppWindow(current)) return;
            boolean refresh = Build.VERSION.SDK_INT < 33 || !service.clearCachedSubtree(current);
            try (Scan second = new Scan(current, app, activeActivity, inGrace, refresh, false, false, false)) {
                if (!second.complete || !second.hasUniqueAction() || !first.button.equals(second.button)
                        || !first.screenBounds.equals(second.screenBounds) || second.button.getWindowId() != window) return;
                if (sports) {
                    if (!first.complete || !second.complete || !refreshSportsTarget(first.button, second.button,
                            SplashRules.isSportsSplash(activeActivity))
                            || !verifiedSkip(first.button, second.button, first.skipLabel, second.skipLabel)
                            || !isFocusedAppWindow(second.button)) return;
                } else if (!verifiedOrdinarySkip(first, second, app)) return;
                if (!actionable(second.button) || !isFocusedAppWindow(second.button)) return;
                first.result = SplashStats.Result.BLOCKED;
                long clickedNow = SystemClock.uptimeMillis();
                if (sports && (!SplashRules.freshEvent(scanSourceAt, clickedNow)
                        || (splash != null && !splash.allows(window, clickedNow)))) return;
                if (rejectedAt != 0) {
                    if (splash == null || lastSportsAction >= rejectedAt || !rules.claimSplashRetry(activeActivity, window,
                            splash.started, rejectedAt, clickedNow)) return;
                } else if (!rules.claim(app, window, true, 1, clickedNow)) return;
                first.clickAt = clickedNow;
                boolean accepted = second.button.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                first.result = accepted ? SplashStats.Result.ACCEPTED : SplashStats.Result.REJECTED;
                if (!accepted && sports) {
                    if (rejectedAt == 0 && splash != null && window == splash.window) scheduleSplashCheck(clickedNow);
                } else {
                    lastAutoClickAt = clickedNow;
                    if (sports) lastSportsAction = clickedNow;
                    clickedWindow = window;
                }
            }
        } finally { current.recycle(); }
    }

    private void inspectMarketLanding(AccessibilityNodeInfo root, AccessibilityEvent event, int type,
            long now, String app, int window) {
        if (marketWindow >= 0 || redirect.pending() || redirect.returning()) return;
        boolean stateChanged = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        boolean activeTransition = type == AccessibilityEvent.TYPE_WINDOWS_CHANGED && Build.VERSION.SDK_INT >= 28
                && (event.getWindowChanges() & (AccessibilityEvent.WINDOWS_CHANGE_ADDED
                | AccessibilityEvent.WINDOWS_CHANGE_ACTIVE | AccessibilityEvent.WINDOWS_CHANGE_FOCUSED)) != 0;
        boolean activeSourceContent = type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
                && SplashRules.supports(app) && app.equals(value(event.getPackageName()));
        if ((!stateChanged && !activeTransition && !activeSourceContent)
                || !SplashRules.freshEvent(event.getEventTime(), now) || !isFocusedActiveWindow(root)) return;
        boolean tracked = SplashRules.supports(app) || SplashRedirect.SportsMarket.PACKAGE.equals(app);
        if (!tracked) {
            cancelMarketReturn();
            return;
        }
        if (window != event.getWindowId() || !isActiveAppWindow(root)) return;
        boolean landed = sportsMarket.observe(returnEnabled, app, window, value(event.getPackageName()),
                stateChanged ? event.getClassName() : null, event.getWindowId(), event.getEventTime(), now);
        if (landed || !sportsMarket.pending()) handler.removeCallbacks(automaticMarketReturn);
        if (landed) {
            pendingMarketSource = sportsMarket.sourceApp();
            handler.postDelayed(automaticMarketReturn, SplashRedirect.SportsMarket.SETTLE_MS);
        }
    }

    private boolean focusedTarget(String app, int window) {
        if (!returnEnabled || window < 0 || app == null) return false;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return false;
        try {
            return root.refresh() && root.getWindowId() == window && app.equals(value(root.getPackageName()))
                    && isFocusedAppWindow(root);
        } finally { root.recycle(); }
    }

    private void returnFromMarket() {
        if (!returnEnabled || !sportsMarket.pending() || pendingMarketSource == null) return;
        String source = pendingMarketSource;
        String market = SplashRedirect.SportsMarket.PACKAGE;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) { cancelMarketReturn(); return; }
        boolean abortedDownload;
        try {
            if (!root.refresh() || !market.equals(value(root.getPackageName())) || !isFocusedAppWindow(root)
                    || !sportsMarket.take(market, root.getWindowId(), SystemClock.uptimeMillis())) {
                cancelMarketReturn();
                return;
            }
            marketWindow = root.getWindowId();
            abortedDownload = clickUniqueControl(root, Control.MARKET);
        } finally { root.recycle(); }
        continueMarket = () -> {
            continueMarket = null;
            if (!focusedTarget(market, marketWindow)) { cancelMarketReturn(); return; }
            if (cleanupEnabled && startRecentsCleanup(source, java.util.Collections.singleton(SplashRedirect.SportsMarket.PACKAGE))) {
                return;
            }
            if (!focusedTarget(market, marketWindow)) { cancelMarketReturn(); return; }
            if (!bringAppToFront(source) && focusedTarget(market, marketWindow)) {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            }
            handler.removeCallbacks(checkMarketReturn);
            handler.postDelayed(checkMarketReturn, SplashRedirect.RETURN_MS);
        };
        if (abortedDownload) {
            handler.postDelayed(continueMarket, 220);
        } else {
            continueMarket.run();
        }
    }

    private void confirmMarketReturn() {
        if (focusedTarget(SplashRedirect.SportsMarket.PACKAGE, marketWindow)) {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        }
        cancelMarketReturn();
    }

    private void cancelMarketReturn() {
        sportsMarket.cancel();
        handler.removeCallbacks(automaticMarketReturn);
        if (continueMarket != null) handler.removeCallbacks(continueMarket);
        continueMarket = null;
        handler.removeCallbacks(checkMarketReturn);
        pendingMarketSource = null;
        marketWindow = -1;
    }

    private void inspectWakePrompt(AccessibilityNodeInfo root, AccessibilityEvent event, int type,
            long now, String app, int window) {
        long eventTime = event.getEventTime();
        if (!SplashRules.freshEvent(eventTime, now)) return;
        int eventWindow = event.getWindowId();
        String eventApp = value(event.getPackageName());
        boolean stateChanged = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
        boolean exactComponent = stateChanged && window == eventWindow && app.equals(eventApp)
                && WAKE_ACTIVITY.contentEquals(value(event.getClassName()))
                && SplashRedirect.WakePrompt.component(app, event.getClassName());
        int pending = wakePrompt.pendingWindow();
        if (pending >= 0) {
            if (window != pending || !SplashRedirect.WakePrompt.PACKAGE.equals(app) || !isFocusedActiveWindow(root)
                    || (stateChanged && !exactComponent) || (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                    && eventWindow == pending && Build.VERSION.SDK_INT >= 28
                    && (event.getWindowChanges() & AccessibilityEvent.WINDOWS_CHANGE_REMOVED) != 0)) cancelWakePrompt();
            return;
        }
        if (SplashRules.supports(app)) {
            if (wakeSource != null && (!app.equals(wakeSource) || window != wakeSourceWindow)) cancelWakePrompt();
            return;
        }
        if (!exactComponent) {
            if (stateChanged || !SplashRedirect.WakePrompt.PACKAGE.equals(app)) cancelWakePrompt();
            return;
        }
        String target = findWakePromptTarget(root);
        if (target == null || !wakePrompt.dialog(returnEnabled, app, event.getClassName(), eventWindow,
                window, eventTime, SystemClock.uptimeMillis(), target)) {
            cancelWakePrompt();
            return;
        }
        wakeTarget = target;
        handler.postDelayed(dismissWakePromptTask, SplashRedirect.WakePrompt.PROMPT_SETTLE_MS);
    }

    private void dismissWakePrompt() {
        if (wakePrompt.pendingWindow() < 0) return;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) {
            cancelWakePrompt();
            return;
        }
        try {
            int window = root.getWindowId();
            String targetLabel = window == wakePrompt.pendingWindow() ? findWakePromptTarget(root) : null;
            boolean valid = targetLabel != null && targetLabel.equals(wakeTarget)
                    && !SplashRedirect.WakePrompt.isSafeTarget(targetLabel);
            if (wakePrompt.takeDismiss(returnEnabled, window, SystemClock.uptimeMillis(), valid)) {
                clickUniqueControl(root, Control.WAKE);
            }
        } finally { cancelWakePrompt(); root.recycle(); }
    }

    private void cancelWakePrompt() {
        wakePrompt.cancel();
        wakeSource = wakeTarget = null;
        wakeSourceWindow = -1;
        handler.removeCallbacks(dismissWakePromptTask);
    }

    private String findWakePromptTarget(AccessibilityNodeInfo root) {
        if (wakeSource == null || !root.refresh() || !isFocusedActiveWindow(root)
                || !SplashRedirect.WakePrompt.PACKAGE.equals(value(root.getPackageName()))) return null;
        String source = appLabel(wakeSource);
        if (source.isEmpty() || wakeSourceWindow < 0 || wakeSourceWindow == root.getWindowId()) return null;
        List<AccessibilityNodeInfo> matches = root.findAccessibilityNodeInfosByViewId(SplashRedirect.WakePrompt.TITLE_ID);
        try {
            if (matches.size() != 1) return null;
            AccessibilityNodeInfo title = matches.get(0);
            if (!title.refresh() || !title.isVisibleToUser() || title.getWindowId() != root.getWindowId()
                    || !SplashRedirect.WakePrompt.PACKAGE.equals(value(title.getPackageName()))
                    || !SplashRedirect.WakePrompt.TITLE_ID.equals(title.getViewIdResourceName())) return null;
            String text = SplashRules.normalize(title.getText());
            String target = SplashRedirect.WakePrompt.parseTargetLabel(text);
            int split = text.indexOf("想要");
            return split > 0 && source.equals(text.substring(0, split).trim()) ? target : null;
        } finally { for (AccessibilityNodeInfo match : matches) match.recycle(); }
    }

    private static boolean isFocusedActiveWindow(AccessibilityNodeInfo root) {
        return isFocusedActiveWindow(root, true);
    }

    private static boolean isFocusedAppWindow(AccessibilityNodeInfo root) {
        return isFocusedActiveWindow(root, false);
    }

    private static boolean isFocusedActiveWindow(AccessibilityNodeInfo root, boolean allowSystem) {
        AccessibilityWindowInfo window = root.getWindow();
        if (window == null) return false;
        try {
            int type = window.getType();
            return window.getId() == root.getWindowId() && window.isActive() && window.isFocused()
                    && (type == AccessibilityWindowInfo.TYPE_APPLICATION || (allowSystem && type == AccessibilityWindowInfo.TYPE_SYSTEM))
                    && (Build.VERSION.SDK_INT < 30 || window.getDisplayId() == Display.DEFAULT_DISPLAY);
        } finally { window.recycle(); }
    }

    private void ensureSportsWorker() {
        if (sportsWorker != null) return;
        sportsThread = new HandlerThread("SportsAds");
        sportsThread.start();
        sportsWorker = new Handler(sportsThread.getLooper());
    }

    private void reduceStartupDelay(long entered) {
        if (!returnEnabled || originalTimeout >= 0) return;
        AccessibilityServiceInfo info = service.getServiceInfo();
        if (info == null) return;
        long timeout = SplashRules.startupTimeout(info.notificationTimeout, entered, SystemClock.uptimeMillis());
        if (timeout == info.notificationTimeout) return;
        originalTimeout = info.notificationTimeout;
        info.notificationTimeout = timeout;
        service.setServiceInfo(info);
        sportsWorker.postAtTime(startupDeadline, entered + SplashRules.STARTUP_WINDOW_MS);
        Log.i(TAG, "sports startup notificationMs=" + timeout);
    }

    private void restoreNotificationTimeout() {
        if (originalTimeout < 0) return;
        sportsWorker.removeCallbacks(startupDeadline);
        AccessibilityServiceInfo info = service.getServiceInfo();
        if (info != null) {
            info.notificationTimeout = originalTimeout;
            service.setServiceInfo(info);
            Log.i(TAG, "sports restored notificationMs=" + originalTimeout);
        }
        originalTimeout = -1;
    }

    private void queueSportsAds(int window, long eventTime, SplashRules.SportsSplash scheduled) {
        int revision = ++sportsRevision;
        ensureSportsWorker();
        int generation = sportsGeneration;
        sportsWorker.removeCallbacksAndMessages(SPORTS_SCAN);
        sportsWorker.postAtTime(() -> inspectSportsAds(window, eventTime, generation, revision, 0, scheduled),
                SPORTS_SCAN, SystemClock.uptimeMillis());
    }

    private void inspectSportsAds(int window, long eventTime, int generation, int revision, long rejectedAt,
            SplashRules.SportsSplash scheduled) {
        if (generation != sportsGeneration || sportsAttempts.full()) return;
        SplashRules.SportsSplash launch = splash;
        if (launch != null && !launch.allows(window, SystemClock.uptimeMillis())) return;
        if (scheduled != null && (launch != scheduled || !scheduled.needsStructure(window, eventTime, lastSportsEvent))) return;
        if (rejectedAt != 0) {
            if (launch == null || lastSportsAction >= rejectedAt
                    || !SplashRules.isSportsSplash(activeActivity)) return;
        } else {
            if (!SplashRules.freshEvent(eventTime, SystemClock.uptimeMillis())
                    || !SplashRules.sportsEventAfter(eventTime, lastSportsEvent, lastSportsAction)) return;
            lastSportsEvent = eventTime;
        }
        expandedSportsScan(window, eventTime, generation, revision, rejectedAt, scheduled, false, -1, null);
    }

    private void inspectAdPage(int window, int generation, int revision, long at) {
        if (generation != sportsGeneration || revision != sportsRevision || sportsAttempts.full()
                || !SplashRules.adPage(activeActivity) || !SplashRules.freshEvent(at, SystemClock.uptimeMillis())) return;
        expandedSportsScan(window, at, generation, revision, 0, null, true, -1, null);
    }

    // A non-negative observed placement is read-only, even when another actionable ad is visible.
    private Sample expandedSportsScan(int window, long eventTime, int generation, int revision, long rejectedAt,
            SplashRules.SportsSplash scheduled, boolean scheduledNative, int observed, SplashStats.WindowCheck check) {
        AccessibilityServiceInfo info = service.getServiceInfo();
        if (info == null) return Sample.UNAVAILABLE;
        int flags = info.flags;
        int expandedFlags = flags | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS;
        try {
            if (flags != expandedFlags) {
                info.flags = expandedFlags;
                service.setServiceInfo(info);
            }
            AccessibilityNodeInfo expanded = service.getRootInActiveWindow();
            if (expanded == null) {
                SplashStats session = splashStats;
                if (!scheduledNative && session != null && generation == sportsGeneration && splash != null) session.structure.unavailable();
                return Sample.UNAVAILABLE;
            }
            try {
                boolean sports = SplashRules.SPORTS.equals(value(expanded.getPackageName()));
                if (!isActiveAppWindow(expanded)) return Sample.WINDOW_CHANGED;
                if (check != null) {
                    if (!check.accept(expanded.getWindowId(), sports)) return Sample.WINDOW_CHANGED;
                    try (Scan read = new Scan(expanded, SplashRules.SPORTS, activeActivity, false, true, true,
                            false, bannerCloseEnabled)) {
                        if (generation != sportsGeneration) return Sample.INTERRUPTED;
                        if (!isFocusedAppWindow(expanded)) return Sample.WINDOW_CHANGED;
                        if (read.failure == Sample.MISSING_CHILD && check.separateOverlay())
                            return checkOverlayWindow(check, expanded);
                        if (!read.complete) return read.failure;
                        if (read.entries.isEmpty()) return Sample.INCOMPLETE;
                        Sample result = check.classify(read.sports.presence(observed, read.entries));
                        if (result == Sample.HOME_RESTORED && check.canReadCard(expanded.getWindowId(), SystemClock.uptimeMillis()))
                            check.observeCard(read.sports.presence(SportsCandidates.CARD, read.entries));
                        return result;
                    }
                }
                if (!sports || expanded.getWindowId() != window) return Sample.WINDOW_CHANGED;
                closeSportsAd(expanded, eventTime, generation, revision, rejectedAt, scheduled, scheduledNative);
                return Sample.UNAVAILABLE;
            } finally { expanded.recycle(); }
        } finally {
            if (flags != expandedFlags) {
                info.flags = flags;
                service.setServiceInfo(info);
            }
        }
    }

    private Sample checkOverlayWindow(SplashStats.WindowCheck check, AccessibilityNodeInfo root) {
        if (!visibleHomeMarker(root, "home_sport_ring_title") && !visibleHomeMarker(root, "rv_home_navigation"))
            return Sample.MISSING_CHILD;
        List<AccessibilityWindowInfo> windows = service.getWindows();
        boolean focusedHome = false, sourcePresent = false;
        try {
            for (AccessibilityWindowInfo window : windows) {
                if (check.isSource(window.getId())) sourcePresent = true;
                if (window.getId() == root.getWindowId() && window.isActive() && window.isFocused()) focusedHome = true;
            }
            return check.windowEvidence(sourcePresent, focusedHome);
        } finally {
            for (AccessibilityWindowInfo window : windows) window.recycle();
        }
    }

    private static boolean visibleHomeMarker(AccessibilityNodeInfo root, String id) {
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(SplashRules.SPORTS + ":id/" + id);
        try {
            for (AccessibilityNodeInfo node : nodes) {
                if (node.refresh() && node.isVisibleToUser() && node.getWindowId() == root.getWindowId()
                        && SplashRules.SPORTS.equals(value(node.getPackageName()))
                        && SplashRules.resource(SplashRules.SPORTS, node.getViewIdResourceName(), id)) return true;
            }
            return false;
        } finally {
            for (AccessibilityNodeInfo node : nodes) node.recycle();
        }
    }

    private Sample nativePresence(SplashStats.WindowCheck check, int placement, int generation, long clickedAt) {
        if (generation != sportsGeneration) return Sample.INTERRUPTED;
        if (SystemClock.uptimeMillis() - clickedAt >= SplashStats.VERIFY_MS) return Sample.EXPIRED;
        Sample result = expandedSportsScan(-1, clickedAt, generation, 0, 0, null, true, placement, check);
        if (generation != sportsGeneration) return Sample.INTERRUPTED;
        return SystemClock.uptimeMillis() - clickedAt > SplashStats.VERIFY_MS ? Sample.EXPIRED : result;
    }

    private static void logRestoredCard(SplashStats.WindowCheck check, Sample first, Sample second) {
        if (first == Sample.HOME_RESTORED && second == Sample.HOME_RESTORED
                && check.cardOutcome() != SplashStats.NativeOutcome.UNKNOWN)
            Log.i(TAG, "sports card after overlay=" + check.cardOutcome());
    }

    private void verifyNativeClose(int window, int placement, long clickedAt) {
        SplashStats.WindowCheck check = new SplashStats.WindowCheck(window, placement == SportsCandidates.OVERLAY);
        if (placement == SportsCandidates.CARD) {
            cardWindow = window;
            cardClickedAt = clickedAt;
        } else if (placement == SportsCandidates.OVERLAY && cardWindow >= 0) {
            check.trackCard(cardWindow, cardClickedAt, clickedAt);
            cardWindow = -1;
        }
        sportsWorker.postDelayed(new Runnable() {
            int generation, reads;
            Sample previous;

            @Override public void run() {
                if (reads == 0) generation = sportsGeneration;
                Sample current = nativePresence(check, placement, generation, clickedAt);
                reads++;
                long elapsed = SystemClock.uptimeMillis() - clickedAt;
                int delay = SplashStats.followUp(placement == SportsCandidates.OVERLAY, reads, previous, current, elapsed);
                if (delay > 0) {
                    previous = current;
                    sportsWorker.postDelayed(this, delay);
                    return;
                }
                logRestoredCard(check, previous, current);
            }
        }, 450);
    }

    private void closeSportsAd(AccessibilityNodeInfo root, long eventTime, int generation, int revision, long rejectedAt,
            SplashRules.SportsSplash scheduled, boolean scheduledNative) {
        int window = root.getWindowId();
        boolean allowConfirm = adConfirmation.allows(window, lastSportsAction, SystemClock.uptimeMillis());
        boolean closeBanner = bannerCloseEnabled;
        SplashRules.SportsSplash launch = splash;
        SplashStats session = splashStats;
        if (generation != sportsGeneration) return;
        try (Scan first = new Scan(root, SplashRules.SPORTS, activeActivity, false, false, true, allowConfirm, closeBanner)) {
            if (session != null && launch != null && window == launch.window) first.stats = session.structure;
            if (first.stats != null && first.sports.counts[SportsCandidates.SPLASH] == 1)
                first.stats.candidate(SystemClock.uptimeMillis());
            int placement = first.sports.next(sportsAttempts);
            if (scheduledNative && (!SportsCandidates.nativePlacement(placement) || revision != sportsRevision)) return;
            if (placement != SportsCandidates.SPLASH && first.sports.counts[SportsCandidates.SPLASH] == 1)
                first.result = SplashStats.Result.BLOCKED;
            if (generation != sportsGeneration || (scheduled != null && scheduled != launch)
                    || ((scheduled != null || rejectedAt != 0) && placement != SportsCandidates.SPLASH)) return;
            if (placement < 0 && (first.sports.backPrompt == null || !returnEnabled
                    || !SplashRules.canBackInterstitial(activeActivity, window, window, eventTime, SystemClock.uptimeMillis()))) return;
            boolean refreshTree = Build.VERSION.SDK_INT < 33 || !service.clearCachedSubtree(root);
            AccessibilityNodeInfo current = service.getRootInActiveWindow();
            if (current == null) return;
            try {
                if (current.getWindowId() != window || !SplashRules.SPORTS.equals(value(current.getPackageName()))
                        || !isActiveAppWindow(current)) return;
                try (Scan second = new Scan(current, SplashRules.SPORTS, activeActivity, false, refreshTree, true, allowConfirm, closeBanner)) {
                    if (second.sports.next(sportsAttempts) != placement) return;
                    if (placement < 0) {
                        AccessibilityNodeInfo prompt = second.sports.backPrompt;
                        if (prompt == null || !refreshSportsTarget(first.sports.backPrompt, prompt, false)
                                || !prompt.isVisibleToUser() || generation != sportsGeneration) return;
                        handler.post(() -> backIfStillInterstitial(window, eventTime, generation, revision));
                        return;
                    }
                    Entry target = second.sports.matches[placement];
                    if (placement == SportsCandidates.INTERSTITIAL) {
                        Entry prompt = second.sports.interstitialPrompt;
                        if (prompt == null || first.sports.interstitialPrompt == null
                                || !refreshSportsTarget(first.sports.interstitialPrompt.node, prompt.node, false)
                                || !prompt.node.isVisibleToUser() || !Scan.hasCurrentParent(prompt.node, target.parent.node)
                                || !first.sports.matches[placement].parent.node.equals(target.parent.node)) return;
                    }
                    if (placement == SportsCandidates.BANNER && (!bannerCloseEnabled
                            || !SportsCandidates.sameBanner(first.sports.matches[placement], target))) return;
                    AccessibilityNodeInfo button = target.node;
                    if (!refreshSportsTarget(first.sports.matches[placement].node, button, placement == SportsCandidates.SPLASH)
                            || button.getWindowId() != window || !actionable(button)
                            || (placement == SportsCandidates.SPLASH && !verifiedSkip(first.sports.matches[placement].node,
                                    button, first.sports.skipLabel, second.sports.skipLabel))
                            || (target.parent != null && !Scan.hasCurrentParent(button, target.parent.node))
                            || !isFocusedAppWindow(button)) return;
                    long now = SystemClock.uptimeMillis();
                    first.result = SplashStats.Result.BLOCKED;
                    if (placement == SportsCandidates.SPLASH && now - lastAutoClickAt < 1800) return;
                    if (generation != sportsGeneration || launch != splash || (launch != null && !launch.allows(window, now))
                            || !SplashRules.freshEvent(eventTime, now) || eventTime <= lastSportsAction) return;
                    if (scheduledNative && (revision != sportsRevision || !SplashRules.adPage(activeActivity))) return;
                    if (placement == SportsCandidates.DISLIKE_CONFIRM && !adConfirmation.allows(window, lastSportsAction, now)) return;
                    if (rejectedAt != 0) {
                        if (launch == null || lastSportsAction >= rejectedAt
                                || generation != sportsGeneration || !rules.claimSplashRetry(activeActivity, window,
                                launch.started, rejectedAt, SystemClock.uptimeMillis())) return;
                    } else if (placement == SportsCandidates.SPLASH && !rules.claim(SplashRules.SPORTS, window, true, 1, now)) return;
                    if (placement == SportsCandidates.BANNER && !SportsCandidates.bannerControl(button, target.banner.node, second.screenBounds)) {
                        if (Build.VERSION.SDK_INT >= 34 && now >= nextBannerCapture && second.sports.home
                                && SportsCandidates.imageControl(target, second.screenBounds)) {
                            nextBannerCapture = now + 2200;
                            new BannerCheck(target, second.screenBounds, generation, now).capture();
                        }
                        return;
                    }
                    if (first.stats != null && placement == SportsCandidates.SPLASH) first.clickAt = SystemClock.uptimeMillis();
                    boolean accepted = button.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    if (Build.VERSION.SDK_INT < 28) legacyWindows.add(window);
                    adConfirmation.record(window, now, accepted && placement != SportsCandidates.SPLASH
                            && placement != SportsCandidates.DISLIKE_CONFIRM);
                    if (placement == SportsCandidates.SPLASH)
                        first.result = accepted ? SplashStats.Result.ACCEPTED : SplashStats.Result.REJECTED;
                    if (!accepted && placement == SportsCandidates.SPLASH) {
                        if (rejectedAt == 0 && launch != null && launch == splash) {
                            // Ordinary content events replace SPORTS_SCAN messages, not this one-shot retry.
                            sportsWorker.postDelayed(() -> inspectSportsAds(window, SystemClock.uptimeMillis(),
                                    generation, revision, now, null), SplashRules.SPLASH_RECHECK_MS);
                        }
                    } else {
                        sportsAttempts.add(AccessibilityNodeInfo.obtain(button), now);
                        lastSportsAction = now;
                        lastAutoClickAt = now;
                    }
                    // Activity notifications can be lost. Read-only checks verify the original window and home markers.
                    if (accepted && SportsCandidates.nativePlacement(placement))
                        verifyNativeClose(window, placement, now);
                }
            } finally { current.recycle(); }
        }
    }

    // Worker-owned. A positive image match never authorizes a coordinate tap.
    private final class BannerCheck implements AccessibilityService.TakeScreenshotCallback {
        final AccessibilityNodeInfo button, banner;
        final int generation, window;
        final long started = SystemClock.elapsedRealtime();
        final long scannedAt;
        final FloatingClose.Strip strip;
        long requested;
        boolean first;

        BannerCheck(Entry target, Rect screen, int generation, long scannedAt) {
            button = AccessibilityNodeInfo.obtain(target.node);
            banner = AccessibilityNodeInfo.obtain(target.banner.node);
            this.generation = generation;
            this.scannedAt = scannedAt;
            window = button.getWindowId();
            Rect r = new Rect();
            button.getBoundsInScreen(r);
            strip = FloatingClose.Strip.banner(screen.width(), screen.height(), r.left, r.top, r.width());
        }

        boolean active() {
            return generation == sportsGeneration && bannerCloseEnabled && lastSportsAction < scannedAt
                    && FloatingClose.freshFrame(started, requested, SystemClock.elapsedRealtime());
        }

        void capture() {
            requested = SystemClock.elapsedRealtime();
            if (!active()) { release(); return; }
            service.takeScreenshotOfWindow(window, sportsWorker::post, this);
        }

        void release() { button.recycle(); banner.recycle(); }
        @Override public void onFailure(int error) { release(); }

        @Override public void onSuccess(AccessibilityService.ScreenshotResult result) {
            boolean matched = false;
            try (HardwareBuffer buffer = result.getHardwareBuffer()) {
                if (active()) {
                    Bitmap frame = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                    if (frame != null) {
                        try { matched = FloatingAd.readStrip(frame, strip) && FloatingClose.bannerX(strip.pixels(), strip.width); }
                        finally { frame.recycle(); }
                    }
                }
            }
            if (matched && !first) {
                first = true;
                sportsWorker.postDelayed(this::capture, FloatingClose.VERIFY_DELAY_MS);
                return;
            }
            try { if (matched && active()) clickIfUnchanged(); }
            finally { release(); }
        }

        void clickIfUnchanged() {
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
            if (root == null) return;
            try {
                if (root.getWindowId() != window || !SplashRules.SPORTS.equals(value(root.getPackageName()))
                        || !isFocusedAppWindow(root) || sportsAttempts.full() || sportsAttempts.contains(button)) return;
                try (Scan scan = new Scan(root, SplashRules.SPORTS, activeActivity, false, false, true, false, true)) {
                    if (!scan.sports.home || scan.sports.next(sportsAttempts) != SportsCandidates.BANNER) return;
                    Entry current = scan.sports.matches[SportsCandidates.BANNER];
                    if (!refreshSportsTarget(banner, current.banner.node, false)
                            || !refreshSportsTarget(button, current.node, false) || !actionable(current.node)
                            || !SportsCandidates.imageControl(current, scan.screenBounds)
                            || !Scan.hasCurrentParent(current.node, current.parent.node)
                            || !isFocusedAppWindow(current.node) || !active()) return;
                    long at = SystemClock.uptimeMillis();
                    boolean accepted = current.node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                    sportsAttempts.add(AccessibilityNodeInfo.obtain(current.node), at);
                    lastAutoClickAt = lastSportsAction = at;
                    if (accepted) verifyNativeClose(window, SportsCandidates.BANNER, at);
                }
            } finally { root.recycle(); }
        }
    }

    private void backIfStillInterstitial(int window, long eventTime, int generation, int revision) {
        if (generation != sportsGeneration || revision != sportsRevision || !returnEnabled
                || eventTime <= lastSportsAction) return;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return;
        try {
            if (!SplashRules.SPORTS.equals(value(root.getPackageName())) || !isFocusedAppWindow(root)) return;
            long now = SystemClock.uptimeMillis();
            if (!SplashRules.canBackInterstitial(activeActivity, window, root.getWindowId(), eventTime, now)
                    || now - lastEmbeddedAdBackAt < SplashRules.EMBEDDED_AD_COOLDOWN_MS || eventTime <= lastSportsAction) return;
            lastBackWindow = window;
            sportsGeneration++;
            lastEmbeddedAdBackAt = lastSportsAction = now;
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        } finally { root.recycle(); }
    }

    private void cancelEmbeddedBack() {
        if (pendingEmbeddedWindow < 0) return;
        handler.removeCallbacks(closeEmbeddedAdTask);
        pendingEmbeddedWindow = -1;
    }

    private void closeEmbeddedAdActivity() {
        closeRedirectAd(0);
    }

    private boolean closeRedirectAd(long immediateEvent) {
        long now = SystemClock.uptimeMillis();
        if (!returnEnabled || !SplashRules.isEmbeddedAdActivity(lastForegroundApp, activeActivity)
                || (immediateEvent == 0 && now - lastEmbeddedAdBackAt < SplashRules.EMBEDDED_AD_COOLDOWN_MS)) return false;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return false;
        try {
            if (root.getWindowId() != pendingEmbeddedWindow || !SplashRules.SPORTS.equals(value(root.getPackageName()))
                    || !isFocusedAppWindow(root)) return false;
            if (immediateEvent != 0 && !SplashRules.immediateAdExit(activeActivity, pendingEmbeddedWindow,
                    lastBackWindow, immediateEvent, SystemClock.uptimeMillis(), lastFastExit)) return false;
            if (!service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) return false;
            lastBackWindow = pendingEmbeddedWindow;
            if (immediateEvent != 0) lastFastExit = SystemClock.uptimeMillis();
            sportsGeneration++;
            lastEmbeddedAdBackAt = lastSportsAction = SystemClock.uptimeMillis();
            if (Build.VERSION.SDK_INT >= 34 && skipEnabled && sportsWorker != null
                    && FloatingAd.supports(activeActivity)) {
                if (floatingAd == null) floatingAd = new FloatingAd(service, handler, sportsWorker);
                floatingAd.afterBack(root.getWindowId(), activeActivity);
            }
            return true;
        } finally { root.recycle(); }
    }

    private boolean bringAppToFront(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(pkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                        | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        ResolveInfo entry = service.getPackageManager().resolveActivity(launcher, 0);
        if (entry == null || !pkg.equals(entry.activityInfo.packageName)) return false;
        launcher.setClassName(entry.activityInfo.packageName, entry.activityInfo.name);
        try {
            service.startActivity(launcher);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            return false;
        }
    }

    private static AccessibilityNodeInfo systemField(AccessibilityNodeInfo root, String id) {
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(id);
        if (nodes.size() == 1) {
            AccessibilityNodeInfo field = nodes.get(0);
            if (field.refresh() && field.isVisibleToUser() && field.getWindowId() == root.getWindowId()
                    && "android".equals(value(field.getPackageName()))) return field;
        }
        for (AccessibilityNodeInfo node : nodes) node.recycle();
        return null;
    }

    // A modal system window can hide all underlying application windows and their events.
    private void inspectModal(int window, long at, boolean confirmedOnce) {
        if (!returnEnabled || cleaningRecents || !frameworkNotice.sameModal(window, at, SystemClock.uptimeMillis())) return;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return;
        try {
            if (root.getWindowId() != window || !"android".equals(value(root.getPackageName()))) return;
            if (confirmedOnce) {
                dismissFrameworkNotice(root, null, at);
            } else {
                AccessibilityNodeInfo ok = frameworkButton(root);
                if (ok == null) return;
                ok.recycle();
                handler.postDelayed(() -> inspectModal(window, at, true), 160);
            }
        } finally { root.recycle(); }
    }

    private static AccessibilityNodeInfo frameworkButton(AccessibilityNodeInfo root) {
        AccessibilityNodeInfo title = systemField(root, "android:id/alertTitle");
        AccessibilityNodeInfo message = systemField(root, "android:id/message");
        AccessibilityNodeInfo button = systemField(root, "android:id/button1");
        try {
            if (title == null || message == null || button == null || !button.isEnabled() || !button.isClickable()
                    || !SplashRedirect.frameworkNotice(value(title.getText()), value(message.getText()), value(button.getText()))
                    || !isFocusedActiveWindow(button)) return null;
            AccessibilityNodeInfo ok = button;
            button = null;
            return ok;
        } finally {
            if (title != null) title.recycle();
            if (message != null) message.recycle();
            if (button != null) button.recycle();
        }
    }

    private void retryFrameworkNotice(int window, String activity, long at) {
        if (!returnEnabled || cleaningRecents || window < 0 || !SplashRules.freshEvent(at, SystemClock.uptimeMillis())) return;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return;
        try {
            if (root.getWindowId() == window && "android".equals(value(root.getPackageName())))
                dismissFrameworkNotice(root, activity, at);
        } finally { root.recycle(); }
    }

    private int storeBelowNotice(int notice) {
        List<AccessibilityWindowInfo> windows = service.getWindows();
        try {
            boolean below = false;
            for (AccessibilityWindowInfo w : windows) {
                if (Build.VERSION.SDK_INT >= 30 && w.getDisplayId() != Display.DEFAULT_DISPLAY) continue;
                if (w.getId() == notice) { below = w.isActive() && w.isFocused(); continue; }
                if (!below || w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) return -1;
                try {
                    return SplashRedirect.SportsMarket.PACKAGE.equals(value(root.getPackageName())) ? w.getId() : -1;
                } finally { root.recycle(); }
            }
            return -1;
        } finally { for (AccessibilityWindowInfo w : windows) w.recycle(); }
    }

    private void checkFrameworkExit(long dismissedAt, int storeWindow) {
        if (!returnEnabled || dismissedFrameworkAt != dismissedAt || !SplashRules.freshEvent(dismissedAt, SystemClock.uptimeMillis())
                || cleaningRecents) return;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return;
        try {
            if (SplashRedirect.SportsMarket.PACKAGE.equals(value(root.getPackageName())) && isFocusedAppWindow(root)
                    && ("com.xiaomi.market.ui.LiteWebActivity".equals(activeActivity)
                    || (storeWindow >= 0 && root.getWindowId() == storeWindow && SplashRedirect.isTransientClass(activeActivity))))
                bringAppToFront(SplashRules.SPORTS);
        } finally { root.recycle(); }
    }

    private void dismissFrameworkNotice(AccessibilityNodeInfo root, CharSequence activity, long eventAt) {
        AccessibilityNodeInfo button = frameworkButton(root);
        if (button == null) return;
        try {
            int storeWindow = storeBelowNotice(root.getWindowId());
            long now = SystemClock.uptimeMillis();
            boolean allowed = activity == null ? frameworkNotice.sameModal(root.getWindowId(), eventAt, now)
                    : redirect.suspendedPrompt(activity, eventAt, now) || frameworkNotice.prompt(eventAt, now, storeWindow);
            if (!allowed) {
                return;
            }
            frameworkNotice.clear();
            cancelMarketReturn();
            cancelRedirect();
            boolean accepted = button.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            if (accepted) {
                long at = SystemClock.uptimeMillis();
                dismissedFrameworkAt = at;
                handler.postDelayed(() -> checkFrameworkExit(at, storeWindow), 400);
            }
        } finally { button.recycle(); }
    }

    // A launcher window can replace the dispatcher before either sends a matching state event.
    private void checkQuickApp(int generation, long transition) {
        long now = SystemClock.uptimeMillis();
        if (!returnEnabled || generation != sportsGeneration || !SplashRules.freshEvent(transition, now)
                || !redirect.hasActiveSource(now) || !SplashRules.SPORTS.equals(redirect.currentSource())
                || !(SplashRedirect.SportsMarket.PACKAGE.equals(lastForegroundApp) || "com.miui.hybrid".equals(lastForegroundApp))) return;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return;
        try {
            if (!"com.miui.hybrid".equals(value(root.getPackageName())) || !isFocusedAppWindow(root)
                    || !redirect.foreground("com.miui.hybrid", root.getWindowId(), SystemClock.uptimeMillis(), true)) return;
            cancelMarketReturn();
            stagedWindow = root.getWindowId();
            handler.postDelayed(automaticBack, SplashRedirect.AUTO_SETTLE_MS);
        } finally { root.recycle(); }
    }

    private void checkAdBridge() {
        long now = SystemClock.uptimeMillis();
        if (!returnEnabled || cleaningRecents || !redirect.hasActiveSource(now) || !redirect.bridgeInProgress(now)) return;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return;
        try {
            if (!isFocusedAppWindow(root) || !redirect.bridgeLanding(value(root.getPackageName()),
                    root.getWindowId(), SystemClock.uptimeMillis())) return;
            cancelMarketReturn();
            handler.removeCallbacks(automaticBack);
            stagedWindow = root.getWindowId();
            handler.postDelayed(automaticBack, SplashRedirect.AUTO_SETTLE_MS);
        } finally { root.recycle(); }
    }

    private void returnToSource() {
        if (!returnEnabled || !redirect.pending()) return;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) { cancelRedirect(); return; }
        String sourceApp;
        String targetApp;
        Set<String> unwanted;
        boolean proceed;
        boolean abortedMarketDownload = false;
        boolean cancelledInstaller = false;
        try {
            long now = SystemClock.uptimeMillis();
            targetApp = value(root.getPackageName());
            int window = root.getWindowId();
            sourceApp = redirect.pendingSource();
            unwanted = redirect.unwantedTargets();
            proceed = window == stagedWindow && isFocusedAppWindow(root) && redirect.beginAutomaticBack(targetApp, window, now);
            if (proceed) {
                returningWindow = window;
                if (SplashRedirect.SportsMarket.PACKAGE.equals(targetApp)) {
                    abortedMarketDownload = clickUniqueControl(root, Control.MARKET);
                } else if (SplashRedirect.isPackageInstaller(targetApp)) {
                    cancelledInstaller = clickUniqueControl(root, Control.INSTALLER);
                }
            }
        } finally { root.recycle(); }
        if (!proceed) { cancelRedirect(); return; }

        returningTargetApp = targetApp;
        final boolean installerTarget = SplashRedirect.isPackageInstaller(targetApp);
        final boolean preActionClicked = abortedMarketDownload || cancelledInstaller;
        continueReturn = () -> {
            continueReturn = null;
            if (!redirect.returning() || !focusedTarget(targetApp, returningWindow)) { cancelRedirect(); return; }
            if (!installerTarget && cleanupEnabled && startRecentsCleanup(sourceApp, unwanted)) {
                return;
            }
            if (!focusedTarget(targetApp, returningWindow)) { cancelRedirect(); return; }
            boolean relaunched = bringAppToFront(sourceApp);
            if (!relaunched && focusedTarget(targetApp, returningWindow)) {
                if (!service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) {
                    cancelRedirect();
                    Toast.makeText(service, "无法返回，请使用系统返回键。", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            handler.removeCallbacks(fallbackBackTask);
            handler.postDelayed(fallbackBackTask, BACK_FALLBACK_DELAY_MS);
            handler.removeCallbacks(checkReturn);
            handler.postDelayed(checkReturn, SplashRedirect.RETURN_MS);
        };
        if (preActionClicked) {
            handler.postDelayed(continueReturn, abortedMarketDownload ? 220 : 160);
        } else {
            continueReturn.run();
        }
    }

    private enum Control { MARKET, INSTALLER, WAKE }

    private static boolean downloadAction(String label) {
        return "暂停下载".equals(label) || "取消下载".equals(label) || "停止下载".equals(label);
    }

    private static boolean matchesControl(AccessibilityNodeInfo node, Control kind) {
        if (!actionable(node) || node.getChildCount() != 0) return false;
        String text = SplashRules.normalize(node.getText()), desc = SplashRules.normalize(node.getContentDescription());
        if (!text.isEmpty() && !desc.isEmpty() && !text.equals(desc)) return false;
        if (kind == Control.WAKE) return SplashRedirect.WakePrompt.isNegativeButton(text, desc);
        if (kind == Control.INSTALLER) return SplashRules.isInstallerCancelButton(text, desc);
        return downloadAction(text.isEmpty() ? desc : text)
                && SplashRules.isMarketDownloadCancelControl(node.getViewIdResourceName(), text, desc);
    }

    private boolean clickUniqueControl(AccessibilityNodeInfo root, Control kind) {
        String app = value(root.getPackageName());
        int window = root.getWindowId();
        if (window < 0 || !root.refresh() || !app.equals(value(root.getPackageName()))
                || !isFocusedActiveWindow(root, kind == Control.WAKE)) return false;
        boolean refresh = Build.VERSION.SDK_INT < 33 || !service.clearCachedSubtree(root);
        try (Scan scan = new Scan(root, app, null, false, refresh, false, false, false)) {
            if (!scan.complete) return false;
            AccessibilityNodeInfo match = null;
            for (Entry entry : scan.entries) {
                if (!matchesControl(entry.node, kind)) continue;
                if (match != null) return false;
                match = entry.node;
            }
            if (match == null || match.getWindowId() != window) return false;
            AccessibilityNodeInfo current = AccessibilityNodeInfo.obtain(match);
            try {
                if (kind == Control.WAKE && (wakeTarget == null || !wakeTarget.equals(findWakePromptTarget(root)))) return false;
                if (!refreshTarget(match, current, app, false) || !matchesControl(current, kind)
                        || !isFocusedActiveWindow(current, kind == Control.WAKE)) return false;
                lastAutoClickAt = SystemClock.uptimeMillis();
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            } finally { current.recycle(); }
        }
    }

    private String appLabel(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "";
        try {
            PackageManager pm = service.getPackageManager();
            ApplicationInfo info = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(info);
            return SplashRules.normalize(label);
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    private void addCleanupLabel(String pkg) {
        if (pkg == null || pkg.equals(cleanupSourceApp)) return;
        String label = appLabel(pkg);
        if (!label.isEmpty() && !label.equals(cleanupSourceLabel)
                && !SplashRedirect.WakePrompt.isSafeTarget(label)) {
            cleanupLabels.add(label);
        }
        if (SplashRedirect.SportsMarket.PACKAGE.equals(pkg)) {
            cleanupLabels.add("应用商店");
            cleanupLabels.add("小米应用商店");
        }
    }

    private boolean startRecentsCleanup(String sourceApp, Set<String> unwanted) {
        if (sourceApp == null || sourceApp.isEmpty() || unwanted.isEmpty()) return false;
        cleanupSourceApp = sourceApp;
        cleanupSourceLabel = appLabel(sourceApp);
        cleanupLabels.clear();
        for (String pkg : unwanted) addCleanupLabel(pkg);
        cleanupOrigin = marketWindow >= 0 ? SplashRedirect.SportsMarket.PACKAGE : returningTargetApp;
        cleanupOriginWindow = marketWindow >= 0 ? marketWindow : returningWindow;
        if (cleanupSourceLabel.isEmpty() || cleanupLabels.isEmpty() || !focusedTarget(cleanupOrigin, cleanupOriginWindow)
                || !service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) {
            cancelRecentsCleanup();
            return false;
        }

        cleaningRecents = true;
        cleanupSwipes = 0;
        cleanupAttempts = 0;
        lastSwipedLabel = null;
        lastSwipedRetries = 0;
        cleanupDeadline = SystemClock.uptimeMillis() + RECENTS_TIMEOUT_MS;
        cancelMarketReturn();
        cancelRedirect();
        handler.removeCallbacks(stepRecentsCleanupTask);
        handler.removeCallbacks(finishRecentsCleanupTask);
        handler.postDelayed(stepRecentsCleanupTask, RECENTS_OPEN_DELAY_MS);
        return true;
    }

    private void stepRecentsCleanup() {
        if (!cleaningRecents) return;
        long now = SystemClock.uptimeMillis();
        if (now > cleanupDeadline || cleanupLabels.isEmpty() || cleanupSwipes >= MAX_RECENTS_SWIPES) {
            finishRecentsCleanup();
            return;
        }
        cleanupAttempts++;
        AccessibilityNodeInfo root = findRecentsRoot();
        if (root == null) {
            if (cleanupAttempts < 6 && now + 220 < cleanupDeadline) {
                handler.postDelayed(stepRecentsCleanupTask, 220);
            } else {
                finishRecentsCleanup();
            }
            return;
        }
        try {
            Rect screen = new Rect();
            root.getBoundsInScreen(screen);
            CardMatch match = findRecentsCard(root, screen);
            if (match == null) {
                if (lastSwipedLabel != null) {
                    removeMatchedLabel(lastSwipedLabel);
                    lastSwipedLabel = null;
                    lastSwipedRetries = 0;
                    finishRecentsCleanup();
                } else if (cleanupAttempts < 5 && now + 220 < cleanupDeadline) {
                    handler.postDelayed(stepRecentsCleanupTask, 220);
                } else {
                    finishRecentsCleanup();
                }
                return;
            }
            try {
                if (match.label.equals(lastSwipedLabel)) {
                    lastSwipedRetries++;
                    if (lastSwipedRetries > 1) {
                        // 同一卡片最多重试一次，避免死循环
                        removeMatchedLabel(match.label);
                        lastSwipedLabel = null;
                        lastSwipedRetries = 0;
                        if (cleanupLabels.isEmpty()) {
                            finishRecentsCleanup();
                        } else {
                            handler.postDelayed(stepRecentsCleanupTask, 120);
                        }
                        return;
                    }
                } else {
                    if (lastSwipedLabel != null) {
                        removeMatchedLabel(lastSwipedLabel);
                    }
                    lastSwipedLabel = match.label;
                    lastSwipedRetries = 0;
                }
                cleanupSwipes++;
                boolean retry = lastSwipedRetries > 0;
                boolean dispatched = dismissRecentsCard(match, screen, retry);
                if (!dispatched) {
                    removeMatchedLabel(match.label);
                    handler.postDelayed(finishRecentsCleanupTask, 200);
                }
            } finally {
                if (match.node != null) match.node.recycle();
            }
        } finally { root.recycle(); }
    }

    private void removeMatchedLabel(String label) {
        cleanupLabels.remove(label);
        if ("应用商店".equals(label) || "小米应用商店".equals(label)) {
            cleanupLabels.remove("应用商店");
            cleanupLabels.remove("小米应用商店");
        }
    }

    private static final String LAUNCHER = "com.miui.home";

    private AccessibilityNodeInfo findRecentsRoot() {
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return null;
        try {
            if (!root.refresh() || !LAUNCHER.equals(value(root.getPackageName())) || !isFocusedAppWindow(root)
                    || root.getWindowId() < 0 || (cleanupWindow >= 0 && cleanupWindow != root.getWindowId())) return null;
            List<AccessibilityNodeInfo> views = root.findAccessibilityNodeInfosByViewId(LAUNCHER + ":id/recents_view");
            try {
                if (views.size() != 1) return null;
                AccessibilityNodeInfo view = views.get(0);
                if (!view.refresh() || !view.isVisibleToUser() || view.getWindowId() != root.getWindowId()
                        || !LAUNCHER.equals(value(view.getPackageName()))
                        || !(LAUNCHER + ":id/recents_view").equals(view.getViewIdResourceName())) return null;
                cleanupWindow = view.getWindowId();
                return AccessibilityNodeInfo.obtain(view);
            } finally { for (AccessibilityNodeInfo view : views) view.recycle(); }
        } finally { root.recycle(); }
    }

    private static final class CardMatch {
        final String label;
        final Rect bounds, visible;
        final AccessibilityNodeInfo node;

        CardMatch(String label, Rect bounds, AccessibilityNodeInfo node) {
            this.label = label;
            this.bounds = bounds;
            visible = new Rect(bounds);
            this.node = node;
        }
    }

    private CardMatch findRecentsCard(AccessibilityNodeInfo root, Rect screen) {
        List<CardMatch> cards = new ArrayList<>();
        CardMatch best = null;
        try {
            if (!collectCards(root, cards, 0, new int[1])) return null;
            for (CardMatch card : cards) {
                if (card.label == null || !card.visible.intersect(screen)) continue;
                for (CardMatch other : cards) {
                    if (other == card) continue;
                    if (card.label.equals(other.label)) return null;
                    if (!Rect.intersects(card.visible, other.bounds)) continue;
                    // Only a strip outside every other card is safe, regardless of drawing order.
                    if (other.bounds.left > card.visible.left) card.visible.right = other.bounds.left;
                    else card.visible.left = other.bounds.right;
                }
                if (card.visible.width() < 120 || card.visible.height() < 180) continue;
                best = card;
                return best;
            }
            return null;
        } finally {
            for (CardMatch card : cards) if (card != best && card.node != null) card.node.recycle();
        }
    }

    private boolean collectCards(AccessibilityNodeInfo node, List<CardMatch> cards, int depth, int[] visited) {
        if (depth > 18 || ++visited[0] > MAX_SCAN_NODES || !node.refresh() || node.getWindowId() != cleanupWindow) return false;
        if (!node.isVisibleToUser()) return true;
        String desc = SplashRules.normalize(node.getContentDescription());
        if (desc.contains("锁") || (LAUNCHER + ":id/task_view_wrapper").equals(node.getViewIdResourceName())) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            if (bounds.isEmpty()) return false;
            String label = unlockedCard(node);
            cards.add(new CardMatch(label, bounds, label == null ? null : AccessibilityNodeInfo.obtain(node)));
            return true;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) return false;
            try {
                if (!collectCards(child, cards, depth + 1, visited)) return false;
            } finally { child.recycle(); }
        }
        return true;
    }

    private String unlockedCard(AccessibilityNodeInfo node) {
        if (!LAUNCHER.equals(value(node.getPackageName())) || !node.isEnabled() || !node.isVisibleToUser()) return null;
        String desc = SplashRules.normalize(node.getContentDescription());
        for (String target : cleanupLabels) {
            if (target.equals(cleanupSourceLabel) || !(desc.equals(target + ",未加锁") || desc.equals(target + "，未加锁"))) continue;
            List<AccessibilityNodeInfo> titles = node.findAccessibilityNodeInfosByViewId(LAUNCHER + ":id/title");
            try {
                if (titles.isEmpty()) return target;
                if (titles.size() != 1) return null;
                AccessibilityNodeInfo title = titles.get(0);
                return title.refresh() && title.isVisibleToUser() && title.getWindowId() == cleanupWindow
                        && target.equals(SplashRules.normalize(title.getText())) ? target : null;
            } finally { for (AccessibilityNodeInfo title : titles) title.recycle(); }
        }
        return null;
    }

    private boolean dismissRecentsCard(CardMatch match, Rect screen, boolean retry) {
        AccessibilityNodeInfo root = findRecentsRoot();
        if (root == null) return false;
        try {
            Rect bounds = new Rect();
            root.getBoundsInScreen(bounds);
            if (!bounds.equals(screen)) return false;
            CardMatch current = findRecentsCard(root, screen);
            if (current == null) return false;
            try {
                if (!match.label.equals(current.label) || !match.visible.equals(current.visible)
                        || !refreshTarget(match.node, current.node, LAUNCHER, false)
                        || !match.label.equals(unlockedCard(current.node)) || !isFocusedAppWindow(current.node)
                        || SystemClock.uptimeMillis() > cleanupDeadline) return false;
                if (current.node.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS)) {
                    if (!current.node.performAction(AccessibilityNodeInfo.ACTION_DISMISS)) return false;
                    scheduleAfterRecentsSwipe();
                    return true;
                }
                return swipeAwayCard(current, screen, retry);
            } finally { current.node.recycle(); }
        } finally { root.recycle(); }
    }

    private void scheduleAfterRecentsSwipe() {
        if (!cleaningRecents) return;
        handler.removeCallbacks(stepRecentsCleanupTask);
        handler.removeCallbacks(finishRecentsCleanupTask);
        if (cleanupSwipes < MAX_RECENTS_SWIPES && SystemClock.uptimeMillis() + RECENTS_AFTER_SWIPE_MS < cleanupDeadline) {
            handler.postDelayed(stepRecentsCleanupTask, RECENTS_AFTER_SWIPE_MS);
        } else {
            handler.postDelayed(finishRecentsCleanupTask, RECENTS_AFTER_SWIPE_MS);
        }
    }

    private boolean swipeAwayCard(CardMatch match, Rect screen, boolean retry) {
        Rect card = match.bounds;
        float x = match.visible.centerX(), y = match.visible.centerY();
        if (!screen.contains(match.visible) || !card.contains(match.visible) || screen.left != 0 || screen.top != 0) return false;
        Path path = new Path();
        path.moveTo(x, y);
        if (card.height() > screen.height() * 0.45f || card.width() > screen.width() * 0.55f) {
            float end = Math.max(screen.top + 60, card.top - 140);
            if (y - end < 120) return false;
            path.lineTo(x, end);
        } else {
            float end = card.centerX() < screen.centerX() ? screen.left + 20 : screen.right - 20;
            if (Math.abs(x - end) < 100) return false;
            path.lineTo(end, y);
        }
        long duration = retry ? 240 : 220;
        int generation = cleanupGeneration;
        return service.dispatchGesture(
                new GestureDescription.Builder()
                        .addStroke(new GestureDescription.StrokeDescription(path, 0, duration))
                        .build(),
                new AccessibilityService.GestureResultCallback() {
                    @Override public void onCompleted(GestureDescription gestureDescription) {
                        if (generation == cleanupGeneration) scheduleAfterRecentsSwipe();
                    }
                    @Override public void onCancelled(GestureDescription gestureDescription) {
                        if (generation == cleanupGeneration) cancelRecentsCleanup();
                    }
                }, handler);
    }

    private void finishRecentsCleanup() {
        AccessibilityNodeInfo root = cleaningRecents && cleanupEnabled ? findRecentsRoot() : null;
        String source = cleanupSourceApp;
        cancelRecentsCleanup();
        if (root == null) return;
        try {
            if (source != null && isFocusedAppWindow(root) && !bringAppToFront(source) && isFocusedAppWindow(root)) {
                service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
            }
        } finally { root.recycle(); }
    }

    private void cancelRecentsCleanup() {
        cleaningRecents = false;
        cleanupSourceApp = null;
        cleanupSourceLabel = null;
        cleanupLabels.clear();
        cleanupSwipes = 0;
        cleanupAttempts = 0;
        cleanupWindow = -1;
        cleanupOrigin = null;
        cleanupOriginWindow = -1;
        cleanupGeneration++;
        lastSwipedLabel = null;
        lastSwipedRetries = 0;
        handler.removeCallbacks(stepRecentsCleanupTask);
        handler.removeCallbacks(finishRecentsCleanupTask);
    }

    private void fallbackBackIfStillInTarget() {
        if (redirect.returning() && focusedTarget(returningTargetApp, returningWindow)) {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
        }
    }

    private void confirmReturn() {
        if (!redirect.returning()) return;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        boolean returned = false;
        if (root != null) {
            try {
                String current = value(root.getPackageName());
                if (current.equals(redirect.pendingSource()) && isActiveAppWindow(root)) returned = true;
            } finally { root.recycle(); }
        }
        cancelRedirect();
        if (!returned) {
            Toast.makeText(service, "未确认已返回原应用，请使用系统返回键。", Toast.LENGTH_SHORT).show();
        }
    }

    private void cancelRedirect() {
        if (continueReturn != null) handler.removeCallbacks(continueReturn);
        continueReturn = null;
        returningWindow = -1;
        handler.removeCallbacks(bridgeCheck);
        redirect.cancel();
        returningTargetApp = null;
        handler.removeCallbacks(automaticBack);
        handler.removeCallbacks(fallbackBackTask);
        handler.removeCallbacks(checkReturn);
    }

    private static boolean isActiveAppWindow(AccessibilityNodeInfo root) {
        return activeWindowType(root) == AccessibilityWindowInfo.TYPE_APPLICATION;
    }

    private static int activeWindowType(AccessibilityNodeInfo root) {
        AccessibilityWindowInfo window = root.getWindow();
        if (window == null) return -1;
        try { return window.isActive() ? window.getType() : -1; }
        finally { window.recycle(); }
    }

    private static String value(CharSequence text) { return text == null ? "" : text.toString(); }

    private static boolean actionable(AccessibilityNodeInfo node) {
        return node.isVisibleToUser() && node.isEnabled() && node.isClickable()
                && node.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK);
    }

    private static boolean isScrollableContainer(AccessibilityNodeInfo node) {
        String cls = value(node.getClassName());
        return cls.endsWith("RecyclerView") || cls.endsWith("ListView")
                || cls.endsWith("ScrollView") || cls.endsWith("NestedScrollView")
                || cls.endsWith("WebView");
    }

    private static boolean refreshSportsTarget(AccessibilityNodeInfo first, AccessibilityNodeInfo current, boolean allowTick) {
        return refreshTarget(first, current, SplashRules.SPORTS, allowTick);
    }

    private static boolean verifiedOrdinarySkip(Scan first, Scan second, String app) {
        AccessibilityNodeInfo label = second.skipLabel, button = second.button;
        if (label == null || first.skipLabel == null || !refreshTarget(first.skipLabel, label, app, false)
                || !label.isVisibleToUser() || !label.isEnabled() || label.getChildCount() != 0
                || label.getWindowId() != button.getWindowId()) return false;
        Rect area = new Rect(), text = new Rect();
        label.getBoundsInScreen(text);
        if (!label.equals(button) && (label.isClickable() || !Scan.hasCurrentParent(label, button)
                || !refreshTarget(first.button, button, app, false) || button.getChildCount() != 1
                || button.isLongClickable() || button.isCheckable() || button.isScrollable())) return false;
        button.getBoundsInScreen(area);
        return second.screenBounds.contains(area) && area.contains(text);
    }

    private static boolean refreshTarget(AccessibilityNodeInfo first, AccessibilityNodeInfo current,
            String app, boolean allowTick) {
        if (!first.equals(current)) return false;
        Rect original = new Rect(), bounds = new Rect();
        first.getBoundsInScreen(original);
        if (original.isEmpty()) return false;
        String text = value(first.getText()), description = value(first.getContentDescription());
        for (int pass = 0; pass < 2; pass++) {
            if (pass == 1 && !current.refresh()) return false;
            current.getBoundsInScreen(bounds);
            if (first.getWindowId() != current.getWindowId() || !original.equals(bounds)
                    || !app.equals(value(first.getPackageName())) || !app.equals(value(current.getPackageName()))
                    || first.getChildCount() != current.getChildCount()
                    || !value(first.getClassName()).equals(value(current.getClassName()))
                    || !java.util.Objects.equals(first.getViewIdResourceName(), current.getViewIdResourceName())
                    || first.isImportantForAccessibility() != current.isImportantForAccessibility()) return false;
            String nextText = value(current.getText()), nextDescription = value(current.getContentDescription());
            if (!text.equals(nextText) || !description.equals(nextDescription)) {
                if (!allowTick || !SplashRules.countdownTick(first.getViewIdResourceName(), text, description,
                        nextText, nextDescription)) return false;
                allowTick = false;
                text = nextText;
                description = nextDescription;
            }
        }
        return true;
    }

    private static boolean skipContainer(AccessibilityNodeInfo node) {
        return SplashRules.skipContainer(node.getViewIdResourceName(), node.getChildCount(),
                node.getText(), node.getContentDescription());
    }

    private static boolean delegatedSkip(Entry label, Rect screen) {
        if (label.parent == null || label.inScrollable || !label.isSportsResource("tev_countdown")
                || label.node.isClickable() || !label.node.isEnabled()) return false;
        AccessibilityNodeInfo area = label.parent.node;
        return skipContainer(area) && actionable(area) && compact(area, screen)
                && SplashRules.skip(label.node.getText(), label.node.getContentDescription());
    }

    private boolean verifiedSkip(AccessibilityNodeInfo original, AccessibilityNodeInfo button,
            AccessibilityNodeInfo first, AccessibilityNodeInfo current) {
        if (first == null || current == null) return first == current
                && SplashRules.skip(button.getText(), button.getContentDescription());
        if (!SplashRules.isSportsSplash(activeActivity) || !skipContainer(button)
                || !refreshSportsTarget(first, current, true) || current.getWindowId() != button.getWindowId()
                || !current.isEnabled() || current.isClickable() || !current.isVisibleToUser()
                || !SplashRules.skip(current.getText(), current.getContentDescription())
                || !Scan.hasCurrentParent(current, button) || !refreshSportsTarget(original, button, false)
                || !skipContainer(button) || !actionable(button)) return false;
        Rect area = new Rect(), label = new Rect();
        button.getBoundsInScreen(area);
        current.getBoundsInScreen(label);
        return area.contains(label);
    }

    private static boolean compact(AccessibilityNodeInfo node, Rect screen) {
        Rect bounds = new Rect();
        node.getBoundsInScreen(bounds);
        return SplashRules.compactControl(bounds.left, bounds.top, bounds.right, bounds.bottom,
                screen.left, screen.top, screen.right, screen.bottom);
    }

    private static boolean sportsButton(AccessibilityNodeInfo node, int window, boolean splash) {
        return node.getWindowId() == window && SplashRules.SPORTS.equals(value(node.getPackageName()))
                && node.isImportantForAccessibility() && actionable(node)
                && (splash ? SplashRules.sportsCountdown(node.getViewIdResourceName(), node.getText(), node.getContentDescription())
                : SplashRules.sportsClose(node.getViewIdResourceName(), node.getText(), node.getContentDescription()));
    }

    private static final class SportsCandidates {
        static final int SPLASH = 0, OVERLAY = 1, STRIP = 2, CARD = 3, INTERSTITIAL = 4, BANNER = 5, DISLIKE_CONFIRM = 6;
        static final int RESULT_AD = 7;
        final Entry[] matches = new Entry[8];
        final int[] counts = new int[matches.length];
        AccessibilityNodeInfo backPrompt;
        AccessibilityNodeInfo skipLabel;
        Entry interstitialPrompt;
        boolean home;
        boolean resultPage;

        static boolean nativePlacement(int placement) {
            return placement == OVERLAY || placement == STRIP || placement == CARD || placement == BANNER || placement == RESULT_AD;
        }

        Sample presence(int placement, List<Entry> entries) {
            if (counts[placement] > 0) return Sample.PRESENT;
            // A hidden close button alone is not enough to infer that the ad disappeared.
            boolean home = false;
            for (Entry entry : entries) {
                if (entry.isSportsResource("home_sport_ring_title") || entry.isSportsResource("rv_home_navigation")) home = true;
                if (placement == RESULT_AD && (entry.isSportsResource("ad_close_over_area")
                        || entry.isSportsResource("over_ad_close") || entry.isSportsResource("ad_container")
                        || entry.isSportsResource("ad_close_area") || entry.isSportsResource("fl_native"))) return Sample.PRESENT;
                if (placement == BANNER && isHorizontalBanner(entry)) return Sample.PRESENT;
                if (placement == OVERLAY && entry.isSportsResource("animator_area")) return Sample.PRESENT;
                if (placement == CARD && entry.isSportsResource("fl_native")) return Sample.PRESENT;
                if (placement == STRIP && SplashRules.sportsStrip(entry.sportsMarkers)) return Sample.PRESENT;
            }
            return SplashStats.noPlacementFound(home || (resultPage && placement == RESULT_AD));
        }

        int next(SportsAttempts<AccessibilityNodeInfo> attempts) {
            for (int placement = 0; placement < matches.length; placement++) {
                Entry match = matches[placement];
                if (match == null) continue;
                if (counts[placement] == 1 && !attempts.contains(match.node)) return placement;
                if (placement == SPLASH || placement == OVERLAY || placement == INTERSTITIAL) return -1;
            }
            return -1;
        }

        void collect(List<Entry> entries, int window, Rect screen, boolean allowDislikeConfirm, boolean closeBanner) {
            int promptCount = 0;
            Entry prompt = null;
            Entry namedInterstitialClose = null;
            int namedInterstitialCount = 0;
            Entry namedBannerClose = null;
            int namedBannerCount = 0;

            for (Entry entry : entries) {
                if (entry.banner != null) continue;
                if (entry.isSportsResource("home_sport_ring_title") || entry.isSportsResource("rv_home_navigation")) home = true;
                if (SplashRules.isInterstitialAdPrompt(entry.node.getText())
                        || SplashRules.isInterstitialAdPrompt(entry.node.getContentDescription())) {
                    promptCount++;
                    prompt = entry;
                }
                int marker = SplashRules.sportsMarker(entry.node.getViewIdResourceName());
                if (marker == 0) continue;
                for (Entry ancestor = entry.parent; ancestor != null; ancestor = ancestor.parent) {
                    if (isHorizontalBanner(ancestor)) break;
                    if (ancestor.isSportsResource("ad_container")) {
                        ancestor.sportsMarkers |= marker;
                        break;
                    }
                }
            }
            for (Entry entry : entries) {
                if (entry.banner != null) {
                    if (closeBanner && entry != entry.banner && entry.node.getWindowId() == window
                            && actionable(entry.node) && (bannerControl(entry.node, entry.banner.node, screen)
                            || (Build.VERSION.SDK_INT >= 34 && home && imageControl(entry, screen)))) {
                        namedBannerCount++;
                        namedBannerClose = entry;
                    }
                    continue;
                }
                if (!resultPage && allowDislikeConfirm && entry.node.getWindowId() == window && actionable(entry.node)
                        && SplashRules.isDislikeConfirmOption(entry.node.getText(), entry.node.getContentDescription())) {
                    counts[DISLIKE_CONFIRM]++;
                    matches[DISLIKE_CONFIRM] = entry;
                    continue;
                }
                if (resultPage && entry.parent != null && (entry.parent.isSportsResource("ad_close_over_area")
                        || entry.parent.isSportsResource("ad_container") || entry.parent.isSportsResource("ad_close_area"))
                        && entry.node.getWindowId() == window && actionable(entry.node)
                        && SplashRules.resultClose(entry.node.getViewIdResourceName(), entry.node.getText(), entry.node.getContentDescription())
                        && compact(entry.node, screen)) {
                    counts[RESULT_AD]++;
                    matches[RESULT_AD] = entry;
                    continue;
                }
                if (resultPage) continue;
                if (sportsButton(entry.node, window, true) && splashPlacement(entry.parent)
                        && compact(entry.node, screen)) {
                    counts[SPLASH]++;
                    matches[SPLASH] = entry;
                    continue;
                }
                if (entry.node.getWindowId() == window && delegatedSkip(entry, screen)
                        && splashPlacement(entry.parent)) {
                    counts[SPLASH]++;
                    matches[SPLASH] = entry.parent;
                    skipLabel = entry.node;
                    continue;
                }
                if (sportsButton(entry.node, window, false) && compact(entry.node, screen)) {
                    int placement = placementOf(entry.parent);
                    if (placement >= 0) {
                        counts[placement]++;
                        matches[placement] = entry;
                        continue;
                    }
                }
                // 插屏只点明确的关闭按钮。无按钮时仅允许复核唯一的第三方跳转提示。
                if (promptCount == 1 && entry.parent != null && entry.node.getWindowId() == window
                        && actionable(entry.node) && !inNormalSportsChrome(entry)) {
                    if (SplashRules.isGenericAdCloseButton(SplashRules.SPORTS,
                            entry.node.getViewIdResourceName(), entry.node.getText(), entry.node.getContentDescription())
                            && isSmallIcon(entry.node)) {
                        namedInterstitialCount++;
                        if (entry.parent != prompt.parent || entry.parent.parent == null || entry == prompt
                                || prompt.node.getWindowId() != window || inNormalSportsChrome(prompt)
                                || entry.inScrollable || prompt.inScrollable) continue;
                        namedInterstitialClose = entry;
                    }
                }
            }
            if (namedInterstitialCount == 1 && namedInterstitialClose != null) {
                counts[INTERSTITIAL] = 1;
                matches[INTERSTITIAL] = namedInterstitialClose;
                interstitialPrompt = prompt;
            } else if (promptCount == 1 && namedInterstitialCount == 0 && counts[SPLASH] == 0 && counts[OVERLAY] == 0
                    && counts[STRIP] == 0 && counts[CARD] == 0 && counts[DISLIKE_CONFIRM] == 0 && namedBannerCount == 0
                    && prompt.node.getWindowId() == window && !inNormalSportsChrome(prompt) && prompt.banner == null
                    && SplashRules.isBackPrompt(prompt.node.getText(), prompt.node.getContentDescription())) {
                backPrompt = prompt.node;
            }
            if (closeBanner) {
                if (namedBannerCount == 1) {
                    counts[BANNER] = 1;
                    matches[BANNER] = namedBannerClose;
                }
            }
        }

        private static boolean imageControl(Entry entry, Rect screen) {
            AccessibilityNodeInfo node = entry.node;
            if (!entry.banner.isSportsResource("fl_banner_native") || screen.left != 0 || screen.top != 0
                    || !"android.widget.ImageView".contentEquals(value(node.getClassName()))
                    || !value(node.getText()).isEmpty() || !value(node.getContentDescription()).isEmpty()
                    || !value(node.getViewIdResourceName()).isEmpty() || node.getChildCount() != 0) return false;
            Rect r = new Rect(), area = new Rect();
            node.getBoundsInScreen(r);
            entry.banner.node.getBoundsInScreen(area);
            return screen.contains(area) && area.contains(r)
                    && SplashRules.bannerImage(r.width(), r.height(), area.width(), area.height(), area.bottom - r.bottom);
        }

        private static boolean bannerControl(AccessibilityNodeInfo button, AccessibilityNodeInfo banner, Rect screen) {
            Rect control = new Rect(), area = new Rect();
            button.getBoundsInScreen(control);
            banner.getBoundsInScreen(area);
            return screen.contains(control) && area.contains(control) && control.height() <= screen.height() * .15f
                    && SplashRules.bannerClose(button.getViewIdResourceName(), button.getText(), button.getContentDescription(),
                            control.width(), control.height(), area.width(), area.height());
        }

        private static boolean sameBanner(Entry original, Entry current) {
            Entry before = original.banner, banner = current.banner;
            if (before == null || banner == null || !refreshSportsTarget(before.node, banner.node, false)
                    || !banner.node.isVisibleToUser()) return false;
            for (Entry child = current; child != banner; child = child.parent) {
                if (!Scan.hasCurrentParent(child.node, child.parent.node)) return false;
            }
            return true;
        }

        private static boolean isSmallIcon(AccessibilityNodeInfo node) {
            Rect r = new Rect();
            node.getBoundsInScreen(r);
            int w = r.width(), h = r.height();
            return w >= 20 && h >= 20 && w <= 180 && h <= 180;
        }

        private static boolean inNormalSportsChrome(Entry entry) {
            for (Entry a = entry; a != null; a = a.parent) {
                if (isHorizontalBanner(a) || a.isSportsResource("home_sport_ring_title")
                        || a.isSportsResource("rv_home_navigation")) return true;
            }
            return false;
        }

        private static boolean splashPlacement(Entry closeArea) {
            if (closeArea == null || !closeArea.isSportsResource("ad_close_area")) return false;
            Entry ad = closeArea.parent;
            if (ad == null || !ad.isSportsResource("ad_container") || ad.parent == null
                    || !ad.parent.isSportsResource("fl_container") || ad.parent.parent == null
                    || !ad.parent.parent.isSportsResource("cl_root")) return false;
            for (Entry ancestor = ad.parent; ancestor != null; ancestor = ancestor.parent) {
                if (isHorizontalBanner(ancestor) || ancestor.isSportsResource("fl_native")
                        || ancestor.isSportsResource("ad_container")) return false;
            }
            return true;
        }

        private static int placementOf(Entry closeArea) {
            if (closeArea == null || !closeArea.isSportsResource("ad_close_area")) return -1;
            Entry parent = closeArea.parent;
            if (parent == null) return -1;
            boolean animated = parent.isSportsResource("animator_area");
            boolean wrapper = value(parent.node.getViewIdResourceName()).isEmpty();
            Entry container = animated || wrapper ? parent.parent : parent;
            if (container == null || !container.isSportsResource("ad_container")) return -1;
            Entry slot = container.parent;
            boolean video = !animated && !wrapper && slot != null && slot.parent != null
                    && slot.parent.isSportsResource("fl_native") && value(slot.node.getViewIdResourceName()).isEmpty()
                    && SplashRules.videoCard(container.sportsMarkers);
            if (video) slot = slot.parent;
            for (Entry ancestor = slot; ancestor != null; ancestor = ancestor.parent) {
                if (isHorizontalBanner(ancestor) || ancestor.isSportsResource("ad_container")
                        || (ancestor != slot && ancestor.isSportsResource("fl_native"))) return -1;
            }
            if (video) return CARD;
            boolean nativeCard = container.parent != null && container.parent.isSportsResource("fl_native");
            if (animated) return nativeCard ? -1 : OVERLAY;
            if (nativeCard) {
                return !wrapper && SplashRules.sportsCard(container.sportsMarkers) ? CARD : -1;
            }
            return wrapper && SplashRules.sportsStrip(container.sportsMarkers) ? STRIP : -1;
        }

        private static boolean isHorizontalBanner(Entry entry) {
            return entry.banner == entry;
        }
    }

    private static final class Entry {
        final AccessibilityNodeInfo node;
        final Entry parent, banner;
        final boolean splash, topon, inScrollable;
        int logos, sportsMarkers;

        Entry(AccessibilityNodeInfo node, Entry parent, boolean splash, boolean topon, boolean inScrollable, boolean isBanner) {
            this.node = node;
            this.parent = parent;
            this.banner = isBanner ? this : parent == null ? null : parent.banner;
            this.splash = splash;
            this.topon = topon;
            this.inScrollable = inScrollable;
        }

        boolean isSportsResource(String id) {
            return SplashRules.resource(SplashRules.SPORTS, node.getViewIdResourceName(), id);
        }
    }

    private static final class Scan implements AutoCloseable {
        final List<Entry> entries = new ArrayList<>();
        final SportsCandidates sports;
        SplashStats.Counts stats;
        long clickAt;
        SplashStats.Result result = SplashStats.Result.UNVERIFIED;
        final boolean refreshTree;
        final Rect screenBounds = new Rect();
        int visited, count;
        boolean complete = true, splashEvidence, shakeEvidence, adBadgeEvidence;
        Sample failure;
        AccessibilityNodeInfo button, skipLabel;

        Scan(AccessibilityNodeInfo root, String app, String activity, boolean inSplashGrace) {
            this(root, app, activity, inSplashGrace, false, false, false, false);
        }

        Scan(AccessibilityNodeInfo root, String app, String activity, boolean inSplashGrace,
                boolean refreshTree, boolean sportsStructureOnly, boolean allowDislikeConfirm, boolean closeBanner) {
            this.refreshTree = refreshTree;
            this.sports = sportsStructureOnly ? new SportsCandidates() : null;
            root.getBoundsInScreen(screenBounds);
            if (activity != null && !sportsStructureOnly && SplashRules.isSplashActivity(activity)) {
                splashEvidence = true;
            }
            try { visit(root, app, null, 0); }
            catch (RuntimeException error) { close(); throw error; }
            if (activity == null) return; // Control lookup needs only the complete visible tree.
            if (sports != null) {
                sports.resultPage = SplashRules.isRunResult(activity);
                if (complete) sports.collect(entries, root.getWindowId(), screenBounds, allowDislikeConfirm, closeBanner);
                return;
            }
            if (SplashRules.SPORTS.equals(app) && SplashRules.isRunResult(activity)) return;
            boolean screenHasSplashContext = splashEvidence || shakeEvidence || adBadgeEvidence || inSplashGrace;
            for (Entry entry : entries) {
                if (entry.banner != null) continue;
                AccessibilityNodeInfo node = entry.node;
                boolean clickable = actionable(node);
                Entry parent = entry.parent;
                boolean csj = parent != null && parent.splash && parent.logos == 1 && parent.node.getChildCount() <= 12;
                boolean qiyi = parent != null && "android.widget.LinearLayout".contentEquals(value(parent.node.getClassName()))
                        && SplashRules.isSplash(app, parent.node.getViewIdResourceName(), parent.node.getContentDescription());
                CharSequence text = node.getText(), description = node.getContentDescription();
                String id = node.getViewIdResourceName();

                // 1. 强规则（已有 TopOn / CSJ / iQiyi / 显式 splash 容器内的跳过）
                boolean strongMatch = SplashRules.adClose(app, id, text, description,
                        parent != null && parent.splash, parent != null && parent.topon, csj, qiyi);
                if (strongMatch && clickable && (!SplashRules.SPORTS.equals(app) || compact(node, screenBounds))) {
                    recordCandidate(node);
                    if (!SplashRules.SPORTS.equals(app)) skipLabel = node;
                    continue;
                }

                if (SplashRules.SPORTS.equals(app) && SplashRules.isSportsSplash(activity)
                        && delegatedSkip(entry, screenBounds)) {
                    recordCandidate(parent.node);
                    skipLabel = node;
                    continue;
                }

                // 2. 通用开屏跳过按钮识别（覆盖 B站/知乎/网易云/抖音/快手/小红书/番茄/运动世界等真实 SDK）
                if (!entry.inScrollable && SplashRules.skip(text, description)) {
                    boolean hasCountdown = SplashRules.hasCountdown(text, description);
                    boolean skipId = SplashRules.isSkipResourceId(app, id)
                            || (parent != null && SplashRules.isSkipResourceId(app, parent.node.getViewIdResourceName()));
                    if (hasCountdown || skipId || screenHasSplashContext) {
                        AccessibilityNodeInfo target = findCornerClickable(entry, app);
                        if (target != null) {
                            recordCandidate(target);
                            if (!SplashRules.SPORTS.equals(app)) skipLabel = node;
                            continue;
                        }
                    }
                }

                // 3. 爱奇艺关闭父容器兼容
                if (!clickable) {
                    AccessibilityNodeInfo target = iQiyiCloseParent(app, root, parent, text, description);
                    if (target != null) {
                        recordCandidate(target);
                        if (!SplashRules.SPORTS.equals(app)) skipLabel = node;
                    }
                }
            }
        }

        private void recordCandidate(AccessibilityNodeInfo target) {
            if (target == null) return;
            if (!target.equals(button)) {
                count++;
                button = target;
            }
        }

        private AccessibilityNodeInfo findCornerClickable(Entry entry, String app) {
            AccessibilityNodeInfo label = entry.node;
            if (actionable(label)) return isCorner(label) ? label : null;
            if (label.isClickable() || entry.parent == null || SplashRules.SPORTS.equals(app)) return null;
            AccessibilityNodeInfo parent = entry.parent.node;
            if (!actionable(parent) || parent.getChildCount() != 1 || !isCorner(parent)
                    || parent.isLongClickable() || parent.isCheckable() || parent.isScrollable()) return null;
            String id = parent.getViewIdResourceName();
            if (!value(id).isEmpty() && !SplashRules.isSkipResourceId(app, id)) return null;
            return (value(parent.getText()).isEmpty() && value(parent.getContentDescription()).isEmpty())
                    || SplashRules.skip(parent.getText(), parent.getContentDescription()) ? parent : null;
        }


        private boolean isCorner(AccessibilityNodeInfo node) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            return SplashRules.isCornerControl(bounds.left, bounds.top, bounds.right, bounds.bottom,
                    screenBounds.left, screenBounds.top, screenBounds.right, screenBounds.bottom);
        }

        private AccessibilityNodeInfo iQiyiCloseParent(String app, AccessibilityNodeInfo root, Entry parent,
                CharSequence text, CharSequence description) {
            if (!"com.qiyi.video".equals(app) || parent == null || parent.parent == null || !parent.parent.splash
                    || !"android.widget.LinearLayout".equals(value(parent.node.getClassName()))
                    || parent.node.getChildCount() != 1 || !actionable(parent.node)
                    || SplashRules.isSplash(app, parent.node.getViewIdResourceName(), parent.node.getContentDescription())
                    || !SplashRules.adClose(app, null, text, description, true, false, false, true)
                    || !("关闭".equals(value(text)) || "关闭".equals(value(description)))) return null;
            CharSequence label = parent.node.getText(), hint = parent.node.getContentDescription();
            if ((!value(label).isEmpty() || !value(hint).isEmpty())
                    && !SplashRules.adClose(app, null, label, hint, true, false, false, true)) return null;
            Rect area = new Rect(), control = new Rect();
            root.getBoundsInScreen(area);
            parent.node.getBoundsInScreen(control);
            return !control.isEmpty() && control.width() <= area.width() / 3 && control.height() <= area.height() / 5
                    ? parent.node : null;
        }

        boolean hasUniqueAction() { return SplashRules.eligible(button != null, count); }

        void visit(AccessibilityNodeInfo node, String app, Entry parent, int depth) {
            if (++visited > MAX_SCAN_NODES || depth > MAX_SCAN_DEPTH) {
                failure = Sample.SCAN_LIMIT;
                complete = false;
                return;
            }
            if (refreshTree && !node.refresh()) {
                failure = Sample.REFRESH_FAILED;
                complete = false;
                return;
            }
            if (refreshTree && parent != null && !hasCurrentParent(node, parent.node)) {
                failure = Sample.PARENT_CHANGED;
                complete = false;
                return;
            }
            if (!node.isVisibleToUser() || !app.equals(value(node.getPackageName()))) return;
            String id = node.getViewIdResourceName();
            boolean inScroll = (parent != null && parent.inScrollable) || isScrollableContainer(node);
            boolean splash = sports == null && (SplashRules.isSplash(app, id, node.getContentDescription())
                    || (parent != null && parent.splash));
            boolean topon = sports == null && (SplashRules.resource(app, id, "native_ad_container")
                    || (parent != null && parent.topon));
            if (sports == null && parent != null && SplashRules.resource(app, id, "csj_ad_logo")) parent.logos++;
            if (sports == null) {
                splashEvidence |= splash || SplashRules.isSkipResourceId(app, id);
                if (!inScroll) {
                    adBadgeEvidence |= SplashRules.isAdBadge(node.getText(), node.getContentDescription());
                    shakeEvidence |= SplashRules.shake(node.getText()) || SplashRules.shake(node.getContentDescription());
                }
            }
            boolean isBanner = SplashRules.SPORTS.equals(app) && SplashRules.bannerId(id);
            Entry entry = new Entry(node, parent, splash, topon, inScroll, isBanner);
            entries.add(entry);
            for (int i = 0; i < node.getChildCount() && complete; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child == null) { failure = Sample.MISSING_CHILD; complete = false; continue; }
                int before = entries.size();
                try { visit(child, app, entry, depth + 1); }
                finally { if (entries.size() == before) child.recycle(); }
            }
        }

        private static boolean hasCurrentParent(AccessibilityNodeInfo node, AccessibilityNodeInfo expected) {
            AccessibilityNodeInfo actual = node.getParent();
            if (actual == null) return false;
            try { return actual.equals(expected); }
            finally { actual.recycle(); }
        }

        @Override public void close() {
            if (stats != null) stats.record(complete, sports == null ? count : sports.counts[SportsCandidates.SPLASH], result, clickAt);
            for (Entry entry : entries) if (entry.parent != null) entry.node.recycle();
        }
    }
}
