package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import java.util.ArrayList;
import java.util.List;

/**
 * Pac-Man: a maze of blocks with a pellet at every corner. Pac-Man reaches the next corner exactly as the next
 * hit sounds and eats what's there, so he runs fast through a busy passage and dawdles through a sparse one.
 * A pellet a low hit will take is drawn bigger. Two ghosts follow in his tracks and turn blue for a while
 * after each power pellet (the blinking ones). When the maze is empty it flashes and fills again.
 * His route is planned for every hit known so far: he heads for the nearest pellets, never straight back.
 */
final class PacMan extends Game {
    static final int GX = 11, GY = 6, NODES = GX * GY, START = 3 * GX, POWER = 16;   // every POWER-th pellet he takes is a power pellet
    static final float X0 = 200, Y0 = 100, STEP = 152, R = 34;
    private final RectF box = new RectF();
    private int[] node = new int[256], level = new int[256];   // per hit: the corner reached, and the maze (0, 1, 2...) on screen from then
    private final List<int[]> eatenBy = new ArrayList<>();      // per maze, per corner: the hit that eats its pellet, or -1
    private final boolean[] has = new boolean[NODES];
    private int planned, plannedFor = -1, cur, prev, left;

    private void plan() {
        if (plannedFor != song) {
            plannedFor = song; planned = 0; cur = START; prev = -1;
            eatenBy.clear();
            refill();
        }
        for (; planned < na; planned++) {
            int best = -1; float bestScore = 1e9f;
            for (int d = 0; d < 4; d++) {
                int x = cur % GX + (d == 0 ? 1 : d == 1 ? -1 : 0), y = cur / GX + (d == 2 ? 1 : d == 3 ? -1 : 0), n = y * GX + x;
                if (x < 0 || x >= GX || y < 0 || y >= GY || n == prev) continue;
                // a pellet next door is best; otherwise whichever way lies nearer to one
                float score = rnd(planned * 4 + d, 11);
                if (!has[n]) {
                    int near = 99;
                    for (int m = 0; m < NODES; m++) if (has[m]) near = Math.min(near, Math.abs(m % GX - x) + Math.abs(m / GX - y));
                    score += 2 + near;
                }
                if (score < bestScore) { bestScore = score; best = n; }
            }
            prev = cur; cur = best;
            if (planned >= node.length) { node = java.util.Arrays.copyOf(node, node.length * 2); level = java.util.Arrays.copyOf(level, level.length * 2); }
            node[planned] = cur;
            if (has[cur]) {
                has[cur] = false;
                eatenBy.get(eatenBy.size() - 1)[cur] = planned;
                if (--left == 0) refill();
            }
            level[planned] = eatenBy.size() - 1;
        }
    }

    private void refill() {
        int[] by = new int[NODES];
        java.util.Arrays.fill(by, -1);
        eatenBy.add(by);
        java.util.Arrays.fill(has, true);
        left = NODES;
        if (eatenBy.size() == 1) { has[START] = false; left--; }   // he starts on this one
    }

    private float nx(int hit) { return X0 + (hit < 0 ? START : node[hit]) % GX * STEP; }
    private float ny(int hit) { return Y0 + (hit < 0 ? START : node[hit]) / GX * STEP; }

    @Override void paint(Canvas c, int accent) {
        plan();
        int i = last(any, na, now);
        float f = between(any, na, i);
        int lv = i < 0 ? 0 : level[i];
        boolean fresh = i >= 1 && level[i] != level[i - 1] && since(any, na, i) < 0.5f;

        // the blocks
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(5);
        ink.setColor(fresh ? Color.WHITE : 0xff2a49ff);
        for (int y = 0; y < GY - 1; y++) for (int x = 0; x < GX - 1; x++)
            c.drawRoundRect(X0 + x * STEP + 44, Y0 + y * STEP + 44, X0 + (x + 1) * STEP - 44, Y0 + (y + 1) * STEP - 44, 16, 16, ink);
        ink.setStyle(Paint.Style.FILL);

        // the pellets not yet eaten in this maze
        int[] by = eatenBy.get(Math.min(lv, eatenBy.size() - 1));
        ink.setColor(0xffffd9b0);
        for (int n = 0; n < NODES; n++) {
            if (lv == 0 && n == START) continue;
            if (by[n] >= 0 && by[n] <= i) continue;
            boolean big = by[n] >= 0 && sh.kick[any[by[n]]] > 0, power = by[n] >= 0 && by[n] % POWER == POWER - 1;
            if (power && (int) (now / 5) % 2 == 0) continue;   // power pellets blink
            c.drawCircle(X0 + n % GX * STEP, Y0 + n / GX * STEP, power ? 22 : big ? 13 : 7, ink);
        }

        // the ghosts run where he ran, a few corners back
        int ate = i - (i + 1) % POWER;   // the last power pellet he took
        boolean scared = ate >= 0 && since(any, na, ate) < 2.5f;
        for (int g = 0; g < 2 && i >= 0; g++) {
            float at = i + f - (g == 0 ? 2.6f : 5.2f);
            int a = (int) Math.floor(at); float t = at - a;
            if (a + 1 >= na) continue;
            ghost(c, mix(nx(a), nx(a + 1), t), mix(ny(a), ny(a + 1), t), scared ? 0xff2a49ff : g == 0 ? 0xffff4b4b : 0xffffa8d8, scared);
        }

        // Pac-Man, facing the way he is going; the mouth is wide open halfway between two corners and shut on each
        boolean moving = i + 1 < na;
        float x = moving ? mix(nx(i), nx(i + 1), f) : nx(i), y = moving ? mix(ny(i), ny(i + 1), f) : ny(i);
        float dx = moving ? nx(i + 1) - nx(i) : 1, dy = moving ? ny(i + 1) - ny(i) : 0;
        float open = moving ? 50 * (float) Math.sin(Math.PI * f) : 20;
        ink.setColor(0xffffe100);
        box.set(x - R, y - R, x + R, y + R);
        c.drawArc(box, (float) Math.toDegrees(Math.atan2(dy, dx)) + open, 360 - 2 * open, true, ink);
    }

    private void ghost(Canvas c, float x, float y, int color, boolean scared) {
        float r = 30;
        ink.setColor(color);
        path.rewind();
        path.moveTo(x - r, y + r);
        path.lineTo(x - r, y);
        box.set(x - r, y - r, x + r, y + r);
        path.arcTo(box, 180, 180);
        path.lineTo(x + r, y + r);
        for (int k = 0; k < 3; k++) { path.lineTo(x + r - (k * 2 + 1) * r / 3, y + r - 10); path.lineTo(x + r - (k * 2 + 2) * r / 3, y + r); }
        path.close();
        c.drawPath(path, ink);
        ink.setColor(0xffffffff);
        c.drawCircle(x - 11, y - 6, scared ? 4 : 8, ink);
        c.drawCircle(x + 12, y - 6, scared ? 4 : 8, ink);
        if (!scared) { ink.setColor(0xff1a2bd0); c.drawCircle(x - 8, y - 6, 4, ink); c.drawCircle(x + 15, y - 6, 4, ink); }
    }
}
