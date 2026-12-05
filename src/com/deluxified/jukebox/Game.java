package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;

/**
 * What the arcade-game visuals share. Each draws the song as a game that plays itself in time:
 * the low hits (kick, bass note) and high hits (snare) that Shape found are known seconds ahead,
 * so a ball, a shot or a mouth can be made to arrive exactly as each one sounds. A subclass draws
 * a frame from the clock alone (now, in rows) and the lists of hits, with no state of its own to
 * drift, so a seek or a new song needs nothing special.
 * Drawn on TvView's 1920x1080 canvas; keep clear of y > 930, where the song's caption is.
 */
abstract class Game {
    static final float W = TvView.VW, H = TvView.VH;
    static final int SPARK = 0xffffe9a8, DARK = 0xff05060b;
    protected final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint();
    protected final Path path = new Path();
    protected Shape sh;
    protected double now;        // the playing position, in Shape rows
    protected float perSec = 21.5f, dt;   // rows in a second; seconds since the last frame
    protected boolean playing;
    protected int song;          // goes up when another song (another Shape) takes over, for subclasses that plan ahead
    // the rows with a low hit, with a high hit, and with either, in order
    protected int[] kicks = new int[256], snares = new int[256], any = new int[256];
    protected int nk, ns, na;
    private int indexed;
    private long last;

    final void draw(Canvas c, JukeboxService sv, int accent) {
        long clock = SystemClock.uptimeMillis();
        dt = Math.min(0.05f, (clock - last) / 1000f);
        last = clock;
        Pcm pcm = sv.djTalking ? null : sv.pcm;
        Shape s = pcm == null ? null : pcm.shape;
        if (s != sh) { sh = s; nk = ns = na = indexed = 0; song++; }
        playing = sv.playing();
        if (sh != null) {
            perSec = sh.rate / (float) Shape.HOP;
            now = sh.row(sv.clock());
            for (int to = sh.hits; indexed < to; indexed++) {
                boolean k = sh.kick[indexed] > 0, n = sh.snare[indexed] > 0;
                if (k) { kicks = room(kicks, nk); kicks[nk++] = indexed; }
                if (n) { snares = room(snares, ns); snares[ns++] = indexed; }
                if (k || n) { any = room(any, na); any[na++] = indexed; }
            }
        } else now = 0;
        paint(c, accent);
    }

    abstract void paint(Canvas c, int accent);

    private static int[] room(int[] a, int n) { return n < a.length ? a : java.util.Arrays.copyOf(a, a.length * 2); }

    /** The index in a (n long) of the last hit at or before row, or -1. */
    protected static int last(int[] a, int n, double row) {
        int lo = 0, hi = n - 1, at = -1;
        while (lo <= hi) { int mid = (lo + hi) >>> 1; if (a[mid] <= row) { at = mid; lo = mid + 1; } else hi = mid - 1; }
        return at;
    }

    /** Seconds since hit i of a sounded (negative while it is still coming); a long time when there is no such hit. */
    protected float since(int[] a, int n, int i) { return i < 0 || i >= n ? 99 : (float) (now - a[i]) / perSec; }

    /** How far now is from hit i of a toward hit i + 1, 0..1; before the first hit or after the last known, 0. */
    protected float between(int[] a, int n, int i) {
        if (i < 0 || i + 1 >= n) return 0;
        return Math.max(0, Math.min(1, (float) (now - a[i]) / Math.max(1, a[i + 1] - a[i])));
    }

    /** A fixed number 0..1 for n (and a second, third... for other salts): the same every frame, so things stay where they were put. */
    protected static float rnd(int n, int salt) {
        int h = (n + 1) * 0x9E3779B1 + salt * 0x85EBCA6B;
        h ^= h >>> 15; h *= 0x2C1B3C6D; h ^= h >>> 12;
        return (h >>> 8) / 16777216f;
    }

    protected static float ease(float f) { return f * f * (3 - 2 * f); }
    protected static float mix(float a, float b, float f) { return a + (b - a) * f; }
    protected float level(double row) { return sh == null ? 0 : sh.level((int) row); }
    protected int strength(int[] a, int i, boolean kick) { return kick ? sh.kick[a[i]] : sh.snare[a[i]]; }
}
