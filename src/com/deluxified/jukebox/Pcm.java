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
 * what's coming: mono[] holds the samples, shape their outline, loudness and hits (see Shape), and
 * once the whole song is in, analysis says how it drives and where its parts change.
 */
final class Pcm extends Thread {
    static final int MAX_MIN = 15;
    final String path;
    volatile short[] mono = new short[0];
    volatile Shape shape;
    volatile int rate = 44100, have;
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
            Shape sh = null;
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
                    if (sh == null) shape = sh = new Shape(rate, cap);   // made here: by now the decoder has said the real sample rate
                    sh.add(out, h, outEnd);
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
}
