package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;
import java.util.Random;

/**
 * "Moon buggy": the song from the side, about 15 seconds of it, scrolling right to left under a
 * buggy that stays a third of the way in. The ground is the song's loudness: flat while it's quiet,
 * rising to a plateau where it gets loud. The sound wave itself runs along underneath. Low hits
 * (kick, bass note) are rocks on the ground and the buggy hops each one as it lands; high hits
 * (snare) hang above as sparks and the buggy shoots each one.
 * Drawn on TvView's 1920x1080 canvas from what Pcm has decoded ahead of the player.
 */
final class Buggy {
    static final float SECONDS = 15, AT = 0.3f, W = TvView.VW, PAD = 140;        // PAD: drawn past both edges, into a TV's overscan
    static final float FLAT = 640, RISE = 300, WAVE_Y = 820, WAVE_H = 105, SPARK = 150;
    static final int SMOOTH = 7, RANGE = 105;   // the ground is the loudness averaged over +-SMOOTH rows; RANGE (of 255 = 60 dB) under the loudest is flat

    private float[] ground = new float[0], strip = new float[0];
    private int[] stripColors = new int[0];
    private final float[] star = new float[90];
    private final Paint fill = new Paint(), ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private int rowSeen = -1;
    private float air, vy, spin, shot = 1;   // height off the ground and its speed; wheel angle; the shot's age (0 = just fired, 1 = gone)
    private long last;

    Buggy() {
        Random r = new Random(7);
        for (int i = 0; i < star.length; i += 3) { star[i] = r.nextFloat(); star[i + 1] = r.nextFloat() * 480; star[i + 2] = 1 + r.nextFloat() * 2.2f; }
    }

    void draw(Canvas c, JukeboxService sv, int accent) {
        long clock = SystemClock.uptimeMillis();
        float dt = Math.min(0.05f, (clock - last) / 1000f);
        last = clock;
        Pcm pcm = sv.djTalking ? null : sv.pcm;
        Shape sh = pcm == null ? null : pcm.shape;
        double now = sh == null ? 0 : sh.row(sv.clock());                 // in rows
        float perRow = sh == null ? 6 : W / (SECONDS * sh.rate / Shape.HOP);   // canvas px per row
        float buggyX = W * AT;
        int line = TvView.blend(accent, Color.WHITE, 0.35f);

        // stars drift by slowly, a twentieth of the ground's speed
        ink.setColor(0x66ffffff);
        for (int i = 0; i < star.length; i += 3) {
            float x = ((star[i] * (W + 2 * PAD) - (float) (now * perRow * 0.05)) % (W + 2 * PAD) + W + 2 * PAD) % (W + 2 * PAD) - PAD;
            c.drawCircle(x, 40 + star[i + 1], star[i + 2], ink);
        }

        // the ground, one point per row from PAD before the left edge to PAD past the right
        int first = (int) Math.floor(now - (buggyX + PAD) / perRow), n = (int) ((W + 2 * PAD) / perRow) + 3;
        if (ground.length < n) { ground = new float[n]; strip = new float[n * 4]; stripColors = new int[n * 4]; }
        for (int i = 0; i < n; i++) ground[i] = level(sh, first + i);
        float x0 = buggyX + (float) (first - now) * perRow;
        for (int i = 0; i < n; i++) {
            float x = x0 + i * perRow, y = FLAT - ground[i] * RISE;
            strip[i * 4] = x; strip[i * 4 + 1] = y; strip[i * 4 + 2] = x; strip[i * 4 + 3] = y + 110;
            stripColors[i * 2] = TvView.blend(0xff05060b, accent, 0.30f); stripColors[i * 2 + 1] = 0xff05060b;
        }
        c.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, n * 4, strip, 0, null, 0, stripColors, 0, null, 0, 0, fill);
        for (int i = 0; i < n; i++) { strip[i * 4 + 1] -= 3; strip[i * 4 + 3] = strip[i * 4 + 1] + 6; stripColors[i * 2] = stripColors[i * 2 + 1] = line; }
        c.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, n * 4, strip, 0, null, 0, stripColors, 0, null, 0, 0, fill);

        wave(c, sh, now, perRow, buggyX, accent);

        // what's coming: rocks for the low hits, sparks for the high ones
        int reach = sh == null ? 0 : sh.hits;
        for (int i = 0; i < n && sh != null; i++) {
            int r = first + i;
            if (r < 0 || r >= reach || r <= now) continue;
            float x = x0 + i * perRow, y = FLAT - ground[i] * RISE;
            if (sh.kick[r] > 0) {
                float k = 8 + Math.min(9, sh.kick[r] / 7f);
                ink.setColor(line);
                path.rewind(); path.moveTo(x - k, y - 2); path.lineTo(x - k * 0.2f, y - 2 - k * 1.2f); path.lineTo(x + k * 0.5f, y - 2 - k * 0.8f); path.lineTo(x + k, y - 2); path.close();
                c.drawPath(path, ink);
            }
            if (sh.snare[r] > 0) {
                ink.setColor(0xffffe9a8);
                c.drawCircle(x, y - SPARK, 4 + Math.min(5, sh.snare[r] / 14f), ink);
            }
        }

        drive(sh, sv, now, dt);
        float gy = FLAT - at(now - first) * RISE, back = FLAT - at(now - first - 50 / perRow) * RISE, front = FLAT - at(now - first + 50 / perRow) * RISE;
        if (shot < 1) {   // the shot goes straight up to where the spark was
            ink.setColor(0xffffe9a8);
            ink.setAlpha((int) (255 * (1 - shot)));
            ink.setStrokeWidth(5);
            c.drawLine(buggyX + 10, gy - air - 62, buggyX + 10, gy - SPARK + 14, ink);
            c.drawCircle(buggyX + 10, gy - SPARK, 8 + 26 * shot, ink);
            ink.setAlpha(255);
        }
        car(c, buggyX, gy - air, (float) Math.toDegrees(Math.atan2(front - back, 100)) * (air > 4 ? 0.4f : 1), back - gy, front - gy, accent);
    }

    /** Ground height 0..1 at a row: its loudness, averaged over the rows around it, measured down from the song's loudest. */
    private float level(Shape sh, int row) {
        if (sh == null) return 0;
        int sum = 0, n = 0, rows = sh.rows;
        for (int r = Math.max(0, row - SMOOTH); r <= row + SMOOTH && r < rows; r++) { sum += sh.loud[r] & 0xff; n++; }
        if (n == 0) return 0;
        float v = Math.max(0, Math.min(1, (sum / (float) n - (sh.top - RANGE)) / RANGE));
        return v * v * (3 - 2 * v);   // flats stay flat, tops stay level, and the climb between is a ramp
    }

    private float at(double i) {
        int k = Math.max(0, Math.min(ground.length - 2, (int) i));
        float f = (float) Math.max(0, Math.min(1, i - k));
        return ground[k] * (1 - f) + ground[k + 1] * f;
    }

    /** The sound wave under the ground, a ribbon from each chunk's lowest point to its highest; brighter once it has played. */
    private void wave(Canvas c, Shape sh, double now, float perRow, float buggyX, int accent) {
        if (sh == null) return;
        float perChunk = perRow * Shape.CH / Shape.HOP;
        double nowC = now * Shape.HOP / Shape.CH;
        int first = (int) Math.floor(nowC - (buggyX + PAD) / perChunk), n = (int) ((W + 2 * PAD) / perChunk) + 2;
        if (strip.length < n * 4) { strip = new float[n * 4]; stripColors = new int[n * 4]; }
        // the same measure as the ground: the loudest row's RMS, and a wave peaks around three times that
        float gain = WAVE_H / (float) (127 * Math.min(1, 3 * Math.pow(10, (sh.top / 255.0 * 60 - 60) / 20)));
        int played = TvView.blend(accent, Color.WHITE, 0.2f), coming = TvView.blend(0xff05060b, accent, 0.55f);
        int have = sh.chunks;
        for (int i = 0; i < n; i++) {
            int ch = first + i;
            float x = buggyX + (float) (ch - nowC) * perChunk, lo = 0, hi = 0;
            if (ch >= 0 && ch < have) { lo = sh.wmin[ch] * gain; hi = sh.wmax[ch] * gain; }
            strip[i * 4] = x; strip[i * 4 + 1] = WAVE_Y - Math.min(WAVE_H, hi) - 1.5f; strip[i * 4 + 2] = x; strip[i * 4 + 3] = WAVE_Y - Math.max(-WAVE_H, lo) + 1.5f;
            stripColors[i * 2] = stripColors[i * 2 + 1] = ch <= nowC ? played : coming;
        }
        c.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, n * 4, strip, 0, null, 0, stripColors, 0, null, 0, 0, fill);
    }

    /** The buggy answers the rows played since the last frame: a low hit is a hop, a high hit a shot. */
    private void drive(Shape sh, JukeboxService sv, double now, float dt) {
        int row = sh == null ? -1 : Math.min(sh.hits - 1, (int) now);
        if (row < rowSeen || row - rowSeen > 40) rowSeen = row;   // a new song, or a seek
        for (int r = rowSeen + 1; r <= row && sv.playing(); r++) {
            if (sh.kick[r] > 0 && air < 14) vy = 420 + 6 * Math.min(60, sh.kick[r]);
            if (sh.snare[r] > 0) shot = 0;
        }
        rowSeen = Math.max(rowSeen, row);
        air += vy * dt;
        vy -= 2800 * dt;
        if (air <= 0) { air = 0; vy = 0; }
        shot = Math.min(1, shot + dt * 5);
        if (sv.playing()) spin += dt * 420;
    }

    /** Three wheels that each keep to the ground (back and front sit at their own heights), a body tilted to the slope, a cab and an aerial. */
    private void car(Canvas c, float x, float y, float tilt, float backDy, float frontDy, int accent) {
        boolean flying = air > 4;
        c.save();
        c.translate(x, y);
        c.save();
        c.rotate(tilt, 0, -30);
        ink.setColor(TvView.blend(accent, 0xff2a2f45, 0.35f));
        c.drawRoundRect(-74, -58, 74, -30, 12, 12, ink);                       // chassis
        ink.setColor(0xfff4f6fb);
        path.rewind(); path.moveTo(-34, -58); path.lineTo(-22, -88); path.lineTo(30, -88); path.lineTo(50, -58); path.close();
        c.drawPath(path, ink);                                                 // cab
        ink.setColor(0xff10131f);
        path.rewind(); path.moveTo(-18, -62); path.lineTo(-12, -82); path.lineTo(26, -82); path.lineTo(40, -62); path.close();
        c.drawPath(path, ink);                                                 // window
        ink.setColor(0xfff4f6fb);
        ink.setStrokeWidth(3);
        c.drawLine(-58, -58, -66, -104, ink);                                  // aerial
        c.drawCircle(-66, -106, 5, ink);
        c.restore();
        for (int w = -1; w <= 1; w++) {
            float wy = flying ? 6 : w < 0 ? backDy : w > 0 ? frontDy : 0;      // off the ground the wheels hang level
            ink.setColor(0xff8a93ab);
            c.drawCircle(w * 50, wy - 19, 19, ink);
            ink.setColor(0xff10131f);
            c.drawCircle(w * 50, wy - 19, 9, ink);
            ink.setColor(accent);
            c.save();
            c.rotate(spin, w * 50, wy - 19);
            c.drawRect(w * 50 - 2.5f, wy - 36, w * 50 + 2.5f, wy - 2, ink);    // a spoke, so the wheels are seen to turn
            c.restore();
        }
        c.restore();
    }
}
