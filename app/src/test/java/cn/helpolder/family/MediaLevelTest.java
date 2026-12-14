package cn.helpolder.family;

public final class MediaLevelTest {
    // Steady-state single-band response outside the knee and noise gate.
    private static float output(MediaLevel p, float input) {
        float excess = Math.max(0, input - p.threshold());
        return input + p.gain - excess + excess / p.ratio();
    }

    public static void main(String[] args) {
        for (int target = -24; target <= -12; target++) {
            for (int gain = 0; gain <= 20; gain++) {
                MediaLevel p = new MediaLevel(target, gain);
                if (output(p, target - gain) != target || Math.abs(output(p, -3) + 3) > 0.001f)
                    throw new AssertionError("incorrect knee or limiter boundary at " + target + "/" + gain);
                float previous = -100;
                for (int input = -55; input <= -3; input++) {
                    float value = output(p, input);
                    if (!(value > previous && value >= input - 0.001f && value <= input + gain + 0.001f)
                            || (gain > 0 && input < -3 && value <= input))
                        throw new AssertionError("invalid compensation at " + target + "/" + gain + "/" + input);
                    previous = value;
                }
                float clarity = p.speechGain(MediaLevel.Band.CLARITY);
                float body = p.speechGain(MediaLevel.Band.BODY);
                float bass = p.speechGain(MediaLevel.Band.BASS);
                float treble = p.speechGain(MediaLevel.Band.TREBLE);
                if (clarity != gain || bass < 0 || treble < 0 || body < 0)
                    throw new AssertionError("invalid speech gain budget");
                if (gain == 0 && (body != 0 || bass != 0 || treble != 0))
                    throw new AssertionError("zero gain must leave spectral balance unchanged");
                if (gain == 20 && (body != gain || p.gate(MediaLevel.Band.BODY) > -72
                        || p.gate(MediaLevel.Band.CLARITY) > -72))
                    throw new AssertionError("quiet speech attenuated at maximum gain");
                if (gain <= 12 && gain > 0 && clarity <= body)
                    throw new AssertionError("lost consonant emphasis at moderate gain");
                if (gain > 0 && !(clarity >= body && body > bass && body > treble && clarity - bass <= 7))
                    throw new AssertionError("speech priority lost at " + gain);
                int current = 0;
                for (int i = 0; i < 12; i++) {
                    int next = p.next(current);
                    if (next < current || next > current + 2 || next > gain) throw new AssertionError("gain jump");
                    current = next;
                }
                if (current != gain) throw new AssertionError("ramp failed");
            }
        }
        MediaLevel p = new MediaLevel(10, 60);
        if (p.gain > 20 || p.target > -12 || new MediaLevel(-80, -4).gain != 0)
            throw new AssertionError("invalid preference escaped bounds");
        MediaLevel.Playback playback = new MediaLevel.Playback();
        playback.changed(true);
        if (playback.canBoost(false, false) || playback.canBoost(true, true))
            throw new AssertionError("unmonitored or external output received global gain");
        if (!playback.canBoost(true, false)) throw new AssertionError("monitored speaker blocked");
        playback.failed();
        if (playback.canBoost(true, false)) throw new AssertionError("failed gain retried on unrelated refresh");
        playback.changed(false);
        if (playback.canBoost(true, false)) throw new AssertionError("stopping playback restarted gain");
        playback.changed(true);
        if (!playback.canBoost(true, false)) throw new AssertionError("new playback could not recover gain");
        System.out.println("MediaLevelTest passed");
    }
}
