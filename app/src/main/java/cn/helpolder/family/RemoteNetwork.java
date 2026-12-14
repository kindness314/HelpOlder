package cn.helpolder.family;

import java.net.Inet4Address;
import java.util.Locale;

final class RemoteNetwork {
    private RemoteNetwork() { }

    static String label(String interfaceName, Inet4Address address) {
        String name = interfaceName.toLowerCase(Locale.ROOT);
        byte[] ip = address.getAddress();
        boolean carrierRange = (ip[0] & 255) == 100 && (ip[1] & 192) == 64;
        boolean vpn = name.startsWith("tun") || name.startsWith("wg") || name.startsWith("tailscale");
        if (vpn && (address.isSiteLocalAddress() || carrierRange)) return "私人 VPN";
        if (!address.isSiteLocalAddress()) return "";
        if (name.startsWith("wlan")) return "Wi-Fi";
        if (name.startsWith("eth")) return "有线局域网";
        return "";
    }
}
