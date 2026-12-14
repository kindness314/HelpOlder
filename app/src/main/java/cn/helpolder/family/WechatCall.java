package cn.helpolder.family;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import cn.helpolder.family.WechatMatch.Step;

/** Main-thread, one-shot workflow started by an explicit family shortcut. */
public final class WechatCall {
    private static final String WX = "com.tencent.mm";
    private final AccessibilityService service;
    private final AudioManager audio;
    private Runnable removeAudioWatch;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::inspect;
    private Step step = Step.IDLE;
    private String remark, activity = "";
    private CallMode mode;
    private int chatWindow, callWindow, activityWindow = -1;
    private long deadline;
    private WechatMatch.ReturnPath returnPath;
    private final WechatMatch.StableResult<Rect> result = new WechatMatch.StableResult<>();
    private final WechatVoip voip = new WechatVoip();
    private long nextBackAt;
    private boolean passiveVoipActive, unreadableHome;
    private WechatVisual visual;
    private WechatPending pending;
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (pending != null && Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) stop();
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener contactListener = this::contactChanged;
    private long hangUpRetryAt, unconfirmedSince;
    private Button overlay;

    private final java.util.function.Consumer<Boolean> callChanged;

    public WechatCall(AccessibilityService service, java.util.function.Consumer<Boolean> callChanged) {
        this.service = service;
        audio = service.getSystemService(AudioManager.class);
        this.callChanged = callChanged;
    }

    static boolean screenReady(Context context) {
        return WechatPending.screenReady(context.getSystemService(PowerManager.class).isInteractive(),
                context.getSystemService(KeyguardManager.class).isKeyguardLocked());
    }

    private boolean canContinueDial() {
        if (pending == null) return false;
        if (screenReady(service) && !WechatAudio.busy(audio.getMode())) return true;
        stop();
        return false;
    }

    boolean prepare(FamilyContact contact) {
        if (!contact.mode.wechat() || step != Step.IDLE || passiveVoipActive
                || contact.target == null || contact.target.trim().isEmpty()) return false;
        mode = contact.mode;
        remark = contact.target.trim();
        pending = new WechatPending(contact.key.token, contact.target, mode);
        service.registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            WechatPending launch = pending;
            removeAudioWatch = WechatAudio.Watch.register(audio, service.getMainExecutor(), () -> {
                // Ignore callbacks already queued when this launch ended.
                if (pending == launch) stop();
            });
        }
        FamilyContact.store(service).registerOnSharedPreferenceChangeListener(contactListener);
        advance(Step.HOME);
        returnPath = new WechatMatch.ReturnPath();
        nextBackAt = SystemClock.uptimeMillis() + 1500;
        schedule(300);
        return true;
    }

    private void contactChanged(SharedPreferences prefs, String key) {
        if (pending == null || !pending.affectedBy(key)) return;
        FamilyContact current = FamilyContact.load(service, pending.id);
        if (pending.changed(current == null ? null : current.target, current == null ? null : current.mode)) {
            stop();
            Toast.makeText(service, "家人信息已变更，请重新点击头像。", Toast.LENGTH_LONG).show();
        }
    }

    private void clearPending() {
        if (pending == null) return;
        if (removeAudioWatch != null) {
            removeAudioWatch.run();
            removeAudioWatch = null;
        }
        service.unregisterReceiver(screenOff);
        FamilyContact.store(service).unregisterOnSharedPreferenceChangeListener(contactListener);
        pending = null;
    }

    private static boolean otherAppFocused(AccessibilityNodeInfo root) {
        if (WX.equals(safe(root.getPackageName()))) return false;
        AccessibilityWindowInfo window = root.getWindow();
        if (window == null) return false;
        try {
            return window.getType() == AccessibilityWindowInfo.TYPE_APPLICATION
                    && window.isActive() && window.isFocused();
        } finally { window.recycle(); }
    }

    public void event(AccessibilityEvent event) {
        if (event == null) return;
        int type = event.getEventType();
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            String pkg = safe(event.getPackageName());
            String cls = safe(event.getClassName());
            if (WX.equals(pkg)) {
                if (!SplashRedirect.isTransientClass(cls)) {
                    boolean call = WechatVoip.isCallWindow(cls);
                    if (pending != null) {
                        if (call) clearAutomation();
                        else pending.enterWechat();
                    }
                    activity = cls;
                    activityWindow = event.getWindowId();
                    if (visual != null) visual.window(cls, event.getWindowId());
                    if (step == Step.DIALING) voip.window(cls, SystemClock.elapsedRealtime());
                    updatePassiveVoip(call);
                }
            } else if (!pkg.isEmpty()) {
                // Keyboard events alone do not imply that the user left WeChat.
                boolean checkAudio = passiveVoipActive && !service.getPackageName().equals(pkg);
                if (pending != null || checkAudio) {
                    AccessibilityNodeInfo root = service.getRootInActiveWindow();
                    if (root != null) {
                        try {
                            boolean other = otherAppFocused(root);
                            if (pending != null && pending.interrupted(other)) { stop(); return; }
                            if (checkAudio && other) updatePassiveVoip(false);
                        } finally { root.recycle(); }
                    }
                }
            }
        }
    }

    private void updatePassiveVoip(boolean active) {
        if (step == Step.CALL) return;
        if (passiveVoipActive != active) {
            passiveVoipActive = active;
            callChanged.accept(active);
        }
    }

    public void stop() {
        if (step == Step.CALL || passiveVoipActive) {
            passiveVoipActive = false;
            callChanged.accept(false);
        }
        clearAutomation();
    }

    // A call can outlive the shortcut workflow. Keep passive audio tracking until WeChat leaves VoIP.
    private void clearAutomation() {
        clearPending();
        handler.removeCallbacks(tick);
        if (visual != null) { visual.cancel(); visual = null; }
        hideOverlay();
        voip.reset();
        step = Step.IDLE;
        remark = null;
        mode = null;
        activity = "";
        activityWindow = -1;
        result.clear();
        returnPath = null;
        unreadableHome = false;
        hangUpRetryAt = unconfirmedSince = 0;
    }

    private void advance(Step next) {
        if (next == Step.DIALING) clearPending();
        step = next;
        result.clear();
        deadline = SystemClock.elapsedRealtime() + 10000;
    }

    private void schedule(long delay) { handler.postDelayed(tick, delay); }

    private void inspect() {
        if (step == Step.IDLE || (pending != null && !canContinueDial())) return;
        long now = SystemClock.elapsedRealtime();
        if (step != Step.CALL && now >= deadline) {
            if (step == Step.DIALING && voip.observed()) clearAutomation();
            else fail();
            return;
        }
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) {
            if (step == Step.DIALING && voip.releaseUnreadable(now)) { clearAutomation(); return; }
            result.clear();
            if (step == Step.CALL) awaitingCallConfirmation();
            if (step != Step.IDLE) schedule(step == Step.CALL ? 450 : 250);
            return;
        }
        if (!WX.equals(safe(root.getPackageName()))) {
            boolean waitForWechat;
            try {
                boolean other = otherAppFocused(root);
                waitForWechat = (pending != null && !pending.interrupted(other))
                        || (step == Step.DIALING && voip.observed() && !other);
            } finally { root.recycle(); }
            result.clear();
            if (waitForWechat && step == Step.DIALING && voip.releaseUnreadable(now)) clearAutomation();
            else if (waitForWechat) schedule(250);
            else if (step == Step.CALL || (step == Step.DIALING && voip.observed())) stop();
            else {
                stop();
                Toast.makeText(service, "已离开微信，助手已停止操作。", Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (pending != null) pending.enterWechat();
        try (Screen s = new Screen(root)) {
            if (step == Step.HOME) unreadableHome = !s.complete;
            if (step == Step.HOME && s.nodes.size() == 1 && s.root.bounds.isEmpty()
                    && android.os.Build.VERSION.SDK_INT >= 34 && WechatMatch.entry(activity) != null
                    && activityWindow >= 0 && activityWindow == root.getWindowId()
                    && remark.matches("[\\p{IsHan}]{2,8}")) {
                int launch = voip.generation();
                visual = new WechatVisual(service, remark, mode, this::canContinueDial, () -> {
                    if (step == Step.DIALING && voip.canCancelDial(launch)) fail();
                }, outcome -> {
                    visual = null;
                    if (outcome != Step.DIALING) { fail(outcome); return; }
                    advance(Step.DIALING);
                    schedule(300);
                });
                visual.start(activity, activityWindow, returnPath);
                return;
            }
            if (s.complete) process(s);
            else {
                if (step == Step.DIALING && voip.releaseUnreadable(now)) { clearAutomation(); return; }
                result.clear();
                if (step == Step.CALL) awaitingCallConfirmation();
            }
        } catch (RuntimeException e) { fail(); }
        if (step != Step.IDLE) schedule(step == Step.CALL ? 450 : 250);
    }

    private void process(Screen s) {
        Node n;
        switch (step) {
            case HOME:
                // Only selectContact may enter CHAT. A pre-existing title can belong to a namesake.
                if (s.bottomControl("通讯录") != null && s.bottomControl("发现") != null
                        && s.bottomControl("我") != null) {
                    Node searchBtn = s.topControl("搜索", "搜索按钮");
                    if (searchBtn != null) click(searchBtn, Step.SEARCH);
                    else if (SystemClock.uptimeMillis() >= nextBackAt) {
                        Node chats = s.bottomControl("微信");
                        if (chats != null && chats.refreshAtPosition() && returnPath.selectChats()) click(chats, Step.HOME);
                    }
                } else if (SystemClock.uptimeMillis() >= nextBackAt && activityWindow == s.root.info.getWindowId()) {
                    if (WechatMatch.entry(activity) == Step.RESUME_SEARCH) {
                        Node query = s.editor();
                        if (query == null || !query.refreshAtPosition()
                                || !(query.hasQuery(remark) || WechatMatch.emptyQuery(query.info.getText(), query.info.isShowingHintText()))) return;
                    } else if (s.editing()) return;
                    if (!returnPath.leave(activity)) return;
                    nextBackAt = SystemClock.uptimeMillis() + 1000;
                    Node chatInfo = s.chatInfo();
                    Node back = chatInfo != null ? s.chatBack(chatInfo) : s.topControl("返回");
                    if (!canContinueDial()) return;
                    if (back == null || !back.click()) {
                        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK);
                    }
                }
                break;
            case SEARCH:
                n = s.editor();
                if (n == null || !n.refreshAtPosition() || !n.info.isEditable() || n.info.isPassword()) break;
                if (!canContinueDial()) return;
                if (SystemClock.elapsedRealtime() >= deadline) { fail(); break; }
                if (n.hasQuery(remark)) { advance(Step.RESULTS); break; }
                if (!WechatMatch.emptyQuery(n.info.getText(), n.info.isShowingHintText())) { fail(); break; }
                Bundle args = new Bundle();
                args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, remark);
                if (n.info.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) advance(Step.RESULTS);
                else fail();
                break;
            case RESULTS:
                selectContact(s);
                break;
            case CHAT:
                if (!s.chat(remark)) break;
                chatWindow = s.root.info.getWindowId();
                click(s.bottomControl("更多功能按钮", "更多功能"), Step.PANEL);
                break;
            case PANEL:
            case CHOICE:
                Node option = callOption(s, false);
                if (option == null) break;
                boolean menu = step == Step.PANEL && CallMode.menuLabel(
                        safe(option.info.getText()), safe(option.info.getContentDescription()));
                clickCallOption(s, option, menu);
                break;
            case DIALING:
                if (callControl(s) != null) {
                    callWindow = s.root.info.getWindowId();
                    advance(Step.CALL);
                    passiveVoipActive = false;
                    callChanged.accept(true);
                    showOverlay();
                }
                break;
            case CALL:
                if (s.root.info.getWindowId() != callWindow) stop();
                else if (callControl(s) != null) {
                    unconfirmedSince = 0;
                    if (hangUpRetryAt != 0 && SystemClock.uptimeMillis() >= hangUpRetryAt) {
                        hangUpRetryAt = 0;
                        hangUpFeedback();
                    }
                } else awaitingCallConfirmation();
                break;
            default: break;
        }
    }

    private void selectContact(Screen first) {
        Node editor = first.editor();
        Node row = editor != null && editor.hasQuery(remark) ? first.contact(remark) : null;
        Node target = row == null ? null : row.clickTarget();
        if (target == null) { result.clear(); return; }
        result.position(row.bounds, target.bounds);
        if (!result.ready(row.info.getWindowId(), first.contactTexts, SystemClock.elapsedRealtime())) return;
        result.clear();
        if (android.os.Build.VERSION.SDK_INT >= 33) service.clearCachedSubtree(first.root.info);
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return;
        try (Screen current = new Screen(root)) {
            if (!current.complete || !WX.equals(safe(root.getPackageName()))
                    || root.getWindowId() != first.root.info.getWindowId()) return;
            Node query = current.editor();
            if (query == null || !editor.samePosition(query) || !query.hasQuery(remark)) return;
            Node next = current.contact(remark);
            if (next == null || !row.samePosition(next) || !first.contactTexts.equals(current.contactTexts)) return;
            Node button = next.clickTarget();
            if (button == null || !target.samePosition(button) || !next.refreshAtPosition()
                    || !remark.equals(safe(next.info.getText()).trim()) || (button != next && !button.refreshAtPosition())
                    || next.clickTarget() != button || !query.refreshAtPosition() || !query.hasQuery(remark)
                    || SystemClock.elapsedRealtime() >= deadline) return;
            click(next, Step.CHAT);
        }
    }

    private Node callOption(Screen s, boolean refreshTitle) {
        boolean sameWindow = s.root.info.getWindowId() == chatWindow;
        if (step == Step.PANEL) {
            if (!sameWindow || !s.chat(remark, refreshTitle)
                    || (s.bottomControl("拍摄") == null && s.bottomControl("相册") == null)) return null;
            return mode == CallMode.VIDEO ? s.bottomControl("视频通话", "音视频通话", "视频或语音通话")
                    : s.bottomControl("语音通话", "音频通话", "音视频通话", "视频或语音通话");
        }
        if (!(sameWindow ? s.chat(remark, refreshTitle) : underlyingChat(refreshTitle)) || s.unique("取消") == null) return null;
        Node video = sameWindow ? s.bottomControl("视频通话") : s.unique("视频通话");
        Node voice = sameWindow ? s.bottomControl("语音通话", "音频通话") : s.unique("语音通话", "音频通话");
        if (voice == null || video == null || voice == video) return null;
        return mode == CallMode.VIDEO ? video : voice;
    }

    private void clickCallOption(Screen first, Node label, boolean menu) {
        // Keep the initial action fixed even if WeChat reuses the node during a refresh.
        Node target = first.callTarget(label, mode, menu);
        if (target == null) return;
        if (android.os.Build.VERSION.SDK_INT >= 33) service.clearCachedSubtree(first.root.info);
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) return;
        try (Screen current = new Screen(root)) {
            if (!current.complete || root.getWindowId() != first.root.info.getWindowId()
                    || !WX.equals(safe(root.getPackageName()))) return;
            Node next = callOption(current, true);
            if (next == null || !label.samePosition(next)) return;
            Node button = current.callTarget(next, mode, menu);
            if (button == null || !target.samePosition(button)) return;
            if (!next.refreshAtPosition() || (button != next && !button.refreshAtPosition())
                    || current.callTarget(next, mode, menu) != button || !canContinueDial()
                    || SystemClock.elapsedRealtime() >= deadline) return;
            if (button.info.performAction(AccessibilityNodeInfo.ACTION_CLICK)) advance(menu ? Step.CHOICE : Step.DIALING);
            else fail();
        }
    }

    private void awaitingCallConfirmation() {
        long now = SystemClock.uptimeMillis();
        if (unconfirmedSince == 0) unconfirmedSince = now;
        else if (now - unconfirmedSince >= 850) stop();
    }

    private boolean underlyingChat(boolean refreshTitle) {
        List<android.view.accessibility.AccessibilityWindowInfo> windows = service.getWindows();
        try {
            for (android.view.accessibility.AccessibilityWindowInfo window : windows) {
                if (window.getId() != chatWindow) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) return false;
                try (Screen chat = new Screen(root)) {
                    return WX.equals(safe(root.getPackageName())) && chat.complete && chat.chat(remark, refreshTitle);
                }
            }
            return false;
        } finally {
            for (android.view.accessibility.AccessibilityWindowInfo window : windows) window.recycle();
        }
    }

    private Node callControl(Screen s) {
        if (!WechatVoip.isCallWindow(activity) || (remark != null && s.unique(remark) == null)) return null;
        boolean waiting = s.unique("正在等待对方接受邀请") != null || s.unique("等待对方接听") != null
                || s.unique("正在等待对方接受邀请…") != null || s.unique("正在等待对方接受邀请...") != null;
        boolean audio = s.unique("免提") != null || s.unique("扬声器") != null;
        if (!waiting && !(audio && s.hasTimer())) return null;
        return waiting ? s.bottomControl("挂断", "挂断通话", "取消") : s.bottomControl("挂断", "挂断通话");
    }

    private void click(Node n, Step next) {
        if (n == null || !canContinueDial()) return;
        if (n.click()) advance(next); else fail();
    }

    private void fail() { fail(step); }

    private void fail(Step failedAt) {
        String message = failedAt.failure(mode, unreadableHome);
        stop();
        Toast.makeText(service, message, Toast.LENGTH_LONG).show();
    }

    private WindowManager windows() { return service.getSystemService(WindowManager.class); }

    private void showOverlay() {
        Button button = new Button(service);
        button.setText("挂断" + mode.action);
        button.setAllCaps(false);
        button.setTextSize(24);
        button.setTextColor(Color.WHITE);
        button.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        int padH = UiStyle.dp(service, 28), padV = UiStyle.dp(service, 14);
        button.setPadding(padH, padV, padH, padV);
        button.setBackground(UiStyle.roundRect(service, UiStyle.RED, 22, Color.TRANSPARENT, 0));
        button.setOnClickListener(v -> hangUp());
        int height = UiStyle.dp(service, 72);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
                height, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
        p.y = UiStyle.dp(service, 48);
        windows().addView(button, p);
        overlay = button;
    }

    private void hideOverlay() {
        if (overlay != null) {
            windows().removeViewImmediate(overlay);
            overlay = null;
        }
    }

    private void hangUp() {
        if (step != Step.CALL || SystemClock.uptimeMillis() < hangUpRetryAt) return;
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root != null) {
            try (Screen s = new Screen(root)) {
                if (s.complete && WX.equals(safe(root.getPackageName())) && root.getWindowId() == callWindow) {
                    Node control = callControl(s);
                    if (control != null && control.click()) {
                        hangUpRetryAt = SystemClock.uptimeMillis() + 1500;
                        return;
                    }
                }
            } catch (IllegalStateException staleNode) {
                android.util.Log.w("WechatCall", "WeChat call screen changed during hang-up", staleNode);
            }
        }
        hangUpFeedback();
    }

    private void hangUpFeedback() {
        Toast.makeText(service, "暂时无法挂断。请再点一次，或使用微信通话页面的挂断按钮。", Toast.LENGTH_LONG).show();
    }

    private static String safe(CharSequence value) { return value == null ? "" : value.toString(); }

    private static final class Node {
        final AccessibilityNodeInfo info;
        final Node parent;
        final Rect bounds = new Rect();
        final List<Node> children = new ArrayList<>();
        Node(AccessibilityNodeInfo info, Node parent) {
            this.info = info;
            this.parent = parent;
            info.getBoundsInScreen(bounds);
        }
        boolean matches(String value) {
            return value.equals(safe(info.getText())) || value.equals(safe(info.getContentDescription()));
        }
        Node clickTarget() {
            for (Node n = this; n != null && !n.list(); n = n.parent) {
                if (n.info.isClickable()) return n.info.isEnabled() && n.info.isVisibleToUser() ? n : null;
            }
            return null;
        }
        boolean click() {
            Node target = clickTarget();
            return target != null && target.info.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        boolean hasQuery(String name) {
            return info.isEditable() && !info.isPassword()
                    && WechatMatch.sameQuery(name, info.getText(), info.isShowingHintText());
        }
        boolean samePosition(Node other) {
            return info.equals(other.info) && !bounds.isEmpty() && bounds.equals(other.bounds);
        }
        boolean refreshAtPosition() {
            if (!info.refresh() || !info.isVisibleToUser() || !info.isEnabled()
                    || !WX.equals(safe(info.getPackageName()))) return false;
            Rect current = new Rect();
            info.getBoundsInScreen(current);
            return bounds.equals(current);
        }
        boolean list() {
            String name = safe(info.getClassName());
            return name.endsWith("ListView") || name.endsWith("RecyclerView");
        }
        boolean contains(Node n) {
            for (; n != null; n = n.parent) if (this == n) return true;
            return false;
        }
    }

    private static final class Screen implements AutoCloseable {
        final List<Node> nodes = new ArrayList<>();
        final Node root;
        boolean complete = true;
        List<String> contactTexts;
        Screen(AccessibilityNodeInfo info) {
            root = add(info, null, 0);
            if (nodes.size() == 1 || root.bounds.isEmpty()) complete = false;
        }
        Node add(AccessibilityNodeInfo info, Node parent, int depth) {
            Node n = new Node(info, parent);
            nodes.add(n);
            for (int i = 0; i < info.getChildCount(); i++) {
                if (nodes.size() >= 1500 || depth >= 70) { complete = false; break; }
                AccessibilityNodeInfo child = info.getChild(i);
                if (child == null) { complete = false; continue; }
                if (!child.isVisibleToUser() || !WX.equals(safe(child.getPackageName()))) child.recycle();
                else n.children.add(add(child, n, depth + 1));
            }
            return n;
        }
        @Override public void close() { for (Node n : nodes) n.info.recycle(); }
        Node unique(String... labels) {
            Node found = null;
            for (Node n : nodes) for (String label : labels) if (n.matches(label)) {
                if (found != null) return null;
                found = n;
                break;
            }
            return found;
        }
        boolean editing() {
            for (Node n : nodes) if (n.info.isEditable() && n.info.isFocused()) return true;
            return false;
        }
        Node editor() {
            Node found = null;
            for (Node n : nodes) if (n.info.isEditable()) {
                if (found != null || n.bounds.isEmpty() || !WechatMatch.searchField(root.bounds.top,
                        topBarBottom(), n.bounds.centerY(), n.info.isPassword())) return null;
                found = n;
            }
            return found;
        }
        boolean hasTimer() {
            for (Node n : nodes) if (safe(n.info.getText()).matches("(?:[0-9]{1,2}:)?[0-9]{1,2}:[0-5][0-9]")) return true;
            return false;
        }
        int topBarBottom() { return root.bounds.top + root.bounds.height() / 5; }

        Node chatInfo() {
            Node info = unique("聊天信息", "聊天详情");
            return info != null && info.bounds.centerY() < topBarBottom() ? info : null;
        }

        Node chatBack(Node info) {
            Node back = unique("返回");
            if (back == null || back.bounds.centerY() < info.bounds.top || back.bounds.centerY() > info.bounds.bottom) return null;
            for (Node bar = info.parent; bar != null && bar.bounds.bottom <= topBarBottom(); bar = bar.parent) {
                if (bar.contains(back)) return back;
            }
            return null;
        }

        boolean chat(String remark) { return chat(remark, false); }

        boolean chat(String remark, boolean refreshTitle) {
            Node info = chatInfo();
            if (info == null) return false;
            int top = topBarBottom();
            for (Node bar = info.parent; bar != null && bar.bounds.bottom <= top; bar = bar.parent) {
                for (Node n : nodes) if (bar.contains(n) && remark.equals(safe(n.info.getText()))
                        && !n.info.isEditable() && n.bounds.centerY() >= info.bounds.top
                        && n.bounds.centerY() <= info.bounds.bottom) {
                    return !refreshTitle || (n.refreshAtPosition() && !n.info.isEditable()
                            && remark.equals(safe(n.info.getText())));
                }
            }
            return false;
        }
        Node callTarget(Node label, CallMode mode, boolean menu) {
            String text = safe(label.info.getText()), description = safe(label.info.getContentDescription());
            if (!(menu ? CallMode.menuLabel(text, description) : mode.acceptsLabel(text, description))) return null;
            Node target = label.clickTarget();
            if (target == null || target == root || !target.bounds.contains(label.bounds)) return null;
            // Reject a shared target that also owns another call type or cancel action.
            for (Node n : nodes) {
                if (n == label || !target.contains(n)) continue;
                String childText = safe(n.info.getText()), childDescription = safe(n.info.getContentDescription());
                if (!(menu ? CallMode.menuContainer(childText, childDescription)
                        : mode.acceptsContainer(childText, childDescription))) return null;
            }
            return target;
        }
        Node bottomControl(String... labels) {
            Node found = null;
            for (Node n : nodes) {
                if (n.bounds.centerY() <= root.bounds.centerY()) continue;
                boolean match = false;
                for (String label : labels) if (n.matches(label)) { match = true; break; }
                if (!match) continue;
                boolean message = false;
                for (Node p = n; p != null; p = p.parent) if (p.list() && !safe(p.info.getClassName()).endsWith("GridView")) message = true;
                if (message) continue;
                if (found != null) return null;
                found = n;
            }
            return found;
        }
        Node topControl(String... labels) {
            Node found = null;
            int top = topBarBottom();
            for (Node n : nodes) {
                if (n.bounds.centerY() > top) continue;
                boolean match = false;
                for (String label : labels) if (n.matches(label)) { match = true; break; }
                if (!match) continue;
                if (found != null) return null;
                found = n;
            }
            return found;
        }

        Node contact(String remark) {
            Node heading = unique("联系人");
            if (heading == null || heading.info.isClickable()) return null;
            Node list = heading.parent;
            while (list != null && !list.list()) list = list.parent;
            if (list == null) return null;
            List<String> labels = new ArrayList<>();
            List<List<String>> texts = new ArrayList<>();
            for (Node row : list.children) {
                List<String> rowTexts = new ArrayList<>();
                Node primaryTarget = null;
                for (Node n : nodes) if (row.contains(n)) {
                    String text = safe(n.info.getText()).trim();
                    if (text.isEmpty()) continue;
                    rowTexts.add(text);
                    if (primaryTarget == null && !WechatMatch.isContactSubtitle(text)) {
                        primaryTarget = n;
                    }
                }
                String label = WechatMatch.extractPrimaryLabel(rowTexts);
                if (!remark.equals(label)) {
                    for (Node p = primaryTarget; p != null && p != list; p = p.parent) {
                        if (p.info.isClickable()) { label = ""; break; }
                    }
                }
                labels.add(label);
                texts.add(rowTexts);
            }
            int result = WechatMatch.contactRow(remark, labels);
            if (result < 0) return null;
            contactTexts = texts.get(result);
            Node selected = list.children.get(result);
            for (Node n : nodes) if (selected.contains(n) && remark.equals(safe(n.info.getText()).trim())) return n;
            return null;
        }
    }
}
