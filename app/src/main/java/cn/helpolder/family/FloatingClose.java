package cn.helpolder.family;

/** A bright close glyph on the floating strip immediately above its dismissal hint. */
final class FloatingClose {
    // Contrast-normalized 13x13 prototype sampled from the floating overlay, quantized to 0..10.
    private static final int[] PROTOTYPE = {
        8,5,0,0,0,0,0,0,0,0,0,4,8,
        5,10,4,0,0,0,0,0,0,0,4,10,5,
        0,4,10,4,0,0,0,0,0,4,10,5,0,
        0,0,4,10,4,0,0,0,4,10,5,0,0,
        0,0,0,4,10,4,0,4,10,5,0,0,0,
        0,0,0,0,4,10,7,10,5,0,0,0,0,
        0,0,0,0,0,7,10,7,0,0,0,0,0,
        0,0,0,0,4,10,7,10,4,0,0,0,0,
        0,0,0,4,10,4,0,4,10,4,0,0,0,
        0,0,4,10,4,0,0,0,4,10,4,0,0,
        0,4,10,4,0,0,0,0,0,4,10,4,0,
        5,10,4,0,0,0,0,0,0,0,4,10,4,
        9,5,0,0,0,0,0,0,0,0,0,5,9
    };
    private static final int ENERGY;
    static {
        int sum = 0;
        for (int w : PROTOTYPE) sum += w * w;
        ENERGY = sum;
    }

    static final int VERIFY_DELAY_MS = 400;
    private static final int FRAME_LIMIT_MS = 450;

    static boolean freshFrame(long started, long requested, long now) {
        return now - requested <= FRAME_LIMIT_MS && now - started <= 2 * FRAME_LIMIT_MS + VERIFY_DELAY_MS;
    }

    // One budget per verified ad window. Elapsed time includes time spent asleep.
    static final class Observation {
        private final long entered, lastStart;
        private int remaining;
        private boolean throttled;

        Observation(boolean video, long now) {
            entered = now;
            lastStart = now + (video ? 6000 : 3500);
            remaining = video ? 6 : 2;
        }

        boolean reserve(long now) {
            if (now < entered || now > lastStart || remaining == 0) return false;
            remaining--;
            return true;
        }

        boolean active(long now) {
            return now >= entered && now <= lastStart + 2 * FRAME_LIMIT_MS + VERIFY_DELAY_MS;
        }

        boolean retryThrottle() {
            if (throttled) return false;
            throttled = true;
            return true;
        }
    }

    /** One window-local crop per capture pair. Only the screenshot worker accesses its pixels. */
    static final class Strip {
        final int left, width, height, top;
        private final int windowWidth, windowHeight, hintX;
        private int[] pixels;

        Strip(int width, int windowHeight, int hintX, int hintY) {
            this(width, windowHeight, hintX, 0, hintY - width / 3, width, width / 3);
        }

        static Strip banner(int width, int height, int left, int top, int size) {
            return new Strip(width, height, 0, left, top, size, size);
        }

        private Strip(int windowWidth, int windowHeight, int hintX, int left, int top, int width, int height) {
            this.windowWidth = windowWidth;
            this.windowHeight = windowHeight;
            this.hintX = hintX;
            this.left = left;
            this.top = top;
            this.height = height;
            this.width = width;
        }

        static Strip video(int width, int windowHeight) {
            // Include the whole ring at the left edge of the search region, even on short video cards.
            int left = width * 3 / 4 - width / 28 - 1;
            return new Strip(width, windowHeight, 0, left, width / 6, width - left, width / 2);
        }

        // The SDK draws a thin white circle around a smaller X above the video card.
        FloatingClose findVideoClose() {
            int min = Math.max(10, windowWidth / 40), max = windowWidth / 28;
            FloatingClose hit = null;
            for (int y = max + 1; y < height - max - 1; y++) {
                for (int x = windowWidth * 3 / 4; x < windowWidth - max - 1; x++) {
                    int i = y * width + x - left;
                    if (light(pixels[i]) < 240 || !arms(i, min / 4)) continue;
                    for (int r = min; r <= max; r++) {
                        if (!arms(i, r / 3) || !ring(i, r)) continue;
                        if (hit != null && (Math.abs(hit.x - x) > r / 5 || Math.abs(hit.y - y) > r / 5)) return null;
                        if (hit == null) hit = new FloatingClose(x, y, r, 1);
                        break;
                    }
                }
            }
            return hit;
        }

        private boolean arms(int i, int d) {
            int v = d * width;
            return light(pixels[i - d]) < 220 && light(pixels[i + d]) < 220
                    && light(pixels[i - v]) < 220 && light(pixels[i + v]) < 220
                    && light(pixels[i - v - d]) >= 235 && light(pixels[i - v + d]) >= 235
                    && light(pixels[i + v - d]) >= 235 && light(pixels[i + v + d]) >= 235;
        }

        private boolean ring(int i, int r) {
            int diagonal = Math.round(.707107f * r);
            for (int s = -1; s <= 1; s += 2) {
                if (!edge(i, s, r) || !edge(i, s * width, r)
                        || !edge(i, s * (width + 1), diagonal) || !edge(i, s * (width - 1), diagonal)) return false;
            }
            return true;
        }

        private boolean edge(int i, int step, int d) {
            return light(pixels[i + (d * 2 / 3) * step]) < 225
                    && (light(pixels[i + d * step]) >= 235 || light(pixels[i + (d - 1) * step]) >= 235
                    || light(pixels[i + (d + 1) * step]) >= 235);
        }

        boolean accepts(int frameWidth, int frameHeight) {
            return frameWidth == windowWidth && frameHeight == windowHeight && left >= 0 && left + width <= frameWidth
                    && top >= 0 && top + height <= frameHeight;
        }

        int[] pixels() {
            if (pixels == null) pixels = new int[width * height];
            return pixels;
        }

        FloatingClose find(CloseNetwork model) {
            return FloatingClose.find(pixels, width, height, hintX, model);
        }
    }

    final int x, y, radius;
    private final double score;

    private FloatingClose(int x, int y, int radius, double score) {
        this.x = x;
        this.y = y;
        this.radius = radius;
        this.score = score;
    }

    private boolean sameCenter(FloatingClose other) {
        return Math.abs(x - other.x) <= 2 && Math.abs(y - other.y) <= 2;
    }

    boolean stableWith(FloatingClose other) {
        return other != null && sameCenter(other) && Math.abs(radius - other.radius) <= 2;
    }

    enum Comparison { NEITHER, TEMPLATE_ONLY, MODEL_ONLY, SAME_TARGET, RADIUS_DIFFERENCE, CENTER_DIFFERENCE }

    static Comparison compare(FloatingClose template, FloatingClose prediction) {
        if (template == null) return prediction == null ? Comparison.NEITHER : Comparison.MODEL_ONLY;
        if (prediction == null) return Comparison.TEMPLATE_ONLY;
        if (!template.sameCenter(prediction)) return Comparison.CENTER_DIFFERENCE;
        return Math.abs(template.radius - prediction.radius) <= 2 ? Comparison.SAME_TARGET : Comparison.RADIUS_DIFFERENCE;
    }

    // Coordinates are relative to the cropped strip, with scale derived from the portrait window.
    static FloatingClose find(int[] pixels, int width, int hintY, int hintX) {
        return find(pixels, width, hintY, hintX, null);
    }

    static FloatingClose find(int[] pixels, int width, int hintY, int hintX, CloseNetwork model) {
        if (model != null) model.decision = CloseNetwork.Decision.NO_TARGET;
        FloatingClose hit = scan(pixels, width, hintY, hintX, model, null);
        if (model == null || hit == null) return hit;
        // Test only the unique prediction. Filtering individual glyphs could turn two hits into one.
        if (!hit.hasInnerArms(pixels, width)) {
            model.decision = CloseNetwork.Decision.INCOMPLETE_CROSS;
            return null;
        }
        FloatingClose measured = hit.measure(pixels, width, hintY, hintX);
        if (measured == null) {
            model.decision = CloseNetwork.Decision.CONNECTED_STROKES;
            return null;
        }
        // Outside the original band a glyph can only veto the shadow result.
        FloatingClose result = scan(pixels, width, hintY, hintX, model, hit);
        model.decision = result == null ? CloseNetwork.Decision.OUTSIDE_COMPETITOR : CloseNetwork.Decision.TARGET;
        return result == null ? null : measured;
    }

    // The rim of a translucent disk can mimic the missing arms of a chevron at the outer samples.
    private boolean hasInnerArms(int[] pixels, int width) {
        int center = y * width + x;
        int bg = light(pixels[center - width / 95]);
        int threshold = bg + (light(pixels[center]) - bg) / 3;
        int offset = radius / 3;
        for (int dy = -1; dy <= 1; dy += 2) {
            for (int dx = -1; dx <= 1; dx += 2) {
                int sample = center + offset * (dy * width + dx);
                if (!hasInkNear(pixels, width, sample, threshold)) return false;
            }
        }
        return true;
    }

    private static boolean hasInkNear(int[] pixels, int width, int sample, int threshold) {
        for (int dy = -2; dy <= 2; dy++) {
            int row = sample + dy * width;
            for (int dx = -2; dx <= 2; dx++) {
                if (light(pixels[row + dx]) >= threshold) return true;
            }
        }
        return false;
    }

    // The highest scoring patch may cover only the middle of the glyph. Measure the ink instead.
    private FloatingClose measure(int[] pixels, int width, int hintY, int hintX) {
        int center = y * width + x;
        int background = light(pixels[center - width / 95]);
        int threshold = (light(pixels[center]) + background) / 2;
        int limit = width / 40 * 3 / 2;
        // A wide cross may touch the largest inscribed circle but still fit inside the square.
        boolean square = clearSquare(pixels, center, width, limit, threshold);
        int r;
        if (square) {
            r = width / 68;
            while (r < limit && !clearSquare(pixels, center, width, r, threshold)) r++;
        } else {
            r = clearCircleRadius(pixels, center, width, limit, threshold);
            if (r < 0) return null;
        }
        int left = 0, right = 0, top = 0, bottom = 0;
        for (int j = 1 - r; j < r; j++) {
            int row = center + j * width;
            // Exclude bright pixels outside the disk, especially the corners of its bounding box.
            int span = square ? r - 1 : (int) Math.sqrt(r * r - 1 - j * j);
            for (int i = -span; i <= span; i++) {
                if (light(pixels[row + i]) < threshold) continue;
                left = Math.min(left, i);
                right = Math.max(right, i);
                top = Math.min(top, j);
                bottom = Math.max(bottom, j);
            }
        }
        int cx = x + (left + right) / 2, cy = y + (top + bottom) / 2;
        // Adjacent curved letters can mimic four arms locally. Check the entire isolated glyph.
        int longer = Math.max(right - left, bottom - top);
        int shorter = Math.min(right - left, bottom - top);
        if (3 * longer > 4 * shorter) return null;
        int extent = longer / 2;
        int dx = Math.abs(cx - hintX);
        // Never move an estimate outside the searched band or onto a different object.
        if (cx < limit || cx >= width - limit || cy < limit || cy >= pixels.length / width - limit
                || dx < width / 4 || dx > width * 2 / 5 || cy < hintY - width / 4 || cy >= hintY - width / 9
                || Math.abs(cx - x) > radius / 4 || Math.abs(cy - y) > radius / 4) return this;
        if (cx == x && cy == y && extent == radius) return this;
        return new FloatingClose(cx, cy, extent, score);
    }

    // Midpoint circles find the gap inside a close button's outline.
    private int clearCircleRadius(int[] pixels, int center, int width, int limit, int threshold) {
        for (int r = radius; r <= limit; r++) {
            int dx = r, error = 1 - r;
            boolean clear = true;
            for (int dy = 0; dy <= dx; dy++) {
                if (brightCorner(pixels, center, dx, dy * width, threshold)
                        || brightCorner(pixels, center, dy, dx * width, threshold)) {
                    clear = false;
                    break;
                }
                if (error >= 0) {
                    dx--;
                    error -= 2 * dx;
                }
                error += 2 * dy + 3;
            }
            if (clear) return r;
        }
        return -1;
    }

    static boolean clearSquare(int[] pixels, int center, int width, int r, int threshold) {
        for (int i = 0; i <= r; i++) {
            if (brightCorner(pixels, center, r, i * width, threshold)
                    || brightCorner(pixels, center, i, r * width, threshold)) return false;
        }
        return true;
    }

    private static boolean brightCorner(int[] pixels, int center, int dx, int row, int threshold) {
        return light(pixels[center - row - dx]) >= threshold || light(pixels[center - row + dx]) >= threshold
                || light(pixels[center + row - dx]) >= threshold || light(pixels[center + row + dx]) >= threshold;
    }

    private static FloatingClose scan(int[] pixels, int width, int hintY, int hintX,
                                      CloseNetwork model, FloatingClose candidate) {
        int height = pixels.length / width;
        int maxRadius = width / 40;
        if (maxRadius < 8) return null;
        int margin = maxRadius * 3 / 2;
        int top = Math.max(margin, hintY - width / 4);
        int end = Math.min(height - margin, hintY - width / 9);
        FloatingClose best = null;
        int weakX = -1, weakY = -1;
        int offset = width / 95;
        int minimum = model == null ? 36 : CloseNetwork.ARM_CONTRAST;
        boolean outside = candidate != null;
        int lastRow = outside ? height - margin : end;
        // Half-open ranges keep the original inclusive endpoints and left-to-right tie breaking.
        int near = width / 4, far = width * 2 / 5;
        int leftStart = hintX - far, leftEnd = hintX - near + 1;
        int rightStart = hintX + near, rightEnd = hintX + far + 1;
        for (int y = outside ? margin : top; y < lastRow; y++) {
            boolean inRows = y >= top && y < end;
            // The veto pass searches the three gaps between bands, or the entire row above/below.
            int spans = !inRows ? 1 : outside ? 3 : 2;
            for (int span = 0; span < spans; span++) {
                int from = margin, to = width - margin;
                if (!outside) {
                    from = Math.max(from, span == 0 ? leftStart : rightStart);
                    to = Math.min(to, span == 0 ? leftEnd : rightEnd);
                } else if (inRows) {
                    if (span > 0) from = Math.max(from, span == 1 ? leftEnd : rightEnd);
                    if (span < 2) to = Math.min(to, span == 0 ? leftStart : rightStart);
                }
                for (int x = from; x < to; x++) {
                    int index = y * width + x;
                    int center = light(pixels[index]);
                    int background = light(pixels[index - offset]);
                    if (center - background < minimum) continue;
                    if (outside && Math.abs(candidate.x - x) <= maxRadius
                            && Math.abs(candidate.y - y) <= maxRadius) continue;
                    int right = light(pixels[index + offset]);
                    int horizontal = Math.max(background, right);
                    int contrast = center - horizontal;
                    if (contrast < minimum) continue;
                    int above = light(pixels[index - offset * width]);
                    int below = light(pixels[index + offset * width]);
                    boolean uneven = Math.abs(background - above) > 16 || Math.abs(background - below) > 16
                            || (model != null && Math.abs(background - right) > 16);
                    if (uneven) {
                        if (model == null) continue;
                        // Under a translucent disk, require contrast against even the brightest side.
                        background = Math.max(horizontal, Math.max(above, below));
                        contrast = center - background;
                        if (contrast < 36) continue;
                    }
                    for (int r = width / 68; r <= maxRadius; r++) {
                        double score = model == null ? similarity(pixels, width, index, r, background)
                                : model.score(pixels, width, index, r, background);
                        if (score < (model == null ? 0.78 : CloseNetwork.MIN_LOGIT)) continue;
                        if (outside) {
                            if (isolatedCross(pixels, width, index, r, background, contrast)) return null;
                            continue;
                        }
                        if ((best != null && (Math.abs(best.x - x) > maxRadius || Math.abs(best.y - y) > maxRadius))
                                || (weakX >= 0 && (Math.abs(weakX - x) > maxRadius || Math.abs(weakY - y) > maxRadius))) {
                            if (model != null) model.decision = CloseNetwork.Decision.MULTIPLE;
                            return null;
                        }
                        // A single background sample can land on text beneath a translucent button.
                        // Without a uniform nearby band the glyph still vetoes, but cannot be selected.
                        if (uneven) uneven = !hasUniformBand(pixels, width, index, offset, center);
                        if (contrast < 36 || uneven) {
                            weakX = x;
                            weakY = y;
                            break;
                        }
                        if (best == null || score > best.score) best = new FloatingClose(x, y, r, score);
                    }
                }
            }
        }
        return outside ? candidate : best;
    }

    private static boolean hasUniformBand(int[] pixels, int width, int index, int offset, int center) {
        // Check all twelve samples in a sliding three-pixel band, not just each radius separately.
        int lastLow = 0, lastHigh = 255, previousLow = 0, previousHigh = 255;
        for (int d = offset * 2 / 3; d <= offset * 3 / 2; d++) {
            int left = light(pixels[index - d]), right = light(pixels[index + d]);
            int up = light(pixels[index - d * width]), down = light(pixels[index + d * width]);
            int low = Math.min(Math.min(left, right), Math.min(up, down));
            int high = Math.max(Math.max(left, right), Math.max(up, down));
            int brightest = Math.max(high, Math.max(lastHigh, previousHigh));
            if (center - brightest >= 36 && brightest - Math.min(low, Math.min(lastLow, previousLow)) <= 16)
                return true;
            previousLow = lastLow;
            previousHigh = lastHigh;
            lastLow = low;
            lastHigh = high;
        }
        return false;
    }

    // Outside the hint band, text intersections and background lines also score highly.
    // Require four bright tips and a return to background past each arm.
    private static boolean isolatedCross(int[] pixels, int width, int index, int radius, int bg, int contrast) {
        int tip = radius * 5 / 6, beyond = radius * 3 / 2;
        int threshold = bg + Math.max(CloseNetwork.ARM_CONTRAST, contrast / 2);
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dy == 0) continue;
                int step = dy * width + dx;
                if (Math.abs(light(pixels[index + beyond * step]) - bg) > 16) return false;
                if (dx != 0 && dy != 0 && !CloseNetwork.arm(pixels, width, index + tip * step, threshold)) return false;
            }
        }
        return true;
    }

    // White X inside a uniform gray disk. Never search the surrounding ad artwork.
    static boolean bannerX(int[] pixels, int size) {
        int mid = size / 2, center = mid * size + mid;
        if (light(pixels[center]) < 230) return false;
        int background = light(pixels[center + size / 4]);
        if (background < 60 || background > 185) return false;
        for (int sign = -1; sign <= 1; sign += 2) {
            for (int d = size / 10; d <= size / 3; d += Math.max(1, size / 20)) {
                if (Math.abs(light(pixels[center + sign * d]) - background) > 22
                        || Math.abs(light(pixels[center + sign * d * size]) - background) > 22) return false;
            }
            for (int side = -1; side <= 1; side += 2) {
                int step = sign * (size + side);
                for (int d = size / 16; d <= size / 7; d++)
                    if (light(pixels[center + d * step]) < 225) return false;
                if (Math.abs(light(pixels[center + size / 4 * step]) - background) > 22
                        || Math.abs(light(pixels[center + size * 2 / 5 * step]) - background) < 35) return false;
            }
        }
        return true;
    }

    static int light(int pixel) {
        return ((pixel >> 16 & 255) + 2 * (pixel >> 8 & 255) + (pixel & 255)) / 4;
    }

    private static double similarity(int[] pixels, int width, int center, int r, int bg) {
        int dot = 0, energy = 0, k = 0;
        for (int j = -6; j <= 6; j++) {
            int row = center + Math.round(j * r / 6f) * width;
            for (int i = -6; i <= 6; i++) {
                int contrast = light(pixels[row + Math.round(i * r / 6f)]) - bg;
                if (Math.abs(i) == Math.abs(j) && contrast < 28) return 0;
                energy += contrast * contrast;
                dot += PROTOTYPE[k++] * contrast;
            }
        }
        return dot > 0 ? (double) dot * dot / ((double) energy * ENERGY) : 0;
    }
}
