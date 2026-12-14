package com.tencent.mm.plugin.voip;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class FixtureVoiceActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        setContentView(screen);
        screen.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1));
        TextView remark = new TextView(this);
        remark.setText(getIntent().getStringExtra("remark"));
        screen.addView(remark);
        TextView status = new TextView(this);
        status.setText("正在等待对方接受邀请");
        screen.addView(status);
        TextView evidence = new TextView(this);
        String kind = getIntent().getBooleanExtra("video", false) ? "QA video" : "QA voice";
        evidence.setText(kind + " invoked");
        screen.addView(evidence);
        Button hangup = new Button(this);
        hangup.setText("挂断");
        hangup.setOnClickListener(v -> {
            status.setVisibility(View.GONE);
            hangup.setVisibility(View.GONE);
            evidence.setText(kind + " completed");
        });
        screen.addView(hangup);
    }
}
