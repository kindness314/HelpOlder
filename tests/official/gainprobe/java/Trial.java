package cn.helpolder.qa.gaintrial;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.audiofx.LoudnessEnhancer;

public class Trial extends BroadcastReceiver {
    private static LoudnessEnhancer effect;

    @Override public void onReceive(Context context, Intent intent) {
        try {
            if (effect != null) {
                effect.release();
                effect = null;
            }
            int session = intent.getIntExtra("session", 0);
            if (session > 0) {
                effect = new LoudnessEnhancer(session);
                effect.setTargetGain(300);
                effect.setEnabled(true);
                setResultData(effect.getEnabled() && effect.getTargetGain() == 300 ? "APPLIED" : "FAILED");
            }
        } catch (RuntimeException error) {
            setResultData("FAILED");
        }
    }
}
