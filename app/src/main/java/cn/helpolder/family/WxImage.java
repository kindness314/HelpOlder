package cn.helpolder.family;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import java.util.HashMap;
import cn.helpolder.family.WechatMatch.Frame;

final class WxImage {
    // One shortcut session, one outstanding frame. Only rendered text survives between frames.
    static final class Templates {
        private final HashMap<String, Template> entries = new HashMap<>();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        WechatGlyph get(String text, int size) {
            Template cached = entries.get(text);
            if (cached != null && cached.size == size) return cached.glyph;
            paint.setTextSize(size);
            int width = (int) Math.ceil(paint.measureText(text)) + 10, height = size * 2;
            Bitmap reference = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            int[] pixels = new int[width * height];
            try {
                reference.eraseColor(Color.WHITE);
                new Canvas(reference).drawText(text, 5, size + 4, paint);
                reference.getPixels(pixels, 0, width, 0, 0, width, height);
            } finally { reference.recycle(); }
            WechatGlyph glyph = new WechatGlyph(pixels, width);
            entries.put(text, new Template(size, glyph));
            return glyph;
        }
    }

    private static final class Template {
        final int size;
        final WechatGlyph glyph;

        Template(int size, WechatGlyph glyph) {
            this.size = size;
            this.glyph = glyph;
        }
    }

    private final Bitmap frame;
    private final float scale;
    private final Templates templates;

    WxImage(Bitmap frame, Templates templates) {
        this.frame = frame;
        this.scale = frame.getWidth() / 1220f;
        this.templates = templates;
    }

    private int px(int x) { return Math.round(x * scale); }

    private int[] pixels(int x, int y, int w, int h) {
        Bitmap crop = Bitmap.createBitmap(frame, x, y, w, h);
        try {
            Bitmap copy = crop.copy(Bitmap.Config.ARGB_8888, false);
            if (copy == null) throw new IllegalStateException("Unreadable window crop");
            try {
                int[] pixels = new int[w * h];
                copy.getPixels(pixels, 0, w, 0, 0, w, h);
                return pixels;
            } finally { copy.recycle(); }
        } finally { crop.recycle(); }
    }

    private WechatGlyph region(int x, int y, int right, int end) {
        int left = px(x), top = px(y), width = px(right) - left;
        return new WechatGlyph(pixels(left, top, width, px(end) - top), width);
    }

    private boolean label(WechatGlyph area, String text, int size, int threshold) {
        return !area.empty() && area.matches(templates.get(text, px(size)), 1, 0, threshold);
    }

    private boolean contact(WechatGlyph area, String name, int minimum, int threshold) {
        return !area.empty() && area.matches(templates.get(name, px(52)),
                name.codePointCount(0, name.length()), minimum, threshold);
    }

    Frame home() {
        if (!label(region(350, 2533, 563, 2597), "通讯录", 37, 73)
                || !label(region(680, 2533, 846, 2597), "发现", 37, 73)
                || !label(region(975, 2533, 1150, 2597), "我", 37, 72)) return Frame.MISMATCH;
        if (symbol(1013, 223, 55, false)) return Frame.MATCH;
        return label(region(68, 2533, 237, 2597), "微信", 37, 75) ? Frame.OTHER_TAB : Frame.MISMATCH;
    }

    private boolean symbol(int x, int y, int diameter, boolean plus) {
        int r = px(diameter / 2 + 8), w = 2 * r;
        int[] a = pixels(px(x) - r, px(y) - r, w, w);
        if (!new WechatGlyph(a, w).centered(px(diameter), r)) return false;
        int d = px(diameter / 7);
        for (int i = -d; i <= d; i++) {
            if (WechatGlyph.ink(a[r * w + r + i]) != plus || WechatGlyph.ink(a[(r + i) * w + r]) != plus) return false;
        }
        return true;
    }

    Frame result(String name) {
        // Require a single row and retain both section boundaries for the second frame.
        WechatGlyph next = region(24, 716, 500, 813);
        if (next.empty()) {
            return region(25, 370, 530, 475).empty() && region(198, 495, 1110, 665).empty()
                    ? Frame.BLANK_SEARCH : Frame.MISMATCH;
        }
        boolean groups = label(next, "群聊", 43, 77);
        if (!groups && !label(next, "聊天记录", 43, 80)) return Frame.MISMATCH;
        WechatGlyph header = region(25, 370, 530, 475);
        if (label(header, "联系人", 43, 80)) {
            if (!contact(region(198, 505, 1110, 654), name, 90, 93)) return Frame.MISMATCH;
            return groups ? Frame.CONTACT_GROUPS : Frame.CONTACT_HISTORY;
        }
        if (!label(header, "最常使用", 43, 80)
                || !contact(region(198, 495, 1110, 581), name, 90, 93)
                || !label(region(198, 584, 1110, 665), "联系人", 43, 80)) return Frame.MISMATCH;
        return groups ? Frame.FREQUENT_GROUPS : Frame.FREQUENT_HISTORY;
    }

    Frame chatFrame(WechatMatch.Step stage, String name) {
        if (!symbol(1147, 2519, 82, true)) return Frame.MISMATCH;
        return WechatMatch.chatFrame(stage, chat(name));
    }

    boolean chat(String name) {
        return contact(region(150, 165, 1070, 280), name, 76, 81);
    }

    boolean panel() {
        return label(region(100, 1890, 295, 2010), "相册", 37, 77)
                && label(region(630, 1890, 870, 2010), "视频通话", 37, 80);
    }

    boolean choices() {
        return label(region(516, 2100, 1100, 2220), "视频通话", 52, 90)
                && label(region(516, 2270, 1100, 2390), "语音通话", 52, 90)
                && label(region(255, 2440, 990, 2580), "取消", 52, 90);
    }
}
