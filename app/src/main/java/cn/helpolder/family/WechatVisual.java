package cn.helpolder.family;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.accessibilityservice.InputMethod;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.SurroundingText;

import java.util.concurrent.ForkJoinPool;
import java.util.function.BooleanSupplier;
import cn.helpolder.family.WechatMatch.Frame;
import cn.helpolder.family.WechatMatch.Step;

/** One explicit shortcut launch. No images or recognized text leave this session. */
final class WechatVisual {
    private final AccessibilityService service;
    private final Handler main = new Handler(android.os.Looper.getMainLooper());
    private final String name;
    private final CallMode mode;
    private final BooleanSupplier canContinue;
    private WechatMatch.Navigation navigation;
    private final AccessibilityService.GestureResultCallback dialCallback;
    private final AccessibilityService.GestureResultCallback navigationCallback = new AccessibilityService.GestureResultCallback() {
        @Override public void onCompleted(GestureDescription completed) {
            if (!stopped && navigation.completed(SystemClock.elapsedRealtime())) inspectDestination();
        }
        @Override public void onCancelled(GestureDescription cancelled) { end(false); }
    };
    private final java.util.function.Consumer<Step> finish;
    private final Rect bounds = new Rect();
    private final long deadline = SystemClock.elapsedRealtime() + 18000;
    private Step stage;
    private String activity;
    private int entryWindow;
    private WechatMatch.ReturnPath returnPath;
    private final WechatMatch.FramePair frames = new WechatMatch.FramePair();
    private WechatMatch.Transition transition;
    private final Runnable transitionTimeout = () -> end(false);
    private int chatWindow = -1, searchWindow = -1;
    private final WxImage.Templates templates = new WxImage.Templates();
    private volatile boolean stopped;

    WechatVisual(AccessibilityService service, String name, CallMode mode, BooleanSupplier canContinue,
                 Runnable dialCancelled, java.util.function.Consumer<Step> finish) {
        this.service = service;
        this.name = name;
        this.mode = mode;
        this.canContinue = canContinue;
        dialCallback = new AccessibilityService.GestureResultCallback() {
            @Override public void onCancelled(GestureDescription cancelled) { dialCancelled.run(); }
        };
        this.finish = finish;
    }

    void start(String page, int window, WechatMatch.ReturnPath path) {
        returnPath = path;
        activity = page;
        entryWindow = window;
        stage = WechatMatch.entry(page);
        main.postDelayed(() -> end(false), 18000);
        main.postDelayed(this::inspect, 700);
    }

    void window(String cls, int window) {
        if ((entryWindow >= 0 && (entryWindow != window || !activity.equals(cls)))
                || frames.interrupted(window, activity.equals(cls))
                || (stage == Step.CHOICE && !cls.startsWith("com.tencent.mm.ui.widget.dialog."))) {
            end(false);
            return;
        }
        if (transition != null) {
            long delay = transition.observe(cls, window, SystemClock.elapsedRealtime());
            if (delay == WechatMatch.Transition.CANCEL) { end(false); return; }
            if (delay > 0) {
                if (navigation == null) {
                    stage = WechatMatch.entry(cls);
                    main.postDelayed(this::inspect, delay);
                } else main.postDelayed(this::pageReady, delay);
            }
        }
        activity = cls;
    }

    void cancel() {
        stopped = true;
        main.removeCallbacksAndMessages(null);
    }

    private void end(boolean sent) {
        if (stopped) return;
        cancel();
        Step failedAt = navigation != null ? navigation.source : stage;
        finish.accept(sent ? Step.DIALING : failedAt);
    }

    private int currentWindow() {
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return -1;
        try {
            if (!"com.tencent.mm".contentEquals(String.valueOf(root.getPackageName()))) return -1;
            AccessibilityWindowInfo w = root.getWindow();
            if (w == null) return -1;
            try {
                if (!w.isActive() || !w.isFocused() || w.getDisplayId() != Display.DEFAULT_DISPLAY
                        || w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) return -1;
                Rect area = new Rect();
                w.getBoundsInScreen(area);
                if (area.left != 0 || area.top != 0 || area.width() < 720
                        || Math.abs(area.height() - area.width() * 2656f / 1220) > 2) return -1;
                if (bounds.isEmpty()) bounds.set(area);
                return bounds.equals(area) ? w.getId() : -1;
            } finally { w.recycle(); }
        } finally { root.recycle(); }
    }

    private boolean expected(int window) {
        if (window < 0) return false;
        switch (stage) {
            case RETURNING: return WechatMatch.entry(activity) == Step.RETURNING;
            case HOME: return WechatMatch.HOME_PAGE.equals(activity);
            case RESUME_SEARCH:
            case SEARCH: return WechatMatch.SEARCH_PAGE.equals(activity);
            case RESULTS: return WechatMatch.SEARCH_PAGE.equals(activity) && window == searchWindow;
            case RESUME_CHAT:
            case CHAT: return WechatMatch.CHAT_PAGE.equals(activity);
            case PANEL: return WechatMatch.CHAT_PAGE.equals(activity) && window == chatWindow;
            case CHOICE: return activity.startsWith("com.tencent.mm.ui.widget.dialog.") && window != chatWindow;
            default: return false;
        }
    }

    private void pageReady() {
        if (!stopped && navigation.pageReady(SystemClock.elapsedRealtime())) inspectDestination();
    }

    private void inspectDestination() {
        main.removeCallbacks(transitionTimeout);
        navigation = null;
        inspect();
    }

    private void inspect() {
        if (stopped || !canContinue.getAsBoolean()) return;
        if (SystemClock.elapsedRealtime() >= deadline) { end(false); return; }
        int window = currentWindow();
        long now = SystemClock.elapsedRealtime();
        if ((entryWindow >= 0 && entryWindow != window) || !expected(window) || now >= deadline
                || (transition != null && !transition.ready(window, now))) {
            end(false);
            return;
        }
        entryWindow = -1;
        if (transition != null) main.removeCallbacks(transitionTimeout);
        transition = null;
        if (stage == Step.RETURNING) {
            InputMethod ime = service.getInputMethod();
            EditorInfo editor = ime == null ? null : ime.getCurrentInputEditorInfo();
            if (editor != null && "com.tencent.mm".equals(editor.packageName) && editor.inputType != 0) {
                end(false);
                return;
            }
            back(window);
            return;
        }
        if (stage == Step.RESUME_SEARCH) {
            if (!WechatMatch.canLeaveSearch(name, searchText())) { end(false); return; }
            back(window);
            return;
        }
        if (stage == Step.SEARCH) {
            if (!input(window)) { end(false); return; }
            searchWindow = window;
            stage = Step.RESULTS;
            main.postDelayed(this::inspect, 1200);
            return;
        }
        if (!frames.request(window, SystemClock.elapsedRealtime())) { end(false); return; }
        Step capturedStage = stage;
        int width = bounds.width(), height = bounds.height();
        service.takeScreenshotOfWindow(window, ForkJoinPool.commonPool(), new AccessibilityService.TakeScreenshotCallback() {
            public void onFailure(int error) { main.post(() -> end(false)); }

            public void onSuccess(AccessibilityService.ScreenshotResult result) {
                Frame match;
                try (HardwareBuffer buffer = result.getHardwareBuffer()) {
                    if (stopped) return;
                    Bitmap frame = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
                    try {
                        match = frame != null && frame.getWidth() == width && frame.getHeight() == height
                                ? classify(capturedStage, new WxImage(frame, templates)) : Frame.MISMATCH;
                    } finally {
                        if (frame != null) frame.recycle();
                    }
                } catch (IllegalArgumentException | IllegalStateException e) {
                    main.post(() -> end(false));
                    return;
                }
                main.post(() -> confirm(capturedStage, window, match));
            }
        });
    }

    private void confirm(Step capturedStage, int window, Frame match) {
        if (stopped || !canContinue.getAsBoolean()) return;
        if (match == Frame.MISMATCH || stage != capturedStage || !expected(window) || currentWindow() != window
                || (stage == Step.RESULTS && frames.repeats(match) && (!queryUnchanged() || currentWindow() != window))) {
            end(false);
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now >= deadline) { end(false); return; }
        switch (frames.confirm(window, now, match)) {
            case REJECT: end(false); break;
            case WAIT: main.postDelayed(this::inspect, WechatMatch.FramePair.DELAY_MS); break;
            case READY:
                if (match.requiresBack()) back(window);
                else if (match == Frame.OTHER_TAB) {
                    if (!returnPath.selectChats()) { end(false); return; }
                    entryWindow = window;
                    tap(152, 2565, Step.HOME);
                } else act(window);
                break;
        }
    }

    private InputMethod.AccessibilityInputConnection searchConnection(boolean forInput) {
        InputMethod ime = service.getInputMethod();
        EditorInfo editor = ime == null ? null : ime.getCurrentInputEditorInfo();
        if (editor == null || !"com.tencent.mm".equals(editor.packageName) || editor.imeOptions != EditorInfo.IME_ACTION_SEARCH
                || editor.inputType != android.text.InputType.TYPE_CLASS_TEXT
                || (forInput && (editor.initialSelStart != 0 || editor.initialSelEnd != 0))) return null;
        return ime.getCurrentInputConnection();
    }

    private CharSequence searchText() {
        InputMethod.AccessibilityInputConnection connection = searchConnection(false);
        if (connection == null) return null;
        // Include one extra character on each side to reject partial matches at either cursor edge.
        int span = name.length() + 1;
        SurroundingText around = connection.getSurroundingText(span, span, 0);
        return around == null ? null : around.getText();
    }

    private boolean queryUnchanged() {
        return WechatMatch.sameQuery(name, searchText(), false);
    }

    private boolean input(int window) {
        InputMethod.AccessibilityInputConnection connection = searchConnection(true);
        if (connection == null) return false;
        SurroundingText around = connection.getSurroundingText(1, 1, 0);
        if (around == null || around.getText().length() != 0 || currentWindow() != window
                || !canContinue.getAsBoolean() || SystemClock.elapsedRealtime() >= deadline) return false;
        connection.commitText(name, 1, null);
        return true;
    }

    private Frame classify(Step capturedStage, WxImage image) {
        boolean match;
        switch (capturedStage) {
            case HOME: return image.home();
            case RESULTS: return image.result(name);
            case RESUME_CHAT:
            case CHAT: return image.chatFrame(capturedStage, name);
            case PANEL: match = image.chat(name) && image.panel(); break;
            case CHOICE: match = image.choices(); break;
            default: return Frame.MISMATCH;
        }
        return match ? Frame.MATCH : Frame.MISMATCH;
    }

    private void act(int window) {
        switch (stage) {
            case HOME: navigate(window, 1013, 223, Step.SEARCH, WechatMatch.SEARCH_PAGE); break;
            case RESULTS: navigate(window, 270, 578, Step.CHAT, WechatMatch.CHAT_PAGE); break;
            case CHAT: chatWindow = window; tap(1147,2519,Step.PANEL); break;
            case PANEL: tap(749,1825,Step.CHOICE); break;
            case CHOICE: tap(640,mode == CallMode.VOICE ? 2320 : 2148,null); break;
            default: end(false);
        }
    }

    private void back(int window) {
        if (currentWindow() != window || !canContinue.getAsBoolean()
                || SystemClock.elapsedRealtime() >= deadline) { end(false); return; }
        if (!returnPath.leave(activity)) { end(false); return; }
        transition = WechatMatch.Transition.back(activity, window, SystemClock.elapsedRealtime());
        if (!service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) { end(false); return; }
        main.postDelayed(transitionTimeout, WechatMatch.Transition.TIMEOUT_MS);
    }

    private void navigate(int window, int x, int y, Step next, String destination) {
        transition = new WechatMatch.Transition(activity, window, destination, SystemClock.elapsedRealtime());
        tap(x, y, next);
    }

    private void tap(int x, int y, Step next) {
        Path path = new Path();
        float scale = bounds.width() / 1220f;
        path.moveTo(x * scale, y * scale);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 60)).build();
        if (!canContinue.getAsBoolean()) return;
        // The final callback must outlive cleanup of this visual session's handler.
        boolean dial = next == null;
        if (SystemClock.elapsedRealtime() >= deadline || !service.dispatchGesture(gesture,
                dial ? dialCallback : navigationCallback, dial ? null : main)) {
            end(false);
            return;
        }
        if (dial) { end(true); return; }
        navigation = new WechatMatch.Navigation(stage, SystemClock.elapsedRealtime());
        stage = next;
        main.postDelayed(transitionTimeout, WechatMatch.Transition.TIMEOUT_MS);
        if (transition == null) main.postDelayed(this::pageReady, 850);
    }
}
