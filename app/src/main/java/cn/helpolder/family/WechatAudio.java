package cn.helpolder.family;

import android.media.AudioManager;
import java.util.concurrent.Executor;

final class WechatAudio {
    private WechatAudio() {}

    static boolean busy(int mode) {
        return mode == AudioManager.MODE_RINGTONE || mode == AudioManager.MODE_IN_CALL
                || mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_CALL_SCREENING
                || mode == AudioManager.MODE_CALL_REDIRECT || mode == AudioManager.MODE_COMMUNICATION_REDIRECT;
    }

    // Keep the Android 12 listener type out of classes loaded on older phones.
    static final class Watch {
        static Runnable register(AudioManager audio, Executor executor, Runnable interrupt) {
            AudioManager.OnModeChangedListener listener = mode -> {
                if (busy(mode)) interrupt.run();
            };
            audio.addOnModeChangedListener(executor, listener);
            return () -> audio.removeOnModeChangedListener(listener);
        }
    }
}
