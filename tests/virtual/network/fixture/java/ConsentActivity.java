package cn.helpolder.qa.vpn;

import android.app.Activity;
import android.content.Intent;
import android.net.VpnService;
import android.os.Bundle;

public final class ConsentActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) return;
        Intent consent = VpnService.prepare(this);
        if (consent == null) startVpn();
        else startActivityForResult(consent, 1);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 1 && result == RESULT_OK) startVpn();
        else finish();
    }
    private void startVpn() {
        startForegroundService(new Intent(this, TestVpn.class)
                .putExtra("port", getIntent().getIntExtra("port", 0))
                .putExtra("relay", getIntent().getStringExtra("relay")));
        finish();
    }
}
