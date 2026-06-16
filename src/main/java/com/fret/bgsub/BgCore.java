package com.fret.bgsub;

import java.util.stream.IntStream;

/**
 * Core background-estimation algorithms, completely independent of ImageJ.
 *
 * <p>All methods operate on a row-major {@code float[]} of size {@code width*height}
 * (index = y*width + x). This keeps the numerical core unit-testable without any
 * ImageJ dependency, and lets the ImageJ plugin layer be a thin wrapper.</p>
 *
 * <p>Design goals (vs. ImageJ's built-in BackgroundSubtracter):</p>
 * <ul>
 *   <li>No internal image shrinking / bilinear re-enlargement &rarr; no block / wave
 *       artifacts in flat, low-signal (dark) regions.</li>
 *   <li>Pre-smoothing is OFF by default and fully optional.</li>
 *   <li>Pluggable {@link Method}s so new background models can be added without
 *       touching the plugin GUI logic.</li>
 * </ul>
 */
public final class BgCore {

    private BgCore() {}

    /** Background-estimation method. Add new entries here + a case in {@link #estimate}. */
    public enum Method {
        ROLLING_BALL("Rolling ball (full resolution)"),
        SLIDING_PARABOLOID("Sliding paraboloid (separable, fast)"),
        DISK_OPENING("Morphological opening (flat disk)");

        public final String label;
        Method(String label) { this.label = label; }

        public static Method fromLabel(String s) {
            for (Method m : values()) if (m.label.equals(s)) return m;
            return ROLLING_BALL;
        }
        public static String[] labels() {
            Method[] v = values();
            String[] out = new String[v.length];
            for (int i = 0; i < v.length; i++) out[i] = v[i].label;
            return out;
        }
    }

    /** Parameter bundle for a single background estimation. */
    public static final class Params {
        public Method method = Method.ROLLING_BALL;
        public double radius = 50.0;       // pixels (ball/disk radius; paraboloid curvature scale)
        /**
         * Gaussian pre-smoothing sigma (px) applied before estimation. This is
         * ESSENTIAL for the opening-based methods (rolling ball / disk): without it
         * the structuring element contacts the noisy surface only at noise peaks and
         * stamps its own shape ("ball imprint") into the background. Set 0 to disable.
         */
        public double presmoothSigma = 2.0;
        /**
         * Optional Gaussian smoothing of the *estimated background* (px). Removes any
         * residual SE imprints from the background surface. 0 = off. The background is
         * always re-clamped to <= the original image afterwards (no over-subtraction).
         */
        public double postsmoothSigma = 0.0;
        public int shrink = 1;             // optional speed/quality knob for ball/disk (1 = full res)

        public Params() {}
        public Params(Method method, double radius) { this.method = method; this.radius = radius; }
    }

    /**
     * Estimate the smooth background of {@code in} (lower envelope / opening).
     * Returns a new array; {@code in} is not modified.
     *
     * <p>The caller is responsible for any "light background" polarity handling
     * (simply negate {@code in} before calling and negate the returned background).</p>
     */
    public static float[] computeBackground(float[] in, int width, int height, Params p) {
        if (in == null || in.length != (long) width * height)
            throw new IllegalArgumentException("pixel array size != width*height");

        // Pre-smooth: prevents the structuring element from stamping its own shape
        // ("ball imprint") into the background at noise peaks.
        float[] src = (p.presmoothSigma > 0)
                ? gaussianBlur(in, width, height, p.presmoothSigma)
                : in;

        float[] bg = estimate(src, width, height, p);

        // Optional smoothing of the background surface itself.
        if (p.postsmoothSigma > 0) {
            bg = gaussianBlur(bg, width, height, p.postsmoothSigma);
        }

        // The background must never exceed the *original* image, otherwise smoothing
        // can cause over-subtraction (negative halos around bright edges).
        if (p.presmoothSigma > 0 || p.postsmoothSigma > 0) {
            for (int i = 0; i < bg.length; i++) {
                if (bg[i] > in[i]) bg[i] = in[i];
            }
        }
        return bg;
    }

    private static float[] estimate(float[] src, int w, int h, Params p) {
        switch (p.method) {
            case SLIDING_PARABOLOID:
                return paraboloidOpening(src, w, h, p.radius);
            case DISK_OPENING:
                return morphOpening(src, w, h, buildStructuringElement(p.radius, false), Math.max(1, p.shrink));
            case ROLLING_BALL:
            default:
                return morphOpening(src, w, h, buildStructuringElement(p.radius, true), Math.max(1, p.shrink));
        }
    }

    // ------------------------------------------------------------------
    // 1) Separable parabolic opening  (the "sliding paraboloid", cleanly)
    // ------------------------------------------------------------------
    // A circular paraboloid a*(x^2+y^2) is separable for BOTH erosion and
    // dilation, so a true 2-D opening is just: erodeX -> erodeY -> dilateX
    // -> dilateY, each a 1-D parabolic op done in O(n) via the lower-envelope
    // (Felzenszwalb-Huttenlocher) algorithm. No shrink, no interpolation.

    static float[] paraboloidOpening(float[] in, int w, int h, double radius) {
        // height = a * d^2. Using a = 1/radius makes the paraboloid follow the
        // background about as tightly as a rolling ball of the same radius
        // (matched empirically), so "radius" means the same thing across methods.
        double a = 1.0 / Math.max(radius, 1e-6);
        float[] buf = in.clone();

        // Erosion: rows then columns
        process1D(buf, w, h, a, true,  true);   // rows, erode
        process1D(buf, w, h, a, false, true);   // cols, erode
        // Dilation: rows then columns
        process1D(buf, w, h, a, true,  false);  // rows, dilate
        process1D(buf, w, h, a, false, false);  // cols, dilate
        return buf;
    }

    /** Apply a 1-D parabolic erosion/dilation along rows (horizontal) or columns. */
    private static void process1D(final float[] data, final int w, final int h,
                                  final double a, final boolean horizontal, final boolean erode) {
        final int nLines = horizontal ? h : w;
        final int n = horizontal ? w : h;
        IntStream.range(0, nLines).parallel().forEach(line -> {
            float[] f = new float[n];
            float[] out = new float[n];
            int[] v = new int[n + 1];
            double[] z = new double[n + 2];
            // gather
            if (horizontal) {
                int off = line * w;
                for (int x = 0; x < n; x++) f[x] = data[off + x];
            } else {
                for (int y = 0; y < n; y++) f[y] = data[y * w + line];
            }
            if (erode) erode1D(f, out, n, a, v, z);
            else       dilate1D(f, out, n, a, v, z);
            // scatter
            if (horizontal) {
                int off = line * w;
                for (int x = 0; x < n; x++) data[off + x] = out[x];
            } else {
                for (int y = 0; y < n; y++) data[y * w + line] = out[y];
            }
        });
    }

    /** out[i] = min_j ( f[j] + a*(i-j)^2 ) via lower envelope of parabolas. */
    static void erode1D(float[] f, float[] out, int n, double a, int[] v, double[] z) {
        if (n == 1) { out[0] = f[0]; return; }
        final double INF = Double.POSITIVE_INFINITY;
        int k = 0;
        v[0] = 0;
        z[0] = -INF;
        z[1] = INF;
        for (int q = 1; q < n; q++) {
            double fq = f[q] + a * (double) q * q;
            double s;
            while (true) {
                int vk = v[k];
                double fvk = f[vk] + a * (double) vk * vk;
                s = (fq - fvk) / (2.0 * a * (q - vk));
                if (s <= z[k]) { k--; } else break;
            }
            k++;
            v[k] = q;
            z[k] = s;
            z[k + 1] = INF;
        }
        k = 0;
        for (int i = 0; i < n; i++) {
            while (z[k + 1] < i) k++;
            double d = i - v[k];
            out[i] = (float) (f[v[k]] + a * d * d);
        }
    }

    /** out[i] = max_j ( f[j] - a*(i-j)^2 ). Done as negated erosion. */
    static void dilate1D(float[] f, float[] out, int n, double a, int[] v, double[] z) {
        float[] neg = new float[n];
        for (int i = 0; i < n; i++) neg[i] = -f[i];
        erode1D(neg, out, n, a, v, z);
        for (int i = 0; i < n; i++) out[i] = -out[i];
    }

    // ------------------------------------------------------------------
    // 2) Grayscale morphological opening with an explicit structuring element
    //    - Rolling ball  = non-flat SE (hemispherical dome heights)
    //    - Disk opening  = flat SE (zero heights)
    // ------------------------------------------------------------------

    /** Structuring element as parallel offset/height arrays. */
    static final class SE {
        final int[] dx;
        final int[] dy;
        final float[] hgt;   // additive height (0 for a flat disk)
        SE(int[] dx, int[] dy, float[] hgt) { this.dx = dx; this.dy = dy; this.hgt = hgt; }
        int size() { return dx.length; }
    }

    /**
     * Build a circular SE of the given radius.
     * @param ball if true, heights follow a hemisphere sqrt(r^2 - i^2 - j^2)
     *             (a true rolling ball); if false, all heights are 0 (flat disk).
     */
    static SE buildStructuringElement(double radius, boolean ball) {
        int r = (int) Math.round(radius);
        if (r < 1) r = 1;
        double r2 = (double) r * r;
        int cap = (2 * r + 1) * (2 * r + 1);
        int[] dx = new int[cap];
        int[] dy = new int[cap];
        float[] hgt = new float[cap];
        int n = 0;
        for (int j = -r; j <= r; j++) {
            for (int i = -r; i <= r; i++) {
                double d2 = (double) i * i + (double) j * j;
                if (d2 <= r2) {
                    dx[n] = i;
                    dy[n] = j;
                    hgt[n] = ball ? (float) Math.sqrt(r2 - d2) : 0f;
                    n++;
                }
            }
        }
        int[] sdx = new int[n], sdy = new int[n];
        float[] sh = new float[n];
        System.arraycopy(dx, 0, sdx, 0, n);
        System.arraycopy(dy, 0, sdy, 0, n);
        System.arraycopy(hgt, 0, sh, 0, n);
        return new SE(sdx, sdy, sh);
    }

    /**
     * Grayscale opening = dilation(erosion(img)) with the given SE.
     * Border handling: replicate edge pixels (clamp coordinates).
     * @param shrink optional integer downsample (min-pool) factor for speed;
     *               1 keeps full resolution (cleanest, no interpolation).
     */
    static float[] morphOpening(float[] in, int w, int h, SE se, int shrink) {
        if (shrink <= 1) {
            float[] eroded = erodeSE(in, w, h, se);
            return dilateSE(eroded, w, h, se);
        }
        // Optional fast path: min-pool down, open with a scaled SE, nearest-up.
        int sw = (w + shrink - 1) / shrink;
        int sh = (h + shrink - 1) / shrink;
        float[] small = minPool(in, w, h, shrink, sw, sh);
        SE seSmall = buildStructuringElement(Math.max(1.0, radiusOf(se) / shrink), isBall(se));
        float[] e = erodeSE(small, sw, sh, seSmall);
        float[] bgSmall = dilateSE(e, sw, sh, seSmall);
        return nearestUp(bgSmall, sw, sh, w, h, shrink);
    }

    private static float[] erodeSE(float[] in, int w, int h, SE se) {
        final float[] out = new float[w * h];
        final int sz = se.size();
        IntStream.range(0, h).parallel().forEach(y -> {
            for (int x = 0; x < w; x++) {
                float m = Float.POSITIVE_INFINITY;
                for (int k = 0; k < sz; k++) {
                    int xx = clamp(x + se.dx[k], w);
                    int yy = clamp(y + se.dy[k], h);
                    float val = in[yy * w + xx] - se.hgt[k];
                    if (val < m) m = val;
                }
                out[y * w + x] = m;
            }
        });
        return out;
    }

    private static float[] dilateSE(float[] in, int w, int h, SE se) {
        final float[] out = new float[w * h];
        final int sz = se.size();
        IntStream.range(0, h).parallel().forEach(y -> {
            for (int x = 0; x < w; x++) {
                float m = Float.NEGATIVE_INFINITY;
                for (int k = 0; k < sz; k++) {
                    int xx = clamp(x - se.dx[k], w);
                    int yy = clamp(y - se.dy[k], h);
                    float val = in[yy * w + xx] + se.hgt[k];
                    if (val > m) m = val;
                }
                out[y * w + x] = m;
            }
        });
        return out;
    }

    // --- helpers for the optional shrink path ---
    private static double radiusOf(SE se) {
        int max = 0;
        for (int i = 0; i < se.dx.length; i++) {
            max = Math.max(max, Math.max(Math.abs(se.dx[i]), Math.abs(se.dy[i])));
        }
        return max;
    }
    private static boolean isBall(SE se) {
        for (float v : se.hgt) if (v != 0f) return true;
        return false;
    }
    private static float[] minPool(float[] in, int w, int h, int s, int sw, int sh) {
        float[] out = new float[sw * sh];
        for (int sy = 0; sy < sh; sy++) {
            for (int sx = 0; sx < sw; sx++) {
                float m = Float.POSITIVE_INFINITY;
                for (int j = 0; j < s; j++) {
                    int y = sy * s + j; if (y >= h) break;
                    for (int i = 0; i < s; i++) {
                        int x = sx * s + i; if (x >= w) break;
                        float v = in[y * w + x];
                        if (v < m) m = v;
                    }
                }
                out[sy * sw + sx] = m;
            }
        }
        return out;
    }
    private static float[] nearestUp(float[] in, int sw, int sh, int w, int h, int s) {
        float[] out = new float[w * h];
        for (int y = 0; y < h; y++) {
            int sy = Math.min(y / s, sh - 1);
            for (int x = 0; x < w; x++) {
                int sx = Math.min(x / s, sw - 1);
                out[y * w + x] = in[sy * sw + sx];
            }
        }
        return out;
    }

    private static int clamp(int v, int n) {
        if (v < 0) return 0;
        if (v >= n) return n - 1;
        return v;
    }

    // ------------------------------------------------------------------
    // Separable Gaussian blur (edge-replicated). Used for pre/post smoothing.
    // ------------------------------------------------------------------
    static float[] gaussianBlur(float[] in, int w, int h, double sigma) {
        if (sigma <= 0) return in.clone();
        float[] kernel = gaussKernel(sigma);
        int kr = kernel.length / 2;
        float[] tmp = new float[w * h];
        // horizontal pass
        IntStream.range(0, h).parallel().forEach(y -> {
            int off = y * w;
            for (int x = 0; x < w; x++) {
                float s = 0f;
                for (int k = -kr; k <= kr; k++) {
                    int xx = clamp(x + k, w);
                    s += in[off + xx] * kernel[k + kr];
                }
                tmp[off + x] = s;
            }
        });
        float[] out = new float[w * h];
        // vertical pass
        IntStream.range(0, w).parallel().forEach(x -> {
            for (int y = 0; y < h; y++) {
                float s = 0f;
                for (int k = -kr; k <= kr; k++) {
                    int yy = clamp(y + k, h);
                    s += tmp[yy * w + x] * kernel[k + kr];
                }
                out[y * w + x] = s;
            }
        });
        return out;
    }

    private static float[] gaussKernel(double sigma) {
        int kr = Math.max(1, (int) Math.ceil(3.0 * sigma));
        float[] k = new float[2 * kr + 1];
        double sum = 0;
        double s2 = 2.0 * sigma * sigma;
        for (int i = -kr; i <= kr; i++) {
            double v = Math.exp(-(i * i) / s2);
            k[i + kr] = (float) v;
            sum += v;
        }
        for (int i = 0; i < k.length; i++) k[i] /= (float) sum;
        return k;
    }
}
