package cn.helpolder.family;

import java.util.Arrays;

public final class WechatGlyphTest {
    private static final int WIDTH = 8 * 20;

    private static boolean matches(int[] actual, int[] expected, int count, int floor, int threshold) {
        return new WechatGlyph(actual, WIDTH).matches(new WechatGlyph(expected, WIDTH), count, floor, threshold);
    }

    public static void main(String[] args) {
        int[] expected = new int[WIDTH * 20];
        Arrays.fill(expected, 0xffffffff);
        for (int i = 0; i < expected.length; i++) {
            int x = i % 20, y = i / WIDTH;
            if (x == 9 || x == 10 || (x >= 2 && x <= 17 && (y == 8 || y == 9))) expected[i] = 0xff000000;
        }
        int[] actual = expected.clone();
        if (!matches(actual, expected, 8, 90, 100)) throw new AssertionError("exact name");
        actual[3 * WIDTH + 9] = 0xffffffff;
        if (!matches(actual, expected, 8, 90, 93)) throw new AssertionError("one noisy pixel");
        for (int glyph : new int[]{0, 3, 7}) {
            System.arraycopy(expected, 0, actual, 0, expected.length);
            for (int y = 12; y < 16; y++) for (int x = 13; x < 17; x++)
                actual[y * WIDTH + glyph * 20 + x] = 0xff000000;
            if (!matches(actual, expected, 1, 0, 93)) throw new AssertionError("fixture lacks whole-name ambiguity");
            if (matches(actual, expected, 8, 90, 93)) throw new AssertionError("changed glyph " + glyph);
        }
        Arrays.fill(actual, 0xffffffff);
        if (matches(actual, expected, 8, 90, 93)) throw new AssertionError("blank region");
        System.out.println("WechatGlyphTest passed");
    }
}
