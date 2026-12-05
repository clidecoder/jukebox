package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.Color;

/** Pong: a rally in which the ball meets a paddle on every low hit, so it crosses the court once a beat. A high hit lights the net. */
final class Pong extends Game {
    static final float LEFT = 170, RIGHT = W - 170, TOP = 90, BOTTOM = 880, PADDLE = 150;

    private float y(int i) { return TOP + 90 + rnd(i, 1) * (BOTTOM - TOP - 180); }
    private float x(int i) { return (i & 1) == 0 ? LEFT : RIGHT; }

    @Override void paint(Canvas c, int accent) {
        int i = last(kicks, nk, now);
        float f = between(kicks, nk, i);
        boolean rally = i >= 0 && i + 1 < nk;
        float bx = rally ? mix(x(i), x(i + 1), f) : W / 2, by = rally ? mix(y(i), y(i + 1), f) : (TOP + BOTTOM) / 2;

        // the net: dashes, brighter for a moment after each high hit
        float glow = Math.max(0, 1 - since(snares, ns, last(snares, ns, now)) * 4);
        ink.setColor(TvView.blend(0xff3a4058, SPARK, glow));
        for (float y = TOP; y < BOTTOM; y += 44) c.drawRect(W / 2 - 4 - 3 * glow, y, W / 2 + 4 + 3 * glow, y + 24, ink);
        ink.setColor(0xff3a4058);
        c.drawRect(LEFT - 60, TOP - 12, RIGHT + 60, TOP - 6, ink);
        c.drawRect(LEFT - 60, BOTTOM + 6, RIGHT + 60, BOTTOM + 12, ink);

        // each paddle glides from where it last met the ball to where it meets it next
        for (int side = 0; side < 2; side++) {
            int next = i < 0 ? side : ((i + 1) & 1) == side ? i + 1 : i + 2, prev = next - 2;
            float py = (TOP + BOTTOM) / 2;
            if (next < nk) {
                float from = prev >= 0 ? y(prev) : py, t = prev >= 0 ? (float) (now - kicks[prev]) / Math.max(1, kicks[next] - kicks[prev]) : 1;
                py = mix(from, y(next), ease(Math.max(0, Math.min(1, t * 1.25f))));
            } else if (prev >= 0) py = y(prev);
            float px = side == 0 ? LEFT - 26 : RIGHT + 8, hit = Math.max(0, 1 - since(kicks, nk, i) * 5) * (i >= 0 && (i & 1) == side ? 1 : 0);
            ink.setColor(TvView.blend(Color.WHITE, accent, 1 - hit));
            c.drawRoundRect(px, py - PADDLE / 2, px + 18, py + PADDLE / 2, 6, 6, ink);
        }

        // the ball, with a short tail
        if (rally) for (int k = 4; k >= 0; k--) {
            float g = Math.max(0, f - k * 0.035f), tx = mix(x(i), x(i + 1), g), ty = mix(y(i), y(i + 1), g);
            ink.setColor(Color.WHITE);
            ink.setAlpha(k == 0 ? 255 : 110 - k * 22);
            c.drawRect(tx - 13, ty - 13, tx + 13, ty + 13, ink);
        } else { ink.setColor(Color.WHITE); c.drawRect(bx - 13, by - 13, bx + 13, by + 13, ink); }
        ink.setAlpha(255);
    }
}
