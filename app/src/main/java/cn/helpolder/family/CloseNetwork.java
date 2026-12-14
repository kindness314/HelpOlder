package cn.helpolder.family;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/** Single-worker inference for the 13x13 -> 16 ReLU -> logit model from tools/train_close.py. */
final class CloseNetwork {
    static final float MIN_LOGIT = 5f;
    static final int ARM_CONTRAST = 18;
    enum Decision { NO_TARGET, MULTIPLE, INCOMPLETE_CROSS, CONNECTED_STROKES, OUTSIDE_COMPETITOR, TARGET }
    // Written and consumed on the same worker as the inference buffers.
    Decision decision;
    private final int[] offsets = new int[13];
    private final float[] features = new float[169];
    private final float[] hidden = new float[16];
    private final float[] weights = new float[169 * 16];
    private final float[] bias = new float[16];
    private final float[] output = new float[16];
    private final float intercept;

    CloseNetwork(InputStream stream) throws IOException {
        DataInputStream input = new DataInputStream(new BufferedInputStream(stream));
        if (input.readInt() != 0x46433031) throw new IOException("Unknown close model format");
        for (float[] data : new float[][]{weights, bias, output}) {
            for (int i = 0; i < data.length; i++) data[i] = input.readFloat();
        }
        intercept = input.readFloat();
        if (input.read() != -1) throw new IOException("Unexpected close model length");
    }

    static boolean arm(int[] pixels, int width, int index, int threshold) {
        return FloatingClose.light(pixels[index]) >= threshold
                || FloatingClose.light(pixels[index - 1]) >= threshold
                || FloatingClose.light(pixels[index + 1]) >= threshold
                || FloatingClose.light(pixels[index - width]) >= threshold
                || FloatingClose.light(pixels[index + width]) >= threshold;
    }

    float score(int[] pixels, int width, int center, int radius, int background) {
        // Reject non-crosses before sampling the full patch. Allow one pixel of rasterization error.
        int delta = Math.round(4 * radius / 6f);
        int top = center - delta * width, bottom = center + delta * width;
        int threshold = background + ARM_CONTRAST;
        boolean diagonal = false;
        for (int dy = -1; dy <= 1; dy += 2) {
            int row = dy < 0 ? top : bottom;
            for (int dx = -1; dx <= 1; dx += 2) {
                int index = row + dx * delta;
                if (arm(pixels, width, index, threshold)) continue;
                // A thin rotated arm can fall between the four axial neighbours.
                int normal = width - dx * dy;
                if (FloatingClose.light(pixels[index - normal]) < threshold
                        && FloatingClose.light(pixels[index + normal]) < threshold) return Float.NEGATIVE_INFINITY;
                diagonal = true;
            }
        }
        int sum = 0, squares = 0, k = 0, bright = 0;
        int halfContrast = (FloatingClose.light(pixels[center]) - background) / 2;
        // The same 13 rounded distances apply to both axes of every sampled row.
        for (int i = 0; i < offsets.length; i++) offsets[i] = Math.round((i - 6) * radius / 6f);
        for (int dy : offsets) {
            int row = center + dy * width;
            for (int dx : offsets) {
                int index = row + dx;
                int value = FloatingClose.light(pixels[index]) - background;
                if (value > halfContrast) bright++;
                features[k++] = value;
                sum += value;
                squares += value * value;
            }
        }
        // White gaps between dark letters can match all four arms, but fill most of the patch.
        if (bright > features.length / 2) return Float.NEGATIVE_INFINITY;
        float mean = (float) sum / features.length;
        float energy = squares - mean * sum;
        if (energy <= 0) return Float.NEGATIVE_INFINITY;
        float scale = (float) (1 / Math.sqrt(energy));
        Arrays.fill(hidden, 0);
        int index = 0;
        for (float feature : features) {
            float x = (feature - mean) * scale;
            for (int h = 0; h < hidden.length; h++) hidden[h] += x * weights[index++];
        }
        float logit = intercept;
        for (int h = 0; h < hidden.length; h++) logit += Math.max(0, hidden[h] + bias[h]) * output[h];
        // Extra tolerance applies only to isolated glyphs, never to extended grid lines.
        if (diagonal && logit >= MIN_LOGIT && !FloatingClose.clearSquare(pixels, center, width,
                width / 40 * 3 / 2, threshold)) return Float.NEGATIVE_INFINITY;
        return logit;
    }
}
