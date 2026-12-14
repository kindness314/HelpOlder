package cn.helpolder.family;

/** Tight ink bounds in a cropped ARGB image. No copy of the pixel array. */
final class WechatGlyph {
    private final int[] pixels;
    private final int stride, left, top, width, height;

    WechatGlyph(int[] pixels, int stride) {
        this.pixels = pixels;
        this.stride = stride;
        int x0 = stride, x1 = 0, y0 = pixels.length / stride, y1 = 0;
        for (int i = 0; i < pixels.length; i++) {
            if (!ink(pixels[i])) continue;
            int x = i % stride, y = i / stride;
            x0 = Math.min(x0, x);
            x1 = Math.max(x1, x + 1);
            y0 = Math.min(y0, y);
            y1 = Math.max(y1, y + 1);
        }
        left = x0;
        top = y0;
        width = x1 - x0;
        height = y1 - y0;
    }

    static boolean ink(int color) {
        return ((color >>> 16) & 255) * 3 + ((color >>> 8) & 255) * 6 + (color & 255) < 1860;
    }

    boolean empty() { return width <= 0; }

    boolean centered(int diameter, int center) {
        return Math.abs(width - diameter) <= 4 && Math.abs(height - diameter) <= 4
                && Math.abs(left + width / 2 - center) <= 3 && Math.abs(top + height / 2 - center) <= 3;
    }

    private static final int[] OFFSETS = {0, -1, 1, -2, 2};

    boolean matches(WechatGlyph ref, int cells, int minimum, int threshold) {
        if (empty() || ref.empty() || Math.abs(ref.width - width) > Math.max(4, ref.width / 10)
                || Math.abs(ref.height - height) > 5) return false;
        for (int dy : OFFSETS) {
            offset: for (int dx : OFFSETS) {
                int total = 0, matched = 0;
                // All characters must pass at the same offset. Never realign a single wrong character.
                for (int cell = 0; cell < cells; cell++) {
                    int from = cell * width / cells, to = (cell + 1) * width / cells;
                    int union = 0, both = 0;
                    for (int j = 0; j < height; j++) {
                        int row = (top + j) * stride + left;
                        int v = ref.top + dy + j * ref.height / height;
                        int refRow = v * ref.stride;
                        for (int i = from; i < to; i++) {
                            int u = ref.left + dx + i * ref.width / width;
                            boolean a = ink(pixels[row + i]);
                            boolean b = u >= 0 && u < ref.stride && refRow >= 0 && refRow < ref.pixels.length
                                    && ink(ref.pixels[refRow + u]);
                            if (a || b) union++;
                            if (a && b) both++;
                        }
                    }
                    if (union == 0 || both * 100 < minimum * union) continue offset;
                    total += union;
                    matched += both;
                }
                if (100 * matched >= threshold * total) return true;
            }
        }
        return false;
    }
}
