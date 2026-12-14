package cn.helpolder.family;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

public final class AssistService extends AccessibilityService {
    private static final String GUARD_CHANNEL = "family_guard";
    private static final int GUARD_NOTIFICATION_ID = 21;
    private static AssistService active;
    private static final Set<Runnable> connectionListeners = new HashSet<>();
    private WechatCall wechat;
    private XiaomiSetup setup;

    static XiaomiSetup beginSetup(Boolean[] grants, boolean guideUser) {
        if (active == null || RemoteAssistService.active != null) return null;
        if (active.setup != null) active.setup.cancel();
        active.setup = new XiaomiSetup(active, grants, guideUser);
        return active.setup;
    }
    private SoundAssist sound;
    private SplashAds ads;
    private SharedPreferences settings;
    private boolean foregroundGuard;
    private View guardAnchor;
    private final Handler guardHandler = new Handler(Looper.getMainLooper());
    private final GuardRetry guardRetry = new GuardRetry();
    private final Runnable retryGuard = this::retryForegroundGuard;
    private final View.OnAttachStateChangeListener anchorListener = new View.OnAttachStateChangeListener() {
        @Override public void onViewAttachedToWindow(View view) {
            if (active == AssistService.this && guardAnchor == view) guardRetry.attached(SystemClock.elapsedRealtime());
        }

        @Override public void onViewDetachedFromWindow(View view) {
            if (active != AssistService.this || guardAnchor != view) return;
            guardAnchor = null;
            guardRetry.detached(SystemClock.elapsedRealtime());
            scheduleGuardRetry();
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener adSettings = (prefs, key) -> {
        if ("ads".equals(key) || AdReturnMode.LEGACY_PROMPT_KEY.equals(key) || AdReturnMode.AUTO_KEY.equals(key)
                || "ad_cleanup_recent".equals(key) || "ad_close_banner".equals(key)) {
            configureAds();
        }
    };

    @Override protected void onServiceConnected() {
        release();
        settings = getSharedPreferences("settings", MODE_PRIVATE);
        ads = new SplashAds(this);
        settings.registerOnSharedPreferenceChangeListener(adSettings);
        configureAds();
        sound = new SoundAssist(this);
        wechat = new WechatCall(this, sound::setWechatCall);
        active = this;
        updateForegroundGuard();
        connectionChanged();
    }

    static boolean isConnected() { return active != null; }

    static boolean isGuardRunning() { return active != null && active.foregroundGuard; }

    static boolean isEnabled(android.content.Context context) {
        String enabled = android.provider.Settings.Secure.getString(context.getContentResolver(),
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (enabled == null) return false;
        android.content.ComponentName self = new android.content.ComponentName(context, AssistService.class);
        for (String name : enabled.split(":")) {
            if (self.equals(android.content.ComponentName.unflattenFromString(name))) return true;
        }
        return false;
    }

    static void addConnectionListener(Runnable listener) { connectionListeners.add(listener); }

    static void removeConnectionListener(Runnable listener) { connectionListeners.remove(listener); }

    private static void connectionChanged() {
        for (Runnable listener : new ArrayList<>(connectionListeners)) listener.run();
    }

    static void refreshAssistance() {
        if (active == null) return;
        active.updateForegroundGuard();
        active.sound.refresh();
    }

    static boolean prepareWechat(FamilyContact contact) {
        if (active == null || !active.wechat.prepare(contact)) return false;
        if (!active.foregroundGuard || active.guardAnchor == null) active.updateForegroundGuard();
        return true;
    }

    static void cancelWechat() {
        if (active != null) active.wechat.stop();
    }

    static boolean remoteGesture(float[] coordinates, int duration) {
        AssistService service = active;
        if (service == null) return false;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return false;
        try {
            if (!RemoteWindow.canControl(root.getPackageName(), service.getPackageName())) return false;
            AccessibilityWindowInfo window = root.getWindow();
            if (window == null) return false;
            try {
                android.graphics.Rect bounds = new android.graphics.Rect();
                window.getBoundsInScreen(bounds);
                if (!window.isActive() || !window.isFocused() || window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION
                        || !bounds.contains((int) coordinates[0], (int) coordinates[1])
                        || !bounds.contains((int) coordinates[2], (int) coordinates[3])) return false;
                Path path = new Path();
                path.moveTo(coordinates[0], coordinates[1]);
                if (coordinates[0] != coordinates[2] || coordinates[1] != coordinates[3]) path.lineTo(coordinates[2], coordinates[3]);
                return service.dispatchGesture(new GestureDescription.Builder().addStroke(
                        new GestureDescription.StrokeDescription(path, 0, duration)).build(), null, null);
            } finally { window.recycle(); }
        } finally { root.recycle(); }
    }

    private void configureAds() {
        AdReturnMode mode = AdReturnMode.fromPreferences(settings.getBoolean(AdReturnMode.LEGACY_PROMPT_KEY, false),
                settings.getBoolean(AdReturnMode.AUTO_KEY, false));
        ads.configure(settings.getBoolean("ads", false), mode.automaticEnabled(),
                settings.getBoolean("ad_cleanup_recent", true),
                settings.getBoolean("ad_close_banner", false));
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (active != this || event == null) return;
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && RemoteAssistService.active != null) {
            RemoteAssistService.active.screenChanged();
        }
        wechat.event(event);
        ads.event(event);
    }

    @Override public void onInterrupt() {
        if (setup != null) { setup.cancel(); setup = null; }
        if (RemoteAssistService.active != null) RemoteAssistService.active.setControl(false);
        if (wechat != null) wechat.stop();
        if (sound != null) sound.setWechatCall(false);
        if (ads != null) ads.reset();
    }

    private void retryForegroundGuard() {
        if (active != this || !guardRetry.beginRetry()) return;
        boolean wasForeground = foregroundGuard;
        updateForegroundGuard();
        if (!wasForeground && foregroundGuard) connectionChanged();
    }

    private void updateForegroundGuard() {
        if (!foregroundGuard) {
            try {
                NotificationManager manager = getSystemService(NotificationManager.class);
                if (manager != null) {
                    NotificationChannel channel = new NotificationChannel(
                            GUARD_CHANNEL, "家人助手守护", NotificationManager.IMPORTANCE_LOW);
                    channel.setShowBadge(false);
                    manager.createNotificationChannel(channel);
                }
                PendingIntent open = PendingIntent.getActivity(this, 21,
                        new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
                Notification notice = new Notification.Builder(this, GUARD_CHANNEL)
                        .setSmallIcon(android.R.drawable.ic_menu_compass)
                        .setContentTitle("家人助手守护运行中")
                        .setContentText("无障碍服务已连接，点此查看微信拨号、广告防护和声音辅助设置")
                        .setContentIntent(open)
                        .setOngoing(true)
                        .setVisibility(Notification.VISIBILITY_PUBLIC)
                        .build();
                if (Build.VERSION.SDK_INT >= 34) {
                    startForeground(GUARD_NOTIFICATION_ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
                } else {
                    startForeground(GUARD_NOTIFICATION_ID, notice);
                }
                foregroundGuard = true;
            } catch (RuntimeException e) {
                Log.w("AssistService", "Foreground guard unavailable", e);
            }
        }
        attachGuardAnchor();
        scheduleGuardRetry();
    }

    private void scheduleGuardRetry() {
        int delay = guardRetry.update(foregroundGuard, guardAnchor != null);
        if (delay > 0) guardHandler.postDelayed(retryGuard, delay);
        else if (foregroundGuard && guardAnchor != null) guardHandler.removeCallbacks(retryGuard);
    }

    private void attachGuardAnchor() {
        if (guardAnchor != null) return;
        try {
            WindowManager wm = getSystemService(WindowManager.class);
            if (wm == null) return;
            View anchor = new View(this);
            anchor.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    1, 1,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            anchor.addOnAttachStateChangeListener(anchorListener);
            guardAnchor = anchor;
            wm.addView(anchor, lp);
        } catch (RuntimeException e) {
            guardAnchor = null;
            Log.w("AssistService", "Guard anchor unavailable", e);
        }
    }

    private void detachGuardAnchor() {
        if (guardAnchor == null) return;
        guardAnchor.removeOnAttachStateChangeListener(anchorListener);
        try {
            WindowManager wm = getSystemService(WindowManager.class);
            if (wm != null) wm.removeViewImmediate(guardAnchor);
        } catch (RuntimeException ignored) { }
        guardAnchor = null;
    }

    private void release() {
        guardHandler.removeCallbacks(retryGuard);
        guardRetry.reset();
        boolean disconnected = active == this;
        if (disconnected) active = null;
        detachGuardAnchor();
        if (foregroundGuard) {
            try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (RuntimeException ignored) { }
            foregroundGuard = false;
        }
        if (settings != null) settings.unregisterOnSharedPreferenceChangeListener(adSettings);
        onInterrupt();
        if (ads != null) ads.shutdown();
        if (sound != null) sound.close();
        sound = null;
        wechat = null;
        ads = null;
        settings = null;
        if (disconnected) connectionChanged();
    }

    @Override public boolean onUnbind(Intent intent) {
        release();
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        release();
        super.onDestroy();
    }
}
