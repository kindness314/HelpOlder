package cn.helpolder.family;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

/** Android 14+. Only the remaining floating strip after BACK in this SDK window. */
final class FloatingAd {
    private static final String VIDEO = "com.baidu.mobads.sdk.api.MobRewardVideoActivity";
    private boolean video;
    private FloatingClose.Observation observation;

    static boolean supports(String activity) {
        return VIDEO.equals(activity) || "com.byazt.cef.Stub_Standard_Portrait_Activity".equals(activity);
    }

    boolean matches(String activity) { return supports(activity) && video == VIDEO.equals(activity); }
    private static final String HINT = "关闭悬浮球可继续浏览应用";
    private static final String TAG = "FloatingAd";
    private final AccessibilityService service;
    private final Handler main, worker;
    private int generation, pending = -1, attempted = -1;
    private SplashStats.Dismissal dismissal;
    private final Runnable report = this::reportDismissal;

    FloatingAd(AccessibilityService service, Handler main, Handler worker) {
        this.service = service;
        this.main = main;
        this.worker = worker;
    }

    void shutdown() {
        cancel();
        main.removeCallbacks(report);
        dismissal = null;
    }

    void observe(String app, int window, CharSequence activity, long eventAt, long now) {
        if (dismissal != null) dismissal.observe(app, window, activity, eventAt, now);
    }

    private void reportDismissal() {
        if (dismissal == null) return;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        try {
            boolean same = root != null && root.getWindowId() == dismissal.window
                    && SplashRules.SPORTS.contentEquals(String.valueOf(root.getPackageName()));
            Log.i(TAG, "afterGesture=" + dismissal.outcome(same));
        } finally {
            if (root != null) root.recycle();
            dismissal = null;
        }
    }

    private void dispatch(GestureDescription gesture) {
        SplashStats.Dismissal attempt = new SplashStats.Dismissal(pending, SystemClock.uptimeMillis());
        attempted = pending;
        cancel();
        main.removeCallbacks(report);
        dismissal = attempt;
        boolean sent = service.dispatchGesture(gesture, new AccessibilityService.GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gesture) {
                if (dismissal == attempt) attempt.completed = true;
            }

            @Override public void onCancelled(GestureDescription gesture) {
                if (dismissal != attempt) return;
                main.removeCallbacks(report);
                dismissal = null;
                Log.i(TAG, "afterGesture=CANCELLED");
            }
        }, main);
        if (sent) main.postDelayed(report, SplashRules.MAX_EVENT_AGE_MS);
        else {
            dismissal = null;
            Log.i(TAG, "afterGesture=REJECTED");
        }
    }

    void cancel() {
        if (pending != -1) {
            generation++;
            pending = -1;
            observation = null;
        }
    }

    void afterBack(int window, String activity) {
        if (window < 0 || pending == window || attempted == window) return;
        video = VIDEO.equals(activity);
        observation = new FloatingClose.Observation(video, SystemClock.elapsedRealtime());
        pending = window;
        int ticket = ++generation;
        main.postDelayed(() -> start(ticket, video ? 5 : 3), 650);
    }

    private void start(int ticket, int remaining) {
        if (ticket != generation) return;
        if (!observation.active(SystemClock.elapsedRealtime())) { cancel(); return; }
        Rect bounds = new Rect();
        Rect hint = locate(bounds);
        if (hint == null) {
            if (remaining > 0) main.postDelayed(() -> start(ticket, remaining - 1), 500);
            else cancel();
            return;
        }
        FloatingClose.Strip strip = video ? FloatingClose.Strip.video(bounds.width(), bounds.height())
                : new FloatingClose.Strip(bounds.width(), bounds.height(), hint.centerX() - bounds.left, hint.centerY() - bounds.top);
        capture(ticket, bounds, hint, strip, null, SystemClock.elapsedRealtime());
    }

    private Rect locate(Rect bounds) {
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return null;
        try {
            if (root.getWindowId() != pending || !SplashRules.SPORTS.contentEquals(String.valueOf(root.getPackageName()))) return null;
            AccessibilityWindowInfo window = root.getWindow();
            if (window == null) return null;
            try {
                if (!window.isActive() || !window.isFocused() || window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION
                        || window.getDisplayId() != Display.DEFAULT_DISPLAY) return null;
                window.getBoundsInScreen(bounds);
            } finally { window.recycle(); }
            if (bounds.width() < 320 || bounds.height() <= bounds.width() || bounds.left != 0) return null;
            if (video) return new Rect(bounds);
            List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(HINT);
            try {
                if (nodes.size() != 1) return null;
                AccessibilityNodeInfo node = nodes.get(0);
                if (!node.refresh() || !node.isVisibleToUser() || node.getWindowId() != pending
                        || !HINT.equals(String.valueOf(node.getText()))) return null;
                Rect hint = new Rect();
                node.getBoundsInScreen(hint);
                return !hint.isEmpty() && bounds.contains(hint) ? hint : null;
            } finally { for (AccessibilityNodeInfo node : nodes) node.recycle(); }
        } finally { root.recycle(); }
    }

    private boolean unchanged(int ticket, Rect bounds, Rect hint) {
        if (ticket != generation) return false;
        Rect current = new Rect();
        return hint.equals(locate(current)) && bounds.equals(current);
    }

    private void restartPair(int ticket, Rect bounds, Rect hint, FloatingClose.Strip strip, int delay) {
        main.postDelayed(() -> {
            if (ticket != generation) return;
            if (!unchanged(ticket, bounds, hint)) { cancel(); return; }
            capture(ticket, bounds, hint, strip, null, SystemClock.elapsedRealtime());
        }, delay);
    }

    private void capture(int ticket, Rect bounds, Rect hint, FloatingClose.Strip strip, FloatingClose first, long started) {
        if (ticket != generation) return;
        if (first != null && !unchanged(ticket, bounds, hint)) { cancel(); return; }
        long requested = SystemClock.elapsedRealtime();
        if (!observation.active(requested) || !FloatingClose.freshFrame(started, requested, requested)
                || (first == null && !observation.reserve(requested))) { cancel(); return; }
        boolean videoFrame = video;
        service.takeScreenshotOfWindow(pending, worker::post, new AccessibilityService.TakeScreenshotCallback() {
            @Override public void onFailure(int error) {
                main.post(() -> {
                    if (ticket != generation) return;
                    if (error == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
                            && observation.retryThrottle()) {
                        restartPair(ticket, bounds, hint, strip, 650);
                    } else {
                        Log.w(TAG, "Window capture unavailable: " + error);
                        cancel();
                    }
                });
            }
            private void discard() {
                main.post(() -> { if (ticket == generation) cancel(); });
            }

            @Override public void onSuccess(AccessibilityService.ScreenshotResult result) {
                try (HardwareBuffer buffer = result.getHardwareBuffer()) {
                    if (!FloatingClose.freshFrame(started, requested, SystemClock.elapsedRealtime())) { discard(); return; }
                    Bitmap frame = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                    if (frame == null) { discard(); return; }
                    try {
                        if (!readStrip(frame, strip)) { discard(); return; }
                    } finally { frame.recycle(); }
                }
                FloatingClose hit = videoFrame ? strip.findVideoClose() : strip.find(null);
                main.post(() -> {
                    if (ticket != generation) return;
                    long now = SystemClock.elapsedRealtime();
                    if (!observation.active(now) || !FloatingClose.freshFrame(started, requested, now)) { cancel(); return; }
                    if (hit == null || (first != null && !first.stableWith(hit))) {
                        restartPair(ticket, bounds, hint, strip, first == null ? 1000 : 500);
                    } else if (first == null) {
                        main.postDelayed(() -> capture(ticket, bounds, hint, strip, hit, started), FloatingClose.VERIFY_DELAY_MS);
                    } else if (unchanged(ticket, bounds, hint)) {
                        Path path = new Path();
                        path.moveTo(bounds.left + hit.x, bounds.top + strip.top + hit.y);
                        GestureDescription gesture = new GestureDescription.Builder()
                                .addStroke(new GestureDescription.StrokeDescription(path, 0, 55)).build();
                        // Refreshing the hint can block on the app process after the previous time check.
                        long sentAt = SystemClock.elapsedRealtime();
                        if (!observation.active(sentAt) || !FloatingClose.freshFrame(started, requested, sentAt)) { cancel(); return; }
                        dispatch(gesture);
                    } else cancel();
                });
            }
        });
    }

    static boolean readStrip(Bitmap frame, FloatingClose.Strip strip) {
        if (!strip.accepts(frame.getWidth(), frame.getHeight())) return false;
        Bitmap crop = Bitmap.createBitmap(frame, strip.left, strip.top, strip.width, strip.height);
        try {
            Bitmap software = crop.copy(Bitmap.Config.ARGB_8888, false);
            if (software == null) return false;
            try {
                software.getPixels(strip.pixels(), 0, strip.width, 0, 0, strip.width, strip.height);
            } finally { software.recycle(); }
        } finally { crop.recycle(); }
        return true;
    }

}
