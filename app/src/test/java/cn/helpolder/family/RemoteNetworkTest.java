package cn.helpolder.family;

import java.net.Inet4Address;
import java.net.InetAddress;

public final class RemoteNetworkTest {
    public static void main(String[] args) throws Exception {
        for (String app : new String[]{null, "", "android", "cn.helpolder.family", "com.miui.securitycenter",
                "com.android.settings", "com.android.systemui", "com.google.android.permissioncontroller",
                "com.miui.packageinstaller", "com.android.permissioncontroller"}) {
            if (RemoteWindow.canControl(app, "cn.helpolder.family")) throw new AssertionError("protected screen");
        }
        if (!RemoteWindow.canControl("org.example.reader", "cn.helpolder.family")) throw new AssertionError("reader");
        check("wlan0", "192.168.1.3", "Wi-Fi");
        check("eth0", "10.0.2.15", "有线局域网");
        check("tun0", "100.64.0.1", "私人 VPN");
        check("tailscale", "100.127.255.254", "私人 VPN");
        check("wg0", "172.16.4.2", "私人 VPN");
        check("rmnet_data0", "100.64.1.9", "");
        check("rmnet_data0", "10.1.2.3", "");
        check("wlan0", "8.8.8.8", "");
        check("tun0", "100.128.0.1", "");
        System.out.println("RemoteNetworkTest passed");
    }

    private static void check(String name, String ip, String expected) throws Exception {
        String actual = RemoteNetwork.label(name, (Inet4Address) InetAddress.getByName(ip));
        if (!expected.equals(actual)) throw new AssertionError(name + " " + ip + " => " + actual);
    }
}
