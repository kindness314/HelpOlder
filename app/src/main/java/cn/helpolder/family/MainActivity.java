package cn.helpolder.family;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.UUID;

public final class MainActivity extends Activity {
    private static final int PICK_PHOTO = 10, PHONE_STATE = 11;
    private SharedPreferences settings;
    private ShortcutManager shortcuts;
    private LinearLayout page;
    private EditText name, target;
    private CallMode contactMode;
    private ImageView preview;
    private TextView status;
    private Switch bannerSwitch;
    private AudioTrack previewTrack;
    private Button previewButton;
    private AudioManager previewAudio;
    private Runnable removePreviewModeWatch;
    private final Handler previewHandler = new Handler(Looper.getMainLooper());
    private final Runnable endPreview = this::stopPreview;
    private final AudioDeviceCallback previewDevices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] devices) { checkPreview(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] devices) { checkPreview(); }
    };
    private final Runnable pollPreviewMode = new Runnable() {
        @Override public void run() {
            checkPreview();
            if (previewTrack != null) previewHandler.postDelayed(this, 100);
        }
    };
    private TextView serviceTitle;
    private TextView serviceStatus;
    private View serviceDot;
    private View serviceAction;
    private boolean hasWechatContact;
    private final Runnable connectionChanged = this::updateStatus;
    private final SharedPreferences.OnSharedPreferenceChangeListener statusChanged = (prefs, key) -> updateStatus();
    private String editing, photo, pendingAudio;
    private boolean newContact;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);
        settings = getSharedPreferences("settings", 0);
        shortcuts = getSystemService(ShortcutManager.class);
        pendingAudio = state == null ? null : state.getString("pendingAudio");
        if (state != null && state.containsKey("editing")) {
            editor(state.getString("editing"), state.getBoolean("new"), state.getString("name"),
                    CallMode.fromFlags(state.getBoolean("wechat"), state.getBoolean("video")),
                    state.getString("target"), state.getString("photo"));
        } else home();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("pendingAudio", pendingAudio);
        if (editing != null) {
            out.putString("editing", editing);
            out.putBoolean("new", newContact);
            out.putString("name", name.getText().toString());
            out.putBoolean("wechat", contactMode.wechat());
            out.putBoolean("video", contactMode == CallMode.VIDEO);
            out.putString("target", target.getText().toString());
            out.putString("photo", photo);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        settings.registerOnSharedPreferenceChangeListener(statusChanged);
        AssistService.addConnectionListener(connectionChanged);
        updateStatus();
    }

    @Override protected void onStop() {
        stopPreview();
        AssistService.removeConnectionListener(connectionChanged);
        settings.unregisterOnSharedPreferenceChangeListener(statusChanged);
        super.onStop();
    }

    @Override protected void onResume() {
        super.onResume();
        AssistService.refreshAssistance();
        updateStatus();
    }

    private void updateStatus() {
        if (status == null) return;
        boolean connected = AssistService.isConnected();
        StringBuilder required = new StringBuilder();
        if (hasWechatContact) required.append("、微信通话快捷方式");
        boolean skipAds = settings.getBoolean("ads", false);
        bannerSwitch.setEnabled(skipAds);
        bannerSwitch.setTextColor(skipAds ? UiStyle.INK : UiStyle.INK_SECONDARY);
        bannerSwitch.setChecked(skipAds && settings.getBoolean("ad_close_banner", false));
        if (skipAds) required.append("、开屏广告跳过");
        if (adReturnMode().automaticEnabled()) required.append("、广告防跳转");
        if (settings.getBoolean("speaker", false) || settings.getBoolean("louder", false)) required.append("、通话声音辅助");
        if (settings.getBoolean("media", false)) required.append("、媒体声音辅助");

        if (serviceDot != null) UiStyle.setDotColor(serviceDot, connected ? UiStyle.GREEN : UiStyle.RED);
        boolean enabled = connected || AssistService.isEnabled(this);
        if (serviceTitle != null) serviceTitle.setText(connected ? "无障碍服务已连接"
                : enabled ? "无障碍已开启，暂未连接" : "无障碍未开启");
        if (serviceAction != null) serviceAction.setVisibility(connected ? View.GONE : View.VISIBLE);

        String detail;
        if (connected) {
            detail = required.length() > 0
                    ? "正在守护：" + required.substring(1) + "。"
                    : "可按需开启下方功能。";
            if (!AssistService.isGuardRunning()) detail += "前台守护启动失败，请检查后台运行限制。";
        } else if (enabled) {
            detail = "若一直未连接，请到设置中关闭再开启“家人助手”。";
        } else if (required.length() > 0) {
            detail = "请开启“家人助手”以使用" + required.substring(1) + "。\n清理后台可能中断服务。";
        } else {
            detail = "使用广告防护、声音辅助或微信拨号前，请开启此服务。";
        }
        serviceStatus.setText(detail);
        status.setText(SoundAssist.status(this));
    }

    private int dp(int n) { return UiStyle.dp(this, n); }

    private void page(String title, String subtitle, Runnable onBack) {
        stopPreview();
        bannerSwitch = null;
        status = null;
        serviceTitle = null;
        serviceStatus = null;
        serviceDot = null;
        serviceAction = null;
        page = UiStyle.createPage(this, title, subtitle, onBack);
    }

    private void home() {
        editing = null;
        page("家人助手", null, null);

        // 1. 顶部守护状态卡
        LinearLayout guardCard = UiStyle.card(page);
        guardCard.setPadding(dp(18), dp(14), dp(18), dp(14));
        LinearLayout guardTop = new LinearLayout(this);
        guardTop.setOrientation(LinearLayout.HORIZONTAL);
        guardTop.setGravity(Gravity.CENTER_VERTICAL);
        serviceDot = UiStyle.statusDot(this, UiStyle.GREEN);
        guardTop.addView(serviceDot);

        serviceTitle = new TextView(this);
        serviceTitle.setTextSize(21);
        serviceTitle.setTextColor(UiStyle.INK);
        serviceTitle.setTypeface(Typeface.DEFAULT_BOLD);
        serviceTitle.setPadding(dp(10), 0, dp(8), 0);
        guardTop.addView(serviceTitle, new LinearLayout.LayoutParams(0, -2, 1));

        serviceAction = UiStyle.compactPill(guardTop, "去设置", UiStyle.BLUE, UiStyle.BLUE_TINT,
                UiStyle.BLUE_TINT_PRESSED, v -> accessibility());
        guardCard.addView(guardTop);

        serviceStatus = new TextView(this);
        serviceStatus.setTextSize(16);
        serviceStatus.setTextColor(UiStyle.INK_SECONDARY);
        serviceStatus.setLineSpacing(0, 1.35f);
        serviceStatus.setPadding(serviceDot.getLayoutParams().width + dp(10), dp(6), 0, 0);
        guardCard.addView(serviceStatus);
        UiStyle.tintedButton(guardCard, "一键配置权限", v -> startActivity(new Intent(this, SetupActivity.class)));

        // 2. 远程求助卡
        UiStyle.sectionHeader(page, "远程求助");
        LinearLayout helpCard = UiStyle.card(page);
        helpCard.setPadding(dp(18), dp(10), dp(18), dp(10));
        UiStyle.primaryButton(helpCard, "找家人帮忙", v -> startActivity(new Intent(this, RemoteAssistActivity.class)));
        UiStyle.tintedButton(helpCard, "添加求助快捷方式", v -> pinRemoteHelp());

        // 3. 我的家人卡
        UiStyle.sectionHeader(page, "我的家人");
        LinearLayout familyCard = UiStyle.card(page);
        ArrayList<FamilyContact> contacts = new ArrayList<>();
        for (String id : FamilyContact.store(this).getAll().keySet()) {
            FamilyContact c = FamilyContact.load(this, id);
            if (c != null) contacts.add(c);
        }
        contacts.sort(Comparator.comparing(c -> c.name));
        hasWechatContact = false;
        for (int i = 0; i < contacts.size(); i++) {
            FamilyContact c = contacts.get(i);
            hasWechatContact |= c.mode.wechat();
            addContactRow(familyCard, c);
            UiStyle.divider(familyCard);
        }
        if (contacts.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("添加家人后，点桌面头像就能拨打。");
            empty.setTextSize(16);
            empty.setTextColor(UiStyle.INK_SECONDARY);
            empty.setLineSpacing(0, 1.35f);
            empty.setPadding(dp(18), dp(16), dp(18), dp(14));
            familyCard.addView(empty);
            UiStyle.divider(familyCard);
        }
        LinearLayout addRow = UiStyle.listRow(familyCard, "＋ 添加家人", null, false,
                v -> editor("", true, "", CallMode.PHONE, "", ""));
        TextView addTitle = (TextView) ((LinearLayout) addRow.getChildAt(0)).getChildAt(0);
        addTitle.setTextColor(UiStyle.BLUE);
        addTitle.setTypeface(Typeface.DEFAULT_BOLD);

        // 4. 广告防护卡
        UiStyle.sectionHeader(page, "广告防护");
        LinearLayout adCard = UiStyle.card(page);
        toggleIn(adCard, "ads", "自动跳过支持应用的开屏广告", false, false);
        UiStyle.divider(adCard);
        bannerSwitch = UiStyle.switchRow(adCard, "关闭横幅广告（试用，需开启开屏广告跳过）", false);
        bannerSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (button.isEnabled() && checked != settings.getBoolean("ad_close_banner", false))
                settings.edit().putBoolean("ad_close_banner", checked).apply();
        });
        UiStyle.divider(adCard);
        adReturnChoices(adCard);
        UiStyle.divider(adCard);
        toggleIn(adCard, "ad_cleanup_recent", "清理误开的后台窗口", false, true);
        UiStyle.disclosure(adCard, "跳转和横幅如何处理？",
                "自动返回会拦截小米跳转提示，微信、支付宝和银行应用除外。\n"
                + "进入商店或安装器时，会尝试暂停下载或取消安装，再返回原应用。开启清理后会移除误开的后台卡片。\n"
                + "关闭横幅可能误触下载，默认关闭。停用开屏广告跳过时会暂停关闭横幅，重新开启后恢复原选择。");
        UiStyle.disclosure(adCard, "支持哪些应用？",
                "抖音、快手、爱奇艺、B站、小红书、知乎、番茄小说、网易云音乐、运动世界。");

        // 5. 声音辅助卡
        UiStyle.sectionHeader(page, "声音辅助");
        LinearLayout soundCard = UiStyle.card(page);
        toggleIn(soundCard, "speaker", "通话时使用免提", true, false);
        UiStyle.divider(soundCard);
        toggleIn(soundCard, "louder", "提高通话音量", true, false);
        UiStyle.divider(soundCard);
        toggleIn(soundCard, "media", "媒体声音辅助", false, false);
        MediaLevel level = MediaBoost.settings(settings);
        if (Build.VERSION.SDK_INT >= 28) {
            UiStyle.divider(soundCard);
            levelSlider(soundCard, MediaBoost.TARGET, "目标电平", " dBFS", MediaLevel.MIN, MediaLevel.MAX, level.target);
            toggleIn(soundCard, MediaBoost.VOICE, "突出人声", false, false);
        }
        levelSlider(soundCard, MediaBoost.GAIN, "增强上限", " dB", 0, MediaLevel.MAX_GAIN, level.gain);
        TextView caution = new TextView(this);
        caution.setText("试听前请先调低音量");
        caution.setTextSize(16);
        caution.setTextColor(UiStyle.INK_SECONDARY);
        caution.setPadding(dp(18), 0, dp(18), 0);
        soundCard.addView(caution);
        previewButton = UiStyle.tintedButton(soundCard, "试听轻声和正常声", v -> playPreview());
        LinearLayout.LayoutParams previewLayout = (LinearLayout.LayoutParams) previewButton.getLayoutParams();
        previewLayout.leftMargin = previewLayout.rightMargin = dp(18);
        previewLayout.bottomMargin = dp(14);
        UiStyle.divider(soundCard);
        status = new TextView(this);
        status.setTextSize(15);
        status.setTextColor(UiStyle.INK_SECONDARY);
        status.setLineSpacing(0, 1.4f);
        status.setPadding(dp(18), dp(14), dp(18), dp(16));
        soundCard.addView(status);
        UiStyle.disclosure(soundCard, "怎样调节声音？",
                (Build.VERSION.SDK_INT >= 28 ? "目标电平越接近 0，声音越响。dBFS 衡量音频信号，不代表耳边音量。\n突出人声可减弱低音对对白的干扰。\n" : "此系统仅支持固定增益。\n")
                + "增强上限决定最多放大多少。连接耳机或蓝牙音箱时会暂停增强。\n通话音量单独控制，挂断后恢复。");
        UiStyle.disclosure(soundCard, "哪些应用支持声音辅助？",
                "媒体外放可自动增强。支持独立音频会话的应用包括抖音、快手、爱奇艺、B站、小红书、知乎、番茄小说和网易云音乐。\n通话支持普通电话、微信语音和视频。");

        // 6. 系统设置快捷入口
        UiStyle.sectionHeader(page, "系统设置");
        LinearLayout sysCard = UiStyle.card(page);
        UiStyle.listRow(sysCard, "无障碍设置", null, true, v -> accessibility());
        UiStyle.divider(sysCard);
        UiStyle.listRow(sysCard, "应用权限", null, true, v -> appSettings());
        UiStyle.divider(sysCard);
        UiStyle.listRow(sysCard, "电源键挂断电话", null, true, v -> {
            toast("请在系统无障碍设置中查找“按电源按钮结束通话”。");
            accessibility();
        });
        UiStyle.disclosure(sysCard, "小米手机需要哪些权限？", "在无障碍设置中开启“家人助手”，再到应用权限中允许“后台弹出界面”和“桌面快捷方式”。");

        updateStatus();
    }

    private void addContactRow(LinearLayout card, FamilyContact c) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(dp(18), dp(16), dp(18), dp(14));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        ImageView image = new ImageView(this);
        image.setImageBitmap(c.avatar());
        UiStyle.clipCircle(image);
        top.addView(image, dp(56), dp(56));

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(14), 0, 0, 0);

        TextView title = new TextView(this);
        title.setText(c.name);
        title.setTextSize(21);
        title.setTextColor(UiStyle.INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        info.addView(title);

        TextView sub = new TextView(this);
        sub.setText(c.method() + " · " + c.target);
        sub.setTextSize(16);
        sub.setTextColor(UiStyle.INK_SECONDARY);
        sub.setPadding(0, dp(2), 0, 0);
        info.addView(sub);

        top.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        block.addView(top);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, dp(12), 0, 0);

        Button pinBtn = UiStyle.compactPill(actions, "添加到桌面", UiStyle.BLUE, UiStyle.BLUE_TINT,
                UiStyle.BLUE_TINT_PRESSED, v -> pin(c));
        LinearLayout.LayoutParams pinLayout = new LinearLayout.LayoutParams(0, -1, 2);
        pinLayout.rightMargin = dp(10);
        pinBtn.setLayoutParams(pinLayout);

        UiStyle.compactPill(actions, "编辑", UiStyle.INK, UiStyle.FILL, UiStyle.BORDER,
                v -> editor(c.key.token, false, c.name, c.mode, c.target, c.photo))
                .setLayoutParams(new LinearLayout.LayoutParams(0, -1, 1));

        block.addView(actions);
        card.addView(block);
    }

    private AdReturnMode adReturnMode() {
        return AdReturnMode.fromPreferences(settings.getBoolean(AdReturnMode.LEGACY_PROMPT_KEY, false),
                settings.getBoolean(AdReturnMode.AUTO_KEY, false));
    }

    private void adReturnChoices(LinearLayout card) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setPadding(dp(18), dp(14), dp(18), dp(16));

        TextView heading = new TextView(this);
        heading.setId(View.generateViewId());
        heading.setText("广告跳转后");
        heading.setTextSize(20);
        heading.setTextColor(UiStyle.INK);
        heading.setPadding(0, 0, 0, dp(12));
        block.addView(heading);

        RadioGroup group = UiStyle.segmentedControl(block);
        group.setId(View.generateViewId());
        heading.setLabelFor(group.getId());
        AdReturnMode selected = adReturnMode();
        for (AdReturnMode mode : AdReturnMode.values()) {
            RadioButton choice = UiStyle.segmentItem(group, mode.label);
            choice.setTag(mode);
            if (mode == selected) group.check(choice.getId());
        }
        group.setOnCheckedChangeListener((choices, id) -> {
            RadioButton choice = choices.findViewById(id);
            if (choice == null) return;
            AdReturnMode mode = (AdReturnMode) choice.getTag();
            settings.edit().remove(AdReturnMode.LEGACY_PROMPT_KEY)
                    .putBoolean(AdReturnMode.AUTO_KEY, mode.automaticEnabled()).apply();
        });
        card.addView(block);
    }

    private void accessibility() {
        try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
        catch (ActivityNotFoundException e) { toast("请在系统设置中搜索“无障碍”。"); }
    }

    private void appSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException e) { toast("请在系统设置的应用管理中打开“家人助手”。"); }
    }

    private void levelSlider(LinearLayout card, String key, String name, String unit, int min, int max, int initial) {
        LinearLayout line = new LinearLayout(this);
        line.setPadding(dp(18), dp(14), dp(18), 0);
        TextView label = new TextView(this);
        label.setTextSize(20);
        label.setTextColor(UiStyle.INK);
        label.setText(name);
        line.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        TextView reading = new TextView(this);
        reading.setTextSize(18);
        reading.setTextColor(UiStyle.BLUE);
        reading.setTypeface(Typeface.DEFAULT_BOLD);
        reading.setGravity(Gravity.END);
        line.addView(reading, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(line, new LinearLayout.LayoutParams(-1, -2));
        SeekBar slider = new SeekBar(this);
        slider.setPadding(dp(18), 0, dp(18), 0);
        android.content.res.ColorStateList accent = android.content.res.ColorStateList.valueOf(UiStyle.BLUE);
        slider.setProgressTintList(accent);
        slider.setThumbTintList(accent);
        slider.setMin(min);
        slider.setMax(max);
        slider.setProgress(initial);
        reading.setText((initial > 0 ? "+" : "") + initial + unit);
        slider.setContentDescription(name + " " + reading.getText());
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            boolean dragging;
            public void onProgressChanged(SeekBar bar, int value, boolean user) {
                String text = (value > 0 ? "+" : "") + value + unit;
                reading.setText(text);
                bar.setContentDescription(name + " " + text);
                if (user && !dragging) settings.edit().putInt(key, value).apply();
            }
            public void onStartTrackingTouch(SeekBar bar) { dragging = true; }
            public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                settings.edit().putInt(key, bar.getProgress()).apply();
            }
        });
        card.addView(slider, new LinearLayout.LayoutParams(-1, dp(52)));
    }

    private void checkPreview() {
        if (previewAudio == null) return;
        try {
            if (previewAudio.getMode() == AudioManager.MODE_NORMAL && !SoundAssist.externalOutput(previewAudio)) return;
        } catch (RuntimeException e) {
            android.util.Log.w("MainActivity", "Cannot verify preview output", e);
        }
        stopPreview();
    }

    private void stopPreview() {
        if (previewTrack == null) return;
        previewHandler.removeCallbacks(endPreview);
        previewHandler.removeCallbacks(pollPreviewMode);
        try { previewTrack.release(); }
        catch (RuntimeException e) { android.util.Log.w("MainActivity", "Cannot release preview", e); }
        previewTrack = null;
        if (previewAudio != null) {
            try { previewAudio.unregisterAudioDeviceCallback(previewDevices); }
            catch (RuntimeException e) { android.util.Log.w("MainActivity", "Cannot remove preview device listener", e); }
            previewAudio = null;
        }
        if (removePreviewModeWatch != null) {
            try { removePreviewModeWatch.run(); }
            catch (RuntimeException e) { android.util.Log.w("MainActivity", "Cannot remove preview mode listener", e); }
            removePreviewModeWatch = null;
        }
        previewButton.setText("试听轻声和正常声");
    }

    private void playPreview() {
        if (previewTrack != null) { stopPreview(); return; }
        AudioManager audio = getSystemService(AudioManager.class);
        try {
            if (audio.getMode() != AudioManager.MODE_NORMAL || audio.isMusicActive() || SoundAssist.externalOutput(audio)) {
                toast("请先结束通话、暂停其他播放并断开外接耳机或音箱");
                return;
            }
            if (audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) { toast("请先打开媒体音量"); return; }
        } catch (RuntimeException e) {
            toast("无法确认声音输出，已取消试听");
            return;
        }
        int rate = 24000;
        short[] samples = new short[rate * 4];
        for (int i = 0; i < samples.length; i++) {
            int phase = i % (rate / 2);
            double fade = Math.min(1, Math.min(phase, rate / 2 - phase) / 600.0);
            int hz = (i / (rate / 2)) % 2 == 0 ? 440 : 554;
            samples[i] = (short) (fade * (i < rate * 2 ? 360 : 2400) * Math.sin(2 * Math.PI * hz * phase / rate));
        }
        try {
            previewTrack = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.length * 2).build();
            if (previewTrack.write(samples, 0, samples.length) != samples.length) throw new IllegalStateException();
            audio.registerAudioDeviceCallback(previewDevices, previewHandler);
            previewAudio = audio;
            if (Build.VERSION.SDK_INT >= 31) {
                AudioTrack track = previewTrack;
                removePreviewModeWatch = WechatAudio.Watch.register(audio, getMainExecutor(), () -> {
                    if (previewTrack == track) stopPreview();
                });
            } else previewHandler.postDelayed(pollPreviewMode, 100);
            checkPreview();
            if (previewTrack == null) return;
            previewTrack.play();
            previewButton.setText("停止试听");
            previewHandler.postDelayed(endPreview, 4200);
        } catch (RuntimeException e) {
            stopPreview();
            toast("未能播放试听音");
        }
    }

    private void toggleIn(LinearLayout card, String key, String label, boolean phoneState, boolean defaultValue) {
        Switch control = UiStyle.switchRow(card, label, settings.getBoolean(key, defaultValue));
        control.setOnCheckedChangeListener((button, enabled) -> {
            if (enabled && phoneState && checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                pendingAudio = key;
                requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE}, PHONE_STATE);
            } else settings.edit().putBoolean(key, enabled).apply();
            updateStatus();
        });
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != PHONE_STATE || pendingAudio == null) return;
        boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        settings.edit().putBoolean(pendingAudio, granted).apply();
        pendingAudio = null;
        AssistService.refreshAssistance();
        home();
        if (!granted) new AlertDialog.Builder(this).setMessage("识别系统电话的通话状态需要电话权限。可在应用设置中授予权限后重新开启。")
                .setNegativeButton("关闭", null).setPositiveButton("应用设置", (d, w) -> startActivity(new Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())))).show();
    }

    private void editor(String id, boolean fresh, String display, CallMode mode, String value, String avatar) {
        contactMode = mode;
        boolean useWechat = mode.wechat();
        editing = id;
        newContact = fresh;
        photo = avatar;
        page(fresh ? "添加家人" : "编辑家人", null, this::home);

        // 居中大头像卡片
        LinearLayout avatarBox = new LinearLayout(this);
        avatarBox.setOrientation(LinearLayout.VERTICAL);
        avatarBox.setGravity(Gravity.CENTER_HORIZONTAL);
        avatarBox.setPadding(0, dp(8), 0, dp(16));
        preview = new ImageView(this);
        UiStyle.clipCircle(preview);
        LinearLayout.LayoutParams imgLp = new LinearLayout.LayoutParams(dp(104), dp(104));
        imgLp.bottomMargin = dp(12);
        avatarBox.addView(preview, imgLp);
        UiStyle.compactPill(avatarBox, "选择家人照片", UiStyle.BLUE, UiStyle.BLUE_TINT, UiStyle.BLUE_TINT_PRESSED, v -> {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE);
            try { startActivityForResult(picker, PICK_PHOTO); }
            catch (ActivityNotFoundException e) { toast("系统未提供照片选择器。"); }
        });
        page.addView(avatarBox);

        // 表单分组卡片
        LinearLayout formCard = UiStyle.card(page);
        formCard.setPadding(dp(18), dp(16), dp(18), dp(18));

        TextView nameLabel = fieldLabel(formCard, "家人称呼");
        name = UiStyle.input(formCard, display, "例如：女儿、儿子、老伴");
        name.setId(View.generateViewId());
        nameLabel.setLabelFor(name.getId());
        refreshPreview();

        TextView modeLabel = fieldLabel(formCard, "联系模式");
        modeLabel.setPadding(0, dp(16), 0, dp(8));
        RadioGroup methods = UiStyle.segmentedControl(formCard);
        for (CallMode choice : CallMode.values()) {
            RadioButton button = UiStyle.segmentItem(methods, choice.label);
            button.setTextSize(17);
            button.setPadding(dp(2), dp(8), dp(2), dp(8));
            button.setTag(choice);
            if (choice == mode) methods.check(button.getId());
        }

        TextView targetLabel = fieldLabel(formCard, useWechat ? "微信中的唯一好友备注" : "电话号码");
        targetLabel.setPadding(0, dp(16), 0, 0);
        target = UiStyle.input(formCard, value, useWechat ? "请输入微信好友备注名" : "请输入手机号或固话");
        target.setInputType(useWechat ? InputType.TYPE_CLASS_TEXT : InputType.TYPE_CLASS_PHONE);
        methods.setOnCheckedChangeListener((group, checked) -> {
            RadioButton selected = group.findViewById(checked);
            CallMode previous = contactMode;
            contactMode = (CallMode) selected.getTag();
            boolean w = contactMode.wechat();
            if (previous.wechat() == w) return;
            targetLabel.setText(w ? "微信中的唯一好友备注" : "电话号码");
            target.setHint(w ? "请输入微信好友备注名" : "请输入手机号或固话");
            target.setText("");
            target.setInputType(w ? InputType.TYPE_CLASS_TEXT : InputType.TYPE_CLASS_PHONE);
        });

        LinearLayout actionBox = new LinearLayout(this);
        actionBox.setOrientation(LinearLayout.VERTICAL);
        actionBox.setPadding(0, dp(14), 0, 0);
        UiStyle.primaryButton(actionBox, "保存并添加到桌面", v -> save(true));
        UiStyle.secondaryButton(actionBox, "仅保存", v -> save(false));
        if (!fresh) {
            Button del = UiStyle.destructiveTintedButton(actionBox, "删除家人", v -> new AlertDialog.Builder(this)
                    .setMessage("删除这位家人？已添加的桌面入口将失效。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("删除", (d, w) -> {
                        FamilyContact c = FamilyContact.load(this, id);
                        FamilyContact.store(this).edit().remove(id).apply();
                        if (c != null) shortcuts.disableShortcuts(Collections.singletonList(c.key.shortcutId), "家人已删除");
                        home();
                    }).show());
            ((LinearLayout.LayoutParams) del.getLayoutParams()).topMargin = dp(16);
        }
        page.addView(actionBox);
    }

    private TextView fieldLabel(LinearLayout parent, String label) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(17);
        view.setTextColor(UiStyle.INK_SECONDARY);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        parent.addView(view);
        return view;
    }

    private void refreshPreview() {
        String label = name.getText().toString().trim();
        preview.setImageBitmap(FamilyContact.avatar(label.isEmpty() ? "家" : label, photo));
    }

    private void save(boolean addToDesktop) {
        String label = name.getText().toString().trim();
        String value = target.getText().toString().trim();
        if (label.isEmpty()) { name.setError("请输入家人称呼"); return; }
        boolean wechat = contactMode.wechat();
        if (!wechat) value = value.replaceAll("[\\s()\\-]", "");
        if (value.isEmpty() || (!wechat && !value.matches("\\+?[0-9]{3,20}"))) {
            target.setError(wechat ? "请输入唯一的微信好友备注" : "请输入有效的电话号码");
            return;
        }
        FamilyContact previous = newContact ? null : FamilyContact.load(this, editing);
        if (!newContact && previous == null) { toast("家人信息已更改或删除，请重新查看。"); home(); return; }
        FamilyContact c = previous;
        if (previous == null || previous.mode != contactMode || !previous.target.equals(value)
                || !previous.name.equals(label) || !previous.photo.equals(photo)) {
            FamilyContactKey key = previous == null ? new FamilyContactKey(UUID.randomUUID().toString(), null)
                    : previous.key.edited();
            c = new FamilyContact(key, label, contactMode, value, photo);
            if (previous != null && !updateShortcut(c)) {
                c = new FamilyContact(key.forNewShortcut(), label, contactMode, value, photo);
                toast("家人已保存，旧桌面图标已失效，请重新添加。");
            }
            c.save(this, previous);
        }
        home();
        if (addToDesktop) pin(c);
    }

    private boolean updateShortcut(FamilyContact contact) {
        try {
            return shortcuts.updateShortcuts(Collections.singletonList(contact.shortcut(this)));
        } catch (IllegalArgumentException | IllegalStateException | SecurityException e) {
            return false;
        }
    }

    private void pinRemoteHelp() {
        android.content.pm.ShortcutInfo help = new android.content.pm.ShortcutInfo.Builder(this, "family_remote_help")
                .setShortLabel("找家人帮忙")
                .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.drawable.help_icon))
                .setIntent(new Intent(Intent.ACTION_VIEW, null, this, RemoteAssistActivity.class)).build();
        requestPin(help);
    }

    private void pin(FamilyContact contact) {
        requestPin(contact.shortcut(this));
    }

    private void requestPin(android.content.pm.ShortcutInfo shortcut) {
        try {
            if (!shortcuts.isRequestPinShortcutSupported()) { toast("当前桌面不支持添加快捷方式。"); return; }
            if (!shortcuts.requestPinShortcut(shortcut, null)) toast("桌面未接受快捷方式请求，可返回家人助手重试。");
        } catch (IllegalStateException | SecurityException e) {
            toast("暂时无法添加到桌面，可返回家人助手重试。");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_PHOTO || result != RESULT_OK || editing == null || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())) { toast("请选择系统照片选择器中的图片。"); return; }
        try (InputStream stream = getContentResolver().openInputStream(uri)) {
            if (stream == null) throw new IOException();
            BitmapRegionDecoder decoder = BitmapRegionDecoder.newInstance(stream, false);
            if (decoder == null) throw new IOException();
            Bitmap cropped;
            try {
                int side = Math.min(decoder.getWidth(), decoder.getHeight());
                int left = (decoder.getWidth() - side) / 2, top = (decoder.getHeight() - side) / 2;
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = Math.max(1, Integer.highestOneBit(side / 192));
                cropped = decoder.decodeRegion(new Rect(left, top, left + side, top + side), options);
            } finally { decoder.recycle(); }
            if (cropped == null) throw new IOException();
            Bitmap thumb = ThumbnailUtils.extractThumbnail(cropped, 192, 192, ThumbnailUtils.OPTIONS_RECYCLE_INPUT);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            if (!thumb.compress(Bitmap.CompressFormat.JPEG, 88, bytes)) throw new IOException();
            photo = Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP);
            refreshPreview();
        } catch (IOException | SecurityException | IllegalArgumentException e) { toast("无法读取该照片，请重新选择。"); }
    }

    @Override public void onBackPressed() {
        if (editing != null) home(); else super.onBackPressed();
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
}
