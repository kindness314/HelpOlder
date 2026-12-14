package cn.helpolder.family;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Random;
import javax.imageio.ImageIO;

/** Desktop-only replay through the same search and two-frame checks as FloatingAd. */
public final class CloseBenchmark {
    private final CloseNetwork model;
    private int correct, missed, wrong, falseHits, falsePairs, negatives, backgrounds, backgroundHits;
    private int overlayCorrect, overlayMissed, overlayWrong;
    private final int[] positives = new int[FloatingClose.Comparison.values().length];
    private final int[] negativeFrames = new int[positives.length];

    private CloseBenchmark(String path) throws IOException {
        try (FileInputStream input = new FileInputStream(path)) {
            model = new CloseNetwork(input);
        }
    }

    private static void draw(Graphics2D g, String kind, int x, int y, int r, float stroke, double angle) {
        Graphics2D icon = (Graphics2D) g.create();
        try {
            icon.translate(x, y);
            icon.rotate(angle);
            icon.setStroke(new BasicStroke(stroke, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            switch (kind) {
                case "ring": icon.drawOval(-r, -r, 2*r, 2*r); break;
                case "plus": icon.drawLine(-r, 0, r, 0); icon.drawLine(0, -r, 0, r); break;
                case "slash": icon.drawLine(-r, r, r, -r); break;
                case "tick": icon.drawLine(-r, 0, 0, r); icon.drawLine(0, r, r, -r); break;
                case "arrow": icon.drawLine(-r, -r, 0, 0); icon.drawLine(0, 0, r, -r); break;
                case "diamond": icon.drawPolygon(new int[]{-r, 0, r, 0}, new int[]{0, -r, 0, r}, 4); break;
                case "faint":
                case "cross":
                case "twins":
                    icon.drawLine(-r, -r, r, r);
                    icon.drawLine(-r, r, r, -r);
                    break;
                default: throw new IllegalArgumentException(kind);
            }
        } finally { icon.dispose(); }
    }

    private void scenes(int width, int seed) {
        int height = width / 3, anchor = width / 2;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int[] rgb = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        Random rng = new Random(seed);
        String[] distractions = {"ring", "plus", "slash", "tick", "arrow", "diamond", "twins", "faint"};
        for (int i = 0; i < 280; i++) {
            boolean positive = i % 2 == 0;
            String kind = positive ? "cross" : distractions[(i / 2) % distractions.length];
            int x = anchor + (rng.nextBoolean() ? 1 : -1) * (int)(width * (.27 + .11 * rng.nextDouble()));
            int y = (int)(width * (.10 + .10 * rng.nextDouble()));
            int r = (int)Math.round(width * (.014 + .010 * rng.nextDouble()));
            float stroke = r * (.095f + rng.nextFloat() * .24f);
            double angle = (rng.nextDouble() - .5) * .20;
            int gray = 30 + rng.nextInt(100);
            int ink = gray + 55 + rng.nextInt(70);
            FloatingClose first = null;
            boolean any = false;
            for (int frame = 0; frame < 2; frame++) {
                g.setColor(new Color(gray, gray, gray));
                g.fillRect(0, 0, width, height);
                int brightness = kind.equals("faint") ? gray + 2 : ink + frame;
                g.setColor(new Color(brightness, brightness, brightness));
                draw(g, kind, x + frame, y, r, stroke, angle);
                if (kind.equals("twins")) draw(g, kind, width - x - frame, y, r, stroke, angle);
                FloatingClose hit = FloatingClose.find(rgb, width, height, anchor, model);
                if (frame == 0) {
                    FloatingClose template = FloatingClose.find(rgb, width, height, anchor);
                    int[] counts = positive ? positives : negativeFrames;
                    counts[FloatingClose.compare(template, hit).ordinal()]++;
                }
                any |= hit != null;
                if (frame == 0) first = hit;
                else {
                    boolean stable = first != null && first.stableWith(hit);
                    if (!positive) {
                        negatives++;
                        if (any) falseHits++;
                        if (stable) falsePairs++;
                    } else if (!stable) missed++;
                    else if (Math.abs(hit.x - x - frame) <= 3 && Math.abs(hit.y - y) <= 3) correct++;
                    else wrong++;
                }
            }
        }
        g.dispose();
    }

    // Replay two different crops beneath the glyphs. A missing first hit cannot authorize a pair.
    private void motion(BufferedImage image, int seed) {
        int width = image.getWidth(), height = width / 3, anchor = width / 2;
        BufferedImage strip = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int[] rgb = ((DataBufferInt) strip.getRaster().getDataBuffer()).getData();
        Graphics2D g = strip.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        for (String scenario : new String[]{"single", "swap", "dimOnly", "dimNear", "dimFar", "unequal",
                "inner", "outer", "above", "below", "outsideOnly", "outsidePlus"}) {
            Random rng = new Random(seed);
            int stable = 0, misplaced = 0, rejected = 0, partial = 0;
            for (int trial = 0; trial < 48; trial++) {
                int side = trial % 2 == 0 ? 1 : -1;
                int x = anchor + side * (width * 27 / 100 + rng.nextInt(width / 30));
                int y = width / 8 + rng.nextInt(width / 16);
                int top = rng.nextInt(image.getHeight() - height - 12);
                int dim = 26 + rng.nextInt(10);
                double angle = .12 * rng.nextDouble() - .06;
                FloatingClose first = null;
                for (int frame = 0; frame < 2; frame++) {
                    image.getRGB(0, top + frame * 11, width, height, rgb, 0, width);
                    for (int p = 0; p < rgb.length; p++) {
                        int gray = 48 + FloatingClose.light(rgb[p]) / 24;
                        rgb[p] = gray * 0x010101;
                    }
                    int cx = frame == 1 && scenario.equals("swap") ? width - x : x + frame;
                    if (!scenario.equals("dimOnly") && !scenario.equals("outsideOnly")) {
                        g.setColor(Color.WHITE);
                        draw(g, "cross", cx, y, width / 50, 5, angle);
                    }
                    if (!scenario.equals("single") && !scenario.equals("swap")) {
                        int second = scenario.equals("dimNear") ? anchor + side * width * 38 / 100 : width - x;
                        int secondY = y;
                        switch (scenario) {
                            case "inner": case "outsideOnly": case "outsidePlus":
                                second = anchor - side * width / 6; break;
                            case "outer": second = anchor - side * width * 44 / 100; break;
                            case "above": secondY = width / 16; break;
                            case "below": secondY = width / 4; break;
                        }
                        int contrast = scenario.startsWith("dim") ? dim : 65;
                        int ink = FloatingClose.light(rgb[secondY * width + second]) + contrast;
                        g.setColor(new Color(ink, ink, ink));
                        draw(g, scenario.equals("outsidePlus") ? "plus" : "cross", second, secondY, width / 60, 4, -angle);
                    }
                    FloatingClose hit = FloatingClose.find(rgb, width, height, anchor, model);
                    if (frame == 0) first = hit;
                    else if (first == null && hit == null) rejected++;
                    else if (first == null || !first.stableWith(hit)) partial++;
                    else if (Math.abs(hit.x - cx) > 3 || Math.abs(hit.y - y) > 3) misplaced++;
                    else stable++;
                }
            }
            System.out.printf("%s stablePrimary=%d stableOther=%d bothNull=%d unstable=%d%n",
                    scenario, stable, misplaced, rejected, partial);
        }
        g.dispose();
    }

    // Same moving crop and disk for every control. Only the foreground glyph changes.
    private void translucent(BufferedImage image, int seed) {
        int width = image.getWidth(), height = width / 3, anchor = width / 2;
        BufferedImage strip = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        int[] rgb = ((DataBufferInt) strip.getRaster().getDataBuffer()).getData();
        Graphics2D g = strip.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        String[] symbols = {"plus", "arrow", "tick", "diamond", "ring", "slash"};
        for (String kind : new String[]{"cross", "blank", "symbol", "twins"}) {
            Random rng = new Random(seed);
            int correct = 0, other = 0, someHit = 0, absent = 0, unstable = 0;
            int[] rejected = new int[CloseNetwork.Decision.values().length];
            for (int trial = 0; trial < 24; trial++) {
                int x = width * (12 + rng.nextInt(12)) / 100;
                if (trial % 2 == 0) x = width - x;
                int y = width * (11 + rng.nextInt(10)) / 100;
                int top = rng.nextInt(image.getHeight() - height - 32);
                int shift = 4 + rng.nextInt(27);
                int r = width * (16 + rng.nextInt(7)) / 1000;
                double angle = rng.nextDouble() * .16 - .08;
                Color disk = new Color(0, 0, 0, 110 + rng.nextInt(100));
                Color ink = new Color(255, 255, 255, 180 + rng.nextInt(76));
                FloatingClose first = null;
                for (int frame = 0; frame < 2; frame++) {
                    image.getRGB(0, top + frame * shift, width, height, rgb, 0, width);
                    for (int i = 0; i < (kind.equals("twins") ? 2 : 1); i++) {
                        int cx = i == 0 ? x : width - x;
                        g.setColor(disk);
                        g.fillOval(cx - 2*r, y - 2*r, 4*r, 4*r);
                        if (kind.equals("blank")) continue;
                        g.setColor(ink);
                        String glyph = kind.equals("symbol") ? symbols[trial % symbols.length] : "cross";
                        draw(g, glyph, cx, y, r, r * .22f, angle);
                    }
                    FloatingClose hit = FloatingClose.find(rgb, width, height, anchor, model);
                    if (hit == null) rejected[model.decision.ordinal()]++;
                    if (frame == 0) first = hit;
                    else {
                        if (first != null || hit != null) someHit++;
                        if (first == null || hit == null) absent++;
                        else if (!first.stableWith(hit)) unstable++;
                        else if (Math.abs(x - hit.x) <= 3 && Math.abs(y - hit.y) <= 3
                                && Math.abs(x - first.x) <= 3 && Math.abs(y - first.y) <= 3) correct++;
                        else other++;
                    }
                }
            }
            System.out.printf("translucent %s seed=%d any=%d missingFrame=%d unstable=%d stableAtDisk=%d stableElsewhere=%d%n",
                    kind, seed, someHit, absent, unstable, correct, other);
            if (kind.equals("cross")) {
                for (CloseNetwork.Decision decision : CloseNetwork.Decision.values()) {
                    int count = rejected[decision.ordinal()];
                    if (count != 0) System.out.printf("  rejectedFrames %s=%d%n", decision, count);
                }
            }
        }
        g.dispose();
    }

    private void background(File file) throws IOException {
        BufferedImage image = ImageIO.read(file);
        int width = image.getWidth(), height = width / 3;
        int[] rgb = new int[width * height];
        for (int y = 0; y + height <= image.getHeight(); y += height) {
            image.getRGB(0, y, width, height, rgb, 0, width);
            backgrounds++;
            if (FloatingClose.find(rgb, width, height, width * 64 / 100, model) != null) {
                backgroundHits++;
                System.out.println("Candidate on " + file.getName() + " strip starting at " + y);
            }
            // Keep the surrounding UI at its original contrast to expose unrelated competing icons.
            int cx = width / 3, cy = height / 2, radius = width / 50;
            for (int j = -2 * radius; j <= 2 * radius; j++) {
                for (int i = -2 * radius; i <= 2 * radius; i++) {
                    boolean ink = Math.max(Math.abs(i), Math.abs(j)) <= radius
                            && Math.abs(Math.abs(i) - Math.abs(j)) <= radius / 7;
                    rgb[(cy + j) * width + cx + i] = ink ? 0xffeeeeee : 0xff343434;
                }
            }
            FloatingClose hit = FloatingClose.find(rgb, width, height, width * 64 / 100, model);
            if (hit == null) {
                overlayMissed++;
                System.out.println("Overlay rejected on " + file.getName() + " reason=" + model.decision);
            } else if (Math.abs(hit.x - cx) > 3 || Math.abs(hit.y - cy) > 3) overlayWrong++;
            else overlayCorrect++;
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 0) throw new IllegalArgumentException("Supply one or more FC01 weight files");
        for (String path : args) {
            CloseBenchmark test = new CloseBenchmark(path);
            test.scenes(960, 5573);
            test.scenes(1220, 16421);
            for (FloatingClose.Comparison result : FloatingClose.Comparison.values()) {
                System.out.printf("initial %s positives=%d distractions=%d%n", result,
                        test.positives[result.ordinal()], test.negativeFrames[result.ordinal()]);
            }
            test.motion(ImageIO.read(new File(".android-build/close-data/neg_shots/recents.png")), 41603);
            test.translucent(ImageIO.read(new File(".android-build/close-data/neg_shots/recents.png")), 72051);
            test.translucent(ImageIO.read(new File(".android-build/close-data/neg_shots/settings2.png")), 50919);
            test.translucent(ImageIO.read(new File(".android-build/close-data/neg_shots/wifi.png")), 129857);
            test.translucent(ImageIO.read(new File(".android-build/close-data/neg_shots/settings1.png")), 238417);
            test.translucent(ImageIO.read(new File(".android-build/close-data/testset/tr_pill_ad.png")), 422811);
            test.translucent(ImageIO.read(new File(".android-build/close-data/testset/br_pill.png")), 79221);
            test.translucent(ImageIO.read(new File(".android-build/close-data/real_shots/douban_000_gt.png")), 230716);
            test.translucent(ImageIO.read(new File(".android-build/close-data/real_shots/hupu_001_gt.png")), 93682);
            for (String name : new String[]{"recents", "settings1", "settings2", "wifi"}) {
                test.background(new File(".android-build/close-data/neg_shots/" + name + ".png"));
            }
            for (String dir : new String[]{"testset", "real_shots"}) {
                File[] images = new File(".android-build/close-data/" + dir).listFiles((d, n) -> n.endsWith(".png"));
                int expected = dir.equals("testset") ? 20 : 2;
                if (images == null || images.length != expected) throw new IOException("Missing benchmark images: " + dir);
                for (File image : images) test.background(image);
            }
            // These screenshots contributed training patches. Keep their regression totals separate.
            CloseBenchmark regression = new CloseBenchmark(path);
            for (String name : new String[]{"calc", "calendar", "camera", "chrome1", "chrome2", "clock",
                    "dialer", "display", "drawer", "home1", "messages", "playstore"}) {
                regression.background(new File(".android-build/close-data/neg_shots/" + name + ".png"));
            }
            System.out.printf("Training UI strips=%d candidates=%d overlayCorrect=%d missed=%d misplaced=%d%n",
                    regression.backgrounds, regression.backgroundHits, regression.overlayCorrect,
                    regression.overlayMissed, regression.overlayWrong);
            System.out.printf("UI overlay correct=%d missed=%d misplaced=%d%n",
                    test.overlayCorrect, test.overlayMissed, test.overlayWrong);
            System.out.printf("%s correct=%d missed=%d misplaced=%d negativePairs=%d falseHits=%d falsePairs=%d backgroundStrips=%d backgroundHits=%d%n",
                    path, test.correct, test.missed, test.wrong, test.negatives, test.falseHits, test.falsePairs, test.backgrounds, test.backgroundHits);
        }
    }
}
