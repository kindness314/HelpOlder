package cn.helpolder.family;

public final class CallVolumeTest {
    public static void main(String[] args) {
        CallVolume volume = new CallVolume();
        if (volume.confirm(1, 12, 1, 7) || volume.active())
            throw new AssertionError("rejected boost must not own a later manual change to 12");
        if (volume.confirm(1, 12, 2, 12) || volume.active())
            throw new AssertionError("matching volume on another output is not confirmation");
        if (!volume.confirm(1, 12, 1, 12) || !volume.active())
            throw new AssertionError("verified boost missing");
        if (volume.manuallyChanged(2, 5) || volume.manuallyChanged(1, 12))
            throw new AssertionError("unrelated device or unchanged volume cancelled recovery");
        if (!volume.manuallyChanged(1, 9)) throw new AssertionError("manual adjustment ignored");
        if (volume.recovery(1, 1, 12, 12) != CallVolume.Recovery.WAIT)
            throw new AssertionError("ordinary in-call refresh undid the boost");
        volume.clear();
        if (volume.active() || volume.manuallyChanged(1, 10)) throw new AssertionError("stale adjustment");
        if (volume.recovery(1, 2, 12, 12) != CallVolume.Recovery.WAIT
                || volume.recovery(1, 0, 12, 9) != CallVolume.Recovery.WAIT)
            throw new AssertionError("foreign or transient route consumed the pending volume");
        if (volume.recovery(1, 1, 12, 12) != CallVolume.Recovery.RESTORE)
            throw new AssertionError("returning during the same call must restore the original output");
        if (volume.recovery(1, 1, 12, 9) != CallVolume.Recovery.KEEP_MANUAL)
            throw new AssertionError("returning to a manual setting must discard the saved volume");
        System.out.println("CallVolumeTest passed");
    }
}
