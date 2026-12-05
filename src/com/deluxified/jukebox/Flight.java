package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;

/**
 * "Flight": the song as a landscape seen from above and to one side, the way Zaxxon showed its
 * fortress. Each ridge across is the sound wave itself at one moment, tall when the song is loud
 * and nearly flat when it's quiet, and the next few seconds lie ahead, up and to the right,
 * scrolling toward a small ship. The ship flies to the beat: every low hit (kick, bass note) throws
 * it across to the other side, every high hit (snare) kicks it upward.
 * Drawn on TvView's 1920x1080 canvas from what Pcm has decoded ahead of the player.
 */
final class Flight {
    static final int AHEAD = 44, BEHIND = 5, STEP = 3, COLS = 48, SPAN = 24;   // STEP rows make one ridge (about 7 a second); a ridge shows COLS x SPAN samples
    // where a point of the landscape lands on the canvas: z = ridges ahead of now, x = along the ridge, h = height 0..1
    static final float ZX = 23, ZY = 10.5f, XX = 17.3f, XY = 8, HY = 250, X0 = 140, Y0 = 560, SHIP_Z = 1.2f, LEVEL = 0.42f;

    private final float[] verts = new float[COLS * 4], line = new float[COLS * 4], hs = new float[COLS];
    private final int[] colors = new int[COLS * 4], lineColors = new int[COLS * 4], across = new int[COLS];
    private final Paint fill = new Paint(), ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float[] hsv = new float[3];
    private int acrossFor, side = 1, rowSeen = -1;
    private float shipX = COLS / 2f, shipV, lane = COLS / 2f, alt = 0.2f, altV, flame;
    private long last;

    void draw(Canvas c, JukeboxService sv, int accent) {
        long clock = SystemClock.uptimeMillis();
        float dt = Math.min(0.05f, (clock - last) / 1000f);
        last = clock;
        Pcm pcm = sv.djTalking ? null : sv.pcm;
        Shape sh = pcm == null ? null : pcm.shape;
        float now = sh == null ? 0 : (float) (sh.row(sv.clock()) / STEP);
        int base = (int) Math.floor(now);

        if (acrossFor != accent) {   // the ridges run from the album's colour on one side to a neighbouring hue
            Color.colorToHSV(accent, hsv);
            hsv[1] = Math.max(0.55f, hsv[1]); hsv[2] = 1;
            float h0 = hsv[0];
            for (int x = 0; x < COLS; x++) { hsv[0] = (h0 + 80f * x / (COLS - 1)) % 360; across[x] = Color.HSVToColor(hsv); }
            acrossFor = accent;
        }
        fly(sh, sv, now, dt);

        boolean shipDrawn = false;
        for (int tr = base + AHEAD; tr >= base - BEHIND; tr--) {
            float z = tr - now;
            if (!shipDrawn && z < SHIP_Z) { ship(c, sv, accent); shipDrawn = true; }
            // far ridges fade in out of the dark; the ones already flown over dim
            float fade = Math.min(1, (AHEAD - z) / 14f) * (z < 0 ? Math.max(0, 1 + z / BEHIND) : 1);
            if (fade <= 0.01f) continue;
            ridge(pcm, sh, tr);
            float px = X0 + z * ZX, py = Y0 - z * ZY;
            boolean front = z >= 0 && z < 1;   // the ridge playing right now
            float thick = front ? 5.5f : 3, bright = fade * (front ? 1 : z < 0 ? 0.45f : 0.6f + 0.4f * Math.min(1, 6 / (z + 1)));
            for (int x = 0; x < COLS; x++) {
                float sx = px + x * XX, sy = py + x * XY, top = sy - hs[x] * HY, lift = Math.abs(hs[x] - LEVEL) * 2;
                verts[x * 4] = sx; verts[x * 4 + 1] = top; verts[x * 4 + 2] = sx; verts[x * 4 + 3] = sy + 2;
                colors[x * 2] = Color.rgb((int) (10 + 26 * lift * fade), (int) (12 + 30 * lift * fade), (int) (22 + 60 * lift * fade));
                colors[x * 2 + 1] = 0xff05060b;
                // the ridge line is a ribbon of triangles too (stroked lines cost the render thread 80 ms a frame at 4K),
                // made taller where it runs steep so it keeps its width
                float slope = (hs[Math.min(COLS - 1, x + 1)] - hs[Math.max(0, x - 1)]) * HY / (2 * XX);
                float t = thick * Math.min(3.5f, (float) Math.sqrt(1 + slope * slope)) / 2;
                line[x * 4] = sx; line[x * 4 + 1] = top - t; line[x * 4 + 2] = sx; line[x * 4 + 3] = top + t;
                lineColors[x * 2] = lineColors[x * 2 + 1] = TvView.blend(0xff05060b, across[x], bright);
            }
            // the wall under the ridge hides what's behind it
            c.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, COLS * 4, verts, 0, null, 0, colors, 0, null, 0, 0, fill);
            c.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, COLS * 4, line, 0, null, 0, lineColors, 0, null, 0, 0, fill);
        }
        if (!shipDrawn) ship(c, sv, accent);
    }

    /** Fill hs[] with ridge tr: COLS points of the wave at that moment (each the mean of SPAN samples, so the shape
     *  is the bass and the body of the sound, not fuzz), around LEVEL, scaled so the song's loudest moments reach full height. */
    private void ridge(Pcm pcm, Shape sh, int tr) {
        int from = sh == null ? -1 : tr * STEP * Shape.HOP;
        if (from < 0 || from + COLS * SPAN > pcm.have) { for (int x = 0; x < COLS; x++) hs[x] = LEVEL; return; }
        short[] s = pcm.mono;
        // top is the loudest row's RMS on a 60 dB scale; a wave peaks around three times its RMS
        float gain = 0.5f / (float) (32768 * 3 * Math.pow(10, (sh.top / 255.0 * 60 - 60) / 20));
        for (int x = 0; x < COLS; x++) {
            int sum = 0;
            for (int i = from + x * SPAN, e = i + SPAN; i < e; i++) sum += s[i];
            float edge = Math.min(1, Math.min(x, COLS - 1 - x) / 5f);   // the ends are pinned so the ridge sits on the ground
            hs[x] = Math.max(0, Math.min(1, LEVEL + sum / (float) SPAN * gain * edge));
        }
    }

    /** The ship answers the rows played since the last frame: a low hit sends it to the other side, a high hit bumps it up. */
    private void fly(Shape sh, JukeboxService sv, float now, float dt) {
        int row = sh == null ? -1 : Math.min(sh.hits - 1, (int) (now * STEP));
        if (row < rowSeen || row - rowSeen > 40) rowSeen = row;   // a new song, or a seek
        for (int r = rowSeen + 1; r <= row && sv.playing(); r++) {
            if (sh.kick[r] > 0) {
                side = -side;
                lane = COLS / 2f + side * COLS * (0.16f + 0.2f * Math.min(1, sh.kick[r] / 60f));
                flame = 1;
            }
            if (sh.snare[r] > 0) altV = 1.1f + sh.snare[r] / 90f;
        }
        rowSeen = Math.max(rowSeen, row);
        shipV += ((lane - shipX) * 90 - shipV * 15) * dt;
        shipX += shipV * dt;
        altV += ((0.2f - alt) * 40 - altV * 7) * dt;
        alt = Math.max(0.05f, alt + altV * dt);
        flame = Math.max(0, flame - dt * 3);
    }

    private void ship(Canvas c, JukeboxService sv, int accent) {
        float z = SHIP_Z, gx = X0 + z * ZX + shipX * XX, gy = Y0 - z * ZY + shipX * XY - LEVEL * HY;
        float bank = Math.max(-1, Math.min(1, shipV * 0.05f));
        // the shadow lies on the ground, the ship rides alt above it
        hull(c, gx, gy, 1.4f, bank, 0x99000000, 0x99000000, 0, 0);
        hull(c, gx, gy - alt * HY, 1.5f, bank, 0xfff4f6fb, TvView.blend(accent, 0xff9aa3b8, 0.5f), accent, sv.playing() ? 0.2f + flame : 0);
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
