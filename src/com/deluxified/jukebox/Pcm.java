package com.deluxified.jukebox;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;

/**
 * The playing song decoded a second time, far faster than it plays, so the visuals have its real
 * samples (the system Visualizer only hands out 8-bit snapshots 20 times a second) and can see
 * what's coming: mono[] holds the samples, spec[] a spectrum row every HOP samples, and once the
 * whole song is in, analysis says how it drives and where its parts change.
 */
final class Pcm extends Thread {
    static final int BANDS = 32, HOP = 2048, MAX_MIN = 15;
    final String path;
    volatile short[] mono = new short[0];
    volatile byte[] spec = new byte[0];   // rows x BANDS, 0..255
    volatile int rate = 44100, have, rows;
    volatile Analysis analysis;
    volatile boolean stop;

    Pcm(String path) {
        super("jukebox-pcm");
        this.path = path;
        setPriority(Thread.MIN_PRIORITY + 1);
        start();
    }

    /** Where in mono[] the player is at ms. */
    int sample(double ms) { return (int) (ms * rate / 1000); }

    @Override public void run() {
        MediaExtractor ex = new MediaExtractor();
        MediaCodec codec = null;
        try {
            ex.setDataSource(path);
            MediaFormat fmt = null;
            for (int t = 0; t < ex.getTrackCount(); t++) {
                MediaFormat f = ex.getTrackFormat(t);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) { fmt = f; ex.selectTrack(t); break; }
            }
            if (fmt == null) return;
            int ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            long secs = Math.min(fmt.getLong(MediaFormat.KEY_DURATION) / 1000000 + 2, MAX_MIN * 60);
            int cap = (int) secs * rate;
            short[] out = new short[cap];
            spec = new byte[(cap / HOP + 1) * BANDS];
            mono = out;
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME));
            codec.configure(fmt, null, null, 0);
            codec.start();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inEnd = false, outEnd = false;
            int h = 0;
            while (!outEnd && !stop && h < cap) {
                if (!inEnd) {
                    int i = codec.dequeueInputBuffer(5000);
                    if (i >= 0) {
                        int n = ex.readSampleData(codec.getInputBuffer(i), 0);
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inEnd = true; }
                        else { codec.queueInputBuffer(i, 0, n, ex.getSampleTime(), 0); ex.advance(); }
                    }
                }
                int o = codec.dequeueOutputBuffer(info, 5000);
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                } else if (o >= 0) {
                    ByteBuffer b = codec.getOutputBuffer(o);
                    b.position(info.offset).limit(info.offset + info.size);
                    ShortBuffer sb = b.order(ByteOrder.nativeOrder()).asShortBuffer();
                    for (int frames = sb.remaining() / ch; frames > 0 && h < cap; frames--) {
                        int s = 0;
                        for (int c = 0; c < ch; c++) s += sb.get();
                        out[h++] = (short) (s / ch);
                    }
                    have = h;
                    codec.releaseOutputBuffer(o, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outEnd = true;
                    spectrum(out, h);
                }
            }
            if (!stop) analysis = Analysis.of(out, h, rate);
        } catch (Exception ignored) {
            // an odd file: the visuals fall back to the Visualizer's snapshots
        } finally {
            if (codec != null) try { codec.release(); } catch (Exception ignored) {}
            ex.release();
        }
    }

    // ---- spectrum rows: a Hann-windowed FFT of 2*HOP samples every HOP, folded into log-spaced bands ----

    private static final int N = HOP * 2;
    private final float[] re = new float[N], im = new float[N], win = new float[N], cos = new float[N / 2], sin = new float[N / 2];
    private final int[] edge = new int[BANDS + 1];
    private boolean ready;

    private void spectrum(short[] s, int h) {
        if (!ready) {
            for (int i = 0; i < N; i++) win[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / N));
            for (int i = 0; i < N / 2; i++) { cos[i] = (float) Math.cos(2 * Math.PI * i / N); sin[i] = (float) -Math.sin(2 * Math.PI * i / N); }
            double binHz = rate / (double) N, lo = 50 / binHz, hi = Math.min(N / 2 - 1, 12000 / binHz);
            edge[0] = (int) Math.max(1, lo);
            for (int b = 1; b <= BANDS; b++) edge[b] = Math.max(edge[b - 1] + 1, (int) Math.round(lo * Math.pow(hi / lo, b / (double) BANDS)));
            ready = true;
        }
        byte[] sp = spec;
        int r = rows;
        for (; (r + 2) * HOP <= h && (r + 1) * BANDS <= sp.length; r++) {
            int o = r * HOP;
            for (int i = 0; i < N; i++) { re[i] = s[o + i] * win[i]; im[i] = 0; }
            fft();
            for (int b = 0; b < BANDS; b++) {
                double m = 0;
                for (int k = edge[b]; k < edge[b + 1] && k < N / 2; k++) m = Math.max(m, re[k] * re[k] + im[k] * im[k]);
                // dB under a full-scale sine, with the treble tilted up 15 dB so the right side isn't flat; 55 dB of range
                double db = 10 * Math.log10(m / ((double) N * N / 16 * 32768.0 * 32768.0) + 1e-12) + 15.0 * b / BANDS;
                sp[r * BANDS + b] = (byte) Math.max(0, Math.min(255, (int) ((db + 58) / 55 * 255)));
            }
        }
        rows = r;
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
