package com.tencent.mm.ui.chatting;

import android.os.Bundle;
import com.tencent.mm.FixtureActivity;

/** Use the recognized WeChat activity name so a shortcut can safely navigate back. */
public final class ChattingUI extends FixtureActivity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        chat(REMARK, 0);
    }
}
