package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.Color;

/**
 * Plumber: a side-scrolling run, about 10 seconds of the song on screen. Every low hit is a mushroom-headed
 * walker on the ground, and the plumber lands on it as the hit sounds; every high hit is a block overhead,
 * and he bumps it with his head as it sounds, knocking a coin out. Between them he runs. The hills behind
 * are the song's loudness.
 * His height at any moment is worked out from the hit before and the hit after, so no jump is ever late.
 */
final class Plumber extends Game {
    static final float SECONDS = 10, X = W * 0.3f, GROUND = 820, G = 3600;   // G: gravity, px/s2
    static final float HEAD = 96, STOMP = 44, BLOCK = 190, APEX = 170;         // his height; a walker's; a block's underside above the ground; a stomp jump's top
    private float[] strip = new float[0];
    private int[] cols = new int[0];

    private boolean low(int hit) { return sh.kick[any[hit]] > 0; }
    /** How high his feet must be as hit sounds: on a walker's head, or head against a block. */
    private float need(int hit) { return low(hit) ? STOMP : BLOCK - HEAD; }
    /** How long before the hit he must leave the ground. */
    private float lead(int hit) {
        if (!low(hit)) return (float) Math.sqrt(2 * need(hit) / G);
        return (float) (Math.sqrt(2 * APEX / G) + Math.sqrt(2 * (APEX - STOMP) / G));
    }

    /** His feet's height above the ground. */
    private float height() {
        int i = last(any, na, now);
        float y = 0, land = -1;
        if (i >= 0) {   // coming down from the last hit: a walker gives a bounce, a block just drops him
            float t = since(any, na, i), v = low(i) ? 520 : 0, h = need(i);
            y = Math.max(0, h + v * t - G / 2 * t * t);
            land = (float) ((v + Math.sqrt(v * v + 2 * G * h)) / G);
        }
        if (i + 1 < na) {   // going up to the next
            float to = -since(any, na, i + 1), lead = lead(i + 1), h1 = need(i + 1);
            float v1 = low(i + 1) ? (float) Math.sqrt(2 * G * APEX) : (float) Math.sqrt(2 * G * h1);
            if (i < 0 || since(any, na, i) + to - lead >= land) {
                if (to <= lead) { float t = lead - to; y = Math.max(0, v1 * t - G / 2 * t * t); }
            } else {   // no time to land between them: one arc from the last straight to the next
                float span = since(any, na, i) + to, t = since(any, na, i), h0 = need(i), v = (h1 - h0) / span + G * span / 2;
                y = Math.max(0, h0 + v * t - G / 2 * t * t);
            }
        }
        return y;
    }

    @Override void paint(Canvas c, int accent) {
        float per = W / (SECONDS * perSec);
        int first = (int) Math.floor(now - (X + 140) / per), n = (int) ((W + 280) / per) + 3;
        if (strip.length < n * 4) { strip = new float[n * 4]; cols = new int[n * 4]; }
        // hills: the loudness, far behind and moving at half speed
        int hill = TvView.blend(DARK, 0xff2f9e44, 0.5f);
        for (int k = 0; k < n; k++) {
            float x = -140 + k * (W + 280) / (n - 1), y = GROUND - 40 - level(now + (x - X) / (per * 0.5f)) * 330;
            strip[k * 4] = x; strip[k * 4 + 1] = y; strip[k * 4 + 2] = x; strip[k * 4 + 3] = GROUND;
            cols[k * 2] = hill; cols[k * 2 + 1] = DARK;
        }
        c.drawVertices(Canvas.VertexMode.TRIANGLE_STRIP, n * 4, strip, 0, null, 0, cols, 0, null, 0, 0, fill);
        // the ground: bricks sliding by
        ink.setColor(0xffb5651d);
        c.drawRect(0 - 140, GROUND, W + 140, GROUND + 64, ink);
        ink.setColor(0xff5a2d0c);
        float slide = (float) ((now * per) % 96);
        for (float x = -140 - slide; x < W + 140; x += 96) { c.drawRect(x, GROUND, x + 5, GROUND + 64, ink); c.drawRect(x + 48, GROUND + 32, x + 53, GROUND + 64, ink); }
        c.drawRect(-140, GROUND + 30, W + 140, GROUND + 34, ink);

        int i = last(any, na, now);
        for (int k = Math.max(0, last(any, na, now - (X + 140) / per) + 1); k < na && (any[k] - now) * per < W - X + 140; k++) {
            float x = X + (float) (any[k] - now) * per, t = (float) (now - any[k]) / perSec;
            if (low(k)) {
                if (t > 0.45f) continue;
                float squash = t > 0 ? 0.3f : 1, wobble = t > 0 ? 0 : (float) Math.sin(now * 0.5 + k) * 3;
                ink.setColor(0xff9c5a1a);
                c.drawOval(x - 28, GROUND - STOMP * squash, x + 28, GROUND - 8 * squash, ink);                 // head
                ink.setColor(0xffffe0b0);
                c.drawRect(x - 13, GROUND - 14 * squash, x + 13, GROUND, ink);                                 // body
                ink.setColor(0xff2a1608);
                c.drawOval(x - 24 + wobble, GROUND - 8, x - 4 + wobble, GROUND + 2, ink);                      // feet
                c.drawOval(x + 4 - wobble, GROUND - 8, x + 24 - wobble, GROUND + 2, ink);
                if (t <= 0) { ink.setColor(Color.WHITE); c.drawRect(x - 13, GROUND - 30, x - 5, GROUND - 20, ink); c.drawRect(x + 5, GROUND - 30, x + 13, GROUND - 20, ink); }
            } else {
                float bump = t > 0 && t < 0.18f ? (float) Math.sin(Math.PI * t / 0.18f) * 16 : 0, top = GROUND - BLOCK - 60 - bump;
                ink.setColor(t > 0 ? 0xff7a5230 : 0xffffb400);
                c.drawRoundRect(x - 30, top, x + 30, top + 60, 6, 6, ink);
                if (t <= 0) { ink.setColor(0xff7a4a00); ink.setTextSize(44); ink.setTextAlign(android.graphics.Paint.Align.CENTER); ink.setFakeBoldText(true); c.drawText("?", x, top + 46, ink); }
                else if (t < 0.5f) {   // the coin
                    ink.setColor(0xffffe100);
                    ink.setAlpha((int) (255 * (1 - t / 0.5f)));
                    c.drawOval(x - 12, top - 40 - 260 * t, x + 12, top - 6 - 260 * t, ink);
                    ink.setAlpha(255);
                }
            }
        }
        man(c, X, GROUND - height(), height() > 2);
    }

    /** Red cap and shirt, blue overalls; legs scissor while he runs and tuck while he's in the air. */
    private void man(Canvas c, float x, float y, boolean air) {
        float stride = air ? 0 : (float) Math.sin(now * 0.9) * 14;
        ink.setColor(0xff7a4a00);
        c.drawRect(x - 20 + (air ? -6 : stride), y - 12, x - 2 + (air ? -6 : stride), y, ink);            // boots
        c.drawRect(x + 2 + (air ? 8 : -stride), y - (air ? 22 : 12), x + 20 + (air ? 8 : -stride), y - (air ? 10 : 0), ink);
        ink.setColor(0xff2a49ff);
        c.drawRect(x - 18, y - 46, x + 18, y - 10, ink);                                                     // overalls
        ink.setColor(0xffe52521);
        c.drawRect(x - 22, y - 62, x + 22, y - 40, ink);                                                     // shirt
        c.drawRect(x - 30, y - (air ? 84 : 58), x - 20, y - (air ? 56 : 40), ink);                           // arms: one up when he jumps
        c.drawRect(x + 20, y - 58, x + 30, y - 40, ink);
        ink.setColor(0xffffc9a0);
        c.drawRect(x - 16, y - 84, x + 18, y - 62, ink);                                                     // face
        ink.setColor(0xff2a1608);
        c.drawRect(x + 2, y - 72, x + 20, y - 67, ink);                                                      // moustache
        c.drawRect(x + 6, y - 82, x + 11, y - 75, ink);                                                      // eye
        ink.setColor(0xffe52521);
        c.drawRect(x - 18, y - HEAD, x + 14, y - 84, ink);                                                   // cap
        c.drawRect(x + 14, y - 90, x + 26, y - 84, ink);
    }
}
