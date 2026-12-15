package com.instinct.camera;

/* لصق بانوراما بسيط: بيدوّر على منطقة التراكب بين كل صورتين ويلزقهم
   بخط ناعم. مش بيعمل تصحيح منظور ولا معايرة عدسة، ولو مالقاش تراكب
   واضح بيرجّع null عشان التطبيق يحفظ الصور لوحدها بدل ما يطلع صورة مشوّهة. */
final class PanoStitcher {

    private PanoStitcher() { }

    static final class Result {
        final int[] pixels;
        final int width;
        final int height;
        final double confidence;

        Result(int[] pixels, int width, int height, double confidence) {
            this.pixels = pixels;
            this.width = width;
            this.height = height;
            this.confidence = confidence;
        }
    }

    /* frames: صور بنفس المقاس بالعرض والطول. */
    static Result stitch(int[][] frames, int width, int height) {
        if (frames == null || frames.length < 2) return null;
        int canvasWidth = width;
        int[] canvas = new int[canvasWidth * height];
        System.arraycopy(frames[0], 0, canvas, 0, width * height);
        double worst = 1.0;

        for (int i = 1; i < frames.length; i += 1) {
            int overlap = findOverlap(frames[i - 1], frames[i], width, height);
            if (overlap <= 0) return null;
            double score = (double) overlap / width;
            if (score < 0.12) return null; /* تراكب ضعيف جدًا */
            if (score < worst) worst = score;

            int add = width - overlap;
            int[] bigger = new int[(canvasWidth + add) * height];
            java.util.Arrays.fill(bigger, 0);
            for (int y = 0; y < height; y += 1) {
                for (int x = 0; x < canvasWidth; x += 1) {
                    bigger[y * (canvasWidth + add) + x] = canvas[y * canvasWidth + x];
                }
                int feather = Math.min(48, overlap / 3);
                for (int x = 0; x < add; x += 1) {
                    int destX = canvasWidth + x;
                    int sourceX = overlap + x;
                    int value = frames[i][y * width + sourceX];
                    if (x < feather) {
                        int prevX = canvasWidth - overlap + x;
                        int prev = canvas[y * canvasWidth + prevX];
                        double t = (double) x / feather;
                        value = blend(prev, value, t);
                    }
                    bigger[y * (canvasWidth + add) + destX] = value;
                }
            }
            canvas = bigger;
            canvasWidth += add;
        }
        return new Result(canvas, canvasWidth, height, worst);
    }

    /* بيرجع عرض منطقة التراكب بين صورتين متتاليتين. */
    private static int findOverlap(int[] first, int[] second, int width, int height) {
        int minOverlap = Math.max(64, width / 5);
        int maxOverlap = width - Math.max(32, width / 8);
        int bestOverlap = -1;
        long bestScore = Long.MAX_VALUE;
        int step = Math.max(2, width / 160);
        int rowStep = Math.max(2, height / 60);

        for (int overlap = minOverlap; overlap <= maxOverlap; overlap += step) {
            long diff = 0;
            int samples = 0;
            int secondStart = width - overlap;
            for (int y = height / 5; y < height * 4 / 5; y += rowStep) {
                int row = y * width;
                for (int x = 0; x < overlap; x += step) {
                    diff += Math.abs(luma(first[row + secondStart + x]) - luma(second[row + x]));
                    samples += 1;
                }
            }
            if (samples == 0) continue;
            long score = diff / samples;
            if (score < bestScore) {
                bestScore = score;
                bestOverlap = overlap;
            }
        }
        /* لو أحسن تطابق لسه سيء جدًا، يبقى مفيش تراكب حقيقي. */
        if (bestOverlap < 0 || bestScore > 42) return -1;
        return bestOverlap;
    }

    private static int luma(int color) {
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        int b = color & 0xFF;
        return (r * 77 + g * 150 + b * 29) >> 8;
    }

    private static int blend(int a, int b, double t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        int r = (int) Math.round(ar + (br - ar) * t);
        int g = (int) Math.round(ag + (bg - ag) * t);
        int bl = (int) Math.round(ab + (bb - ab) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }
}
