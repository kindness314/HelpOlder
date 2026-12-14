package cn.helpolder.family;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.telephony.PhoneStateListener;
import android.telephony.TelephonyManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.media.audiofx.AudioEffect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.HashMap;
import java.util.Map;

/** Service-owned. Construct, deliver confirmed WeChat state and close on the main thread. */
public final class SoundAssist {
    private static final String FILE = "settings";
    private static final String MEDIA = "media", SPEAKER = "speaker", LOUDER = "louder";
    private static final String CALL_STATE = "call_state", MEDIA_STATE = "media_state";
    private static final String WAITING = "等待媒体播放";
    private static final String GAIN_FAILED = "媒体增益调整失败，已停止增益，等待重新播放";
    private static final int STREAM = AudioManager.STREAM_VOICE_CALL;

    private final Context context;
    private final SharedPreferences prefs;
    private final AudioManager audio;
    private final TelephonyManager phone;
    private boolean phoneRegistered, phoneFailed, waitingForPermission, offHook;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<Integer, Session> sessions = new HashMap<>();
    private MediaBoost globalEffect;
    private final MediaLevel.Playback playback = new MediaLevel.Playback();
    private boolean playbackRegistered;
    private boolean closed, receiverRegistered, devicesRegistered, wechat, active, suspended;
    private boolean speakerAttempted, volumeAttempted, requestedSpeaker;
    private final CallVolume boost = new CallVolume();
    private String routeResult = "", volumeResult = "";

    private static final class Session {
        final String owner;
        final MediaBoost effect;
        Session(String owner, MediaBoost effect) { this.owner = owner; this.effect = effect; }
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    private static boolean mediaEnabled(Context c) { return preferences(c).getBoolean(MEDIA, false); }
    private static boolean callEnabled(SharedPreferences p) {
        return p.getBoolean(SPEAKER, false) || p.getBoolean(LOUDER, false);
    }

    public static String status(Context c) {
        SharedPreferences p = preferences(c);
        boolean connected = AssistService.isConnected();
        boolean call = callEnabled(p);
        String disconnected = "辅助服务未连接";
        return "媒体：" + (!p.getBoolean(MEDIA, false) ? "已关闭" : connected ? p.getString(MEDIA_STATE, WAITING) : disconnected)
                + "\n通话：" + (!call ? "已关闭" : connected ? p.getString(CALL_STATE, "等待通话") : disconnected)
                + (call ? "\n普通电话：" + (!hasPhonePermission(c) ? "需要授权读取电话状态"
                        : connected ? p.getString("phone_status", "等待监听电话状态") : disconnected) : "")
                + (p.contains("previous_volume") ? "\n有待恢复的通话音量" : "");
    }

    private void state(String key, String value) {
        if (!value.equals(prefs.getString(key, ""))) prefs.edit().putString(key, value).apply();
    }

    private void failure(String key, String message, RuntimeException error) {
        Log.w("SoundAssist", message, error);
        state(key, message);
    }

    private final SharedPreferences.OnSharedPreferenceChangeListener settings = (p, key) -> {
        if (closed) return;
        if (MEDIA.equals(key)) {
            updateMediaReceiver();
            refresh();
        } else if ((MediaBoost.TARGET.equals(key) || MediaBoost.GAIN.equals(key) || MediaBoost.VOICE.equals(key))
                && p.getBoolean(MEDIA, false)) {
            releaseGlobalEffect();
            if (!sessions.isEmpty()) {
                Map<Integer, Session> previous = new HashMap<>(sessions);
                releaseSessions();
                if (!externalOutput()) {
                    for (Map.Entry<Integer, Session> entry : previous.entrySet()) {
                        try { attach(entry.getValue().owner, entry.getKey()); }
                        catch (RuntimeException e) { failure(MEDIA_STATE, "无法更新媒体增益", e); }
                    }
                }
            }
            mediaCount();
        } else if (SPEAKER.equals(key) || LOUDER.equals(key)) {
            phoneFailed = false;
            if (p.getBoolean(key, false)) {
                if (SPEAKER.equals(key)) speakerAttempted = false;
                else volumeAttempted = false;
            }
            refresh();
        }
    };

    public SoundAssist(Context c) {
        context = c.getApplicationContext();
        prefs = preferences(context);
        audio = context.getSystemService(AudioManager.class);
        phone = context.getSystemService(TelephonyManager.class);
        try {
            audio.registerAudioDeviceCallback(devices, handler);
            devicesRegistered = true;
        } catch (RuntimeException e) { failure(CALL_STATE, "设备变化监听不可用", e); }
        updateMediaReceiver();
        prefs.registerOnSharedPreferenceChangeListener(settings);
        refresh();
    }

    static int computeTargetCallVolume(int current, int max) {
        if (max <= 0 || current >= max) return max;
        int floorTarget = Math.round(max * 0.85f);
        return Math.min(max, Math.max(current + 3, floorTarget));
    }

    private final AudioManager.AudioPlaybackCallback playbackCallback = new AudioManager.AudioPlaybackCallback() {
        @Override public void onPlaybackConfigChanged(java.util.List<AudioPlaybackConfiguration> configs) {
            if (closed || !playbackRegistered) return;
            boolean playing = false;
            if (configs != null) {
                for (AudioPlaybackConfiguration cfg : configs) {
                    AudioAttributes attrs = cfg.getAudioAttributes();
                    if (attrs == null) continue;
                    int usage = attrs.getUsage();
                    if (usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME) {
                        playing = true;
                        break;
                    }
                }
            }
            playback.changed(playing);
            syncGlobalMediaBoost();
        }
    };

    private void updateMediaReceiver() {
        if (!prefs.getBoolean(MEDIA, false)) {
            if (receiverRegistered) context.unregisterReceiver(receiver);
            receiverRegistered = false;
            if (playbackRegistered) {
                try { audio.unregisterAudioPlaybackCallback(playbackCallback); }
                catch (RuntimeException ignored) { }
                playbackRegistered = false;
            }
            playback.changed(false);
            releaseGlobalEffect();
            releaseSessions();
            return;
        }
        if (!playbackRegistered) {
            try {
                audio.registerAudioPlaybackCallback(playbackCallback, handler);
                playbackRegistered = true;
                // Seed once. The mixer can still report activity during the final stop callback.
                playback.changed(audio.isMusicActive());
            } catch (RuntimeException e) {
                Log.w("SoundAssist", "AudioPlaybackCallback unavailable", e);
            }
        }
        if (receiverRegistered) {
            syncGlobalMediaBoost();
            return;
        }
        IntentFilter filter = new IntentFilter(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION);
        filter.addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION);
        try {
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, filter,
                    android.Manifest.permission.MODIFY_AUDIO_SETTINGS, handler, Context.RECEIVER_EXPORTED);
            else context.registerReceiver(receiver, filter, android.Manifest.permission.MODIFY_AUDIO_SETTINGS, handler);
            receiverRegistered = true;
            state(MEDIA_STATE, WAITING);
            syncGlobalMediaBoost();
        } catch (RuntimeException e) { failure(MEDIA_STATE, "系统拒绝监听音频会话", e); }
    }

    private static boolean allowed(String owner) {
        return "com.ss.android.ugc.aweme".equals(owner) || "com.smile.gifmaker".equals(owner)
                || "com.qiyi.video".equals(owner) || "tv.danmaku.bili".equals(owner)
                || "com.xingin.xhs".equals(owner) || "com.zhihu.android".equals(owner)
                || "com.dragon.read".equals(owner) || "com.netease.cloudmusic".equals(owner);
    }

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            if (closed || !mediaEnabled(c)) return;
            try {
                String owner = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME);
                int id = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0);
                if (!allowed(owner) || id <= 0) return;
                if (Build.VERSION.SDK_INT >= 34 && getSentFromPackage() != null
                        && !owner.equals(getSentFromPackage())) return;
                Session existing = sessions.get(id);
                if (AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION.equals(intent.getAction())) {
                    if (existing != null && existing.owner.equals(owner)) {
                        sessions.remove(id);
                        existing.effect.release();
                        mediaCount();
                    }
                } else if (AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION.equals(intent.getAction())
                        && existing == null && !externalOutput()) {
                    int content = intent.getIntExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC);
                    if (content != AudioEffect.CONTENT_TYPE_MUSIC && content != AudioEffect.CONTENT_TYPE_MOVIE) return;
                    attach(owner, id);
                }
            } catch (RuntimeException e) { failure(MEDIA_STATE, "系统或播放器未允许处理此音频会话", e); }
        }
    };

    private void attach(String owner, int id) {
        releaseGlobalEffect();
        sessions.put(id, new Session(owner, new MediaBoost(id, prefs, handler, this::gainFailed)));
        mediaCount();
        if (!devicesRegistered) refresh();
    }

    private void syncGlobalMediaBoost() {
        if (closed || !mediaEnabled(context)) {
            releaseGlobalEffect();
            return;
        }
        if (!sessions.isEmpty()) {
            releaseGlobalEffect();
            return;
        }
        boolean external = devicesRegistered && externalOutput();
        if (!playback.canBoost(devicesRegistered, external) || audio.getStreamVolume(AudioManager.STREAM_MUSIC) <= 0) {
            releaseGlobalEffect();
            if (!devicesRegistered) state(MEDIA_STATE, "无法监听输出设备，已停用全局增益");
            else if (external) state(MEDIA_STATE, "检测到外接设备，已停止增益，等待播放器重新开放会话");
            else if (playback.hasFailed()) state(MEDIA_STATE, GAIN_FAILED);
            else if (receiverRegistered || playbackRegistered) state(MEDIA_STATE, WAITING);
            return;
        }
        if (globalEffect != null) return;
        try {
            globalEffect = new MediaBoost(0, prefs, handler, this::gainFailed);
            state(MEDIA_STATE, boostStatus() + "（外放播放中）");
        } catch (RuntimeException e) {
            failure(MEDIA_STATE, "系统未启用音频增益", e);
        }
    }

    private void gainFailed(MediaBoost effect, RuntimeException error) {
        if (effect == globalEffect) {
            releaseGlobalEffect();
        } else {
            Session session = sessions.get(effect.session);
            if (session == null || session.effect != effect) return;
            sessions.remove(effect.session);
            try { effect.release(); }
            catch (RuntimeException e) { Log.w("SoundAssist", "Release session effect failed", e); }
        }
        playback.failed();
        failure(MEDIA_STATE, sessions.isEmpty() ? GAIN_FAILED
                : "部分媒体增益调整失败，仍在增强的会话数 " + sessions.size(), error);
    }

    private void releaseGlobalEffect() {
        if (globalEffect == null) return;
        try { globalEffect.release(); }
        catch (RuntimeException e) { Log.w("SoundAssist", "Release global effect failed", e); }
        globalEffect = null;
    }

    private String boostStatus() {
        MediaLevel level = MediaBoost.settings(prefs);
        return Build.VERSION.SDK_INT >= 28
                ? "自动调节中，目标 " + level.target + " dBFS，最多 +" + level.gain + " dB"
                : "已启用 " + level.gain + " dB 限幅增益";
    }

    private void mediaCount() {
        if (sessions.isEmpty()) {
            syncGlobalMediaBoost();
        } else {
            state(MEDIA_STATE, boostStatus() + "，会话数 " + sessions.size());
        }
    }

    private void releaseSessions() {
        for (Session s : sessions.values()) {
            try { s.effect.release(); }
            catch (RuntimeException e) { failure(MEDIA_STATE, "释放音效失败", e); }
        }
        sessions.clear();
    }

    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) { refresh(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { refresh(); }
    };
    private final Runnable tick = this::refresh;

    private boolean externalOutput() {
        return externalOutput(audio);
    }

    static boolean externalOutput(AudioManager audio) {
        for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            switch (d.getType()) {
                case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
                case AudioDeviceInfo.TYPE_USB_HEADSET: case AudioDeviceInfo.TYPE_HEARING_AID:
                case AudioDeviceInfo.TYPE_BLE_HEADSET: case AudioDeviceInfo.TYPE_BLE_SPEAKER:
                case AudioDeviceInfo.TYPE_BLE_BROADCAST: case AudioDeviceInfo.TYPE_USB_DEVICE:
                case AudioDeviceInfo.TYPE_USB_ACCESSORY: case AudioDeviceInfo.TYPE_LINE_ANALOG:
                    return true;
                default: break;
            }
        }
        return false;
    }

    public void setWechatCall(boolean confirmed) {
        if (wechat != confirmed) { wechat = confirmed; refresh(); }
    }

    private PhoneStateListener phoneListener;

    private static boolean hasPhonePermission(Context context) {
        return context.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void unregisterPhoneListener() {
        PhoneStateListener listener = phoneListener;
        phoneListener = null;
        phoneRegistered = offHook = false;
        if (listener == null) return;
        try { phone.listen(listener, PhoneStateListener.LISTEN_NONE); }
        catch (RuntimeException e) { failure("phone_status", "无法停止监听电话状态", e); }
    }

    private void updatePhoneListener() {
        boolean enabled = callEnabled(prefs);
        boolean permitted = hasPhonePermission(context);
        waitingForPermission = enabled && !permitted;
        if (!enabled || !permitted) {
            unregisterPhoneListener();
            phoneFailed = false;
            if (enabled) state("phone_status", "需要授权读取电话状态");
        } else if (!phoneRegistered && !phoneFailed) {
            try {
                if (phone == null) { phoneFailed = true; state("phone_status", "设备没有电话服务"); return; }
                phoneListener = new PhoneStateListener() {
                    @Override public void onCallStateChanged(int state, String unusedNumber) {
                        if (closed || phoneListener != this || !phoneRegistered) return;
                        offHook = state == TelephonyManager.CALL_STATE_OFFHOOK;
                        refresh();
                    }
                };
                phone.listen(phoneListener, PhoneStateListener.LISTEN_CALL_STATE);
                phoneRegistered = true;
                state("phone_status", "已监听电话状态");
            } catch (RuntimeException e) {
                unregisterPhoneListener();
                phoneFailed = true;
                failure("phone_status", "无法监听电话状态", e);
            }
        }
    }

    private int route() {
        if (Build.VERSION.SDK_INT >= 31) {
            AudioDeviceInfo d = audio.getCommunicationDevice();
            return d == null ? 0 : d.getType();
        }
        return audio.isSpeakerphoneOn() ? AudioDeviceInfo.TYPE_BUILTIN_SPEAKER : AudioDeviceInfo.TYPE_BUILTIN_EARPIECE;
    }

    void refresh() {
        if (closed) return;
        handler.removeCallbacks(tick);
        try {
            updatePhoneListener();
            boolean callEnabled = callEnabled(prefs);
            if (!active && sessions.isEmpty() && globalEffect == null && !(callEnabled && (wechat || offHook)) && !prefs.contains("previous_volume")) {
                suspended = false;
                state(CALL_STATE, "等待系统电话或微信通话");
                syncGlobalMediaBoost();
                return;
            }
            boolean external = externalOutput();
            if (external && (!sessions.isEmpty() || globalEffect != null)) {
                releaseGlobalEffect();
                releaseSessions();
                state(MEDIA_STATE, "检测到外接设备，已停止增益，等待播放器重新开放会话");
            } else {
                syncGlobalMediaBoost();
            }
            int mode = audio.getMode();
            boolean calling = callEnabled && ((phoneRegistered && offHook && mode == AudioManager.MODE_IN_CALL)
                    || (wechat && mode == AudioManager.MODE_IN_COMMUNICATION));
            if (!calling || external) {
                suspended = calling && (suspended || external);
                if (active) {
                    try { restoreVolume(external); }
                    finally {
                        releaseSpeaker();
                        active = false;
                    }
                } else if (!external) recoverVolume();
                state(CALL_STATE, suspended ? "已连接过外接设备，本次通话保留用户设置" : "等待系统电话或微信通话");
                return;
            }
            // A suspended call may return to the boosted output before hangup.
            if (!boost.active()) recoverVolume();
            if (suspended) return;
            if (!active) {
                active = true;
                speakerAttempted = volumeAttempted = false;
                routeResult = volumeResult = "";
            }
            int currentRoute = route();
            if (boost.active() && !boost.onRoute(currentRoute)) {
                // Keep the saved volume pending until the original call route returns.
                boost.clear();
                volumeAttempted = true;
                volumeResult = "音频路线已切换，保留用户设置";
            } else if (boost.active() && boost.manuallyChanged(currentRoute, audio.getStreamVolume(STREAM))) {
                discardVolume();
                volumeResult = "保留手动音量";
            }
            if (requestedSpeaker && currentRoute != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) {
                releaseSpeaker();
                routeResult = "保留当前音频路线";
                volumeAttempted = true;
            }
            if (!prefs.getBoolean(SPEAKER, false) && requestedSpeaker) {
                try { restoreVolume(false); }
                finally { releaseSpeaker(); }
                routeResult = "";
                return;
            }
            if (prefs.getBoolean(SPEAKER, false) && !speakerAttempted) {
                speakerAttempted = true;
                if (currentRoute == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
                    restoreVolume(false);
                    requestedSpeaker = requestSpeaker();
                    routeResult = requestedSpeaker ? "已请求免提" : "系统未允许切换免提";
                    if (requestedSpeaker) return;
                } else routeResult = "保留当前音频路线";
            }
            if (!prefs.getBoolean(LOUDER, false)) {
                restoreVolume(false);
                volumeResult = "";
            } else if (!volumeAttempted) {
                volumeAttempted = true;
                increaseVolume();
            }
            state(CALL_STATE, ("通话中 " + routeResult + " " + volumeResult).trim());
        } catch (RuntimeException e) { failure(CALL_STATE, "系统未允许读取或调整通话声音", e); }
        finally {
            if (active || (callEnabled(prefs) && (offHook || wechat)) || (!devicesRegistered && !sessions.isEmpty())) {
                handler.postDelayed(tick, 900);
            } else if (waitingForPermission) {
                // Grants made in system settings need not recreate the service.
                handler.postDelayed(tick, 15000);
            }
        }
    }

    private boolean requestSpeaker() {
        if (Build.VERSION.SDK_INT >= 31) {
            for (AudioDeviceInfo d : audio.getAvailableCommunicationDevices()) {
                if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) return audio.setCommunicationDevice(d);
            }
            return false;
        }
        audio.setSpeakerphoneOn(true);
        return audio.isSpeakerphoneOn();
    }

    private void releaseSpeaker() {
        if (!requestedSpeaker) return;
        if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice();
        else if (audio.isSpeakerphoneOn()) audio.setSpeakerphoneOn(false);
        requestedSpeaker = false;
    }

    private void increaseVolume() {
        int device = route();
        if (device != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER && device != AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
            volumeResult = "当前输出设备不调整音量";
            return;
        }
        if (boost.onRoute(device)) return;
        int current = audio.getStreamVolume(STREAM);
        int max = audio.getStreamMaxVolume(STREAM);
        int target = computeTargetCallVolume(current, max);
        if (current >= target) { volumeResult = "已达最大通话音量"; return; }
        if (prefs.contains("previous_volume")) {
            volumeResult = "等待恢复原设备音量";
            return;
        }
        audio.setStreamVolume(STREAM, target, 0);
        int actual = audio.getStreamVolume(STREAM);
        if (!boost.confirm(device, target, route(), actual)) {
            volumeResult = "未确认通话音量提升";
            return;
        }
        prefs.edit().putInt("previous_volume", current).putInt("applied_volume", target)
                .putInt("volume_route", device).apply();
        volumeResult = "已提升通话音量（" + current + "→" + target + "/" + max + "）";
    }

    private void discardVolume() {
        boost.clear();
        prefs.edit().remove("previous_volume").remove("applied_volume").remove("volume_route").apply();
    }

    private void restoreVolume(boolean external) {
        boost.clear();
        if (!external) recoverVolume();
    }

    private void recoverVolume() {
        if (!prefs.contains("previous_volume")) return;
        CallVolume.Recovery action = boost.recovery(prefs.getInt("volume_route", -1), route(),
                prefs.getInt("applied_volume", -1), audio.getStreamVolume(STREAM));
        if (action == CallVolume.Recovery.WAIT) return;
        if (action == CallVolume.Recovery.RESTORE) {
            int previous = prefs.getInt("previous_volume", 0);
            audio.setStreamVolume(STREAM, previous, 0);
            if (audio.getStreamVolume(STREAM) != previous) return;
        }
        discardVolume();
    }

    public void close() {
        if (closed) return;
        closed = true;
        handler.removeCallbacks(tick);
        prefs.unregisterOnSharedPreferenceChangeListener(settings);
        unregisterPhoneListener();
        if (receiverRegistered) context.unregisterReceiver(receiver);
        if (playbackRegistered) {
            try { audio.unregisterAudioPlaybackCallback(playbackCallback); }
            catch (RuntimeException ignored) { }
            playbackRegistered = false;
        }
        if (devicesRegistered) audio.unregisterAudioDeviceCallback(devices);
        releaseGlobalEffect();
        releaseSessions();
        state(MEDIA_STATE, "辅助服务已停止");
        state(CALL_STATE, "辅助服务已停止");
        state("phone_status", "辅助服务已停止");
        try { restoreVolume(externalOutput()); }
        catch (RuntimeException e) { failure(CALL_STATE, "恢复通话音量失败", e); }
        try { releaseSpeaker(); }
        catch (RuntimeException e) { failure(CALL_STATE, "系统拒绝恢复通话路线", e); }
    }
}
