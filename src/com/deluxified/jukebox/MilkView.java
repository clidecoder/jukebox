package com.deluxified.jukebox;

import android.content.Context;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.os.SystemClock;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * The surface a full-screen visual is drawn on; TvView lies over it with the song's caption. A new
 * preset blends in with each song, after HOLD_MS on one, and when "Next visual" is tapped.
 */
final class MilkView extends GLSurfaceView implements GLSurfaceView.Renderer {
    static final int HOLD_MS = 45000;
    JukeboxService svc;
    private long pm;
    private List<File> list = new ArrayList<>();
    private String listFor, songFor;
    private long since;
    private int skipSeen, waveSeen, bad, frames;
    private File showing;
    private final java.util.Set<File> slow = new java.util.HashSet<>();   // presets this phone can't draw at 24 fps
    private final byte[] pcm = new byte[JukeboxService.WAVE];
    private final Random rnd = new Random();

    /** w x h is the size to draw at, stretched over the view by the compositor; 0 draws at the view's own size. */
    MilkView(Context c, int w, int h) {
        super(c);
        setEGLContextClientVersion(3);
        setPreserveEGLContextOnPause(true);
        if (w > 0) getHolder().setFixedSize(w, h);
        setRenderer(this);
    }

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig cfg) { pm = 0; listFor = null; }   // a new context: the old instance's GL objects went with the old one

    @Override public void onSurfaceChanged(GL10 gl, int w, int h) {
        if (pm == 0) pm = Milk.create(w, h, Milk.textures(getContext()));
        else Milk.resize(pm, w, h);
    }

    @Override public void onDrawFrame(GL10 gl) {
        JukeboxService sv = svc;
        if (pm == 0 || sv == null || sv.visual.isEmpty()) {
            GLES30.glClearColor(0, 0, 0, 1);
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
            return;
        }
        long now = SystemClock.uptimeMillis();
        String v = sv.visual, song = sv.title + "\n" + sv.artist;
        if (!v.equals(listFor)) {
            list = Milk.presets(getContext(), v);
            listFor = v; songFor = song; skipSeen = sv.vizSkip;
            next(sv, listFor == null, now);
        } else if (sv.vizSkip != skipSeen || !song.equals(songFor) || now - since > HOLD_MS) {
            skipSeen = sv.vizSkip; songFor = song;
            next(sv, true, now);
        }
        if (sv.waveSeq != waveSeen && sv.playing()) {
            waveSeen = sv.waveSeq;
            System.arraycopy(sv.wave, 0, pcm, 0, pcm.length);
            Milk.pcm(pm, pcm, pcm.length);
        }
        if (++frames < 0) frames = 1000;
        if (showing != null && now - since > 5000 && frames < 120 && slow.size() < list.size() / 2) {
            slow.add(showing);
            next(sv, true, now);
        }
        if (Milk.render(pm)) bad = 0;
        else if (++bad < 20) next(sv, false, now);   // a preset this build can't run: try another
    }

    private void next(JukeboxService sv, boolean smooth, long now) {
        since = now; frames = 0; showing = null;
        if (list.isEmpty()) return;
        File f = list.get(rnd.nextInt(list.size()));
        for (int i = 0; i < 20 && slow.contains(f); i++) f = list.get(rnd.nextInt(list.size()));
        showing = f;
        sv.presetName = f.getName().replaceFirst("(?i)\\.milk$", "");
        Milk.load(pm, f.getPath(), smooth);
    }

    /** Free the native side on the GL thread before the view goes away. */
    void release() {
        CountDownLatch done = new CountDownLatch(1);
        queueEvent(() -> { if (pm != 0) { Milk.destroy(pm); pm = 0; } done.countDown(); });
        try { done.await(500, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
    }
}
