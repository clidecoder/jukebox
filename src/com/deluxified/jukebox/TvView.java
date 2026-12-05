package com.deluxified.jukebox;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import java.util.List;

/**
 * The now-playing scene, drawn in a 1920x1080 virtual canvas. On the TV (tv=true) the scene keeps a
 * 3% overscan margin and is stretched horizontally by width / (16:9 width), because the S10e can
 * only send 4096x2160 and the LG squeezes that back to 16:9. On the phone it's letterboxed as is.
 */
public class TvView extends View {
    static final float VW = 1920, VH = 1080, SAFE = 0.03f;
    final boolean tv;
    JukeboxService svc;

    private final float[] shown = new float[JukeboxService.BANDS], peak = new float[JukeboxService.BANDS];
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path clip = new Path();
    private int shaderFor = 0;
    private LinearGradient barShader;
    private int bgFor = 0, bgW, bgH;
    private Shader bgShader;
    private float ox, oy, scaleX = 1, scaleY = 1;   // virtual canvas -> view pixels, for touches
    private float scrub = -1;                        // 0..1 while a finger drags the progress bar
    static final float BAR_X1 = VW - 120;
    private float barX0 = 720, barY = 545;           // the full-screen visuals put the bar along the bottom
    boolean visuals;                                 // this view shows the full-screen visual when one is on (the phone doesn't while a TV does)
    private Flight flight;
    private Buggy buggy;
    private Game game;
    private String gameFor;
    // Tap zones on the phone (thirds: previous, play/pause, next), like Reel's; a drag isn't a tap.
    private boolean tapping;
    private float downX, downY;
    private String flash = "";       // the glyph shown over the zone just tapped, fading out
    private int flashZone;
    private long flashAt;
    static final int FLASH_MS = 700;

    public TvView(Context c, boolean tv) {
        super(c);
        this.tv = tv;
    }

    @Override protected void onDraw(Canvas c) {
        int W = getWidth(), H = getHeight();
        if (W == 0 || H == 0) return;
        int accent = svc == null ? JukeboxService.DEFAULT_ACCENT : svc.accent;
        boolean full = visuals && svc != null && !svc.visual.isEmpty() && !(svc.order.isEmpty() && svc.title.isEmpty());
        boolean flying = full && !Milk.uses(svc.visual);   // drawn here; the MilkDrop ones show through from the MilkView underneath
        barX0 = full ? 120 : 720; barY = full ? 1010 : 545;

        // background over the whole display: the accent glowing out of the top-left into near-black
        if (bgShader == null || bgFor != accent || bgW != W || bgH != H) {
            bgShader = new RadialGradient(W * 0.25f, H * 0.2f, Math.max(W, H) * 0.9f,
                new int[]{blend(accent, 0xff0b0b12, 0.55f), 0xff0b0b12}, null, Shader.TileMode.CLAMP);
            bgFor = accent; bgW = W; bgH = H;
        }
        if (flying) c.drawColor(0xff05060b);
        else if (!full) {
            fill.setShader(bgShader);
            c.drawRect(0, 0, W, H, fill);
            fill.setShader(null);
        }

        float s = tv ? H * (1 - 2 * SAFE) / VH : Math.min(W / VW, H / VH);
        float sx = tv ? s * (W / (H * 16f / 9)) : s;
        ox = (W - VW * sx) / 2; oy = (H - VH * s) / 2; scaleX = sx; scaleY = s;
        c.save();
        c.translate(ox, oy);
        c.scale(sx, s);
        if (flying && Games.is(svc.visual)) {
            if (!svc.visual.equals(gameFor)) { gameFor = svc.visual; game = Games.make(gameFor); }
            game.draw(c, svc, accent);
        } else if (flying && svc.visual.equals("buggy")) {
            if (buggy == null) buggy = new Buggy();
            buggy.draw(c, svc, accent);
        } else if (flying) {
            if (flight == null) flight = new Flight();
            flight.draw(c, svc, accent);
        }
        if (full) caption(c, svc, accent);
        else scene(c, accent);
        c.restore();

        long since = SystemClock.uptimeMillis() - flashAt;
        if (since < FLASH_MS) {
            float a = 1 - since / (float) FLASH_MS, cx = W * (flashZone * 2 + 1) / 6f, cy = H / 2f, rad = H * 0.16f;
            fill.setColor(Color.argb((int) (150 * a), 0, 0, 0));
            c.drawCircle(cx, cy, rad, fill);
            text.setTextSize(rad * 0.9f);
            text.setTextAlign(Paint.Align.CENTER);
            text.setColor(Color.argb((int) (255 * a), 255, 255, 255));
            c.drawText(flash, cx, cy - (text.descent() + text.ascent()) / 2, text);
            text.setTextAlign(Paint.Align.LEFT);
        }

        boolean live = svc != null && svc.playing();
        if (live || decaying() || since < FLASH_MS) postInvalidateOnAnimation();
        else postInvalidateDelayed(400);
    }

    /** On the phone, touch or drag the progress bar to move within the song; it seeks on release.
     *  A tap anywhere else is a zone: left third = previous, middle = play/pause, right third = next. */
    @Override public boolean onTouchEvent(MotionEvent e) {
        JukeboxService sv = svc;
        if (tv || sv == null) { scrub = -1; tapping = false; return false; }
        boolean seekable = sv.prepared && !sv.djTalking && sv.duration() > 0;
        float vx = (e.getX() - ox) / scaleX, vy = (e.getY() - oy) / scaleY;
        float f = Math.max(0, Math.min(1, (vx - barX0) / (BAR_X1 - barX0)));
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                boolean onBar = vy >= barY - 70 && vy <= barY + 95 && vx >= barX0 - 40 && vx <= BAR_X1 + 40;
                if (onBar && seekable) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                    scrub = f;
                    break;
                }
                // the bar's own area never skips, even when it can't seek (the DJ talking)
                tapping = !onBar && !sv.order.isEmpty();
                downX = e.getX(); downY = e.getY();
                return tapping;
            case MotionEvent.ACTION_MOVE:
                if (scrub >= 0) { scrub = f; break; }
                if (tapping && Math.hypot(e.getX() - downX, e.getY() - downY) > 40) tapping = false;
                return tapping;
            case MotionEvent.ACTION_UP:
                if (scrub >= 0) {
                    sv.seek(Math.round(f * sv.duration()));
                    scrub = -1;
                    break;
                }
                if (!tapping) return false;
                tapping = false;
                zone(e.getX(), sv);
                return true;
            case MotionEvent.ACTION_CANCEL:
                scrub = -1;
                tapping = false;
                break;
        }
        invalidate();
        return true;
    }

    private void zone(float x, JukeboxService sv) {
        int z = Math.max(0, Math.min(2, (int) (3 * x / Math.max(1, getWidth()))));
        flash = z == 0 ? "⏮" : z == 2 ? "⏭" : sv.playing() ? "❚❚" : "▶";
        flashZone = z;
        flashAt = SystemClock.uptimeMillis();
        String a = z == 0 ? JukeboxService.PREV : z == 2 ? JukeboxService.NEXT : JukeboxService.TOGGLE;
        getContext().startForegroundService(new Intent(getContext(), JukeboxService.class).setAction(a));
        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        invalidate();
    }

    private boolean decaying() {
        for (float v : shown) if (v > 0.01f) return true;
        return false;
    }

    private void scene(Canvas c, int accent) {
        JukeboxService sv = svc;
        if (sv == null || (sv.order.isEmpty() && sv.title.isEmpty())) {
            text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            text.setColor(Color.WHITE);
            text.setTextSize(110);
            text.setTextAlign(Paint.Align.CENTER);
            c.drawText("Jukebox", VW / 2, 470, text);
            text.setTypeface(Typeface.DEFAULT);
            text.setTextSize(42);
            text.setColor(0xffb8b3c9);
            c.drawText("pick a playlist on the phone", VW / 2, 560, text);
            text.setTextAlign(Paint.Align.LEFT);
            bars(c, accent, false);
            return;
        }

        // album art (or a record when there is none)
        r.set(120, 120, 640, 640);
        fill.setColor(0x66000000);
        c.drawRoundRect(r.left + 14, r.top + 18, r.right + 14, r.bottom + 18, 28, 28, fill);
        Bitmap art = sv.art;
        if (art != null) {
            clip.reset();
            clip.addRoundRect(r, 28, 28, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            c.drawBitmap(art, null, r, fill);
            c.restore();
        } else record(c, accent);

        // the words
        float x = 720, maxW = VW - 120 - x;
        text.setTextAlign(Paint.Align.LEFT);
        text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        text.setLetterSpacing(0.14f);
        text.setTextSize(28);
        text.setColor(blend(accent, Color.WHITE, 0.45f));
        String where = sv.listName.toUpperCase() + (sv.order.isEmpty() ? "" : "   ·   " + (sv.pos + 1) + " OF " + sv.order.size())
            + (sv.shuffle ? "   ·   SHUFFLE" : "");
        c.drawText(fit(where, maxW), x, 205, text);
        text.setLetterSpacing(0f);

        text.setColor(Color.WHITE);
        float ts = 92;
        text.setTextSize(ts);
        while (ts > 58 && text.measureText(sv.title) > maxW) text.setTextSize(ts -= 4);
        c.drawText(fit(sv.title, maxW), x, 320, text);

        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(54);
        text.setColor(blend(accent, Color.WHITE, 0.7f));
        c.drawText(fit(sv.artist, maxW), x, 400, text);
        text.setTextSize(36);
        text.setColor(0xffa9a3bd);
        c.drawText(fit(sv.album, maxW), x, 458, text);

        if (sv.djTalking) dj(c, accent, x);
        else progress(c, sv, accent, x);

        // up next
        List<String> next = sv.upNext(1);
        if (!next.isEmpty()) {
            text.setTextSize(30);
            text.setColor(0xff8f89a6);
            text.setLetterSpacing(0.12f);
            c.drawText("UP NEXT", x, 680, text);
            text.setLetterSpacing(0f);
            text.setColor(0xffd6d1e6);
            c.drawText(fit(next.get(0), maxW - 170), x + 170, 680, text);
        }

        bars(c, accent, sv.playing());
    }

    /** Over a full-screen visual: the song in a line along the bottom, above a thin progress bar. */
    private void caption(Canvas c, JukeboxService sv, int accent) {
        float x = barX0, w = BAR_X1 - x;
        text.setShadowLayer(10, 0, 3, 0xff000000);
        text.setTextAlign(Paint.Align.LEFT);
        text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        text.setTextSize(50);
        text.setColor(Color.WHITE);
        String head = fit(sv.title, w * 0.6f);
        c.drawText(head, x, barY - 28, text);
        float used = text.measureText(head) + 30;
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(38);
        text.setColor(0xffe4e0f0);
        String by = sv.djTalking ? "🎙  " + (sv.year.isEmpty() ? "…" : sv.year) + "   ·   " + sv.artist
            : sv.artist + (!sv.playing() && sv.prepared ? "   ·   ❚❚ PAUSED" : "");
        c.drawText(fit(by, w - used), x + used, barY - 28, text);
        text.clearShadowLayer();
        if (sv.djTalking) return;
        int dur = sv.duration(), at = scrub >= 0 ? Math.round(scrub * dur) : sv.position();
        float p = dur > 0 ? Math.min(1f, at / (float) dur) : 0;
        fill.setColor(0x55000000);
        c.drawRoundRect(x, barY, BAR_X1, barY + 8, 4, 4, fill);
        fill.setColor(0x44ffffff);
        c.drawRoundRect(x, barY, BAR_X1, barY + 8, 4, 4, fill);
        fill.setColor(blend(accent, Color.WHITE, 0.3f));
        c.drawRoundRect(x, barY, x + w * p, barY + 8, 4, 4, fill);
        if (!tv) c.drawCircle(x + w * p, barY + 4, scrub >= 0 ? 24 : 16, fill);
    }

    /** While the DJ talks, the answer's year takes the progress bar's place. */
    private void dj(Canvas c, int accent, float x) {
        text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        text.setLetterSpacing(0.14f);
        text.setTextSize(28);
        text.setColor(blend(accent, Color.WHITE, 0.45f));
        c.drawText("🎙  ON THE AIR", x, 515, text);
        text.setLetterSpacing(0f);
        String y = svc.year.isEmpty() ? "…" : svc.year;
        text.setTextSize(120);
        text.setColor(blend(accent, Color.WHITE, 0.25f));
        c.drawText(y, x, 630, text);
        text.setTypeface(Typeface.DEFAULT);
    }

    private void progress(Canvas c, JukeboxService sv, int accent, float x) {
        int dur = sv.duration(), at = scrub >= 0 ? Math.round(scrub * dur) : sv.position();
        float py = barY, p = dur > 0 ? Math.min(1f, at / (float) dur) : 0;
        fill.setColor(0x33ffffff);
        c.drawRoundRect(x, py, VW - 120, py + 12, 6, 6, fill);
        fill.setColor(accent);
        c.drawRoundRect(x, py, x + (VW - 120 - x) * p, py + 12, 6, 6, fill);
        c.drawCircle(x + (VW - 120 - x) * p, py + 6, scrub >= 0 ? 24 : (tv ? 13 : 18), fill);
        text.setTextSize(30);
        text.setColor(0xffcfcadf);
        c.drawText(clock(at), x, py + 58, text);
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText(clock(dur), VW - 120, py + 58, text);
        text.setTextAlign(Paint.Align.LEFT);
        if (!sv.playing() && sv.prepared) {
            text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            text.setTextAlign(Paint.Align.CENTER);
            text.setColor(Color.WHITE);
            c.drawText("❚❚  PAUSED", x + (VW - 120 - x) / 2, py + 58, text);
            text.setTextAlign(Paint.Align.LEFT);
            text.setTypeface(Typeface.DEFAULT);
        }
    }

    /** 48 spectrum bars along the bottom with falling peak caps and a faint reflection. */
    private void bars(Canvas c, int accent, boolean playing) {
        JukeboxService sv = svc;
        int n = JukeboxService.BANDS;
        float left = 120, right = VW - 120, base = 960, maxH = 220, gap = 9;
        float bw = (right - left - gap * (n - 1)) / n;
        boolean fresh = sv != null && playing && SystemClock.uptimeMillis() - sv.lastFft < 400;
        double t = SystemClock.uptimeMillis() / 1000.0;
        if (barShader == null || shaderFor != accent) {
            barShader = new LinearGradient(0, base - maxH, 0, base,
                new int[]{blend(accent, Color.WHITE, 0.55f), accent, blend(accent, 0xff000000, 0.25f)}, null, Shader.TileMode.CLAMP);
            shaderFor = accent;
        }
        for (int b = 0; b < n; b++) {
            float target;
            if (fresh) target = sv.bands[b];
            else if (playing && sv != null && !sv.vizOk) {   // no FFT access: a gentle beat so the screen still breathes
                target = (float) (0.25 + 0.2 * Math.sin(t * 7.7 + b * 0.45) * Math.sin(t * 2.3 + b * 0.13));
            } else target = 0;
            shown[b] = target > shown[b] ? shown[b] + (target - shown[b]) * 0.65f : shown[b] * 0.9f;
            peak[b] = Math.max(peak[b] - 0.006f, shown[b]);
            float x = left + b * (bw + gap), h = 6 + shown[b] * maxH;
            fill.setShader(barShader);
            c.drawRoundRect(x, base - h, x + bw, base, 6, 6, fill);
            fill.setShader(null);
            fill.setColor(blend(accent, 0x00000000, 0.0f) & 0x30ffffff);   // reflection
            c.drawRoundRect(x, base + 6, x + bw, base + 6 + h * 0.28f, 6, 6, fill);
            fill.setColor(0xddffffff);
            float py = base - 8 - peak[b] * maxH - 8;
            c.drawRoundRect(x, py, x + bw, py + 6, 3, 3, fill);
        }
    }

    private void record(Canvas c, int accent) {
        float cx = r.centerX(), cy = r.centerY(), R = r.width() / 2;
        fill.setColor(0xff111116);
        c.drawCircle(cx, cy, R, fill);
        fill.setStyle(Paint.Style.STROKE);
        fill.setStrokeWidth(2);
        fill.setColor(0x22ffffff);
        for (float g = R * 0.42f; g < R - 8; g += 11) c.drawCircle(cx, cy, g, fill);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(accent);
        c.drawCircle(cx, cy, R * 0.32f, fill);
        fill.setColor(0xff0b0b12);
        c.drawCircle(cx, cy, 12, fill);
    }

    private String fit(String s, float w) {
        if (s == null) return "";
        if (text.measureText(s) <= w) return s;
        int n = text.breakText(s, true, w - text.measureText("…"), null);
        return s.substring(0, Math.max(0, n)).trim() + "…";
    }

    static String clock(int ms) {
        int sec = Math.max(0, ms / 1000);
        return (sec / 60) + ":" + String.format("%02d", sec % 60);
    }

    static int blend(int a, int b, float t) {
        int ar = Color.red(a), ag = Color.green(a), ab = Color.blue(a), aa = Color.alpha(a);
        return Color.argb(Math.round(aa + (Color.alpha(b) - aa) * t), Math.round(ar + (Color.red(b) - ar) * t),
            Math.round(ag + (Color.green(b) - ag) * t), Math.round(ab + (Color.blue(b) - ab) * t));
    }
}
