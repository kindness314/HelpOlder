package cn.helpolder.family;

final class MediaLevel {
    static final int MIN = -24, MAX = -12, MAX_GAIN = 20;
    static final int DEFAULT_TARGET = -18, DEFAULT_GAIN = 12;
    static final int LIMIT = -3;

    // A failed ramp must not restart on a call tick or device refresh.
    static final class Playback {
        private boolean playing, failed;

        void changed(boolean active) { playing = active; failed = false; }
        void failed() { failed = true; }
        boolean hasFailed() { return failed; }
        boolean canBoost(boolean monitored, boolean external) {
            return monitored && !external && playing && !failed;
        }
    }

    // Reserve the full gain budget for consonants. Scale the contrast down
    // with the user's gain setting so zero gain has no spectral tilt.
    enum Band {
        BASS(300, 7, 320), BODY(1200, 2, 180), CLARITY(4500, 0, 120), TREBLE(22000, 4, 220);

        final int cutoff, cut, release;
        Band(int cutoff, int cut, int release) {
            this.cutoff = cutoff;
            this.cut = cut;
            this.release = release;
        }
    }

    float speechGain(Band band) {
        if (band == Band.BODY && gain > DEFAULT_GAIN) {
            return gain - band.cut * (MAX_GAIN - gain) / (float) (MAX_GAIN - DEFAULT_GAIN);
        }
        return gain - band.cut * Math.min(gain, DEFAULT_GAIN) / (float) DEFAULT_GAIN;
    }

    // Keep weak syllables above the expander as the user raises the gain.
    int gate(Band band) {
        int extra = Math.max(0, gain - DEFAULT_GAIN);
        return band == Band.BODY || band == Band.CLARITY ? -64 - extra : -64;
    }

    final int target, gain;

    MediaLevel(int target, int gain) {
        this.target = Math.max(MIN, Math.min(MAX, target));
        this.gain = Math.max(0, Math.min(MAX_GAIN, gain));
    }

    // Full gain at the knee, tapering to unity at the limiter threshold.
    int threshold() { return target - gain; }
    float ratio() { return (float) (LIMIT - threshold()) / (LIMIT - target); }
    int next(int current) { return Math.min(gain, current + 2); }
}
