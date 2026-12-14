package cn.helpolder.qa.vpn;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.VpnService;
import android.os.ParcelFileDescriptor;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

public final class TestVpn extends VpnService {
    private static final String CHANNEL = "virtual-test-vpn";
    private ParcelFileDescriptor tunnel;
    private LocalServerSocket relay;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (tunnel != null) {
            if (intent != null && relay == null) startRelay(intent.getStringExtra("relay"), intent.getIntExtra("port", 0));
            return START_NOT_STICKY;
        }
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Temporary virtual test VPN", NotificationManager.IMPORTANCE_LOW));
        startForeground(77, new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle("Temporary HelpOlder test VPN").setOngoing(true).build());
        // Only the dedicated VPN address is routed. Existing internet traffic remains on the emulator's normal route.
        tunnel = new Builder().setSession("HelpOlder VPN interface QA").setMtu(1280)
                .addAddress("100.96.4.2", 32).addRoute("100.96.4.2", 32).establish();
        if (tunnel == null) stopSelf();
        return START_NOT_STICKY;
    }

    private void startRelay(String address, int port) {
        if (address == null || !address.matches("helpolder-vpn-[a-f0-9]{16}") || port < 1 || port > 65535) return;
        try { relay = new LocalServerSocket(address); }
        catch (IOException error) { return; }
        LocalServerSocket listener = relay;
        new Thread(() -> {
            try {
                while (true) {
                    LocalSocket client = listener.accept();
                    new Thread(() -> connect(client, port), "vpn-test-relay").start();
                }
            } catch (IOException stopped) { }
        }, "vpn-test-accept").start();
    }

    private void connect(LocalSocket client, int port) {
        try (LocalSocket local = client; Socket peer = new Socket()) {
            peer.connect(new InetSocketAddress("100.96.4.2", port), 3000);
            InputStream incoming = local.getInputStream();
            OutputStream outgoing = peer.getOutputStream();
            new Thread(() -> {
                copy(incoming, outgoing);
                try { peer.shutdownOutput(); } catch (IOException ignored) { }
            }, "vpn-test-upload").start();
            copy(peer.getInputStream(), local.getOutputStream());
        } catch (IOException stopped) { }
    }

    private static void copy(InputStream source, OutputStream destination) {
        byte[] buffer = new byte[8192];
        try {
            for (int count; (count = source.read(buffer)) != -1; ) destination.write(buffer, 0, count);
        } catch (IOException stopped) { }
    }

    @Override public void onDestroy() {
        if (relay != null) try { relay.close(); } catch (IOException ignored) { }
        if (tunnel != null) try { tunnel.close(); } catch (IOException ignored) { }
        super.onDestroy();
    }
}
