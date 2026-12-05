package com.deluxified.jukebox;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

/**
 * Asteroids: white outlines on black. Every hit is a rock drifting in, big for the low hits and small for the
 * high ones; the ship in the middle turns to each in time and its shot breaks the rock up as the hit sounds.
 */
final class Asteroids extends Game {
    static final float CX = W / 2, CY = 470, LOOK = 3.2f, SHOT = 0.14f, BREAK = 0.5f;   // seconds: a rock's approach, a shot's flight, the pieces' life

    private float angle(int hit) { return rnd(hit, 1) * 360; }
    private float dist(int hit) { return 240 + rnd(hit, 2) * 170; }

    @Override void paint(Canvas c, int accent) {
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(4);
        ink.setStrokeJoin(Paint.Join.ROUND);
        int i = last(any, na, now);

        for (int k = Math.max(0, last(any, na, now - BREAK * perSec) + 1); k < na && (any[k] - now) / perSec < LOOK; k++) {
            boolean low = sh.kick[any[k]] > 0;
            float t = (float) (now - any[k]) / perSec, size = low ? 46 + Math.min(26, sh.kick[any[k]] / 4f) : 24;
            double a = Math.toRadians(angle(k)), drift = Math.toRadians(angle(k) + 70 + rnd(k, 3) * 40);
            // where it is shot, and before that drifting in from further out and to one side
            float x = CX + (float) Math.cos(a) * dist(k) * 1.5f, y = CY + (float) Math.sin(a) * dist(k);
            if (t < 0) {
                x -= (float) Math.cos(drift) * t * 90 + (float) Math.cos(a) * t * 60; y -= (float) Math.sin(drift) * t * 90 + (float) Math.sin(a) * t * 40;
                ink.setColor(Color.WHITE);
                ink.setAlpha((int) (255 * Math.min(1, (LOOK + t) * 2)));
                path.rewind();
                for (int v = 0; v < 9; v++) {
                    double va = v * 2 * Math.PI / 9 + t * (rnd(k, 4) - 0.5) * 2;
                    float r = size * (0.7f + 0.45f * rnd(k * 9 + v, 5));
                    if (v == 0) path.moveTo(x + (float) Math.cos(va) * r, y + (float) Math.sin(va) * r); else path.lineTo(x + (float) Math.cos(va) * r, y + (float) Math.sin(va) * r);
                }
                path.close();
                c.drawPath(path, ink);
                if (-t < SHOT) {   // the shot on its way
                    float g = 1 + t / SHOT;
                    ink.setColor(low ? TvView.blend(accent, Color.WHITE, 0.4f) : SPARK);
                    c.drawCircle(mix(CX, x, g), mix(CY, y, g), 5, ink);
                }
            } else {   // the pieces fly apart
                float g = t / BREAK;
                ink.setColor(low ? TvView.blend(accent, Color.WHITE, 0.4f) : SPARK);
                ink.setAlpha((int) (255 * (1 - g)));
                for (int v = 0; v < 7; v++) {
                    double va = v * 2 * Math.PI / 7 + rnd(k, 6) * 6;
                    float r0 = size * 0.5f + size * 2.2f * g, px = x + (float) Math.cos(va) * r0, py = y + (float) Math.sin(va) * r0;
                    c.drawLine(px, py, px + (float) Math.cos(va + 1.3) * size * 0.4f, py + (float) Math.sin(va + 1.3) * size * 0.4f, ink);
                }
            }
        }
        ink.setAlpha(255);

        // the ship turns the short way from the last rock to the next, and is on it a little before it fires
        float turn = i >= 0 ? angle(i) : -90;
        if (i + 1 < na) {
            float to = angle(i + 1), from = i >= 0 ? angle(i) : to, gap = ((to - from) % 360 + 540) % 360 - 180;
            turn = from + gap * ease(Math.min(1, between(any, na, i) * 1.4f));
        }
        float burn = Math.max(0, 1 - since(kicks, nk, last(kicks, nk, now)) * 4);
        c.save();
        c.translate(CX, CY);
        // the rocks' ring is half again as wide as it is tall, so that is the way to point
        c.rotate((float) Math.toDegrees(Math.atan2(Math.sin(Math.toRadians(turn)), Math.cos(Math.toRadians(turn)) * 1.5)));
        ink.setColor(Color.WHITE);
        path.rewind(); path.moveTo(38, 0); path.lineTo(-26, -22); path.lineTo(-14, 0); path.lineTo(-26, 22); path.close();
        c.drawPath(path, ink);
        if (burn > 0 && playing) {
            ink.setColor(0xffffb347);
            path.rewind(); path.moveTo(-18, -9); path.lineTo(-30 - 40 * burn, 0); path.lineTo(-18, 9);
            c.drawPath(path, ink);
        }
        c.restore();
        ink.setStyle(Paint.Style.FILL);
    }
}
