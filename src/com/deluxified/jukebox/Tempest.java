package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

/**
 * Tempest: looking down a tube of LANES lanes. Each hit climbs a lane from the far end and reaches the rim as it
 * sounds; the shooter runs round the rim to be there, and the lane flares. The rim bulges with the spectrum.
 */
final class Tempest extends Game {
    static final int LANES = 16;
    static final float CX = W / 2, CY = 470, RIM = 410, FAR = 46, LOOK = 2.2f;   // LOOK: seconds a hit takes to climb the tube
    private final float[] rx = new float[LANES + 1], ry = new float[LANES + 1], fx = new float[LANES + 1], fy = new float[LANES + 1];

    private int lane(int hit) { return (int) (rnd(hit, 2) * LANES) % LANES; }

    @Override void paint(Canvas c, int accent) {
        int row = sh == null ? -1 : Math.min(sh.rows - 1, (int) now);
        for (int l = 0; l <= LANES; l++) {
            double a = l * 2 * Math.PI / LANES - Math.PI / 2;
            float v = row < 0 || !playing ? 0 : (sh.spec[row * Shape.BANDS + (l % LANES) * Shape.BANDS / LANES] & 0xff) / 255f;
            float r = RIM + 46 * v * v;
            rx[l] = CX + (float) Math.cos(a) * r * 1.5f; ry[l] = CY + (float) Math.sin(a) * r;
            fx[l] = CX + (float) Math.cos(a) * FAR * 1.5f; fy[l] = CY + 40 + (float) Math.sin(a) * FAR;
        }
        rx[LANES] = rx[0]; ry[LANES] = ry[0];

        int i = last(any, na, now);
        // the lane the last hit landed in flares and fades
        float flare = i >= 0 ? Math.max(0, 1 - since(any, na, i) * 4) : 0;
        if (flare > 0) {
            int l = lane(i);
            ink.setStyle(Paint.Style.FILL);
            ink.setColor(sh.kick[any[i]] > 0 ? accent : SPARK);
            ink.setAlpha((int) (150 * flare));
            path.rewind(); path.moveTo(fx[l], fy[l]); path.lineTo(rx[l], ry[l]); path.lineTo(rx[l + 1], ry[l + 1]); path.lineTo(fx[l + 1], fy[l + 1]); path.close();
            c.drawPath(path, ink);
            ink.setAlpha(255);
        }
        // the web
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(3);
        ink.setColor(TvView.blend(0xff2a49ff, accent, 0.35f));
        for (int l = 0; l < LANES; l++) {
            c.drawLine(fx[l], fy[l], rx[l], ry[l], ink);
            c.drawLine(rx[l], ry[l], rx[l + 1], ry[l + 1], ink);
            c.drawLine(fx[l], fy[l], fx[l + 1], fy[l + 1], ink);
        }
        ink.setStyle(Paint.Style.FILL);

        // the hits on their way up: low ones as diamonds in the album's colour, high ones as sparks
        for (int k = i + 1; k < na && (any[k] - now) / perSec < LOOK; k++) {
            float d = 1 - (float) (any[k] - now) / perSec / LOOK, near = d * d;
            int l = lane(k);
            float x = mix((fx[l] + fx[l + 1]) / 2, (rx[l] + rx[l + 1]) / 2, near), y = mix((fy[l] + fy[l + 1]) / 2, (ry[l] + ry[l + 1]) / 2, near), s = 6 + 26 * near;
            boolean low = sh.kick[any[k]] > 0;
            ink.setColor(low ? TvView.blend(accent, Color.WHITE, 0.25f) : SPARK);
            ink.setAlpha((int) (255 * Math.min(1, d * 3)));
            if (low) { path.rewind(); path.moveTo(x - s, y); path.lineTo(x, y - s * 0.7f); path.lineTo(x + s, y); path.lineTo(x, y + s * 0.7f); path.close(); c.drawPath(path, ink); }
            else c.drawCircle(x, y, s * 0.45f, ink);
        }
        ink.setAlpha(255);

        // the shooter goes the short way round from the lane of the last hit to the lane of the next
        float at = i >= 0 ? lane(i) : 0;
        if (i + 1 < na) {
            float to = lane(i + 1), from = i >= 0 ? lane(i) : to, gap = ((to - from) % LANES + LANES + LANES / 2) % LANES - LANES / 2;
            at = from + gap * ease(Math.min(1, between(any, na, i) * 1.3f));
        }
        float lf = ((at % LANES) + LANES) % LANES; int l0 = (int) lf; float g = lf - l0;
        int l1 = (l0 + 1) % LANES;
        float ax = mix(rx[l0], rx[l1], g), ay = mix(ry[l0], ry[l1], g), bxx = mix(rx[l0 + 1], rx[l1 + 1], g), byy = mix(ry[l0 + 1], ry[l1 + 1], g);
        float mx = (ax + bxx) / 2, my = (ay + byy) / 2, ox = (mx - CX) * 0.09f, oy = (my - CY) * 0.09f;
        ink.setColor(0xffffe100);
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(7);
        path.rewind(); path.moveTo(ax, ay); path.lineTo(mx + ox, my + oy); path.lineTo(bxx, byy); path.lineTo(mx - ox * 0.5f, my - oy * 0.5f); path.close();
        c.drawPath(path, ink);
        ink.setStyle(Paint.Style.FILL);
    }
}
