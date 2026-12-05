package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.RectF;

/**
 * Pac-Man: a corridor of pellets, one for every hit (big ones for the low hits), about 12 seconds of it, scrolling
 * toward a Pac-Man whose mouth shuts on each as it sounds. The corridor is wide where the song is loud. Two
 * ghosts follow, and turn blue for a moment after the hardest low hits.
 */
final class PacMan extends Game {
    static final float SECONDS = 12, X = W * 0.3f, Y = 480, R = 52;
    static final int HARD = 100;   // a low hit this strong (of 127) frightens the ghosts
    private final RectF box = new RectF();
    private float[] strip = new float[0];
    private int[] cols = new int[0];

    @Override void paint(Canvas c, int accent) {
        float per = W / (SECONDS * perSec);   // px a row
        int first = (int) Math.floor(now - (X + 140) / per), n = (int) ((W + 280) / per) + 3;
        if (strip.length < n * 4) { strip = new float[n * 4]; cols = new int[n * 4]; }
        // the walls: a pair of blue lines above and below, further apart where the song is loud
        for (int wall = -1; wall <= 1; wall += 2) for (int rail = 0; rail < 2; rail++) {
            for (int i = 0; i < n; i++) {
                float x = X + (float) (first + i - now) * per, y = Y + wall * (120 + 110 * level(first + i) + rail * 16);
                strip[i * 4] = x; strip[i * 4 + 1] = y - 2.5f; strip[i * 4 + 2] = x; strip[i * 4 + 3] = y + 2.5f;
                cols[i * 2] = cols[i * 2 + 1] = 0xff2a49ff;
            }
            c.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, n * 4, strip, 0, null, 0, cols, 0, null, 0, 0, fill);
        }
        // the pellets still to be eaten
        ink.setColor(0xffffd9b0);
        for (int i = last(any, na, now) + 1; i < na && (any[i] - now) * per < W - X + 140; i++) {
            boolean big = sh.kick[any[i]] > 0;
            c.drawCircle(X + (float) (any[i] - now) * per, Y, big ? 15 : 7, ink);
        }
        // ghosts behind, blue for a second and a half after a hard low hit
        int k = last(kicks, nk, now);
        while (k >= 0 && sh.kick[kicks[k]] < HARD && now - kicks[k] < perSec * 1.2f) k--;
        boolean scared = k >= 0 && sh.kick[kicks[k]] >= HARD && since(kicks, nk, k) < 1.2f;
        float bob = (float) Math.sin(now * 0.45) * 8;
        ghost(c, X - 190, Y + bob, scared ? 0xff2a49ff : 0xffff4b4b, scared);
        ghost(c, X - 330, Y - bob, scared ? 0xff2a49ff : 0xffffa8d8, scared);
        // the mouth is wide open halfway between two pellets and shut on each
        int i = last(any, na, now);
        float f = between(any, na, i), open = i >= 0 && i + 1 < na ? 48 * (float) Math.sin(Math.PI * f) : 20;
        ink.setColor(0xffffe100);
        box.set(X - R, Y - R, X + R, Y + R);
        c.drawArc(box, open, 360 - 2 * open, true, ink);
    }

    private void ghost(Canvas c, float x, float y, int color, boolean scared) {
        float r = 44;
        ink.setColor(color);
        path.rewind();
        path.moveTo(x - r, y + r);
        path.lineTo(x - r, y);
        box.set(x - r, y - r, x + r, y + r);
        path.arcTo(box, 180, 180);
        path.lineTo(x + r, y + r);
        for (int k = 0; k < 3; k++) { path.lineTo(x + r - (k * 2 + 1) * r / 3, y + r - 14); path.lineTo(x + r - (k * 2 + 2) * r / 3, y + r); }
        path.close();
        c.drawPath(path, ink);
        ink.setColor(0xffffffff);
        c.drawCircle(x - 15, y - 8, scared ? 6 : 11, ink);
        c.drawCircle(x + 17, y - 8, scared ? 6 : 11, ink);
        if (!scared) { ink.setColor(0xff1a2bd0); c.drawCircle(x - 11, y - 8, 5, ink); c.drawCircle(x + 21, y - 8, 5, ink); }
    }
}
