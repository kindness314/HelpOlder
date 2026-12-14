package cn.helpolder.family;

import java.util.Arrays;

public final class FloatingCloseTest {
    private static final int WIDTH = 1220;
    private static void cross(int[] pixels, int x, int y, int radius) {
        for (int j = -radius; j <= radius; j++) {
            for (int i = -radius; i <= radius; i++) {
                if (Math.abs(Math.abs(i) - Math.abs(j)) <= radius / 7)
                    pixels[(y + j) * WIDTH + x + i] = 0xfff2a6be;
            }
        }
    }

    private static void ring(FloatingClose.Strip strip, int x, int y, boolean arms) {
        int[] data = strip.pixels();
        x -= strip.left;
        y -= strip.top;
        for (int j = -38; j <= 38; j++) for (int i = -38; i <= 38; i++) {
            int d = i*i + j*j;
            if ((d >= 35*35 && d <= 38*38) || (arms && Math.max(Math.abs(i), Math.abs(j)) <= 14
                    && Math.abs(Math.abs(i) - Math.abs(j)) <= 3)) data[(y+j)*strip.width+x+i] = 0xffffffff;
        }
    }

    private static void videoControls() {
        FloatingClose.Strip strip = FloatingClose.Strip.video(WIDTH, 2656);
        int[] p = strip.pixels();
        Arrays.fill(p, 0xffbdbdbd);
        ring(strip, 1083, 374, false);
        if (strip.findVideoClose() != null) throw new AssertionError("empty ring");
        ring(strip, 1083, 374, true);
        FloatingClose hit = strip.findVideoClose();
        if (hit == null || Math.abs(hit.x - 1083) > 2 || Math.abs(hit.y + strip.top - 374) > 2)
            throw new AssertionError("outlined close missed");
        ring(strip, 1037, 570, true);
        if (strip.findVideoClose() != null) throw new AssertionError("two outlined closes across heights");
        Arrays.fill(p, 0xffbdbdbd);
        ring(strip, 1037, 570, true);
        FloatingClose lower = strip.findVideoClose();
        if (lower == null || Math.abs(lower.x - 1037) > 2 || Math.abs(lower.y + strip.top - 570) > 2
                || hit.stableWith(lower)) throw new AssertionError("lower close missed or stale coordinates reused");
        Arrays.fill(p, 0xffbdbdbd);
        ring(strip, 940, 378, true);
        if (strip.findVideoClose() == null || hit.stableWith(strip.findVideoClose()))
            throw new AssertionError("moved close treated as stable");
        Arrays.fill(p, 0xffbdbdbd);
        ring(strip, 880, 374, true);
        if (strip.findVideoClose() != null) throw new AssertionError("content outside right quarter mistaken for close");
    }

    private static void observationBudget() {
        FloatingClose.Observation video = new FloatingClose.Observation(true, 1000);
        if (!video.reserve(1650) || !video.reserve(2650) || !video.reserve(3650)
                || !video.reserve(4650) || !video.reserve(5650) || !video.reserve(6650)
                || video.reserve(6800)) throw new AssertionError("unbounded video capture");
        FloatingClose.Observation floating = new FloatingClose.Observation(false, 1000);
        if (!floating.reserve(1650) || !floating.reserve(2650) || floating.reserve(2750))
            throw new AssertionError("floating capture may restart once");
        FloatingClose.Observation delayed = new FloatingClose.Observation(true, 1000);
        if (delayed.reserve(999) || !delayed.reserve(7000) || delayed.reserve(7001)
                || !delayed.active(8300) || delayed.active(8301)) throw new AssertionError("stale window after sleep");
        if (!delayed.retryThrottle() || delayed.retryThrottle()) throw new AssertionError("screenshot backoff repeated");
    }

    private static void capturePairs() {
        int height = WIDTH / 3;
        FloatingClose.Strip a = new FloatingClose.Strip(WIDTH, 2656, 780, 900);
        FloatingClose.Strip b = new FloatingClose.Strip(WIDTH, 2656, 780, 900);
        if (!a.accepts(WIDTH, 2656) || a.top != 900 - height || a.height != height)
            throw new AssertionError("incorrect local crop");
        if (a.accepts(WIDTH - 1, 2656) || a.accepts(WIDTH, 2655)
                || new FloatingClose.Strip(WIDTH, 2656, 780, height - 1).accepts(WIDTH, 2656)
                || new FloatingClose.Strip(WIDTH, 2656, 780, 2657).accepts(WIDTH, 2656))
            throw new AssertionError("changed window or incomplete crop accepted");
        int[] firstPixels = a.pixels();
        Arrays.fill(firstPixels, 0xffea3960);
        cross(firstPixels, 1161, 210, 24);
        FloatingClose first = a.find(null);
        Arrays.fill(b.pixels(), 0xffea3960);
        cross(b.pixels(), 420, 210, 24);
        if (first == null || !first.stableWith(a.find(null)) || b.find(null) == null || first.stableWith(b.find(null)))
            throw new AssertionError("interleaved windows shared pixels");
        int[] verification = a.pixels();
        if (verification != firstPixels || verification.length != WIDTH * height)
            throw new AssertionError("verification did not reuse the exact crop");
        Arrays.fill(verification, 0xffea3960);
        if (a.find(null) != null || first.x != 1161 || b.find(null) == null)
            throw new AssertionError("stale detection or overwritten neighboring frame");
    }

    public static void main(String[] args) {
        capturePairs();
        observationBudget();
        videoControls();
        int[] icon = new int[81 * 81];
        Arrays.fill(icon, 0xffeeeeee);
        for (int y = -37; y <= 37; y++) for (int x = -37; x <= 37; x++)
            if (x*x + y*y <= 37*37) icon[(40+y)*81+40+x] = 0xff909090;
        if (FloatingClose.bannerX(icon, 81)) throw new AssertionError("empty disk");
        for (int i = -13; i <= 13; i++) icon[(40+i)*81+40+i] = 0xffffffff;
        if (FloatingClose.bannerX(icon, 81)) throw new AssertionError("single diagonal");
        for (int i = -13; i <= 13; i++) icon[(40+i)*81+40-i] = 0xffffffff;
        if (!FloatingClose.bannerX(icon, 81)) throw new AssertionError("banner X missed");
        Arrays.fill(icon, 0xffffffff);
        if (FloatingClose.bannerX(icon, 81)) throw new AssertionError("blank image");
        if (!FloatingClose.freshFrame(1000, 1000, 1450) || FloatingClose.freshFrame(1000, 1000, 1451)
                || !FloatingClose.freshFrame(1000, 1850, 2300) || FloatingClose.freshFrame(1000, 1850, 2301)
                || FloatingClose.freshFrame(1000, 2301, 2301) || FloatingClose.freshFrame(1000, 1800, 2251))
            throw new AssertionError("stale first frame, delayed verification or expired final click");
        int[] pixels = new int[WIDTH * 440];
        Arrays.fill(pixels, 0xffea3960);
        cross(pixels, 1100, 380, 24);
        if (FloatingClose.find(pixels, WIDTH, 330, 780) != null) throw new AssertionError("lower layer");
        cross(pixels, 1161, 120, 24);
        FloatingClose hit = FloatingClose.find(pixels, WIDTH, 330, 780);
        if (hit == null || Math.abs(hit.x - 1161) > 2 || Math.abs(hit.y - 120) > 2) throw new AssertionError("right cross");
        cross(pixels, 420, 125, 24);
        if (FloatingClose.find(pixels, WIDTH, 330, 780) != null) throw new AssertionError("two targets");
        Arrays.fill(pixels, 0xffea3960);
        cross(pixels, 420, 125, 22);
        FloatingClose moved = FloatingClose.find(pixels, WIDTH, 330, 780);
        if (moved == null || hit.stableWith(moved)) throw new AssertionError("moved target");
        if (FloatingClose.compare(null, null) != FloatingClose.Comparison.NEITHER)
            throw new AssertionError("empty frame counted as a matched target");
        if (FloatingClose.compare(hit, null) != FloatingClose.Comparison.TEMPLATE_ONLY
                || FloatingClose.compare(null, moved) != FloatingClose.Comparison.MODEL_ONLY)
            throw new AssertionError("one-sided detection attributed to wrong detector");
        if (FloatingClose.compare(hit, moved) != FloatingClose.Comparison.CENTER_DIFFERENCE)
            throw new AssertionError("opposite sides counted as agreement");
        Arrays.fill(pixels, 0xffea3960);
        cross(pixels, 422, 125, 22);
        FloatingClose jitter = FloatingClose.find(pixels, WIDTH, 330, 780);
        if (FloatingClose.compare(moved, jitter) != FloatingClose.Comparison.SAME_TARGET)
            throw new AssertionError("two-pixel jitter counted as disagreement");
        // The template can fit the same inner radius to different line lengths. Increase its minimum scale.
        int wider = 1600;
        int[] largeStrip = new int[wider * 440];
        Arrays.fill(largeStrip, 0xffea3960);
        for (int j = -30; j <= 30; j++) for (int i = -30; i <= 30; i++) {
            if (Math.abs(Math.abs(i) - Math.abs(j)) <= 4) largeStrip[(125 + j) * wider + 420 + i] = 0xfff2a6be;
        }
        FloatingClose larger = FloatingClose.find(largeStrip, wider, 330, 900);
        if (FloatingClose.compare(moved, larger) != FloatingClose.Comparison.RADIUS_DIFFERENCE || moved.stableWith(larger))
            throw new AssertionError("size change must not count as movement or pass stability");
        Arrays.fill(pixels, 0xffea3960);
        for (int i = -22; i <= 22; i++) for (int j = -3; j <= 3; j++) {
            pixels[(120 + i) * WIDTH + 1160 + j] = 0xffffffff;
            pixels[(120 + j) * WIDTH + 1160 + i] = 0xffffffff;
        }
        if (FloatingClose.find(pixels, WIDTH, 330, 780) != null) throw new AssertionError("plus");
        // Both ends of each band are inclusive, even when the opposite band is off-screen.
        for (int hint : new int[]{0, WIDTH / 2, WIDTH - 1}) {
            for (int side : new int[]{-1, 1}) {
                for (int distance : new int[]{WIDTH / 4, WIDTH * 2 / 5}) {
                    int x = hint + side * distance;
                    if (x < 0 || x >= WIDTH) continue;
                    Arrays.fill(pixels, 0xffea3960);
                    cross(pixels, x, 125, 22);
                    FloatingClose edge = FloatingClose.find(pixels, WIDTH, 330, hint);
                    if (edge == null || edge.x != x) throw new AssertionError("band endpoint " + x);
                }
            }
        }
        System.out.println("FloatingCloseTest passed");
    }
}
