package cn.helpolder.family;

import android.content.SharedPreferences;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.DynamicsProcessing;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Build;
import android.os.Handler;

final class MediaBoost implements Runnable {
    static final String TARGET = "media_target", GAIN = "media_gain", VOICE = "media_voice";
    interface FailureListener { void failed(MediaBoost boost, RuntimeException error); }

    final int session;
    private final FailureListener listener;
    private final Handler handler;
    private final MediaLevel level;
    private final AudioEffect effect;
    private int current;

    static MediaLevel settings(SharedPreferences prefs) {
        return new MediaLevel(prefs.getInt(TARGET, MediaLevel.DEFAULT_TARGET),
                prefs.getInt(GAIN, MediaLevel.DEFAULT_GAIN));
    }

    MediaBoost(int session, SharedPreferences prefs, Handler handler, FailureListener listener) {
        this.session = session;
        this.listener = listener;
        this.handler = handler;
        level = settings(prefs);
        effect = Build.VERSION.SDK_INT >= 28 ? Processor.create(session, level, prefs.getBoolean(VOICE, false))
                : new LoudnessEnhancer(session);
        try {
            apply();
            if (effect.setEnabled(true) != AudioEffect.SUCCESS || !effect.getEnabled())
                throw new IllegalStateException("Media effect disabled");
            handler.postDelayed(this, 60);
        } catch (RuntimeException e) {
            effect.release();
            throw e;
        }
    }

    private void apply() {
        if (Build.VERSION.SDK_INT >= 28) Processor.ramp(effect, current - level.gain);
        else ((LoudnessEnhancer) effect).setTargetGain(current * 100);
    }

    @Override public void run() {
        current = level.next(current);
        try {
            apply();
            if (current < level.gain) handler.postDelayed(this, 60);
        } catch (RuntimeException e) {
            listener.failed(this, e);
        }
    }

    void release() {
        handler.removeCallbacks(this);
        effect.release();
    }

    // Keep API 28 types out of the legacy audio path.
    private static final class Processor {
        static void ramp(AudioEffect effect, int db) {
            ((DynamicsProcessing) effect).setInputGainAllChannelsTo(db);
        }

        private static final MediaLevel.Band[] SPEECH = MediaLevel.Band.values();

        static AudioEffect create(int session, MediaLevel level, boolean voice) {
            int count = voice ? SPEECH.length : 1;
            DynamicsProcessing.Config.Builder config = new DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION, 2, false, 0,
                    true, count, false, 0, true);
            DynamicsProcessing.Mbc compressor = new DynamicsProcessing.Mbc(true, true, count);
            for (int i = 0; i < count; i++) {
                MediaLevel.Band band = SPEECH[i];
                compressor.setBand(i, new DynamicsProcessing.MbcBand(true, voice ? band.cutoff : 22000,
                        5, voice ? band.release : 300, level.ratio(), level.threshold(), 3,
                        voice ? level.gate(band) : -64, 2, 0,
                        voice ? level.speechGain(band) : level.gain));
            }
            config.setMbcAllChannelsTo(compressor);
            config.setLimiterAllChannelsTo(new DynamicsProcessing.Limiter(true, true, 0, 1, 100, 30, MediaLevel.LIMIT, 0));
            config.setInputGainAllChannelsTo(-level.gain);
            return new DynamicsProcessing(0, session, config.build());
        }
    }
}
