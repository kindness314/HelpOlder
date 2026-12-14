package cn.helpolder.family;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.Toast;
import java.util.List;
import static cn.helpolder.family.SetupRoute.*;

// Only Settings navigation rows can be activated. Permission choices are user input.
final class XiaomiSetup implements Runnable {
    private static final String SETTINGS = "com.miui.securitycenter";
    private static final String ID = SETTINGS + ":id/";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final SetupRoute route;
    private final Boolean[] grants;
    private final AssistService service;
    private final long deadline = SystemClock.elapsedRealtime() + 120000;
    private long transitionUntil;
    private int previous, scrolls;
    private String hint = "";
    private boolean stopped;
    boolean complete;

    XiaomiSetup(AssistService service, Boolean[] grants, boolean guideUser) {
        route = new SetupRoute(guideUser);
        this.service = service;
        this.grants = grants;
        schedule(600);
    }

    void cancel() {
        stopped = true;
        handler.removeCallbacks(this);
    }

    private void schedule(int delay) {
        transitionUntil = SystemClock.elapsedRealtime() + 4000;
        handler.postDelayed(this, delay);
    }

    private static AccessibilityNodeInfo find(AccessibilityNodeInfo root, String id, String text) {
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(
                "title".equals(id) ? "android:id/title" : ID + ("vendorTitle".equals(id) ? "title" : id));
        AccessibilityNodeInfo match = null;
        for (AccessibilityNodeInfo n : nodes) {
            if (!n.isVisibleToUser() || (text != null && !android.text.TextUtils.equals(text, n.getText()))) continue;
            if (match != null) return null;
            match = n;
        }
        return match;
    }

    private static AccessibilityNodeInfo row(AccessibilityNodeInfo root, String label) {
        boolean appInfo = "自启动".equals(label) || "权限管理".equals(label) || "省电策略".equals(label);
        AccessibilityNodeInfo n = find(root, appInfo ? "title" : "vendorTitle", label);
        for (int i = 0; n != null && i < 4; i++, n = n.getParent()) {
            if (n.isScrollable()) break;
            if (n.isClickable() && n.isEnabled()) return n;
        }
        return null;
    }

    private static boolean titled(AccessibilityNodeInfo root, String label) {
        return find(root, "action_bar_title", label) != null || find(root, "action_bar_title_expand", label) != null;
    }

    private static int identify(AccessibilityNodeInfo root) {
        if (titled(root, "应用信息") && find(root, "app_manager_details_applabel", "家人助手") != null) return DETAIL;
        if (titled(root, "电量详情") && find(root, "vendorTitle", "家人助手") != null) return POWER;
        if (titled(root, "家人助手")) {
            if (find(root, "vendorTitle", "其他权限") != null) return PERMISSIONS;
            if (find(root, "title", "设置相关") != null || find(root, "vendorTitle", "读取剪贴板") != null
                    || find(root, "vendorTitle", "后台弹出界面") != null) return OTHER;
        }
        return 0;
    }

    private boolean inspect(AccessibilityNodeInfo root) {
        int page = identify(root);
        if (page != route.expected()) {
            if ((page == previous || page == 0) && SystemClock.elapsedRealtime() < transitionUntil) return false;
            cancel();
            return false;
        }
        String message = null;
        if (page == DETAIL) {
            AccessibilityNodeInfo start = row(root, "自启动");
            if (start == null || !start.isCheckable()) return false;
            grants[0] = start.isChecked();
            message = "请开启“自启动”，不想开启可返回";
        } else if (page == POWER) {
            AccessibilityNodeInfo unlimited = find(root, "title", "无限制");
            if (unlimited == null || !unlimited.isCheckable()) return false;
            grants[1] = unlimited.isChecked();
            message = "请选择“无限制”，不想开启可返回";
        } else if (page == OTHER) {
            AccessibilityNodeInfo pin = row(root, "桌面快捷方式");
            AccessibilityNodeInfo pop = row(root, "后台弹出界面");
            if (pin == null || pop == null) {
                AccessibilityNodeInfo list = find(root, "recycler_view", null);
                if (scrolls++ < 2 && list != null && list.isScrollable()
                        && list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                    schedule(600);
                    return true;
                }
                return false;
            }
            AccessibilityNodeInfo a = find(pin, "action", null), b = find(pop, "action", null);
            if (a == null || b == null) return false;
            grants[2] = permissionState(a.getContentDescription());
            grants[3] = permissionState(b.getContentDescription());
            if (grants[2] == null || grants[3] == null) return false;
            message = grants[2] ? "请允许“后台弹出界面”" : "请允许“桌面快捷方式”";
        }
        int action = route.action(page, Boolean.TRUE.equals(grants[page == POWER ? 1 : page == OTHER ? 2 : 0]),
                Boolean.TRUE.equals(grants[3]));
        if (action == WAIT) {
            if (!hint.equals(message)) {
                hint = message;
                Toast.makeText(service, message, Toast.LENGTH_LONG).show();
            }
            schedule(650);
            return true;
        }
        AccessibilityNodeInfo menu;
        switch (action) {
            case OPEN_POWER: menu = row(root, "省电策略"); break;
            case OPEN_PERMISSIONS: menu = row(root, "权限管理"); break;
            case OPEN_OTHER: menu = row(root, "其他权限"); break;
            case BACK: case FINISH: menu = find(root, "up", null); break;
            default: cancel(); return false;
        }
        if (menu == null || !menu.isClickable() || menu.isCheckable() || !menu.isEnabled()
                || !menu.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            cancel();
            return false;
        }
        previous = page;
        if (action == FINISH) { complete = true; cancel(); }
        else schedule(650);
        return true;
    }

    @Override public void run() {
        if (stopped || SystemClock.elapsedRealtime() >= deadline || !AssistService.isConnected()
                || RemoteAssistService.active != null) { cancel(); return; }
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        try {
            CharSequence owner = root == null ? null : root.getPackageName();
            if (android.text.TextUtils.equals(SETTINGS, owner)) {
                if (inspect(root)) return;
            } else if (owner != null && !android.text.TextUtils.equals("com.android.settings", owner)) {
                cancel();
            }
            if (!stopped && SystemClock.elapsedRealtime() < transitionUntil) handler.postDelayed(this, 250);
            else cancel();
        } finally { if (root != null) root.recycle(); }
    }
}
