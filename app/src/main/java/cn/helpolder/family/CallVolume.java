package cn.helpolder.family;

/** Only a verified change on the original output belongs to the current call. */
final class CallVolume {
    private int route, applied = -1;

    enum Recovery { WAIT, RESTORE, KEEP_MANUAL }

    Recovery recovery(int savedRoute, int device, int savedLevel, int current) {
        if (active() || savedRoute != device) return Recovery.WAIT;
        return current == savedLevel ? Recovery.RESTORE : Recovery.KEEP_MANUAL;
    }

    boolean confirm(int device, int target, int actualDevice, int actual) {
        if (device != actualDevice || target != actual) return false;
        route = device;
        applied = target;
        return true;
    }

    boolean active() { return applied >= 0; }
    boolean onRoute(int device) { return active() && route == device; }
    boolean manuallyChanged(int device, int current) { return onRoute(device) && current != applied; }
    void clear() { applied = -1; }
}
