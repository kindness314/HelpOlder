package cn.helpolder.family;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** 类苹果极简大字风原生 UI 样式工具（零外部依赖，适配长辈大字与大触控区）。 */
final class UiStyle {
    static final int BG = Color.parseColor("#F2F2F7");
    static final int SURFACE = Color.parseColor("#FFFFFF");
    static final int SURFACE_SUBTLE = Color.parseColor("#F7F7FA");
    static final int FILL = Color.parseColor("#E9E9EE");
    static final int BORDER = Color.parseColor("#E5E5EA");
    static final int HAIRLINE = Color.parseColor("#E5E5EA");
    static final int INK = Color.parseColor("#1C1C1E");
    static final int INK_SECONDARY = Color.parseColor("#545A66");
    static final int INK_TERTIARY = Color.parseColor("#8E8E93");
    static final int CHEVRON = Color.parseColor("#626D80");

    static final int BLUE = Color.parseColor("#1559B8");
    static final int BLUE_PRESSED = Color.parseColor("#0062CC");
    static final int BLUE_TINT = Color.parseColor("#EAF3FF");
    static final int BLUE_TINT_PRESSED = Color.parseColor("#D6E7FF");

    static final int GREEN = Color.parseColor("#18784C");
    static final int GREEN_TINT = Color.parseColor("#E9F8EE");
    static final int RED = Color.parseColor("#FF3B30");
    static final int RED_PRESSED = Color.parseColor("#D92B21");
    static final int RED_TINT = Color.parseColor("#FFECEB");
    static final int RED_TINT_PRESSED = Color.parseColor("#FFD9D6");

    private UiStyle() {}

    static int dp(Context c, int n) {
        return Math.round(c.getResources().getDisplayMetrics().density * n);
    }

    static void applySystemBars(Activity activity) {
        Window window = activity.getWindow();
        if (window == null) return;
        window.setStatusBarColor(BG);
        window.setNavigationBarColor(BG);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(light, light);
            }
        } else {
            View decor = window.getDecorView();
            int flags = decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= 27) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            decor.setSystemUiVisibility(flags);
        }
    }

    static LinearLayout createPage(Activity activity, String title, String subtitle, Runnable onBack) {
        activity.setTitle(title);

        ScrollView scroll = new ScrollView(activity);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        if (Build.VERSION.SDK_INT >= 35) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                return WindowInsets.CONSUMED;
            });
        } else {
            scroll.setFitsSystemWindows(true);
        }

        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(activity, 18), dp(activity, onBack != null ? 10 : 20), dp(activity, 18), dp(activity, 40));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2));
        activity.setContentView(scroll);
        applySystemBars(activity);

        if (onBack != null) {
            TextView back = new TextView(activity);
            back.setText("‹ 返回");
            back.setTextSize(20);
            back.setTextColor(BLUE);
            back.setTypeface(Typeface.DEFAULT_BOLD);
            back.setMinHeight(dp(activity, 48));
            back.setGravity(Gravity.CENTER_VERTICAL);
            back.setPadding(dp(activity, 2), dp(activity, 6), dp(activity, 16), dp(activity, 6));
            back.setBackground(selectablePill(activity, Color.TRANSPARENT, FILL, 10));
            back.setOnClickListener(v -> onBack.run());
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
            bp.bottomMargin = dp(activity, 4);
            page.addView(back, bp);
        }

        TextView heading = new TextView(activity);
        heading.setText(title);
        heading.setTextSize(34);
        heading.setTextColor(INK);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setPadding(0, dp(activity, 2), 0, dp(activity, subtitle == null ? 14 : 4));
        page.addView(heading);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = new TextView(activity);
            sub.setText(subtitle);
            sub.setTextSize(16);
            sub.setTextColor(INK_SECONDARY);
            sub.setLineSpacing(0, 1.3f);
            sub.setPadding(0, 0, 0, dp(activity, 14));
            page.addView(sub);
        }

        return page;
    }

    static TextView sectionHeader(LinearLayout page, String text) {
        Context c = page.getContext();
        TextView view = new TextView(c);
        view.setText(text);
        view.setTextSize(21);
        view.setTextColor(INK);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 22);
        lp.bottomMargin = dp(c, 8);
        page.addView(view, lp);
        return view;
    }

    static void disclosure(LinearLayout card, String title, String detail) {
        Context c = card.getContext();
        divider(card);
        TextView action = new TextView(c);
        action.setText(title);
        action.setTextColor(BLUE);
        action.setTextSize(18);
        action.setGravity(Gravity.CENTER_VERTICAL);
        action.setMinHeight(dp(c, 56));
        action.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 10));
        action.setBackground(selectableRect(Color.TRANSPARENT, BLUE_TINT));
        action.setCompoundDrawablePadding(dp(c, 12));
        action.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.expand, 0);
        action.setContentDescription(title + "，展开");
        card.addView(action, new LinearLayout.LayoutParams(-1, -2));
        TextView body = new TextView(c);
        body.setText(detail);
        body.setTextColor(INK_SECONDARY);
        body.setTextSize(17);
        body.setLineSpacing(0, 1.25f);
        body.setPadding(dp(c, 18), 0, dp(c, 18), dp(c, 16));
        body.setVisibility(View.GONE);
        card.addView(body);
        action.setOnClickListener(v -> {
            boolean open = body.getVisibility() != View.VISIBLE;
            body.setVisibility(open ? View.VISIBLE : View.GONE);
            action.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0,
                    open ? R.drawable.collapse : R.drawable.expand, 0);
            action.setContentDescription(title + (open ? "，收起" : "，展开"));
            if (open) body.post(() -> body.requestRectangleOnScreen(
                    new android.graphics.Rect(0, 0, body.getWidth(), body.getHeight())));
        });
    }

    static LinearLayout card(LinearLayout page) {
        Context c = page.getContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(roundRect(c, SURFACE, 18, BORDER, 1));
        box.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 2);
        lp.bottomMargin = dp(c, 6);
        page.addView(box, lp);
        return box;
    }

    static void divider(LinearLayout card) {
        Context c = card.getContext();
        View line = new View(c);
        line.setBackgroundColor(HAIRLINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(c, 1) / 2));
        lp.leftMargin = lp.rightMargin = dp(c, 18);
        card.addView(line, lp);
    }

    static View statusDot(Context c, int color) {
        View dot = new View(c);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        dot.setBackground(d);
        int size = dp(c, 12);
        dot.setLayoutParams(new LinearLayout.LayoutParams(size, size));
        return dot;
    }

    static void setDotColor(View dot, int color) {
        if (dot.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) dot.getBackground()).setColor(color);
        }
    }

    static Switch switchRow(LinearLayout card, String label, boolean checked) {
        Context c = card.getContext();
        Switch control = new Switch(c);
        control.setText(label);
        control.setTextSize(20);
        control.setTextColor(INK);
        control.setMinHeight(dp(c, 66));
        control.setPadding(dp(c, 18), dp(c, 14), dp(c, 18), dp(c, 14));
        control.setSwitchPadding(dp(c, 14));
        control.setSwitchMinWidth(dp(c, 58));
        control.setTrackDrawable(iosSwitchTrack(c));
        control.setThumbDrawable(iosSwitchThumb(c));
        control.setBackground(selectableRect(Color.TRANSPARENT, SURFACE_SUBTLE));
        control.setChecked(checked);
        card.addView(control, new LinearLayout.LayoutParams(-1, -2));
        return control;
    }

    static LinearLayout listRow(LinearLayout card, String title, String subtitle, boolean chevron,
            View.OnClickListener listener) {
        Context c = card.getContext();
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(c, 64));
        row.setPadding(dp(c, 18), dp(c, 14), dp(c, 18), dp(c, 14));
        if (listener != null) {
            row.setBackground(selectableRect(Color.TRANSPARENT, SURFACE_SUBTLE));
            row.setOnClickListener(listener);
        }

        LinearLayout textCol = new LinearLayout(c);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = new TextView(c);
        titleView.setText(title);
        titleView.setTextSize(20);
        titleView.setTextColor(INK);
        textCol.addView(titleView);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView subView = new TextView(c);
            subView.setText(subtitle);
            subView.setTextSize(15);
            subView.setTextColor(INK_SECONDARY);
            subView.setPadding(0, dp(c, 3), 0, 0);
            textCol.addView(subView);
        }
        row.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1));

        if (chevron) {
            TextView arrow = new TextView(c);
            arrow.setText("›");
            arrow.setTextSize(26);
            arrow.setTextColor(CHEVRON);
            arrow.setPadding(dp(c, 10), 0, dp(c, 2), 0);
            row.addView(arrow);
        }
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    static RadioGroup segmentedControl(LinearLayout parent) {
        Context c = parent.getContext();
        RadioGroup group = new RadioGroup(c);
        group.setOrientation(RadioGroup.HORIZONTAL);
        group.setBackground(roundRect(c, FILL, 14, Color.TRANSPARENT, 0));
        int pad = dp(c, 4);
        group.setPadding(pad, pad, pad, pad);
        parent.addView(group, new LinearLayout.LayoutParams(-1, -2));
        return group;
    }

    static RadioButton segmentItem(RadioGroup group, String label) {
        Context c = group.getContext();
        RadioButton item = new RadioButton(c);
        item.setId(View.generateViewId());
        item.setText(label);
        item.setButtonDrawable(null);
        item.setGravity(Gravity.CENTER);
        item.setTextSize(19);
        item.setTypeface(Typeface.DEFAULT_BOLD);
        item.setMinHeight(dp(c, 50));
        item.setPadding(dp(c, 10), dp(c, 8), dp(c, 10), dp(c, 8));
        item.setTextColor(new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{INK, INK_SECONDARY}));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_checked}, roundRect(c, SURFACE, 10, BORDER, 1));
        bg.addState(new int[]{}, roundRect(c, Color.TRANSPARENT, 10, Color.TRANSPARENT, 0));
        item.setBackground(bg);
        group.addView(item, new RadioGroup.LayoutParams(0, -2, 1f));
        return item;
    }

    static Button primaryButton(LinearLayout parent, String label, View.OnClickListener listener) {
        return styledButton(parent, label, Color.WHITE, BLUE, BLUE_PRESSED, 60, 20, true, 16, listener);
    }

    static Button tintedButton(LinearLayout parent, String label, View.OnClickListener listener) {
        return styledButton(parent, label, BLUE, BLUE_TINT, BLUE_TINT_PRESSED, 56, 19, true, 14, listener);
    }

    static Button secondaryButton(LinearLayout parent, String label, View.OnClickListener listener) {
        return styledButton(parent, label, INK, FILL, BORDER, 56, 19, true, 14, listener);
    }

    static Button destructiveButton(LinearLayout parent, String label, View.OnClickListener listener) {
        return styledButton(parent, label, Color.WHITE, RED, RED_PRESSED, 60, 20, true, 16, listener);
    }

    static Button destructiveTintedButton(LinearLayout parent, String label, View.OnClickListener listener) {
        return styledButton(parent, label, RED, RED_TINT, RED_TINT_PRESSED, 56, 19, true, 14, listener);
    }

    static Button compactPill(LinearLayout parent, String label, int textColor, int bgColor, int pressedColor,
            View.OnClickListener listener) {
        Context c = parent.getContext();
        Button btn = new Button(c);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setStateListAnimator(null);
        btn.setTextSize(16);
        btn.setTextColor(textColor);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setMinHeight(dp(c, 48));
        btn.setMinimumHeight(dp(c, 48));
        btn.setMinWidth(0);
        btn.setMinimumWidth(0);
        btn.setPadding(dp(c, 16), dp(c, 6), dp(c, 16), dp(c, 6));
        btn.setBackground(selectablePill(c, bgColor, pressedColor, 21));
        btn.setOnClickListener(listener);
        parent.addView(btn, new LinearLayout.LayoutParams(-2, -2));
        return btn;
    }

    private static Button styledButton(LinearLayout parent, String label, int textColor, int bgColor, int pressedColor,
            int heightDp, int textSp, boolean bold, int radiusDp, View.OnClickListener listener) {
        Context c = parent.getContext();
        Button btn = new Button(c);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setStateListAnimator(null);
        btn.setTextSize(textSp);
        btn.setTextColor(textColor);
        if (bold) btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setMinHeight(dp(c, heightDp));
        btn.setMinimumHeight(dp(c, heightDp));
        btn.setPadding(dp(c, 18), dp(c, 10), dp(c, 18), dp(c, 10));
        btn.setBackground(selectablePill(c, bgColor, pressedColor, radiusDp));
        btn.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 6);
        lp.bottomMargin = dp(c, 4);
        parent.addView(btn, lp);
        return btn;
    }

    static EditText input(LinearLayout parent, String value, String hint) {
        Context c = parent.getContext();
        EditText edit = new EditText(c);
        edit.setSingleLine(true);
        edit.setText(value);
        edit.setHint(hint);
        edit.setHintTextColor(INK_TERTIARY);
        edit.setTextColor(INK);
        edit.setTextSize(20);
        edit.setMinHeight(dp(c, 58));
        edit.setPadding(dp(c, 16), dp(c, 12), dp(c, 16), dp(c, 12));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, roundRect(c, SURFACE, 12, BLUE, 2));
        bg.addState(new int[]{}, roundRect(c, SURFACE_SUBTLE, 12, BORDER, 1));
        edit.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 8);
        lp.bottomMargin = dp(c, 4);
        parent.addView(edit, lp);
        return edit;
    }

    static TextView monoBox(LinearLayout parent, String content) {
        Context c = parent.getContext();
        TextView view = new TextView(c);
        view.setText(content);
        view.setTextSize(16);
        view.setTextColor(INK);
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextIsSelectable(true);
        view.setLineSpacing(0, 1.3f);
        view.setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        view.setBackground(roundRect(c, SURFACE_SUBTLE, 12, BORDER, 1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(c, 8);
        lp.bottomMargin = dp(c, 8);
        parent.addView(view, lp);
        return view;
    }

    static void clipCircle(ImageView image) {
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        image.setClipToOutline(true);
    }

    static GradientDrawable roundRect(Context c, int fillColor, int radiusDp, int strokeColor, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fillColor);
        d.setCornerRadius(dp(c, radiusDp));
        if (strokePx > 0) d.setStroke(strokePx, strokeColor);
        return d;
    }

    private static Drawable selectablePill(Context c, int normal, int pressed, int radiusDp) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, roundRect(c, pressed, radiusDp, Color.TRANSPARENT, 0));
        s.addState(new int[]{}, roundRect(c, normal, radiusDp, Color.TRANSPARENT, 0));
        return s;
    }

    private static Drawable selectableRect(int normal, int pressed) {
        StateListDrawable s = new StateListDrawable();
        GradientDrawable p = new GradientDrawable();
        p.setColor(pressed);
        GradientDrawable n = new GradientDrawable();
        n.setColor(normal);
        s.addState(new int[]{android.R.attr.state_pressed}, p);
        s.addState(new int[]{}, n);
        return s;
    }

    private static Drawable iosSwitchTrack(Context c) {
        int w = dp(c, 58), h = dp(c, 34), r = dp(c, 17);
        GradientDrawable on = new GradientDrawable();
        on.setShape(GradientDrawable.RECTANGLE);
        on.setSize(w, h);
        on.setCornerRadius(r);
        on.setColor(BLUE);

        GradientDrawable off = new GradientDrawable();
        off.setShape(GradientDrawable.RECTANGLE);
        off.setSize(w, h);
        off.setCornerRadius(r);
        off.setColor(Color.parseColor("#DCDCE1"));

        StateListDrawable track = new StateListDrawable();
        track.addState(new int[]{android.R.attr.state_checked}, on);
        track.addState(new int[]{}, off);
        return track;
    }

    private static Drawable iosSwitchThumb(Context c) {
        int d = dp(c, 28);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setSize(d, d);
        circle.setColor(Color.WHITE);
        circle.setStroke(Math.max(1, dp(c, 1)), Color.parseColor("#D4D4D8"));
        int inset = dp(c, 3);
        return new InsetDrawable(circle, inset, inset, inset, inset);
    }
}
