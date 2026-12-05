package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.SystemClock;

/**
 * "Flight": the song as a landscape seen from above and to one side, the way Zaxxon showed its
 * fortress. Each ridge across is the sound wave itself at one moment, and the ground it stands on
 * rises with the song's loudness, so a chorus is a plateau coming up ahead. The next few seconds lie
 * up and to the right, scrolling toward a small ship. As in the moon buggy view, the hits are things
 * to see coming: every low hit (kick, bass note) is a pylon standing in the ship's path, which it
 * swerves round to the other side just as the hit lands, and every high hit (snare) is a spark in
 * its path, which it shoots.
 * Drawn on TvView's 1920x1080 canvas from what Pcm has decoded ahead of the player.
 */
final class Flight {
    static final int AHEAD = 44, BEHIND = 5, STEP = 3, COLS = 48, SPAN = 24;   // STEP rows make one ridge (about 7 a second); a ridge shows COLS x SPAN samples
    // where a point of the landscape lands on the canvas: z = ridges ahead of now, x = along the ridge, h = height 0..1
    static final float ZX = 23, ZY = 10.5f, XX = 17.3f, XY = 8, HY = 250, X0 = 140, Y0 = 590, SHIP_Z = 2,
        FLOOR = 0.12f, RISE = 0.42f, WAVE = 0.38f, ALT = 0.2f, LANE = COLS * 0.2f;   // ground = FLOOR + RISE x loudness; the ship keeps LANE either side of the middle

    private final float[] verts = new float[COLS * 4], line2 = new float[COLS * 4], hs = new float[COLS];
    private final int[] colors = new int[COLS * 4], lineColors = new int[COLS * 4], across = new int[COLS];
    private final Paint fill = new Paint(), ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final float[] hsv = new float[3];
    private int acrossFor, rowSeen = -1, dodged = -1;
    private float shipX = COLS / 2f, shipV, lane = COLS / 2f, flame, shot = 1, ground = FLOOR;
    // which side the ship is on after each row (+1 or -1): it changes at every low hit, whose pylon stands where the ship was
    private byte[] sides = new byte[0];
    private Shape sidesFor;
    private int sidesTo;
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
        sides(sh);
        fly(sh, sv, now, dt);

        boolean shipDrawn = false;
        int line = TvView.blend(accent, Color.WHITE, 0.45f);
        for (int tr = base + AHEAD; tr >= base - BEHIND - (int) SHIP_Z; tr--) {
            float z = tr - now + SHIP_Z;   // the ridge playing now is the one under the ship
            if (!shipDrawn && z < SHIP_Z) { ship(c, sv, accent); shipDrawn = true; }
            // far ridges fade in out of the dark; the ones already flown over dim
            float fade = Math.min(1, (AHEAD - z) / 14f) * (z < SHIP_Z ? Math.max(0, 1 + (z - SHIP_Z) / BEHIND) : 1);
            if (fade <= 0.01f) continue;
            float centre = ridge(pcm, sh, tr);
            float px = X0 + z * ZX, py = Y0 - z * ZY;
            boolean front = z >= SHIP_Z && z < SHIP_Z + 1;
            float thick = front ? 5.5f : 3, bright = fade * (front ? 1 : z < SHIP_Z ? 0.45f : 0.6f + 0.4f * Math.min(1, 6 / (z + 1)));
            for (int x = 0; x < COLS; x++) {
                float sx = px + x * XX, sy = py + x * XY, top = sy - hs[x] * HY, lift = Math.min(1, hs[x] * 1.3f);
                verts[x * 4] = sx; verts[x * 4 + 1] = top; verts[x * 4 + 2] = sx; verts[x * 4 + 3] = sy + 2;
                colors[x * 2] = Color.rgb((int) (10 + 26 * lift * fade), (int) (12 + 30 * lift * fade), (int) (22 + 60 * lift * fade));
                colors[x * 2 + 1] = 0xff05060b;
                // the ridge line is a ribbon of triangles too (stroked lines cost the render thread 80 ms a frame at 4K),
                // made taller where it runs steep so it keeps its width
                float slope = (hs[Math.min(COLS - 1, x + 1)] - hs[Math.max(0, x - 1)]) * HY / (2 * XX);
                float t = thick * Math.min(3.5f, (float) Math.sqrt(1 + slope * slope)) / 2;
                line2[x * 4] = sx; line2[x * 4 + 1] = top - t; line2[x * 4 + 2] = sx; line2[x * 4 + 3] = top + t;
                lineColors[x * 2] = lineColors[x * 2 + 1] = TvView.blend(0xff05060b, across[x], bright);
            }
            // the wall under the ridge hides what's behind it
            c.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, COLS * 4, verts, 0, null, 0, colors, 0, null, 0, 0, fill);
            c.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, COLS * 4, line2, 0, null, 0, lineColors, 0, null, 0, 0, fill);

            // the hits on this ridge that are still to come: a pylon where the ship is flying, a spark in its path
            for (int r = tr * STEP; sh != null && r < tr * STEP + STEP && r < sidesTo; r++) {
                if (r < 1 || r <= rowSeen) continue;
                if (sh.kick[r] > 0) {
                    float x = COLS / 2f + sides[r - 1] * LANE, sx = px + x * XX, sy = py + x * XY - centre * HY, k = 15 + Math.min(16, sh.kick[r] / 4f);
                    ink.setColor(TvView.blend(0xff05060b, line, fade));
                    path.rewind(); path.moveTo(sx - k, sy + k * 0.2f); path.lineTo(sx, sy - k * 2.4f); path.lineTo(sx, sy + k * 0.6f); path.close();
                    c.drawPath(path, ink);
                    ink.setColor(TvView.blend(0xff05060b, accent, fade * 0.7f));
                    path.rewind(); path.moveTo(sx + k, sy + k * 0.2f); path.lineTo(sx, sy - k * 2.4f); path.lineTo(sx, sy + k * 0.6f); path.close();
                    c.drawPath(path, ink);
                }
                if (sh.snare[r] > 0) {
                    float x = COLS / 2f + sides[r] * LANE, sx = px + x * XX, sy = py + x * XY - (centre + ALT) * HY;
                    ink.setColor(TvView.blend(0xff05060b, 0xffffe9a8, fade));
                    c.drawCircle(sx, sy, 6 + Math.min(6, sh.snare[r] / 12f), ink);
                }
            }
        }
        if (!shipDrawn) ship(c, sv, accent);
    }

    /** Fill hs[] with ridge tr and return the height of the ground it stands on: COLS points of the wave at that moment
     *  (each the mean of SPAN samples, so the shape is the bass and the body of the sound, not fuzz), scaled so the
     *  song's loudest moments reach WAVE either way. */
    private float ridge(Pcm pcm, Shape sh, int tr) {
        int from = sh == null ? -1 : tr * STEP * Shape.HOP;
        float centre = sh == null ? FLOOR : FLOOR + RISE * sh.level(tr * STEP + 1);
        if (from < 0 || from + COLS * SPAN > pcm.have) { for (int x = 0; x < COLS; x++) hs[x] = FLOOR; return FLOOR; }
        short[] s = pcm.mono;
        // top is the loudest row's RMS on a 60 dB scale; a wave peaks around three times its RMS
        float gain = WAVE / (float) (32768 * 3 * Math.pow(10, (sh.top / 255.0 * 60 - 60) / 20));
        for (int x = 0; x < COLS; x++) {
            int sum = 0;
            for (int i = from + x * SPAN, e = i + SPAN; i < e; i++) sum += s[i];
            float edge = Math.min(1, Math.min(x, COLS - 1 - x) / 5f);   // the ends come down to the floor
            hs[x] = Math.max(0, Math.min(1, FLOOR + (centre - FLOOR + sum / (float) SPAN * gain) * edge));
        }
        return centre;
    }

    /** Extend sides[] over the rows whose hits are known. */
    private void sides(Shape sh) {
        if (sh != sidesFor) { sidesFor = sh; sidesTo = 0; rowSeen = -1; dodged = -1; }
        if (sh == null) return;
        if (sides.length < sh.kick.length) sides = new byte[sh.kick.length];
        int to = sh.hits;
        for (int r = sidesTo; r < to; r++) {
            byte before = r == 0 ? 1 : sides[r - 1];
            sides[r] = sh.kick[r] > 0 ? (byte) -before : before;
        }
        sidesTo = Math.max(sidesTo, to);
    }

    static final int LEAD = 3;   // rows (about 140 ms) before a low hit that the ship starts its swerve, so it is clear as the hit lands

    private void fly(Shape sh, JukeboxService sv, float now, float dt) {
        int row = sh == null ? -1 : Math.min(sidesTo - 1, (int) (now * STEP));
        if (row < rowSeen || row - rowSeen > 40) { rowSeen = row; dodged = row; }   // a new song, or a seek
        for (int r = dodged + 1; r <= Math.min(sidesTo - 1, row + LEAD) && sv.playing(); r++)
            if (sh.kick[r] > 0) { lane = COLS / 2f + sides[r] * LANE; flame = 1; }
        dodged = Math.max(dodged, Math.min(sidesTo - 1, row + LEAD));
        for (int r = rowSeen + 1; r <= row && sv.playing(); r++) if (sh.snare[r] > 0) shot = 0;
        rowSeen = Math.max(rowSeen, row);
        shipV += ((lane - shipX) * 160 - shipV * 22) * dt;
        shipX += shipV * dt;
        float want = sh == null ? FLOOR : FLOOR + RISE * sh.level(Math.max(0, row));
        ground += (want - ground) * Math.min(1, 8 * dt);
        flame = Math.max(0, flame - dt * 3);
        shot = Math.min(1, shot + dt * 5);
    }

    private void ship(Canvas c, JukeboxService sv, int accent) {
        float z = SHIP_Z, gx = X0 + z * ZX + shipX * XX, gy = Y0 - z * ZY + shipX * XY - ground * HY;
        float bank = Math.max(-1, Math.min(1, shipV * 0.035f)), sy = gy - ALT * HY;
        // the shadow lies on the ground, the ship rides ALT above it
        hull(c, gx, gy, 1.4f, bank, 0x99000000, 0x99000000, 0, 0);
        if (shot < 1) {   // the shot goes forward to where the spark was
            ink.setColor(0xffffe9a8);
            ink.setAlpha((int) (255 * (1 - shot)));
            ink.setStrokeWidth(5);
            c.drawLine(gx + FX * 80, sy + FY * 80, gx + FX * (110 + 120 * shot), sy + FY * (110 + 120 * shot), ink);
            c.drawCircle(gx + FX * 120, sy + FY * 120, 8 + 26 * shot, ink);
            ink.setAlpha(255);
        }
        hull(c, gx, sy, 1.5f, bank, 0xfff4f6fb, TvView.blend(accent, 0xff9aa3b8, 0.5f), accent, sv.playing() ? 0.2f + flame : 0);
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
