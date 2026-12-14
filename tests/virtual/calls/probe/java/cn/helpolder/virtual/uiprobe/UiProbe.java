package cn.helpolder.virtual.uiprobe;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.view.accessibility.AccessibilityNodeInfo;

import java.nio.charset.StandardCharsets;

public final class UiProbe extends Instrumentation {
    private static final String APP = "cn.helpolder.family";
    private Bundle arguments;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        arguments = args;
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            UiAutomation automation = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            String observation = inspect(automation);
            result.putString("observation", Base64.encodeToString(
                    observation.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP));
            finish(Activity.RESULT_OK, result);
        } catch (RuntimeException failure) {
            result.putString("error", failure.getMessage());
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private String inspect(UiAutomation automation) {
        String field = arguments.getString("field", "status");
        if ("answer".equals(field)) {
            automation.adoptShellPermissionIdentity(android.Manifest.permission.ANSWER_PHONE_CALLS);
            try {
                getContext().getSystemService(android.telecom.TelecomManager.class).acceptRingingCall();
                return "answered";
            } finally {
                automation.dropShellPermissionIdentity();
            }
        }
        String label;
        switch (field) {
            case "speaker": label = "通话时使用免提"; break;
            case "louder": label = "提高通话音量"; break;
            case "media": label = "媒体声音辅助"; break;
            case "status": label = "媒体："; break;
            default: throw new IllegalArgumentException("Unknown UI field");
        }
        String wanted = arguments.getString("want", "");
        for (int step = 0; step < 12; step++) {
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root == null || !APP.contentEquals(root.getPackageName())) {
                throw new IllegalStateException("HelpOlder is not the foreground window");
            }
            AccessibilityNodeInfo node = find(root, label, "status".equals(field));
            if (node != null) {
                if ("status".equals(field)) return node.getText().toString();
                boolean enabled = node.isChecked();
                if (wanted.isEmpty() || Boolean.toString(enabled).equals(wanted)) return Boolean.toString(enabled);
                if (!node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) throw new IllegalStateException("Unable to click " + field);
            } else {
                AccessibilityNodeInfo scroll = scrolling(root);
                if (scroll == null) break;
                int direction = step < 5 ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD;
                scroll.performAction(direction);
            }
            SystemClock.sleep(350);
        }
        throw new IllegalStateException("Unable to observe " + field);
    }

    private AccessibilityNodeInfo find(AccessibilityNodeInfo node, String label, boolean status) {
        if (node == null) return null;
        CharSequence text = node.getText();
        if (node.isVisibleToUser() && text != null && (status ? text.toString().startsWith(label)
                : "android.widget.Switch".contentEquals(node.getClassName()) && label.contentEquals(text))) return node;
        for (int index = 0; index < node.getChildCount(); index++) {
            AccessibilityNodeInfo found = find(node.getChild(index), label, status);
            if (found != null) return found;
        }
        return null;
    }

    private AccessibilityNodeInfo scrolling(AccessibilityNodeInfo node) {
        if (node == null || !node.isVisibleToUser()) return null;
        if (node.isScrollable()) return node;
        for (int index = 0; index < node.getChildCount(); index++) {
            AccessibilityNodeInfo scroll = scrolling(node.getChild(index));
            if (scroll != null) return scroll;
        }
        return null;
    }
}
