package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.Color;

/**
 * Breakout: every hit in the song knocks out one brick, low hits from the lower rows and high hits from the upper,
 * and between two hits the ball drops to the paddle and comes back up. A wall lasts BRICKS hits, then a new one stands.
 */
final class Breakout extends Game {
    static final int COLS = 14, ROWS = 7, BRICKS = COLS * ROWS;
    static final float X0 = 180, BW = (W - 360) / COLS, Y0 = 90, BH = 40, PADDLE_Y = 850, PADDLE_W = 200, BALL = 13;
    private final int[] order = new int[BRICKS];   // order[k] = the brick the wall's k-th hit takes
    private final float[] key = new float[BRICKS];
    private final float[] hsv = new float[3];
    private int orderFor = -1;

    /** The wall's bricks in the order they go: lower rows first on the whole, and within reach of where the ball just was. */
    private void wall(int w) {
        if (w == orderFor) return;
        orderFor = w;
        for (int b = 0; b < BRICKS; b++) { order[b] = b; key[b] = (ROWS - 1 - b / COLS) + rnd(w * BRICKS + b, 3) * 2.2f; }
        for (int a = 1; a < BRICKS; a++) for (int b = a; b > 0 && key[order[b]] < key[order[b - 1]]; b--) { int t = order[b]; order[b] = order[b - 1]; order[b - 1] = t; }
    }

    private float bx(int hit) { wall(hit / BRICKS); return X0 + (order[hit % BRICKS] % COLS + 0.5f) * BW; }
    private float by(int hit) { wall(hit / BRICKS); return Y0 + (order[hit % BRICKS] / COLS + 1) * BH; }
    /** Where the paddle meets the ball on its way to this hit. */
    private float px(int hit) { return hit <= 0 ? W / 2 : mix((bx(hit - 1) + bx(hit)) / 2, X0 + rnd(hit, 5) * (W - 2 * X0), 0.35f); }

    @Override void paint(Canvas c, int accent) {
        int i = last(any, na, now), next = i + 1;   // hit i has sounded; the ball is on its way to the next
        int w = Math.max(0, next) / BRICKS, gone = Math.max(0, next) % BRICKS;
        float f = between(any, na, i);
        boolean live = next < na;

        // the bricks left in this wall; the one just hit flashes out
        wall(w);
        Color.colorToHSV(accent, hsv);
        hsv[1] = Math.max(0.5f, hsv[1]); hsv[2] = 0.95f;
        float h0 = hsv[0];
        float pop = i >= 0 ? since(any, na, i) * 6 : 9;
        for (int k = (pop < 1 && gone > 0 ? gone - 1 : gone); k < BRICKS; k++) {
            int b = order[k], col = b % COLS, row = b / COLS;
            hsv[0] = (h0 + row * 16) % 360;
            float x = X0 + col * BW, y = Y0 + row * BH;
            ink.setColor(k < gone ? Color.WHITE : Color.HSVToColor(hsv));
            ink.setAlpha(k < gone ? (int) (255 * (1 - pop)) : 255);
            c.drawRoundRect(x + 4, y + 4, x + BW - 4, y + BH - 4, 6, 6, ink);
        }
        ink.setAlpha(255);

        // the ball: down from the brick it just took to the paddle, and up to the next
        float fromX = i >= 0 ? bx(i) : W / 2, fromY = i >= 0 ? by(i) : PADDLE_Y - 300, x = W / 2, y = PADDLE_Y - 300;
        if (live) {
            float padX = px(next), toX = bx(next), toY = by(next);
            x = f < 0.5f ? mix(fromX, padX, f * 2) : mix(padX, toX, f * 2 - 1);
            y = f < 0.5f ? mix(fromY, PADDLE_Y - BALL, f * 2) : mix(PADDLE_Y - BALL, toY + BALL, f * 2 - 1);
        }
        // the paddle slides between meetings, getting there a little early
        float pad = W / 2;
        if (live) {
            float a = px(next), b = next + 1 < na ? px(next + 1) : a, z = i >= 0 ? px(i) : a;
            pad = f < 0.5f ? mix(z, a, ease(Math.min(1, 0.5f + f * 1.2f))) : mix(a, b, ease(Math.max(0, (f - 0.5f) * 0.9f)));
        }
        ink.setColor(TvView.blend(accent, Color.WHITE, 0.6f));
        c.drawRoundRect(pad - PADDLE_W / 2, PADDLE_Y, pad + PADDLE_W / 2, PADDLE_Y + 22, 8, 8, ink);
        ink.setColor(Color.WHITE);
        c.drawCircle(x, y, BALL, ink);
    }
}
