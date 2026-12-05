package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.Color;

/**
 * Defender: flying right over mountains whose height is the song's loudness, about 12 seconds of it on screen.
 * Every high hit is a lander ahead; the ship climbs or dives to it and its laser takes it as the hit sounds.
 * Low hits fire the engine. The scanner at the top is the whole song, with a mark where the ship is.
 */
final class Defender extends Game {
    static final float SECONDS = 12, X = W * 0.24f, REACH = 300, GROUND = 880, AHEAD = 3.5f;
    private float[] strip = new float[0];
    private int[] cols = new int[0];

    private float y(int i) { return 210 + rnd(i, 4) * 400; }

    @Override void paint(Canvas c, int accent) {
        float per = W / (SECONDS * perSec);
        // stars
        ink.setColor(0x77ffffff);
        for (int s = 0; s < 36; s++) {
            float x = ((rnd(s, 7) * (W + 200) - (float) (now * per * 0.08)) % (W + 200) + W + 200) % (W + 200) - 100;
            c.drawCircle(x, 150 + rnd(s, 8) * 560, 1.5f + rnd(s, 9) * 2, ink);
        }
        // the mountains: a jagged line, low where the song is quiet
        int first = (int) Math.floor(now - (X + 140) / per), n = (int) ((W + 280) / per) + 3;
        if (strip.length < n * 4) { strip = new float[n * 4]; cols = new int[n * 4]; }
        int ground = TvView.blend(accent, 0xffff9a3c, 0.5f);
        for (int i = 0; i < n; i++) {
            float x = X + (float) (first + i - now) * per, y = GROUND - 30 - level(first + i) * 190 - rnd(first + i, 6) * 26;
            strip[i * 4] = x; strip[i * 4 + 1] = y - 3; strip[i * 4 + 2] = x; strip[i * 4 + 3] = y + 3;
            cols[i * 2] = cols[i * 2 + 1] = ground;
        }
        c.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, n * 4, strip, 0, null, 0, cols, 0, null, 0, 0, fill);

        // the scanner: the whole song's loudness, as far as it has been read, and where we are in it
        float sx = 460, sw = 1000, sy = 96;
        ink.setColor(0xff3a4058);
        c.drawRect(sx - 8, 34, sx + sw + 8, 38, ink);
        c.drawRect(sx - 8, sy + 6, sx + sw + 8, sy + 10, ink);
        if (sh != null) {
            int total = sh.loud.length - 1;
            ink.setColor(TvView.blend(DARK, accent, 0.75f));
            for (int col = 0; col < 200; col++) {
                int r = (int) ((long) col * total / 200);
                if (r >= sh.rows) break;
                float v = sh.level(r);
                c.drawRect(sx + col * sw / 200, sy - 4 - v * 46, sx + (col + 1) * sw / 200 - 1, sy, ink);
            }
            ink.setColor(Color.WHITE);
            float mx = sx + (float) (now / total) * sw;
            c.drawRect(mx - 2, 42, mx + 2, sy + 2, ink);
        }

        // the ship glides from the height of the last lander to the height of the next
        int i = last(snares, ns, now);
        float shipY = 400;
        if (i + 1 < ns) shipY = mix(i >= 0 ? y(i) : 400, y(i + 1), ease(Math.min(1, between(snares, ns, i) * 1.35f)));
        else if (i >= 0) shipY = y(i);
        if (i < 0 && ns > 0) shipY = y(0);

        // landers still coming; each is REACH ahead of the ship at the moment it is due
        // (only the next AHEAD seconds of them, fading in: a screenful was a swarm)
        for (int k = i + 1; k < ns && (snares[k] - now) / perSec < AHEAD; k++) {
            float lx = X + REACH + (float) (snares[k] - now) * per, ly = y(k);
            ink.setColor(0xff6dff7a);
            ink.setAlpha((int) (255 * Math.min(1, (AHEAD - (float) (snares[k] - now) / perSec) * 2)));
            path.rewind(); path.moveTo(lx - 18, ly); path.lineTo(lx, ly - 16); path.lineTo(lx + 18, ly); path.lineTo(lx + 9, ly + 10); path.lineTo(lx + 16, ly + 24);
            path.lineTo(lx, ly + 12); path.lineTo(lx - 16, ly + 24); path.lineTo(lx - 9, ly + 10); path.close();
            c.drawPath(path, ink);
        }
        ink.setAlpha(255);
        // the laser and what is left of the lander it just took
        float shot = i >= 0 ? since(snares, ns, i) : 9;
        if (shot < 0.4f) {
            float g = shot / 0.4f, ly = y(i), lx = X + REACH - (float) (now - snares[i]) * per;
            ink.setColor(SPARK);
            ink.setAlpha((int) (255 * (1 - g)));
            c.drawRect(X + 70, ly - 3, lx, ly + 3, ink);
            for (int p = 0; p < 8; p++) {
                double a = p * Math.PI / 4 + 0.3;
                c.drawCircle(lx + (float) Math.cos(a) * 70 * g, ly + (float) Math.sin(a) * 70 * g, 6 * (1 - g) + 2, ink);
            }
            ink.setAlpha(255);
        }
        // the ship, its engine flaring on each low hit
        float burn = Math.max(0, 1 - since(kicks, nk, last(kicks, nk, now)) * 4);
        ink.setColor(0xffffb347);
        path.rewind(); path.moveTo(X - 50, shipY - 7); path.lineTo(X - 62 - 70 * burn - (playing ? 10 : 0), shipY); path.lineTo(X - 50, shipY + 7); path.close();
        c.drawPath(path, ink);
        ink.setColor(0xfff4f6fb);
        path.rewind(); path.moveTo(X - 54, shipY - 16); path.lineTo(X - 10, shipY - 12); path.lineTo(X + 70, shipY + 4); path.lineTo(X - 54, shipY + 12); path.close();
        c.drawPath(path, ink);
        ink.setColor(accent);
        path.rewind(); path.moveTo(X - 54, shipY - 16); path.lineTo(X - 40, shipY - 32); path.lineTo(X - 22, shipY - 13); path.close();
        c.drawPath(path, ink);
    }
}
