package com.deluxified.jukebox;

/**
 * The shape of a song, built up as Pcm decodes it, for the visuals that draw the song itself:
 * every CH samples the wave's lowest and highest point; every HOP samples a row with its loudness,
 * a spectrum, and whether a low hit (kick, bass note) or a high hit (snare, clap) lands there.
 * Plain arithmetic, no Android, so it can be run on a desk against raw PCM.
 */
final class Shape {
    static final int BANDS = 32, HOP = 2048, CH = 512, LOW = 6, HIGH = 12;   // bands under LOW count toward a kick, from HIGH up toward a snare
    final int rate;
    final byte[] spec;                    // rows x BANDS, 0..255 over 55 dB
    final byte[] loud, kick, snare;       // per row: loudness 0..255 over 60 dB; hit strength, 0 = none
    final byte[] wmin, wmax;              // per chunk, signed 8-bit
    volatile int rows, hits, chunks;      // how many rows, rows checked for hits, and chunks are filled in
    volatile int top = 1;                 // the loudest row so far

    Shape(int rate, int cap) {
        this.rate = rate;
        int r = cap / HOP + 1;
        spec = new byte[r * BANDS];
        loud = new byte[r]; kick = new byte[r]; snare = new byte[r];
        fluxLo = new float[r]; fluxHi = new float[r];
        wmin = new byte[cap / CH + 1]; wmax = new byte[cap / CH + 1];
        for (int i = 0; i < N; i++) win[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / N));
        for (int i = 0; i < N / 2; i++) { cos[i] = (float) Math.cos(2 * Math.PI * i / N); sin[i] = (float) -Math.sin(2 * Math.PI * i / N); }
        double binHz = rate / (double) N, lo = 50 / binHz, hi = Math.min(N / 2 - 1, 12000 / binHz);
        edge[0] = (int) Math.max(1, lo);
        for (int b = 1; b <= BANDS; b++) edge[b] = Math.max(edge[b - 1] + 1, (int) Math.round(lo * Math.pow(hi / lo, b / (double) BANDS)));
    }

    double row(double ms) { return ms * rate / 1000 / HOP; }

    static final int SMOOTH = 7, RANGE = 105;   // level() averages over +-SMOOTH rows; RANGE (of 255 = 60 dB) under the loudest is the floor

    /** How loud the song is around a row, 0..1: 0 while it's quiet, 1 at its loudest, with the climb between as a ramp. */
    float level(int row) {
        int sum = 0, n = 0, have = rows;
        for (int r = Math.max(0, row - SMOOTH); r <= row + SMOOTH && r < have; r++) { sum += loud[r] & 0xff; n++; }
        if (n == 0) return 0;
        float v = Math.max(0, Math.min(1, (sum / (float) n - (top - RANGE)) / RANGE));
        return v * v * (3 - 2 * v);
    }

    private static final int N = HOP * 2;
    private final float[] re = new float[N], im = new float[N], win = new float[N], cos = new float[N / 2], sin = new float[N / 2];
    private final float[] fluxLo, fluxHi;
    private final int[] edge = new int[BANDS + 1];

    /** Take in the samples up to h. With end, the last rows are checked for hits too (nothing more is coming). */
    void add(short[] s, int h, boolean end) {
        int c = chunks;
        for (; (c + 1) * CH <= h && c < wmin.length; c++) {
            int lo = 0, hi = 0;
            for (int i = c * CH, e = i + CH; i < e; i++) { if (s[i] < lo) lo = s[i]; else if (s[i] > hi) hi = s[i]; }
            wmin[c] = (byte) (lo >> 8); wmax[c] = (byte) (hi >> 8);
        }
        chunks = c;
        int r = rows;
        for (; (r + 2) * HOP <= h && r < loud.length; r++) {
            int o = r * HOP;
            double e = 0;
            for (int i = 0; i < HOP; i++) e += (double) s[o + i] * s[o + i];
            int l = (int) ((10 * Math.log10(e / HOP / (32768.0 * 32768.0) + 1e-9) + 60) / 60 * 255);
            loud[r] = (byte) Math.max(0, Math.min(255, l));
            if (l > top) top = Math.min(255, l);
            for (int i = 0; i < N; i++) { re[i] = s[o + i] * win[i]; im[i] = 0; }
            fft();
            float lo = 0, hi = 0;
            for (int b = 0; b < BANDS; b++) {
                double m = 0;
                for (int k = edge[b]; k < edge[b + 1] && k < N / 2; k++) m = Math.max(m, re[k] * re[k] + im[k] * im[k]);
                // dB under a full-scale sine, with the treble tilted up 15 dB so the right side isn't flat
                double db = 10 * Math.log10(m / ((double) N * N / 16 * 32768.0 * 32768.0) + 1e-12) + 15.0 * b / BANDS;
                int v = Math.max(0, Math.min(255, (int) ((db + 58) / 55 * 255)));
                int rise = r == 0 ? 0 : v - (spec[(r - 1) * BANDS + b] & 0xff);
                if (rise > 0) { if (b < LOW) lo += rise; else if (b >= HIGH) hi += rise; }
                spec[r * BANDS + b] = (byte) v;
            }
            fluxLo[r] = lo / LOW; fluxHi[r] = hi / (BANDS - HIGH);
        }
        rows = r;
        // a hit is a row whose rise stands out from the second around it; that needs a few rows after it
        int q = hits;
        for (int last = end ? r : r - AFTER; q < last; q++) {
            // and not right behind another: a third of a second apart for the low ones, so each can be seen and answered
            kick[q] = near(kick, q, 7) ? 0 : hit(fluxLo, q, r, 14);
            snare[q] = near(snare, q, 4) ? 0 : hit(fluxHi, q, r, 9);
        }
        hits = Math.max(hits, q);
    }

    private static final int BEFORE = 16, AFTER = 6;

    private static boolean near(byte[] hits, int q, int gap) {
        for (int k = Math.max(0, q - gap); k < q; k++) if (hits[k] != 0) return true;
        return false;
    }

    private static byte hit(float[] flux, int q, int rows, float floor) {
        float v = flux[q], sum = 0; int n = 0;
        if (v < floor) return 0;
        for (int k = Math.max(0, q - BEFORE); k < Math.min(rows, q + AFTER + 1); k++) { sum += flux[k]; n++; }
        if (v < 1.9f * sum / n) return 0;
        for (int k = Math.max(0, q - 2); k < Math.min(rows, q + 3); k++) if (flux[k] > v || (flux[k] == v && k < q)) return 0;
        return (byte) Math.max(1, Math.min(127, (int) (v * 2)));
    }

    private void fft() {
        for (int i = 1, j = 0; i < N; i++) {
            int bit = N >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { float t = re[i]; re[i] = re[j]; re[j] = t; }
        }
        for (int len = 2; len <= N; len <<= 1) {
            int half = len >> 1, step = N / len;
            for (int i = 0; i < N; i += len)
                for (int k = 0, w = 0; k < half; k++, w += step) {
                    float xr = re[i + k + half] * cos[w] - im[i + k + half] * sin[w], xi = re[i + k + half] * sin[w] + im[i + k + half] * cos[w];
                    re[i + k + half] = re[i + k] - xr; im[i + k + half] = im[i + k] - xi;
                    re[i + k] += xr; im[i + k] += xi;
                }
        }
    }
}
