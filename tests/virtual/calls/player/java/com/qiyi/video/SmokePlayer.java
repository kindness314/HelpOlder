package com.qiyi.video;

import android.app.Activity;
import android.app.BroadcastOptions;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.audiofx.AudioEffect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public final class SmokePlayer extends Activity {
    private static final String TARGET = "cn.helpolder.family";
    private static final String OPEN = "com.qiyi.video.smoke.OPEN";
    private static final String CLOSE = "com.qiyi.video.smoke.CLOSE";
    private static final int RATE = 48000;
    private static final int FRAMES = RATE / 10;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private AudioTrack track;
    private int announcedSession;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView label = new TextView(this);
        label.setText(R.string.app_name);
        setContentView(label);
        handle(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handle(intent);
    }

    private void handle(Intent intent) {
        String token = intent.getStringExtra("token");
        if (token == null || !token.matches("[0-9a-f]{32}")) return;
        try {
            close();
            if (OPEN.equals(intent.getAction())) {
                startTrack(token);
            } else if (CLOSE.equals(intent.getAction())) {
                report(token, "CLOSED");
                finish();
            }
        } catch (RuntimeException failure) {
            report(token, "ERROR " + failure.getClass().getSimpleName());
        }
    }

    private void startTrack(String token) {
        short[] tone = new short[FRAMES];
        for (int i = 0; i < tone.length; i++) {
            tone[i] = (short) (900 * Math.sin(2 * Math.PI * 440 * i / RATE));
        }
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(FRAMES * 2).build();
        int session = track.getAudioSessionId();
        if (session <= 0 || track.write(tone, 0, tone.length) != tone.length
                || track.setLoopPoints(0, FRAMES, -1) != AudioTrack.SUCCESS) {
            throw new IllegalStateException("Unable to initialize a looping audio session");
        }
        track.play();
        handler.postDelayed(() -> announce(token, session, 0), 200);
        handler.postDelayed(this::close, 90000);
    }

    private void announce(String token, int session, int attempts) {
        if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING || track.getPlaybackHeadPosition() <= 0) {
            if (attempts < 14) {
                handler.postDelayed(() -> announce(token, session, attempts + 1), 200);
            } else {
                report(token, "ERROR AudioTrackDidNotAdvance");
                close();
            }
            return;
        }
        try {
            broadcast(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION, session);
            announcedSession = session;
            report(token, "PLAYING " + session);
        } catch (RuntimeException failure) {
            close();
            report(token, "ERROR " + failure.getClass().getSimpleName());
        }
    }

    private void broadcast(String action, int session) {
        Intent intent = new Intent(action).setPackage(TARGET)
                .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session)
                .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, getPackageName())
                .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC);
        if (Build.VERSION.SDK_INT >= 34) {
            sendBroadcast(intent, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle());
        } else {
            sendBroadcast(intent);
        }
    }

    private void close() {
        handler.removeCallbacksAndMessages(null);
        try {
            if (announcedSession > 0) broadcast(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION, announcedSession);
        } finally {
            announcedSession = 0;
            if (track != null) {
                track.release();
                track = null;
            }
        }
    }

    private void report(String token, String state) {
        AtomicFile result = new AtomicFile(new File(getFilesDir(), "smoke-result"));
        FileOutputStream stream = null;
        try {
            stream = result.startWrite();
            stream.write((token + " " + state + "\n").getBytes(StandardCharsets.US_ASCII));
            result.finishWrite(stream);
        } catch (IOException error) {
            result.failWrite(stream);
            throw new IllegalStateException("Unable to write fixture status", error);
        }
    }

    @Override protected void onDestroy() {
        try {
            close();
        } finally {
            super.onDestroy();
        }
    }
}
