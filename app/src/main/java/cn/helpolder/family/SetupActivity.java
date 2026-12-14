package cn.helpolder.family;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.Arrays;

public final class SetupActivity extends Activity {
    private static final int ACCESS = 41, VENDOR = 42, RUNTIME = 43;
    private static final String[] LABELS = {"自启动", "省电策略 · 无限制", "桌面快捷方式", "后台弹出界面"};
    private final Boolean[] grants = new Boolean[LABELS.length];
    private XiaomiSetup guide;
    private boolean waiting, requested, checked;
    private String message = "检查会自动跳过未开启的项目。需要授权时，再点“一键允许”。";
    private final Runnable connected = () -> {
        if (waiting && AssistService.isConnected()) startGuide(true);
        else render();
    };

    @Override protected void onResume() {
        super.onResume();
        AssistService.addConnectionListener(connected);
        connected.run();
    }

    @Override protected void onPause() {
        AssistService.removeConnectionListener(connected);
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (guide != null) guide.cancel();
        super.onDestroy();
    }

    private boolean granted(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean deviceReady() {
        for (Boolean grant : grants) if (!Boolean.TRUE.equals(grant)) return false;
        return AssistService.isConnected();
    }

    private String notificationProblem() {
        android.app.NotificationManager manager = getSystemService(android.app.NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return "未允许";
        for (String id : new String[]{"family_guard", "family_remote"}) {
            android.app.NotificationChannel channel = manager.getNotificationChannel(id);
            if (channel != null && channel.getImportance() == android.app.NotificationManager.IMPORTANCE_NONE)
                return channel.getName() + "已关闭";
        }
        return null;
    }

    private void render() {
        String problem = notificationProblem();
        ArrayList<String> missing = missingPermissions();
        boolean runtime = missing.isEmpty() && problem == null;
        boolean device = deviceReady();
        boolean all = device && runtime;
        String summary = message;
        if (checked) {
            int remaining = missing.size() + (AssistService.isConnected() ? 0 : 1);
            if (problem != null && !missing.contains(Manifest.permission.POST_NOTIFICATIONS)) remaining++;
            for (Boolean grant : grants) if (!Boolean.TRUE.equals(grant)) remaining++;
            summary = all ? "检查完成，所有项目均已开启。"
                    : "检查完成，还有 " + remaining + " 项未开启。可稍后再允许。";
        }
        LinearLayout page = UiStyle.createPage(this, "一键配置权限", summary, this::finish);
        if (all) UiStyle.primaryButton(page, "已全部开启，返回首页", v -> finish());
        else {
            UiStyle.primaryButton(page, "一键检查", v -> startGuide(false));
            UiStyle.tintedButton(page, "一键允许", v -> requestMissing());
        }
        UiStyle.sectionHeader(page, "无障碍与小米设置");
        LinearLayout deviceCard = UiStyle.card(page);
        UiStyle.listRow(deviceCard, "无障碍服务", AssistService.isConnected() ? "已连接" : "待开启", false, null);
        for (int i = 0; i < grants.length; i++) {
            UiStyle.divider(deviceCard);
            UiStyle.listRow(deviceCard, LABELS[i], grants[i] == null ? "待核对" : grants[i] ? "已开启" : "未开启", false, null);
        }
        UiStyle.sectionHeader(page, "通知与电话");
        LinearLayout permissions = UiStyle.card(page);
        UiStyle.listRow(permissions, "通知 · 后台守护与协助", problem == null ? "已允许" : problem, false, null);
        UiStyle.divider(permissions);
        permissionRow(permissions, "拨打电话 · 普通电话快捷拨号", Manifest.permission.CALL_PHONE);
        UiStyle.divider(permissions);
        permissionRow(permissions, "电话状态 · 通话声音辅助", Manifest.permission.READ_PHONE_STATE);
        if (!runtime && !device) UiStyle.tintedButton(page, "只设置无障碍和小米权限", v -> startGuide(true));
        UiStyle.secondaryButton(page, "手动查看应用设置", v -> {
            waiting = false;
            openDetails(0);
        });
    }

    private void permissionRow(LinearLayout card, String title, String permission) {
        UiStyle.listRow(card, title, granted(permission) ? "已允许" : "未允许", false, null);
    }

    private void startGuide(boolean guideUser) {
        checked = false;
        waiting = false;
        if (RemoteAssistService.active != null) {
            message = "请先结束远程协助，再配置权限。";
            render();
            return;
        }
        if (!AssistService.isConnected()) {
            if (!guideUser) {
                message = "通知和电话已检查。无障碍未连接，已跳过小米设置。";
                render();
                return;
            }
            try { startActivityForResult(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), ACCESS); }
            catch (ActivityNotFoundException e) { message = "请在设置中打开无障碍服务。"; render(); }
            return;
        }
        Arrays.fill(grants, null);
        guide = AssistService.beginSetup(grants, guideUser);
        if (guide != null) openDetails(VENDOR);
    }

    private void openDetails(int code) {
        try {
            startActivityForResult(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())), code);
        } catch (ActivityNotFoundException | SecurityException e) {
            if (guide != null) guide.cancel();
            message = "请在系统设置中搜索“家人助手”。";
            render();
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == ACCESS) {
            waiting = AssistService.isEnabled(this) || AssistService.isConnected();
            message = waiting ? "等待无障碍连接，连接后继续。" : "无障碍尚未开启，配置已暂停。";
        } else if (code == 0) {
            checked = false;
            Arrays.fill(grants, null);
            message = "设置已返回，可重新检查。";
        } else if (code == VENDOR && guide != null) {
            guide.cancel();
            boolean done = guide.complete;
            guide = null;
            checked = done;
            if (!done) message = "引导已停止，未核对的项目可重新检查或手动设置。";
        }
    }

    private ArrayList<String> missingPermissions() {
        ArrayList<String> missing = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33 && !granted(Manifest.permission.POST_NOTIFICATIONS))
            missing.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!granted(Manifest.permission.CALL_PHONE)) missing.add(Manifest.permission.CALL_PHONE);
        if (!granted(Manifest.permission.READ_PHONE_STATE)) missing.add(Manifest.permission.READ_PHONE_STATE);
        return missing;
    }

    private void requestMissing() {
        checked = false;
        waiting = false;
        if (RemoteAssistService.active != null) {
            message = "请先结束远程协助，再配置权限。";
            render();
            return;
        }
        ArrayList<String> missing = missingPermissions();
        if (missing.isEmpty() && notificationProblem() != null) {
            try {
                startActivityForResult(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()), 0);
            } catch (ActivityNotFoundException e) { openDetails(0); }
        } else if (missing.isEmpty()) startGuide(true);
        else if (!requested) {
            requested = true;
            requestPermissions(missing.toArray(new String[0]), RUNTIME);
        } else openDetails(0);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != RUNTIME) return;
        AssistService.refreshAssistance();
        if (results.length > 0 && missingPermissions().isEmpty() && notificationProblem() == null && !deviceReady()) {
            startGuide(true);
            return;
        }
        message = missingPermissions().isEmpty() && notificationProblem() == null
                ? "权限已开启。" : "未允许的项目已跳过，可稍后再设置。";
        render();
    }
}
