package fixture;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Installed only into a disposable emulator with the target package absent. */
public class Fixture extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(0, 400, 0, 0);
        setContentView(page);
        TextView title = new TextView(this);
        page.addView(title);
        if (getPackageName().equals("com.taobao.taobao")) {
            title.setText("QA shopping destination");
            return;
        }
        if (getPackageName().equals("com.xiaomi.market")) {
            title.setText("QA Xiaomi Market");
            if (getClass().getName().endsWith(".JoinActivity")) {
                page.postDelayed(() -> startActivity(new Intent().setClassName(getPackageName(),
                        "com.xiaomi.market.ui.SearchActivityPhone")), 50);
            }
            return;
        }
        if (getPackageName().equals("com.zjwh.android_wh_physicalfitness")) {
            sports(page, title);
            return;
        }
        String mode = getIntent().getStringExtra("mode");
        title.setText("QA video");
        LinearLayout ad = new LinearLayout(this);
        page.addView(ad);
        if (!"ordinary".equals(mode)) ad.setContentDescription("开屏广告");
        if ("close".equals(mode)) {
            Button close = new Button(this);
            close.setText("跳过");
            ad.addView(close);
            close.setOnClickListener(v -> { page.removeView(ad); title.setText("QA ad skipped"); });
            return;
        }
        TextView cue = new TextView(this);
        cue.setText("摇一摇");
        ad.addView(cue);
        Runnable open = () -> startActivity(new Intent().setClassName("com.taobao.taobao", "fixture.Fixture"));
        if ("manual".equals(mode)) {
            Button link = new Button(this);
            link.setText("Open shop");
            page.addView(link, -1, 300);
            link.setOnClickListener(v -> open.run());
        } else ad.postDelayed(open, 1200);
    }

    private void sports(LinearLayout page, TextView title) {
        String mode = getIntent().getStringExtra("mode");
        page.setPadding(0, 30, 0, 0);
        title.setText("QA sports home");
        if (mode != null && mode.startsWith("splash-")) {
            LinearLayout parent = "splash-wrong-container".equals(mode) ? page : group(group(page, "cl_root"), "fl_container");
            LinearLayout area = group(group(parent, "ad_container"), "ad_close_area");
            area.postDelayed(() -> {
                String label = "splash-lookalike".equals(mode) ? "4S | 跳过广告详情" : "4S | 跳过";
                addSplashSkip(area, title, label, !"splash-wrong-id".equals(mode));
                if ("splash-ambiguous".equals(mode)) addSplashSkip(area, title, "3S | 跳过", true);
            }, 200);
            return;
        }
        if (mode != null && mode.startsWith("market")) {
            String activity = "market-wrong".equals(mode) ? "fixture.Fixture" : "com.xiaomi.market.ui.JoinActivity";
            Runnable open = () -> startActivity(new Intent().setClassName("com.xiaomi.market", activity)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            if ("market-tap".equals(mode)) {
                page.setPadding(0, 400, 0, 0);
                Button link = new Button(this);
                link.setText("QA open Market");
                page.addView(link, -1, 300);
                link.setOnClickListener(v -> open.run());
            } else {
                if ("market-delayed".equals(mode)) {
                    page.postDelayed(() -> title.setText("QA sports home updated"), 3300);
                    page.postDelayed(open, 3900);
                } else {
                    page.postDelayed(open, 1000);
                }
            }
            return;
        }
        LinearLayout horizontal = group(group(page, "home_banner"), "fl_banner_native");
        close(group(group(group(horizontal, "ad_container"), "animator_area"), "ad_close_area"),
                "关闭", title, "QA horizontal clicked");
        LinearLayout ordinary = group(group(page, "ad_container"), "ad_close_area");
        close(ordinary, "关闭", title, "QA ordinary clicked");
        LinearLayout wrongLabel = group(group(group(page, "ad_container"), "animator_area"), "ad_close_area");
        close(wrongLabel, "关闭广告后下载", title, "QA wrong label clicked");
        if ("guards".equals(mode)) {
            LinearLayout ambiguous = group(group(group(page, "ad_container"), "animator_area"), "ad_close_area");
            close(ambiguous, "关闭", title, "QA ambiguous clicked");
            close(ambiguous, "关闭", title, "QA ambiguous clicked");
            LinearLayout disabled = group(group(group(page, "ad_container"), "animator_area"), "ad_close_area");
            close(disabled, "关闭", title, "QA disabled clicked").setEnabled(false);
            return;
        }
        if ("duplicates".equals(mode)) {
            LinearLayout overlay = group(page, "ad_container");
            LinearLayout closeArea = group(group(overlay, "animator_area"), "ad_close_area");
            View button = close(closeArea, "关闭", title, "QA duplicate clicked");
            button.setOnClickListener(v -> {
                if ("QA sports home".contentEquals(title.getText())) {
                    title.setText("QA clicked once");
                    TextView change = new TextView(this);
                    change.setText("QA new content event");
                    page.postDelayed(() -> page.addView(change), 250);
                } else title.setText("QA duplicate clicked");
            });
            return;
        }
        if ("unwrapped".equals(mode)) {
            LinearLayout lookalike = sportsStrip(page);
            close(group(lookalike, "ad_close_area"), "关闭", title, "QA direct strip clicked");
            LinearLayout hiddenClose = group(group(group(page, "ad_container"), "animator_area"), "ad_close_area");
            close(hiddenClose, "关闭", title, "QA non-important close clicked")
                    .setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            return;
        }

        LinearLayout overlay = group(page, "ad_container");
        LinearLayout overlayClose = group(group(overlay, "animator_area"), "ad_close_area");
        LinearLayout strip = sportsStrip(page);
        LinearLayout stripClose = group(group(strip, null), "ad_close_area");
        addCards(page, title, strip);
        View stripButton = close(stripClose, "关闭", title, "QA strip out of order");
        stripButton.setOnClickListener(v -> {
            if (page.indexOfChild(overlay) == -1) page.removeView(strip);
            else title.setText("QA strip out of order");
        });
        close(overlayClose, "关闭", title, "QA overlay clicked").setOnClickListener(v -> page.removeView(overlay));
    }

    private void addSplashSkip(LinearLayout area, TextView title, String label, boolean knownId) {
        Button skip = new Button(this);
        if (knownId) skip.setId(resource("tev_countdown"));
        skip.setText(label);
        area.addView(skip, closeLayout(-2, -2));
        skip.setOnClickListener(v -> {
            area.removeView(skip);
            title.setText("QA sports splash skipped");
        });
    }

    private LinearLayout sportsStrip(LinearLayout page) {
        LinearLayout strip = group(page, "ad_container");
        marker(strip, "ad_icon_name");
        marker(strip, "ad_desc");
        marker(strip, "ad_log");
        return strip;
    }

    private void addCards(LinearLayout page, TextView title, LinearLayout strip) {
        LinearLayout firstSlot = group(page, "fl_native");
        View firstClose = cardClose(firstSlot, title);
        firstClose.setOnClickListener(v -> {
            if (page.indexOfChild(strip) != -1) {
                title.setText("QA card out of order");
                return;
            }
            if ("QA first card reappeared".contentEquals(title.getText())) {
                title.setText("QA first card clicked again");
                return;
            }
            firstSlot.setVisibility(View.GONE);
            LinearLayout secondSlot = group(page, "fl_native");
            cardClose(secondSlot, title).setOnClickListener(replacement -> {
                page.removeView(secondSlot);
                firstSlot.setVisibility(View.VISIBLE);
                title.setText("QA first card reappeared");
            });
        });
    }

    private View cardClose(LinearLayout slot, TextView title) {
        LinearLayout card = group(slot, "ad_container");
        marker(group(card, "ad_image_area"), "ad_image");
        marker(card, "ad_log");
        return close(group(card, "ad_close_area"), "关闭", title, "QA card clicked");
    }

    private LinearLayout group(LinearLayout parent, String id) {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        if (id != null) view.setId(resource(id));
        // The real service must request these structural nodes explicitly.
        view.setImportantForAccessibility("ad_container".equals(id)
                ? View.IMPORTANT_FOR_ACCESSIBILITY_YES : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(view);
        return view;
    }

    private void marker(LinearLayout parent, String id) {
        View view = new View(this);
        view.setId(resource(id));
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(view, 15, 15);
    }

    private View close(LinearLayout parent, String label, TextView title, String result) {
        ImageView view = new ImageView(this);
        view.setId(resource("ad_close"));
        view.setContentDescription(label);
        parent.addView(view, closeLayout(50, 50));
        view.setOnClickListener(v -> title.setText(result));
        return view;
    }

    private LinearLayout.LayoutParams closeLayout(int width, int height) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        String mode = getIntent().getStringExtra("mode");
        params.gravity = mode != null && mode.endsWith("-right") ? Gravity.RIGHT : Gravity.LEFT;
        return params;
    }

    private int resource(String name) {
        return getResources().getIdentifier(name, "id", getPackageName());
    }
}
