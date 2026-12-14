package cn.helpolder.family;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.widget.Toast;

public final class FamilyShortcutActivity extends Activity {
    static final String OPEN = "cn.helpolder.family.OPEN_CONTACT";
    private static final int CALL_PERMISSION = 1;
    private String token;
    private String pendingPhone;
    private boolean denied;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable checkConnection = this::checkConnection;
    private WechatReconnect reconnect;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!OPEN.equals(getIntent().getAction()) || (getIntent().getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) {
            finish();
            return;
        }
        token = getIntent().getStringExtra("token");
        if (state == null) dispatch();
        else if (state.getBoolean("denied")) showDenied();
        else {
            pendingPhone = state.getString("pendingPhone");
            if (pendingPhone == null) finish();
            else if (!phoneUnchanged(pendingPhone)) {
                pendingPhone = null;
                stop("家人信息已变更，请重新点击头像。");
            }
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("pendingPhone", pendingPhone);
        out.putBoolean("denied", denied);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (reconnect == null) return;
        if (focused) checkConnection();
        else cancelReconnect();
    }

    @Override protected void onPause() {
        if (reconnect != null) cancelReconnect();
        super.onPause();
    }

    private void cancelReconnect() {
        reconnect.cancel();
        clearReconnect();
        finish();
    }

    private void clearReconnect() {
        AssistService.removeConnectionListener(checkConnection);
        handler.removeCallbacksAndMessages(null);
        reconnect = null;
    }

    private void checkConnection() {
        if (reconnect == null) return;
        if (isFinishing() || isDestroyed()) { cancelReconnect(); return; }
        if (!hasWindowFocus()) return;
        FamilyContact current = FamilyContact.load(this, token);
        WechatReconnect.Result result = reconnect.check(SystemClock.elapsedRealtime(), AssistService.isConnected(),
                current == null ? null : current.target, current == null ? null : current.mode);
        if (result == WechatReconnect.Result.WAIT) return;
        clearReconnect();
        if (result == WechatReconnect.Result.READY) launchWechat(current);
        else if (result == WechatReconnect.Result.CHANGED) stop("家人信息已变更，请重新点击头像。");
        else stop("无障碍服务尚未连接。请打开家人助手查看状态。");
    }

    private void launchWechat(FamilyContact contact) {
        if (!WechatCall.screenReady(this)) {
            stop("请解锁手机后重新点击家人头像。");
            return;
        }
        if (WechatAudio.busy(getSystemService(AudioManager.class).getMode())) {
            stop("手机有来电或正在通话，请稍后再拨。");
            return;
        }
        Intent launch = getPackageManager().getLaunchIntentForPackage("com.tencent.mm");
        if (launch == null) { stop("未找到微信，请先安装并登录微信。"); return; }
        if (!AssistService.prepareWechat(contact)) {
            stop("微信拨号正在进行，请勿重复点击。");
            return;
        }
        try {
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
        } catch (ActivityNotFoundException | SecurityException e) {
            AssistService.cancelWechat();
            stop("无法启动微信，请检查微信是否可正常打开。");
        }
    }

    private void dispatch() {
        FamilyContact contact = FamilyContact.load(this, token);
        if (contact == null) {
            stop("家人快捷方式已失效，请在家人助手中重新添加。");
            return;
        }
        try {
            if (contact.mode.wechat()) {
                if (AssistService.isConnected()) launchWechat(contact);
                else if (!AssistService.isEnabled(this)) stop("微信未拨出。请打开家人助手，点“去设置”开启无障碍。");
                else {
                    reconnect = new WechatReconnect(contact.target, contact.mode, SystemClock.elapsedRealtime());
                    AssistService.addConnectionListener(checkConnection);
                    handler.postDelayed(() -> {
                        clearReconnect();
                        stop("无障碍服务尚未连接。请打开家人助手查看状态。");
                    }, reconnect.deadline - SystemClock.elapsedRealtime());
                }
                return;
            }
            if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
                pendingPhone = contact.target;
                requestPermissions(new String[]{Manifest.permission.CALL_PHONE}, CALL_PERMISSION);
                return;
            }
            callPhone(contact.target);
        } catch (ActivityNotFoundException | SecurityException e) {
            stop("无法打开通话应用，请检查系统设置。");
        }
    }

    private boolean phoneUnchanged(String requested) {
        FamilyContact current = FamilyContact.load(this, token);
        return current != null && FamilyContactKey.phoneUnchanged(requested, current.target, current.mode);
    }

    private void callPhone(String number) {
        try {
            startActivity(new Intent(Intent.ACTION_CALL, Uri.fromParts("tel", number, null)));
            finish();
        } catch (ActivityNotFoundException | SecurityException e) {
            stop("无法打开通话应用，请检查系统设置。");
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != CALL_PERMISSION || pendingPhone == null) return;
        String requested = pendingPhone;
        pendingPhone = null;
        if (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED) showDenied();
        else if (!phoneUnchanged(requested)) stop("家人信息已变更，请重新点击头像。");
        else callPhone(requested);
    }

    private void showDenied() {
        denied = true;
        new AlertDialog.Builder(this).setMessage("拨打电话需要电话权限。可在系统设置中开启，再点击家人头像。")
                .setNegativeButton("关闭", (dialog, which) -> finish())
                .setPositiveButton("应用设置", (dialog, which) -> {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
                    finish();
                }).setOnCancelListener(dialog -> finish()).show();
    }

    private void stop(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        finish();
    }
}
