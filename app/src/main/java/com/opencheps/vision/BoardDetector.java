package com.opencheps.vision;

import android.graphics.Bitmap;
import android.util.Log;

public class BoardDetector {

    public static class Board {
        public final int left, top, side;
        public final float square;
        public final double confidence;
        public Board(int left, int top, int side, double confidence) {
            this.left = left; this.top = top; this.side = side;
            this.square = side / 8f;
            this.confidence = confidence;
        }
    }

    private static final String TAG = "OC/Detector";
    private static final int WORK_MAX_EDGE = 360;
    private static final double ACCEPT_THRESHOLD = 18.0;

    public static Board locate(Bitmap src) {
        if (src == null) return null;
        long t0 = System.nanoTime();

        int W0 = src.getWidth(), H0 = src.getHeight();
        float scale = Math.min(1f, (float) WORK_MAX_EDGE / Math.max(W0, H0));
        int W = Math.max(1, Math.round(W0 * scale));
        int H = Math.max(1, Math.round(H0 * scale));
        if (Math.min(W, H) < 40) return null;

        Bitmap work = (W != W0 || H != H0)
                ? Bitmap.createScaledBitmap(src, W, H, true)
                : src;

        int[] argb = new int[W * H];
        work.getPixels(argb, 0, W, 0, 0, W, H);
        if (work != src) work.recycle();

        int[] gray = new int[W * H];
        for (int i = 0; i < gray.length; i++) {
            int p = argb[i];
            int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, b = p & 0xFF;
            gray[i] = (r * 299 + g * 587 + b * 114) / 1000;
        }

        int Wp = W + 1;
        long[] ii = new long[Wp * (H + 1)];
        for (int y = 0; y < H; y++) {
            long row = 0;
            int srcBase = y * W;
            int dstBase = (y + 1) * Wp;
            int prevBase = y * Wp;
            for (int x = 0; x < W; x++) {
                row += gray[srcBase + x];
                ii[dstBase + x + 1] = ii[prevBase + x + 1] + row;
            }
        }

        int maxSide = Math.min(W, H);
        int minSide = Math.min(maxSide, Math.max(40, maxSide / 3));

        Candidate best = null;

        int sizeStep = Math.max(4, (maxSide - minSide) / 24);
        for (int s = minSide; ; s = Math.min(maxSide, s + sizeStep)) {
            int cell = s / 8, posStep = Math.max(3, cell / 2);
            for (int y = 0; ; y = Math.min(H - s, y + posStep)) {
                for (int x = 0; ; x = Math.min(W - s, x + posStep)) {
                    double score = checkerScore(ii, Wp, x, y, s);
                    if (best == null || score > best.score)
                        best = new Candidate(x, y, s, cell, score);
                    if (x == W - s) break;
                }
                if (y == H - s) break;
            }
            if (s == maxSide) break;
        }

        if (best == null) return null;

        Candidate refined = refine(ii, Wp, W, H, best);

        long elapsed = (System.nanoTime() - t0) / 1_000_000;
        Log.d(TAG, "locate: " + W + "x" + H + " best=" + refined.score
                + " bbox=(" + refined.x + "," + refined.y + ",s=" + refined.side + ")"
                + " in " + elapsed + " ms");

        if (refined.score < ACCEPT_THRESHOLD) return null;

        int left = Math.round(refined.x * (float) W0 / W);
        int top = Math.round(refined.y * (float) H0 / H);
        int side = Math.min(Math.min(W0 - left, H0 - top),
                Math.round(refined.side * (float) W0 / W));
        return side >= 64 ? new Board(left, top, side, refined.score) : null;
    }

    private static Candidate refine(long[] ii, int Wp, int W, int H, Candidate c) {
        Candidate best = c;
        int radius = Math.max(3, c.cell / 2);
        // First refine position; then refine the size without rounding to eight pixels.
        for (int pass = 0; pass < 2; pass++) {
            Candidate seed = best;
            for (int dy = -radius; dy <= radius; dy++) {
                for (int dx = -radius; dx <= radius; dx++) {
                    int x = seed.x + dx, y = seed.y + dy;
                    if (x < 0 || y < 0 || x + seed.side > W || y + seed.side > H) continue;
                    double score = checkerScore(ii, Wp, x, y, seed.side);
                    if (score > best.score) best = new Candidate(x, y, seed.side, seed.cell, score);
                }
            }
            seed = best;
            for (int s = Math.max(40, seed.side - radius); s <= Math.min(Math.min(W, H), seed.side + radius); s++) {
                int x = Math.min(seed.x, W - s), y = Math.min(seed.y, H - s);
                double score = checkerScore(ii, Wp, x, y, s);
                if (score > best.score) best = new Candidate(x, y, s, s / 8, score);
            }
        }
        return best;
    }

    private static double checkerScore(long[] ii, int Wp, int x0, int y0, int side) {
        double[] light = new double[32], dark = new double[32], corners = new double[4];
        int li = 0, di = 0;
        for (int r = 0; r < 8; r++) {
            int cy = y0 + Math.round(r * side / 8f);
            int h = y0 + Math.round((r + 1) * side / 8f) - cy;
            for (int f = 0; f < 8; f++) {
                int cx = x0 + Math.round(f * side / 8f);
                int w = x0 + Math.round((f + 1) * side / 8f) - cx;
                int cell = Math.min(w, h);
                int samp = Math.max(1, cell / 5), inset = Math.max(1, cell / 6);
                corners[0] = boxMean(ii, Wp, cx + inset, cy + inset, samp);
                corners[1] = boxMean(ii, Wp, cx + w - inset - samp, cy + inset, samp);
                corners[2] = boxMean(ii, Wp, cx + inset, cy + h - inset - samp, samp);
                corners[3] = boxMean(ii, Wp, cx + w - inset - samp, cy + h - inset - samp, samp);
                sort4(corners);
                double m = (corners[1] + corners[2]) * 0.5;
                if (((r + f) & 1) == 0) light[li++] = m; else dark[di++] = m;
            }
        }
        double meanL = mean(light), meanD = mean(dark);
        double sep = Math.abs(meanL - meanD);
        return sep * sep / (4.0 + std(light, meanL) + std(dark, meanD));
    }

    private static void sort4(double[] a) {
        double t;
        if (a[0] > a[1]) { t = a[0]; a[0] = a[1]; a[1] = t; }
        if (a[2] > a[3]) { t = a[2]; a[2] = a[3]; a[3] = t; }
        if (a[0] > a[2]) { t = a[0]; a[0] = a[2]; a[2] = t; }
        if (a[1] > a[3]) { t = a[1]; a[1] = a[3]; a[3] = t; }
        if (a[1] > a[2]) { t = a[1]; a[1] = a[2]; a[2] = t; }
    }

    private static double mean(double[] a) {
        double s = 0; for (double v : a) s += v; return s / a.length;
    }

    private static double std(double[] a, double m) {
        double s = 0;
        for (double v : a) { double d = v - m; s += d * d; }
        return Math.sqrt(s / a.length);
    }

    private static double boxMean(long[] ii, int Wp, int x, int y, int s) {
        int x2 = x + s, y2 = y + s;
        long sum = ii[y2 * Wp + x2] - ii[y * Wp + x2] - ii[y2 * Wp + x] + ii[y * Wp + x];
        return (double) sum / (s * s);
    }

    private static final class Candidate {
        final int x, y, side, cell;
        final double score;
        Candidate(int x, int y, int side, int cell, double score) {
            this.x = x; this.y = y; this.side = side; this.cell = cell; this.score = score;
        }
    }
}
