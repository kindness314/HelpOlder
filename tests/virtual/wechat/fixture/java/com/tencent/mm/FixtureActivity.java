package com.tencent.mm;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.tencent.mm.plugin.voip.FixtureVoiceActivity;

/** The labels and hierarchy below exercise HelpOlder accessibility matching. */
public class FixtureActivity extends Activity {
    public static final String REMARK = "HelpOlderQAExactRemark";
    private LinearLayout page;
    private String mode;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Intent intent = getIntent();
        String requested = intent.getStringExtra("mode");
        if ("exact".equals(requested) || "duplicate".equals(requested)) {
            getPreferences(MODE_PRIVATE).edit().putString("mode", requested).apply();
        }
        mode = getPreferences(MODE_PRIVATE).getString("mode", "exact");
        home();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void page() {
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setFocusableInTouchMode(true);
        setContentView(page);
        page.requestFocus();
    }

    private TextView label(String value) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(18);
        text.setGravity(Gravity.CENTER_VERTICAL);
        text.setPadding(dp(8), 0, dp(8), 0);
        return text;
    }

    private void action(LinearLayout parent, String value, Runnable run) {
        Button button = new Button(this);
        button.setText(value);
        button.setOnClickListener(v -> run.run());
        parent.addView(button, new LinearLayout.LayoutParams(-1, dp(48)));
    }

    private void spacer() {
        page.addView(new View(this), new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void home() {
        page();
        page.addView(label("HelpOlder QA · fixture home"), -1, dp(44));
        action(page, "搜索", this::search);
        spacer();
        for (String tab : new String[] {"通讯录", "发现", "我"}) {
            page.addView(label(tab), -1, dp(36));
        }
    }

    private void search() {
        page();
        EditText editor = new EditText(this);
        editor.setSingleLine(true);
        editor.setHint("QA remark query");
        editor.setShowSoftInputOnFocus(false);
        page.addView(editor, -1, dp(48));
        page.addView(label("QA scenario: " + mode + " · " + getClass().getSimpleName()), -1, dp(36));
        ContactList results = new ContactList(this);
        results.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        results.setOrientation(LinearLayout.VERTICAL);
        page.addView(results, -1, -2);
        results.addView(label("联系人"), -1, dp(34));
        row(results, REMARK);
        if ("duplicate".equals(mode)) row(results, REMARK);
        else {
            results.addView(label("群聊"), -1, dp(34));
            row(results, REMARK + "Similar");
        }
    }

    private void row(LinearLayout list, String remark) {
        TextView text = label(remark);
        text.setOnClickListener(v -> chat(remark, 0));
        list.addView(text, -1, dp(44));
    }

    protected void chat(String remark, int step) {
        page();
        LinearLayout bar = new LinearLayout(this);
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = label("返回");
        back.setOnClickListener(v -> home());
        bar.addView(back, -2, -1);
        bar.addView(label(remark), new LinearLayout.LayoutParams(0, -1, 1));
        bar.addView(label("聊天信息"), -2, -1);
        page.addView(bar, -1, dp(48));
        page.addView(label("HelpOlder QA · fixture chat"), -1, dp(40));
        spacer();
        action(page, "更多功能按钮", () -> chat(remark, 1));
        if (step == 1) {
            page.addView(label("相册"), -1, dp(40));
            action(page, "音视频通话", () -> chat(remark, 2));
        } else if (step == 2) {
            action(page, "语音通话", () -> startActivity(new Intent(this, FixtureVoiceActivity.class)
                    .putExtra("remark", remark)));
            action(page, "视频通话", () -> startActivity(new Intent(this, FixtureVoiceActivity.class)
                    .putExtra("remark", remark).putExtra("video", true)));
            action(page, "取消", () -> chat(remark, 0));
        }
    }

    private static final class ContactList extends LinearLayout {
        ContactList(Context context) { super(context); }

        @Override public CharSequence getAccessibilityClassName() {
            return "android.widget.ListView";
        }
    }
}
