package cn.helpolder.family;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public final class RemoteAssistActivity extends Activity {
    private static final int CAPTURE = 40, NOTIFICATIONS = 41;
    static boolean visible;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::refresh;
    private LinearLayout page;
    private RemoteAssistService shown;
    private boolean started, requested, initialized;
    private String address, state = "";

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (saved != null) {
            address = saved.getString("address");
            requested = saved.getBoolean("requested");
            started = saved.getBoolean("started");
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("address", address);
        out.putBoolean("requested", requested);
        out.putBoolean("started", started);
    }

    @Override protected void onResume() { super.onResume(); visible = true; refresh(); }
    @Override protected void onPause() { visible = false; main.removeCallbacks(tick); super.onPause(); }

    private void refresh() {
        RemoteAssistService service = RemoteAssistService.active;
        String pending = service == null ? "" : service.pendingLabel();
        String key = service == null ? "" : service.fingerprint() + pending + service.paired() + service.controlling() + AssistService.isConnected();
        if (!initialized || service != shown || !state.equals(key)) {
            initialized = true;
            if (shown != null && service == null) started = false;
            shown = service; state = key;
            render(service, pending);
        }
        main.removeCallbacks(tick);
        if (visible && (service != null || started)) main.postDelayed(tick, 350);
    }

    private int dp(int dp) { return UiStyle.dp(this, dp); }

    private void render(RemoteAssistService service, String pending) {
        page = UiStyle.createPage(this, "找家人帮忙", null, this::finish);

        if (service == null) {
            LinearLayout introCard = UiStyle.card(page);
            introCard.setPadding(dp(18), dp(18), dp(18), dp(18));
            cardTitle(introCard, "先通话确认家人身份");
            bodyText(introCard, "您同意后，家人才能看到屏幕。\n点通知里的“结束协助”可随时停止。");

            LinearLayout actionCard = UiStyle.card(page);
            ((LinearLayout.LayoutParams) actionCard.getLayoutParams()).topMargin = dp(12);
            actionCard.setPadding(dp(18), dp(10), dp(18), dp(10));
            UiStyle.primaryButton(actionCard, "开始共享屏幕", v -> chooseAddress());
            UiStyle.secondaryButton(actionCard, "异地协助（RustDesk）", v -> externalHelp());
            return;
        }

        if (service.paired()) {
            LinearLayout stateCard = UiStyle.card(page);
            stateCard.setPadding(dp(18), dp(18), dp(18), dp(18));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(UiStyle.statusDot(this, service.controlling() ? UiStyle.BLUE : UiStyle.GREEN));
            TextView title = new TextView(this);
            title.setText(service.controlling() ? "家人正在协助操作" : "家人可以查看屏幕");
            title.setTextSize(22);
            title.setTextColor(UiStyle.INK);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setPadding(dp(10), 0, 0, 0);
            row.addView(title);
            stateCard.addView(row);
            bodyText(stateCard, service.controlling()
                    ? "家人当前可以点按和滑动屏幕。请避开密码与付款页面，随时可点击下方按钮停止。"
                    : "家人目前只能看画面，不能替您点屏幕。");

            LinearLayout ctrlCard = UiStyle.card(page);
            ((LinearLayout.LayoutParams) ctrlCard.getLayoutParams()).topMargin = dp(12);
            ctrlCard.setPadding(dp(18), dp(10), dp(18), dp(10));
            if (service.controlling()) UiStyle.tintedButton(ctrlCard, "停止家人操作", v -> { service.setControl(false); refresh(); });
            else UiStyle.primaryButton(ctrlCard, "允许家人操作", v -> approveControl(service));
            UiStyle.secondaryButton(ctrlCard, "返回手机桌面", v -> startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)));
            UiStyle.destructiveButton(ctrlCard, "结束协助", v -> { service.end(); refresh(); });
            return;
        }

        String link = service.url();
        if (link.isEmpty()) {
            LinearLayout waitCard = UiStyle.card(page);
            waitCard.setPadding(dp(18), dp(18), dp(18), dp(18));
            cardTitle(waitCard, "正在准备共享…");
            bodyText(waitCard, "请稍等片刻，正在生成本次局域网协助链接。");
            UiStyle.destructiveTintedButton(waitCard, "结束协助", v -> { service.end(); refresh(); });
            return;
        }

        if (!pending.isEmpty()) {
            LinearLayout reqCard = UiStyle.card(page);
            reqCard.setPadding(dp(18), dp(18), dp(18), dp(18));
            cardTitle(reqCard, "收到家人连接请求");
            bodyText(reqCard, "连接码：" + pending + "\n请先和通话中的家人核对网页上显示的 8 位连接码是否一致。");
            UiStyle.primaryButton(reqCard, "确认家人查看屏幕", v -> { service.approve(pending); refresh(); });
        }

        UiStyle.sectionHeader(page, "1. 发送本次协助链接");
        LinearLayout linkCard = UiStyle.card(page);
        linkCard.setPadding(dp(18), dp(16), dp(18), dp(16));
        bodyText(linkCard, "让家人在同一 Wi-Fi 或私人 VPN 下用浏览器打开。仅发给正在与您通话的家人。");
        UiStyle.monoBox(linkCard, link);
        UiStyle.tintedButton(linkCard, "复制本次协助链接", v -> {
            String current = service.url();
            if (current.isEmpty()) return;
            ClipData clip = ClipData.newPlainText("本次家人协助链接", current);
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
            getSystemService(ClipboardManager.class).setPrimaryClip(clip);
            Toast.makeText(this, "已复制，请仅发送给家人", Toast.LENGTH_SHORT).show();
        });

        UiStyle.sectionHeader(page, "2. 核对安全指纹");
        LinearLayout fpCard = UiStyle.card(page);
        fpCard.setPadding(dp(18), dp(16), dp(18), dp(16));
        bodyText(fpCard, "浏览器会提示自签名证书。家人须核对证书 SHA-256 指纹与下方一致，不一致请立即停止。");
        UiStyle.monoBox(fpCard, service.fingerprint());
        if (pending.isEmpty()) {
            TextView wait = new TextView(this);
            wait.setText("等待家人连接（3 分钟内未确认将自动结束）");
            wait.setTextSize(16);
            wait.setTextColor(UiStyle.INK_SECONDARY);
            wait.setPadding(0, dp(6), 0, 0);
            fpCard.addView(wait);
        }

        LinearLayout stopBox = new LinearLayout(this);
        stopBox.setOrientation(LinearLayout.VERTICAL);
        stopBox.setPadding(0, dp(16), 0, 0);
        UiStyle.destructiveButton(stopBox, "结束协助", v -> { service.end(); refresh(); });
        page.addView(stopBox);
    }

    private void cardTitle(LinearLayout parent, String value) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(21);
        text.setTextColor(UiStyle.INK);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        parent.addView(text);
    }

    private void bodyText(LinearLayout parent, String value) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(18);
        text.setTextColor(UiStyle.INK_SECONDARY);
        text.setLineSpacing(0, 1.38f);
        text.setPadding(0, dp(8), 0, dp(8));
        parent.addView(text);
    }

    private void chooseAddress() {
        if (requested || RemoteAssistService.active != null) return;
        java.util.Map<String, String> available = RemoteAssistService.addresses();
        String[] choices = available.keySet().toArray(new String[0]);
        if (choices.length == 0) { notice("请先连接与家人相同的 Wi-Fi，或连接已配置的私人 VPN。"); return; }
        if (choices.length == 1) { address = choices[0]; requestNotifications(); return; }
        String[] labels = new String[choices.length];
        for (int i = 0; i < choices.length; i++) labels[i] = available.get(choices[i]) + " · " + choices[i];
        new AlertDialog.Builder(this).setTitle("选择家人能访问的 Wi-Fi 或私人 VPN 地址")
                .setItems(labels, (dialog, which) -> { address = choices[which]; requestNotifications(); }).show();
    }

    private void requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATIONS);
        } else requestCapture();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != NOTIFICATIONS) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) requestCapture();
        else notice("请在应用通知设置中允许通知，以便随时结束协助。");
    }

    private void requestCapture() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        android.app.NotificationChannel channel = manager.getNotificationChannel("family_remote");
        if (!manager.areNotificationsEnabled() || (channel != null && channel.getImportance() == NotificationManager.IMPORTANCE_NONE)) {
            notice("请在应用通知设置中允许家人远程协助通知，以便随时结束协助。");
            return;
        }
        MediaProjectionManager projection = getSystemService(MediaProjectionManager.class);
        requested = true;
        startActivityForResult(Build.VERSION.SDK_INT >= 34
                ? projection.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                : projection.createScreenCaptureIntent(), CAPTURE);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != CAPTURE) return;
        requested = false;
        if (result != RESULT_OK || data == null || address == null || RemoteAssistService.active != null) return;
        try {
            startForegroundService(new Intent(this, RemoteAssistService.class).putExtra("projection", data).putExtra("address", address));
            started = true;
            main.postDelayed(() -> {
                if (started && RemoteAssistService.active == null && shown == null) {
                    started = false;
                    if (visible) notice("无法开始屏幕共享，请重新打开协助页面后再试。");
                }
            }, 2500);
        } catch (IllegalStateException | SecurityException denied) { notice("无法启动屏幕共享，请重新授权后再试。"); }
    }

    private void approveControl(RemoteAssistService service) {
        if (!AssistService.isConnected()) {
            new AlertDialog.Builder(this).setMessage("家人操作需要在系统无障碍设置中开启家人助手。开启后，请回到此页再次确认。")
                    .setNegativeButton("关闭", null).setPositiveButton("打开无障碍设置", (d, w) ->
                            startActivity(new Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))).show();
            return;
        }
        new AlertDialog.Builder(this).setTitle("让家人操作这台手机？")
                .setMessage("家人可以点按或滑动屏幕。请避开密码、付款和个人信息页面。你可以随时停止家人操作或结束协助。")
                .setNegativeButton("仅查看", null).setPositiveButton("确认允许操作", (d, w) -> { service.setControl(true); refresh(); }).show();
    }

    private void externalHelp() {
        new AlertDialog.Builder(this).setTitle("异地协助（RustDesk）")
                .setMessage("请先与家人通话并确认身份。双方自行打开官方 RustDesk，由你当面确认屏幕共享和操作授权。协助结束时在 RustDesk 中断开连接。家人助手不会代发连接 ID 或密码。")
                .setNegativeButton("取消", null).setPositiveButton("打开 RustDesk", (d, w) -> {
                    Intent launch = getPackageManager().getLaunchIntentForPackage("com.carriez.flutter_hbb");
                    try {
                        if (launch != null) startActivity(launch);
                        else startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/rustdesk/rustdesk/releases/latest")));
                    } catch (android.content.ActivityNotFoundException unavailable) { notice("请在浏览器访问 github.com/rustdesk/rustdesk/releases/latest 获取官方版本。"); }
                }).show();
    }

    private void notice(String message) { new AlertDialog.Builder(this).setMessage(message).setPositiveButton("知道了", null).show(); }
}
