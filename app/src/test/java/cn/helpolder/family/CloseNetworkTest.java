package cn.helpolder.family;

import java.io.ByteArrayInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Arrays;

public final class CloseNetworkTest {
    public static void main(String[] args) throws IOException {
        CloseNetwork model;
        try (FileInputStream input = new FileInputStream("tools/floating_close.bin")) {
            model = new CloseNetwork(input);
        }
        try {
            new CloseNetwork(new ByteArrayInputStream(new byte[16]));
            throw new AssertionError("invalid weights accepted");
        } catch (IOException expected) { }
        int width = 1080;
        int[] strip = new int[width * 360];
        for (String type : new String[]{"ring", "plus", "line", "cross", "duplicate"}) {
            Arrays.fill(strip, 0xff282828);
            for (int j = -21; j <= 21; j++) for (int i = -21; i <= 21; i++) {
                boolean ink;
                switch (type) {
                    case "ring": ink = Math.abs(Math.hypot(i, j) - 17) < 3; break;
                    case "plus": ink = Math.min(Math.abs(i), Math.abs(j)) <= 3; break;
                    case "line": ink = Math.abs(i + j) <= 3; break;
                    default: ink = Math.abs(Math.abs(i) - Math.abs(j)) <= 3;
                }
                if (ink) {
                    strip[(j + 168) * width + i + 977] = 0xffdddddd;
                    if (type.equals("duplicate")) strip[(j + 168) * width + i + 305] = 0xffdddddd;
                }
            }
            FloatingClose hit = FloatingClose.find(strip, width, 360, 640, model);
            CloseNetwork.Decision expected = type.equals("cross") ? CloseNetwork.Decision.TARGET
                    : type.equals("duplicate") ? CloseNetwork.Decision.MULTIPLE : CloseNetwork.Decision.NO_TARGET;
            if (model.decision != expected) throw new AssertionError(type + " " + model.decision);
            if (type.equals("cross")) {
                if (hit == null || Math.abs(hit.x - 977) > 2 || Math.abs(hit.y - 168) > 2) throw new AssertionError(type);
            } else if (hit != null) throw new AssertionError(type);
        }
        // Nearby strokes can form a convincing X in the middle of a wider text cluster.
        for (int axis : new int[]{1, width}) {
            Arrays.fill(strip, 0xff282828);
            paintCross(strip, width, 977, 168, 0xffdddddd);
            int center = 168 * width + 977;
            for (int i = 20; i <= 35; i++) {
                strip[center + i * axis + 20 * (width / axis)] = 0xffdddddd;
                strip[center - i * axis - 20 * (width / axis)] = 0xffdddddd;
            }
            if (FloatingClose.find(strip, width, 360, 640, model) != null)
                throw new AssertionError("extended lettering mistaken for a close control");
        }
        // Thin rotated strokes can pass one pixel beside a diagonal sample.
        Arrays.fill(strip, 0xff282828);
        for (int j = -21; j <= 21; j++) for (int i = -21; i <= 21; i++) {
            if (Math.abs(Math.abs(i + .075 * j) - Math.abs(j - .075 * i)) < 1.65)
                strip[(j + 168) * width + 977 + i] = 0xffdddddd;
        }
        FloatingClose tilted = FloatingClose.find(strip, width, 360, 640, model);
        if (tilted == null || Math.abs(tilted.x - 977) > 2 || Math.abs(tilted.y - 168) > 2)
            throw new AssertionError("thin tilted cross");
        Arrays.fill(strip, 0xff282828);
        for (int j = -24; j <= 24; j++) for (int i = -24; i <= 24; i++) {
            if (Math.abs(Math.abs(i) + Math.abs(j) - 20) <= 3)
                strip[(j + 168) * width + 977 + i] = 0xffdddddd;
        }
        if (FloatingClose.find(strip, width, 360, 640, model) != null) throw new AssertionError("diamond");
        for (int dimX : new int[]{290, 977}) {
            Arrays.fill(strip, 0xff282828);
            paintCross(strip, width, dimX, 168, 0xff464646);
            if (FloatingClose.find(strip, width, 360, 640, model) != null)
                throw new AssertionError("dim cross cannot authorize a target");
            paintCross(strip, width, 1267 - dimX, 168, 0xffdddddd);
            if (FloatingClose.find(strip, width, 360, 640, model) != null)
                throw new AssertionError("dim competitor ignored");
            FloatingClose template = FloatingClose.find(strip, width, 360, 640);
            if (template == null || Math.abs(template.x - (1267 - dimX)) > 2)
                throw new AssertionError("shadow veto changed template result");
        }
        for (int[] point : new int[][]{{500, 168}, {160, 168}, {290, 66}, {290, 271}}) {
            Arrays.fill(strip, 0xff282828);
            paintCross(strip, width, point[0], point[1], 0xffaaaaaa);
            if (FloatingClose.find(strip, width, 360, 640, model) != null)
                throw new AssertionError("outside glyph promoted");
            if (model.decision != CloseNetwork.Decision.NO_TARGET) throw new AssertionError("stale decision");
            paintCross(strip, width, 977, 168, 0xffdddddd);
            if (FloatingClose.find(strip, width, 360, 640, model) != null)
                throw new AssertionError("outside competitor ignored at " + Arrays.toString(point));
            if (model.decision != CloseNetwork.Decision.OUTSIDE_COMPETITOR) throw new AssertionError(model.decision);
            FloatingClose template = FloatingClose.find(strip, width, 360, 640);
            if (template == null || Math.abs(template.x - 977) > 2)
                throw new AssertionError("outside veto affected template");
        }
        Arrays.fill(strip, 0xff282828);
        for (int j = -55; j <= 55; j++) for (int i = -55; i <= 55; i++) {
            if (Math.abs(Math.abs(i) - Math.abs(j)) <= 2) strip[(168 + j) * width + 977 + i] = 0xffdddddd;
        }
        if (FloatingClose.find(strip, width, 360, 640, model) != null)
            throw new AssertionError("crossing grid lines extend beyond the glyph");
        if (model.decision != CloseNetwork.Decision.CONNECTED_STROKES) throw new AssertionError(model.decision);
        Arrays.fill(strip, 0xff282828);
        paintCross(strip, width, 977, 168, 0xffdddddd);
        for (int j = -41; j <= 41; j++) for (int i = -41; i <= 41; i++) {
            if (Math.abs(Math.hypot(i, j) - 40) <= 1) strip[(168 + j) * width + 977 + i] = 0xffdddddd;
        }
        FloatingClose circled = FloatingClose.find(strip, width, 360, 640, model);
        if (circled == null || Math.abs(circled.x - 977) > 2 || Math.abs(circled.y - 168) > 2)
            throw new AssertionError("isolated cross inside a ring");
        if (Math.abs(circled.radius - 21) > 1)
            throw new AssertionError("measured the classifier patch instead of the enclosed cross");
        Arrays.fill(strip, 0xff282828);
        paintCross(strip, width, 977, 168, 0xffdddddd);
        FloatingClose bare = FloatingClose.find(strip, width, 360, 640, model);
        if (!circled.stableWith(bare)) throw new AssertionError("outline changed apparent glyph size");
        Arrays.fill(strip, 0xff282828);
        for (int j = -30; j <= 30; j++) for (int i = -30; i <= 30; i++) {
            if (Math.abs(Math.abs(i) - Math.abs(j)) <= 4) strip[(168 + j) * width + 977 + i] = 0xffdddddd;
        }
        FloatingClose wide = FloatingClose.find(strip, width, 360, 640, model);
        if (wide == null || Math.abs(wide.x - 977) > 2 || Math.abs(wide.y - 168) > 2)
            throw new AssertionError("wide cross with extended tips");
        Arrays.fill(strip, 0xff282828);
        paintCross(strip, width, 977, 168, 0xffdddddd);
        FloatingClose smaller = FloatingClose.find(strip, width, 360, 640, model);
        if (smaller == null || Math.abs(smaller.radius - 21) > 1 || wide.stableWith(smaller))
            throw new AssertionError("same center but changed stroke extent");
        for (int shift : new int[]{2, 3}) {
            Arrays.fill(strip, 0xff282828);
            paintCross(strip, width, 977 + shift, 168, 0xffdddddd);
            FloatingClose shifted = FloatingClose.find(strip, width, 360, 640, model);
            if (shifted == null || shifted.x - smaller.x != shift || smaller.stableWith(shifted) != (shift == 2))
                throw new AssertionError("position threshold changed at " + shift);
        }
        Arrays.fill(strip, 0xff282828);
        for (int j = -21; j <= 21; j++) for (int i = -21; i <= 21; i++) {
            if (Math.abs(Math.abs(i + .09 * j) - Math.abs(j - .09 * i)) <= 1.15)
                strip[(168 + j) * width + 977 + i] = 0xffdddddd;
        }
        FloatingClose thin = FloatingClose.find(strip, width, 360, 640, model);
        if (thin == null || Math.abs(thin.x - 977) > 2 || Math.abs(thin.y - 168) > 2)
            throw new AssertionError("thin diagonal between samples");
        Arrays.fill(strip, 0xff282828);
        for (int j = -35; j <= 35; j++) {
            Arrays.fill(strip, (168 + j) * width + 255, (168 + j) * width + 290, 0xff797979);
        }
        paintCross(strip, width, 290, 168, 0xffffffff);
        if (FloatingClose.find(strip, width, 360, 640, model) != null)
            throw new AssertionError("uneven candidate promoted");
        paintCross(strip, width, 977, 168, 0xffdddddd);
        if (FloatingClose.find(strip, width, 360, 640, model) != null || model.decision != CloseNetwork.Decision.MULTIPLE)
            throw new AssertionError("uneven competitor ignored");
        // A short line of text behind the disk covers the usual top sample, not the surrounding band.
        Arrays.fill(strip, 0xff606060);
        paintCross(strip, width, 977, 168, 0xffffffff);
        for (int j = -3; j <= 3; j++) {
            int row = (168 - width / 95 + j) * width;
            Arrays.fill(strip, row + 973, row + 982, 0xff141414);
        }
        FloatingClose shadowed = FloatingClose.find(strip, width, 360, 640, model);
        if (shadowed == null || Math.abs(shadowed.x - 977) > 2 || Math.abs(shadowed.y - 168) > 2)
            throw new AssertionError("local shadow hid an isolated cross");
        paintCross(strip, width, 290, 168, 0xffffffff);
        if (FloatingClose.find(strip, width, 360, 640, model) != null || model.decision != CloseNetwork.Decision.MULTIPLE)
            throw new AssertionError("recovered cross must still participate in ambiguity checks");
        FloatingClose.Strip pair = new FloatingClose.Strip(width, 2400, 640, 1000);
        Arrays.fill(pair.pixels(), 0xff282828);
        paintCross(pair.pixels(), width, 977, 168, 0xffdddddd);
        FloatingClose initial = pair.find(model);
        Arrays.fill(pair.pixels(), 0xff282828);
        paintCross(pair.pixels(), width, 290, 168, 0xffdddddd);
        FloatingClose verification = pair.find(model);
        if (initial == null || verification == null || initial.x < 970 || verification.x > 300
                || initial.stableWith(verification)) throw new AssertionError("stale shadow result after overwrite");
        System.out.println("CloseNetworkTest passed");
    }

    private static void paintCross(int[] strip, int width, int x, int y, int color) {
        for (int j = -21; j <= 21; j++) for (int i = -21; i <= 21; i++) {
            if (Math.abs(Math.abs(i) - Math.abs(j)) <= 2) strip[(y + j) * width + x + i] = color;
        }
    }
}
