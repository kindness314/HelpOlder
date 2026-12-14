package cn.helpolder.family;

final class RemoteWindow {
    private RemoteWindow() { }

    static boolean canControl(CharSequence owner, String self) {
        if (owner == null || owner.length() == 0) return false;
        String app = owner.toString();
        return !app.equals(self) && !app.equals("android") && !app.equals("com.android.systemui")
                && !app.equals("com.android.settings") && !app.equals("com.miui.securitycenter")
                && !app.endsWith(".permissioncontroller") && !app.endsWith(".packageinstaller");
    }
}
