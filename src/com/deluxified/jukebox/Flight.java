package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;

/**
 * "Flight": the song as a landscape seen from above and to one side, the way Zaxxon showed its
 * fortress. Each ridge across is the spectrum at one moment (bass on the left), and the next few
 * seconds of the song lie ahead, up and to the right, scrolling toward a small ship. The ship keeps to the
 * valleys, climbs over what it can't avoid, and drops a shadow on the ground below it.
 * Drawn on TvView's 1920x1080 canvas from the rows Pcm has worked out ahead of the player.
 */
final class Flight {
    static final int AHEAD = 44, BEHIND = 5, STEP = 3, COLS = Pcm.BANDS;   // STEP spectrum rows make one ridge: about 7 a second
    // where a point of the landscape lands on the canvas: z = ridges ahead of now, x = band, h = height 0..1
    static final float ZX = 23, ZY = 10.5f, XX = 26, XY = 12, HY = 240, X0 = 140, Y0 = 545, SHIP_Z = 1.2f;

    private final float[] verts = new float[COLS * 4], line = new float[COLS * 4], hs = new float[COLS];
    private final int[] colors = new int[COLS * 4], lineColors = new int[COLS * 4], across = new int[COLS];
    private final Paint fill = new Paint(), ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float[] hsv = new float[3];
    private int acrossFor;
    private float shipX = COLS / 2f, shipV, alt = 0.3f;
    private long last;

    void draw(Canvas c, JukeboxService sv, int accent, boolean tv) {
        long clock = SystemClock.uptimeMillis();
        float dt = Math.min(0.05f, (clock - last) / 1000f);
        last = clock;
        Pcm pcm = sv.djTalking ? null : sv.pcm;
        float now = pcm == null ? 0 : (float) (sv.clock() * pcm.rate / 1000 / Pcm.HOP / STEP);
        int base = (int) Math.floor(now);

        if (acrossFor != accent) {   // the ridges run from the album's colour on the bass side to a neighbouring hue
            Color.colorToHSV(accent, hsv);
            hsv[1] = Math.max(0.55f, hsv[1]); hsv[2] = 1;
            float h0 = hsv[0];
            for (int x = 0; x < COLS; x++) { hsv[0] = (h0 + 80f * x / (COLS - 1)) % 360; across[x] = Color.HSVToColor(hsv); }
            acrossFor = accent;
        }
        steer(pcm, sv, base, now, dt);

        boolean shipDrawn = false;
        for (int tr = base + AHEAD; tr >= base - BEHIND; tr--) {
            float z = tr - now;
            if (!shipDrawn && z < SHIP_Z) { ship(c, sv, pcm, accent, now); shipDrawn = true; }
            // far ridges fade in out of the dark; the ones already flown over sink and dim
            float fade = Math.min(1, (AHEAD - z) / 14f) * (z < 0 ? Math.max(0, 1 + z / BEHIND) : 1);
            float sink = z < 0 ? Math.max(0.12f, 1 + z * 0.45f) : 1;
            if (fade <= 0.01f) continue;
            boolean any = false;
            for (int x = 0; x < COLS; x++) { hs[x] = height(pcm, sv, tr, x) * sink; any |= hs[x] > 0.004f; }
            float px = X0 + z * ZX, py = Y0 - z * ZY;
            boolean front = z >= 0 && z < 1;   // the ridge playing right now
            float thick = front ? 5.5f : 3, bright = fade * (front ? 1 : z < 0 ? 0.45f : 0.6f + 0.4f * Math.min(1, 6 / (z + 1)));
            for (int x = 0; x < COLS; x++) {
                float sx = px + x * XX, sy = py + x * XY, top = sy - hs[x] * HY;
                verts[x * 4] = sx; verts[x * 4 + 1] = top; verts[x * 4 + 2] = sx; verts[x * 4 + 3] = sy + 2;
                colors[x * 2] = Color.rgb((int) (10 + 26 * hs[x] * fade), (int) (12 + 30 * hs[x] * fade), (int) (22 + 60 * hs[x] * fade));
                colors[x * 2 + 1] = 0xff05060b;
                // the ridge line is a ribbon of triangles too (stroked lines cost the render thread 80 ms a frame at 4K),
                // made taller where it runs steep so it keeps its width
                float slope = (hs[Math.min(COLS - 1, x + 1)] - hs[Math.max(0, x - 1)]) * HY / (2 * XX);
                float t = thick * Math.min(3.5f, (float) Math.sqrt(1 + slope * slope)) / 2;
                line[x * 4] = sx; line[x * 4 + 1] = top - t; line[x * 4 + 2] = sx; line[x * 4 + 3] = top + t;
                lineColors[x * 2] = lineColors[x * 2 + 1] = TvView.blend(0xff05060b, across[x], bright);
            }
            // the wall under the ridge hides what's behind it
            if (any) c.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, COLS * 4, verts, 0, null, 0, colors, 0, null, 0, 0, fill);
            c.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, COLS * 4, line, 0, null, 0, lineColors, 0, null, 0, 0, fill);
        }
        if (!shipDrawn) ship(c, sv, pcm, accent, now);
    }

    /** Height 0..1 of ridge tr at band x: the loudest of its spectrum rows, with the quiet floor cut away so valleys open up. */
    private float height(Pcm pcm, JukeboxService sv, int tr, int x) {
        if (pcm == null) {   // no decoded song (the DJ, an odd file): only the ridge at the ship moves, from the live spectrum
            if (tr != 0) return 0;
            return sv.playing() ? sv.bands[x * JukeboxService.BANDS / COLS] * 0.7f : 0;
        }
        if (tr < 0) return 0;
        int r0 = tr * STEP, m = 0;
        byte[] sp = pcm.spec;
        if (r0 + STEP > pcm.rows) return 0;
        for (int k = 0; k < STEP; k++) m = Math.max(m, sp[(r0 + k) * Pcm.BANDS + x] & 0xff);
        float v = Math.max(0, m / 255f - 0.3f) / 0.7f;
        return v * v * (3 - 2 * v) * (0.35f + 0.65f * v);
    }

    private float heightAt(Pcm pcm, JukeboxService sv, int tr, float x) {
        int x0 = Math.max(0, Math.min(COLS - 2, (int) x));
        float f = Math.max(0, Math.min(1, x - x0));
        return height(pcm, sv, tr, x0) * (1 - f) + height(pcm, sv, tr, x0 + 1) * f;
    }

    /** Pick the lowest lane through the ridges coming up and ease the ship over to it; ride above the ground ahead. */
    private void steer(Pcm pcm, JukeboxService sv, int base, float now, float dt) {
        float best = Float.MAX_VALUE; int lane = Math.round(shipX);
        for (int x = 3; x < COLS - 3; x++) {
            float cost = Math.abs(x - shipX) * 0.012f;
            for (int k = 2; k <= 9; k++) { float h = height(pcm, sv, base + k, x); cost += h * h / k; }
            if (cost < best) { best = cost; lane = x; }
        }
        shipV += ((lane - shipX) * 14 - shipV * 7) * dt;
        shipX += shipV * dt;
        float ground = 0;
        for (int k = 0; k <= 3; k++) ground = Math.max(ground, heightAt(pcm, sv, base + 1 + k, shipX));
        float want = ground + 0.16f;
        alt += (want - alt) * Math.min(1, (want > alt ? 12 : 2.5f) * dt);
    }

    private void ship(Canvas c, JukeboxService sv, Pcm pcm, int accent, float now) {
        float z = SHIP_Z, gx = X0 + z * ZX + shipX * XX, gy = Y0 - z * ZY + shipX * XY;
        float ground = heightAt(pcm, sv, (int) Math.floor(now + z), shipX);
        float bank = Math.max(-1, Math.min(1, shipV * 0.22f));
        float bass = 0;
        if (pcm != null && sv.playing()) {
            int r = Math.min(pcm.rows - 1, (int) (now * STEP));
            if (r >= 0) { for (int b = 0; b < 5; b++) bass += (pcm.spec[r * Pcm.BANDS + b] & 0xff) / 255f; bass /= 5; }
        }
        // the shadow lies on the ground, the ship rides alt above it
        hull(c, gx, gy - ground * HY, 1.4f, bank, 0x99000000, 0x99000000, 0, 0);
        hull(c, gx, gy - alt * HY, 1.5f, bank, 0xfff4f6fb, TvView.blend(accent, 0xff9aa3b8, 0.5f), accent, sv.playing() ? 0.25f + bass : 0);
    }

    // forward is up the screen to the right (the way the landscape comes from); "side" runs along a ridge
    private static final float FX = 0.909f, FY = -0.417f, SX = 0.894f, SY = 0.447f;

    private void hull(Canvas c, float x, float y, float k, float bank, int light, int dark, int fin, float flame) {
        float noseX = x + FX * 54 * k, noseY = y + FY * 54 * k, tailX = x - FX * 14 * k, tailY = y - FY * 14 * k;
        float l = 36 * k * (1 - bank * 0.45f), r = 36 * k * (1 + bank * 0.45f), lift = bank * 15 * k;
        float lx = x - FX * 30 * k - SX * l, ly = y - FY * 30 * k - SY * l + lift, rx = x - FX * 30 * k + SX * r, ry = y - FY * 30 * k + SY * r - lift;
        if (flame > 0) {
            ink.setColor(0xffffb347);
            ink.setAlpha(200);
            float len = (22 + 70 * Math.min(1, flame)) * k;
            path.rewind();
            path.moveTo(tailX - SX * 7, tailY - SY * 7); path.lineTo(tailX - FX * len, tailY - FY * len); path.lineTo(tailX + SX * 7, tailY + SY * 7);
            path.close();
            c.drawPath(path, ink);
        }
        ink.setColor(light);
        path.rewind(); path.moveTo(noseX, noseY); path.lineTo(lx, ly); path.lineTo(tailX, tailY); path.close();
        c.drawPath(path, ink);
        ink.setColor(dark);
        path.rewind(); path.moveTo(noseX, noseY); path.lineTo(tailX, tailY); path.lineTo(rx, ry); path.close();
        c.drawPath(path, ink);
        if (fin != 0) {
            ink.setColor(fin);
            path.rewind(); path.moveTo(x + FX * 4, y + FY * 4); path.lineTo(tailX, tailY); path.lineTo(tailX - FX * 4, tailY - FY * 4 - 24 * k); path.close();
            c.drawPath(path, ink);
        }
    }
}
