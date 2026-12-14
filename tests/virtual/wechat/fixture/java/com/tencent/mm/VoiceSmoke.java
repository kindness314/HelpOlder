package com.tencent.mm;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

public final class VoiceSmoke extends Instrumentation {
    private static final String FAMILY = "cn.helpolder.family";
    private static final String FIXTURE = "com.tencent.mm";
    private String invoked, completed, hangup;
    private String shortcut;
    private String launcher;
    private UiAutomation ui;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        shortcut = args.getString("shortcut");
        boolean video = "video".equals(args.getString("mode"));
        String kind = video ? "QA video" : "QA voice";
        invoked = kind + " invoked";
        completed = kind + " completed";
        hangup = video ? "挂断视频通话" : "挂断语音通话";
        launcher = args.getString("launcher");
        start();
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            // The shell uiautomator dump command uses the default suppressing
            // mode, which disconnects existing accessibility services.
            ui = getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            AccessibilityServiceInfo info = ui.getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            ui.setServiceInfo(info);
            tap(waitFor(launcher, shortcut));
            waitFor(FIXTURE, invoked);
            waitFor(FIXTURE, FixtureActivity.REMARK);
            waitFor(FIXTURE, "正在等待对方接受邀请");
            tap(waitFor(FAMILY, hangup));
            waitFor(FIXTURE, completed);
            require(matches(FIXTURE, invoked, false).isEmpty(), "Fixture voice still active after hangup");
            result.putString("positive", "PASS " + invoked + " from pinned shortcut and HelpOlder hung up");

            Intent duplicate = new Intent(getTargetContext(), FixtureActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra("mode", "duplicate");
            startActivitySync(duplicate);
            waitFor(FIXTURE, "HelpOlder QA · fixture home");
            sendHome();
            tap(waitFor(launcher, shortcut));
            verifyDuplicate("QA scenario: duplicate · FixtureActivity");
            result.putString("negative", "PASS duplicate exact remark stayed in search through the call timeout");

            Intent existingChat = new Intent(getTargetContext(), com.tencent.mm.ui.chatting.ChattingUI.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra("mode", "duplicate");
            startActivitySync(existingChat);
            waitFor(FIXTURE, "HelpOlder QA · fixture chat");
            sendHome();
            tap(waitFor(launcher, shortcut));
            // Relaunching the fixture home would also show duplicates and hide a broken resume path.
            verifyDuplicate("QA scenario: duplicate · ChattingUI");
            result.putString("resumed", "PASS same-title chat returned to search and rejected duplicates");
            finish(Activity.RESULT_OK, result);
        } catch (Exception | AssertionError failure) {
            result.putString("failure", failure.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }

    private void verifyDuplicate(String scenario) {
        waitFor(FIXTURE, scenario);
        long end = SystemClock.uptimeMillis() + 3000;
        while (matches(FIXTURE, FixtureActivity.REMARK, true).isEmpty()) {
            require(SystemClock.uptimeMillis() < end, "HelpOlder did not search for the exact remark");
            SystemClock.sleep(100);
        }
        end = SystemClock.uptimeMillis() + 12_000; // Production matching times out after 10 s.
        do {
            require(matches(FIXTURE, scenario, false).size() == 1,
                    "Duplicate matches left the search screen");
            require(matches(FIXTURE, FixtureActivity.REMARK, false).size() == 2,
                    "Duplicate fixture did not contain two exact contact rows");
            require(matches(FIXTURE, invoked, false).isEmpty() && matches(FIXTURE, completed, false).isEmpty(),
                    "Duplicate exact matches invoked voice");
            SystemClock.sleep(200);
        } while (SystemClock.uptimeMillis() < end);
    }

    private Rect waitFor(String pkg, String label) {
        long end = SystemClock.uptimeMillis() + 15_000;
        do {
            List<Rect> found = matches(pkg, label, false);
            require(found.size() <= 1, "Ambiguous UI control: " + pkg + " " + label);
            if (!found.isEmpty()) return found.get(0);
            SystemClock.sleep(150);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError("Missing visible control: " + pkg + " " + label);
    }

    private List<Rect> matches(String pkg, String label, boolean editable) {
        List<Rect> found = new ArrayList<>();
        for (AccessibilityWindowInfo window : ui.getWindows()) {
            AccessibilityNodeInfo root = window.getRoot();
            window.recycle();
            if (root == null) continue;
            if (!pkg.equals(String.valueOf(root.getPackageName()))) {
                root.recycle();
                continue;
            }
            ArrayDeque<AccessibilityNodeInfo> stack = new ArrayDeque<>();
            stack.push(root);
            while (!stack.isEmpty()) {
                AccessibilityNodeInfo node = stack.pop();
                if (node.isVisibleToUser() && node.isEditable() == editable
                        && (label.equals(String.valueOf(node.getText()))
                            || label.equals(String.valueOf(node.getContentDescription())))) {
                    Rect rect = new Rect();
                    node.getBoundsInScreen(rect);
                    if (!rect.isEmpty()) found.add(rect);
                }
                for (int i = 0; i < node.getChildCount(); i++) {
                    AccessibilityNodeInfo child = node.getChild(i);
                    if (child != null) stack.push(child);
                }
                node.recycle();
            }
        }
        return found;
    }

    private void sendHome() throws IOException {
        try (InputStream response = new ParcelFileDescriptor.AutoCloseInputStream(
                ui.executeShellCommand("input keyevent KEYCODE_HOME"))) {
            while (response.read() != -1) {
                // Wait for the command to complete before resolving the launcher icon.
            }
        }
    }

    private void tap(Rect rect) {
        long now = SystemClock.uptimeMillis();
        for (int action : new int[] {MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action,
                    rect.centerX(), rect.centerY(), 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            boolean delivered = ui.injectInputEvent(event, true);
            event.recycle();
            require(delivered, "Tap injection failed");
        }
    }

    private static void require(boolean truth, String message) {
        if (!truth) throw new AssertionError(message);
    }
}
