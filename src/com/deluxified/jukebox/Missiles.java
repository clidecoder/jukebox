package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.Color;

/**
 * Missile Command: every hit is a missile falling toward the city, met by one of ours, and the burst opens as
 * the hit sounds: big and low for the low hits, small and high for the high ones. The skyline is the spectrum.
 */
final class Missiles extends Game {
    static final float GROUND = 890, FALL = 1.4f, CLIMB = 0.45f, BURST = 0.55f;   // seconds: an attacker's fall, our missile's climb, a burst's life
    static final float[] BASES = {300, W / 2, W - 300};

    @Override void paint(Canvas c, int accent) {
        // the skyline: 24 blocks from the spectrum, playing now
        int row = sh == null || !playing ? -1 : Math.min(sh.rows - 1, (int) now);
        ink.setColor(TvView.blend(DARK, accent, 0.55f));
        for (int b = 0; b < 24; b++) {
            float v = row < 0 ? 0 : (sh.spec[row * Shape.BANDS + b * Shape.BANDS / 24] & 0xff) / 255f, x = 150 + b * (W - 300) / 24;
            c.drawRect(x + 6, GROUND - 14 - 110 * v * v, x + (W - 300) / 24 - 6, GROUND, ink);
        }
        ink.setColor(TvView.blend(accent, Color.WHITE, 0.4f));
        c.drawRect(0, GROUND, W, GROUND + 5, ink);
        for (float bx : BASES) { path.rewind(); path.moveTo(bx - 34, GROUND); path.lineTo(bx, GROUND - 40); path.lineTo(bx + 34, GROUND); path.close(); c.drawPath(path, ink); }

        int from = last(any, na, now - BURST * perSec) + 1;
        for (int k = Math.max(0, from); k < na && (any[k] - now) / perSec < FALL; k++) {
            boolean low = sh.kick[any[k]] > 0;
            float t = (float) (now - any[k]) / perSec;   // seconds since it sounded; negative while on the way
            float tx = 220 + rnd(k, 1) * (W - 440), ty = low ? 500 + rnd(k, 2) * 220 : 170 + rnd(k, 2) * 260;
            if (t < 0) {
                // the attacker's trail, from the top of the sky toward where it will be met
                float sx = tx + (rnd(k, 3) - 0.5f) * 800, f = 1 + t / FALL, hx = mix(sx, tx, f), hy = mix(-10, ty, f);
                ink.setStrokeWidth(3);
                ink.setColor(0xffff5a5a);
                c.drawLine(sx, -10, hx, hy, ink);
                c.drawCircle(hx, hy, 5, ink);
                if (-t < CLIMB) {   // ours, from the nearest base
                    float bx = BASES[tx < W / 3 ? 0 : tx < W * 2 / 3 ? 1 : 2], g = 1 + t / CLIMB;
                    ink.setColor(0xff8fd0ff);
                    c.drawLine(bx, GROUND - 40, mix(bx, tx, g), mix(GROUND - 40, ty, g), ink);
                    ink.setColor(Color.WHITE);
                    c.drawCircle(mix(bx, tx, g), mix(GROUND - 40, ty, g), 5, ink);
                }
            } else {
                float g = t / BURST, r = (low ? 70 + Math.min(60, sh.kick[any[k]]) : 34 + Math.min(30, sh.snare[any[k]] / 2f)) * (float) Math.sin(Math.PI * Math.min(1, g * 0.85f + 0.15f));
                ink.setColor(TvView.blend(Color.WHITE, low ? accent : SPARK, Math.min(1, g * 2.5f)));
                ink.setAlpha((int) (255 * (1 - g * g)));
                c.drawCircle(tx, ty, r, ink);
                ink.setAlpha(255);
            }
        }
    }
}
