package com.deluxified.jukebox;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.media.audiofx.Visualizer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Plays a playlist in the background and owns the audio session, so the visualizer is attached
 * to our own player (fully supported) rather than to the whole-system mix (deprecated, flaky).
 * The activity binds to it for state; the TV view reads bands[] every frame.
 */
public class JukeboxService extends Service {
    static final String PLAY = "com.deluxified.jukebox.PLAY", TOGGLE = "com.deluxified.jukebox.TOGGLE",
        NEXT = "com.deluxified.jukebox.NEXT", PREV = "com.deluxified.jukebox.PREV", STOP = "com.deluxified.jukebox.STOP";
    static final String EXTRA_LIST = "list", EXTRA_SONG = "song";
    static final int BANDS = 48;
    static final int DEFAULT_ACCENT = 0xff8b5cf6;

    public class Local extends Binder { JukeboxService get() { return JukeboxService.this; } }
    private final IBinder binder = new Local();
    final Handler ui = new Handler(Looper.getMainLooper());
    final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    MediaPlayer mp;
    Visualizer viz;
    MediaSession session;
    AudioManager am;
    AudioFocusRequest focus;

    final List<File> order = new ArrayList<>();
    int pos = -1;
    String listPath, listName = "";
    boolean shuffle = true, prepared, wantPlay, foreground;
    int failures;

    String title = "", artist = "", album = "";
    Bitmap art;
    int accent = DEFAULT_ACCENT;
    final float[] bands = new float[BANDS];   // 0..1, latest FFT frame
    volatile long lastFft;
    static final int WAVE = 1024;
    final byte[] wave = new byte[WAVE];       // latest waveform frame (unsigned, 128 = silence), for the full-screen visuals
    volatile int waveSeq;
    boolean vizOk;
    volatile String visual = "";              // "" = now playing with bars; full screen: "flight", "match", "milk", "milk:<folder>"
    volatile Pcm pcm;                         // the playing song decoded for the visuals, while one is on
    volatile int vizSkip;                     // bumped to ask for another preset
    volatile String presetName = "";

    // DJ mode: after each song a late-night announcer (rendered on clide) gives its year, artist, title and album
    boolean dj, djTalking;
    String year = "";

    @Override public IBinder onBind(Intent i) { return binder; }

    @Override public void onCreate() {
        super.onCreate();
        am = getSystemService(AudioManager.class);
        dj = getSharedPreferences("jukebox", MODE_PRIVATE).getBoolean("dj", false);
        visual = allowed(getSharedPreferences("jukebox", MODE_PRIVATE).getString("viz", ""));
        session = new MediaSession(this, "jukebox");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { step(1); }
            @Override public void onSkipToPrevious() { step(-1); }
            @Override public void onStop() { stopAll(); }
            @Override public void onSeekTo(long ms) { seek((int) ms); }
        });
        session.setActive(true);
        getSystemService(NotificationManager.class).createNotificationChannel(
            new NotificationChannel("play", "Now playing", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        notifyFg();   // a foreground-started service must go foreground promptly
        String a = i == null ? null : i.getAction();
        if (PLAY.equals(a)) load(i.getStringExtra(EXTRA_LIST), i.getStringExtra(EXTRA_SONG));
        else if (TOGGLE.equals(a)) toggle();
        else if (NEXT.equals(a)) step(1);
        else if (PREV.equals(a)) step(-1);
        else if (STOP.equals(a)) stopAll();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        releasePlayer();
        session.release();
        super.onDestroy();
    }

    // ---- the queue ----

    /** Load a playlist and play it, starting from song (a file path) when one was picked. */
    void load(String path, String song) {
        if (path == null) return;
        File want = song == null ? null : new File(song);
        if (want != null && path.equals(listPath) && order.contains(want)) { playAt(order.indexOf(want)); return; }
        listPath = path;
        listName = Playlists.name(path);
        order.clear();
        order.addAll(Playlists.read(path));
        if (shuffle) Collections.shuffle(order);
        pos = -1;
        failures = 0;
        if (order.isEmpty()) { title = "Nothing to play"; artist = listName; publish(); return; }
        int at = want == null ? -1 : order.indexOf(want);
        if (at > 0 && shuffle) { order.remove(at); order.add(0, want); at = 0; }
        playAt(Math.max(at, 0));
    }

    void setShuffle(boolean on) {
        if (on == shuffle || order.isEmpty()) { shuffle = on; publish(); return; }
        shuffle = on;
        File cur = pos >= 0 ? order.get(pos) : null;
        List<File> fresh = Playlists.read(listPath);
        if (on) Collections.shuffle(fresh);
        order.clear();
        order.addAll(fresh);
        pos = cur == null ? 0 : Math.max(0, order.indexOf(cur));
        if (on && cur != null) { order.remove(pos); order.add(0, cur); pos = 0; }   // keep playing what's on
        publish();
    }

    List<String> upNext(int n) {
        List<String> out = new ArrayList<>();
        for (int k = 1; k <= n && k < order.size(); k++) {
            String[] g = Playlists.guess(order.get((pos + k) % order.size()));
            out.add(g[1].isEmpty() ? g[0] : g[0] + " — " + g[1]);
        }
        return out;
    }

    void playAt(int i) {
        if (order.isEmpty()) return;
        pos = ((i % order.size()) + order.size()) % order.size();
        File f = order.get(pos);
        ensurePlayer();
        prepared = false;
        wantPlay = true;
        djTalking = false;
        year = "";
        try {
            mp.reset();
            mp.setDataSource(f.getPath());
            mp.prepareAsync();
        } catch (Exception e) { failed(); return; }
        wantPcm();
        loadMeta(f);
    }

    void step(int d) {
        if (d < 0 && djTalking) { playAt(pos); return; }   // back from the DJ = hear that song again
        if (d < 0 && prepared && mp.getCurrentPosition() > 3000) { mp.seekTo(0); publish(); return; }
        playAt(pos + d);
    }

    void failed() {
        if (++failures > Math.min(order.size(), 25)) { prepared = false; title = "Can't play this playlist"; artist = listName; publish(); return; }
        ui.postDelayed(() -> playAt(pos + 1), 200);
    }

    // ---- the player ----

    void ensurePlayer() {
        if (mp != null) return;
        mp = new MediaPlayer();
        mp.setAudioAttributes(attrs());
        mp.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
        mp.setOnPreparedListener(p -> {
            prepared = true;
            failures = 0;
            if (wantPlay && takeFocus()) p.start();
            startViz();
            publish();
        });
        mp.setOnCompletionListener(p -> { if (djTalking || !dj || !announce()) step(1); });
        mp.setOnErrorListener((p, what, extra) -> { failed(); return true; });
    }

    static AudioAttributes attrs() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }

    boolean takeFocus() {
        if (focus == null) focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs())
            .setOnAudioFocusChangeListener(c -> {
                if (c == AudioManager.AUDIOFOCUS_LOSS || c == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause();
            }).build();
        return am.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    boolean playing() { return mp != null && prepared && mp.isPlaying(); }
    int position() { return mp != null && prepared ? mp.getCurrentPosition() : 0; }
    int duration() { return mp != null && prepared ? mp.getDuration() : 0; }

    /** Jump within the song (not within the DJ's clip). */
    void seek(int ms) {
        if (mp == null || !prepared || djTalking) return;
        mp.seekTo(Math.max(0, Math.min(ms, duration())));
        publish();
    }

    void toggle() { if (playing()) pause(); else resume(); }

    void pause() {
        wantPlay = false;
        if (playing()) mp.pause();
        publish();
    }

    void resume() {
        wantPlay = true;
        if (mp != null && prepared) { if (takeFocus()) mp.start(); }
        else if (!order.isEmpty()) playAt(Math.max(pos, 0));
        publish();
    }

    void stopAll() {
        releasePlayer();
        order.clear();
        pos = -1;
        wantPcm();
        title = artist = album = "";
        art = null;
        accent = DEFAULT_ACCENT;
        publish();
        stopForeground(STOP_FOREGROUND_REMOVE);
        foreground = false;
        stopSelf();
    }

    void releasePlayer() {
        if (viz != null) { try { viz.release(); } catch (Exception ignored) {} viz = null; }
        if (mp != null) { mp.release(); mp = null; }
        prepared = false;
        if (focus != null) am.abandonAudioFocusRequest(focus);
    }

    // ---- the visualizer: FFT of our own session, folded into log-spaced bands ----

    void startViz() {
        if (viz != null || mp == null) return;
        try {
            viz = new Visualizer(mp.getAudioSessionId());
            viz.setEnabled(false);
            int[] range = Visualizer.getCaptureSizeRange();
            viz.setCaptureSize(Math.min(WAVE, range[1]));
            viz.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override public void onWaveFormDataCapture(Visualizer v, byte[] w, int rate) {
                    System.arraycopy(w, 0, wave, 0, Math.min(w.length, WAVE));
                    waveSeq++;
                }
                @Override public void onFftDataCapture(Visualizer v, byte[] fft, int rate) { fold(fft, rate); }
            }, Visualizer.getMaxCaptureRate(), true, true);
            viz.setEnabled(true);
            vizOk = true;
        } catch (Exception e) {
            viz = null;
            vizOk = false;   // no RECORD_AUDIO: the TV falls back to a gentle beat
        }
    }

    private final int[] edges = new int[BANDS + 1];
    private int edgesFor;

    private void fold(byte[] fft, int milliHz) {
        int n = fft.length / 2;
        float binHz = (milliHz / 1000f) / fft.length;
        if (binHz <= 0) return;
        // log-spaced bin edges from ~45 Hz to ~14 kHz, but never narrower than one bin, so the
        // bass bars each get their own bins instead of several sharing one (and moving as one)
        if (edgesFor != fft.length) {
            int kLo = Math.max(1, Math.round(45 / binHz)), kHi = Math.min(n - 1, Math.round(14000 / binHz));
            edges[0] = kLo;
            for (int b = 1; b <= BANDS; b++) {
                int want = (int) Math.round(kLo * Math.pow(kHi / (double) kLo, b / (double) BANDS));
                edges[b] = Math.min(n - 1, Math.max(edges[b - 1] + 1, want));
            }
            edgesFor = fft.length;
        }
        for (int b = 0; b < BANDS; b++) {
            int k0 = edges[b], k1 = edges[b + 1];
            double m = 0;
            for (int k = k0; k < k1 && k < n; k++) m = Math.max(m, Math.hypot(fft[2 * k], fft[2 * k + 1]));
            // treble carries less energy; tilt it up a little so the right side moves too
            double tilt = 1 + 0.9 * b / (double) BANDS;
            float v = (float) (Math.log10(1 + m * tilt) / Math.log10(1 + 100));
            bands[b] = Math.max(0f, Math.min(1f, v));
        }
        lastFft = SystemClock.uptimeMillis();
    }

    void setVisual(String v) {
        visual = allowed(v);
        getSharedPreferences("jukebox", MODE_PRIVATE).edit().putString("viz", visual).apply();
        wantPcm();
        publish();
    }

    private static String allowed(String v) { return v == null || (Milk.uses(v) && !Milk.OK) ? "" : v; }

    /** Decode the playing song for the visuals, when one is on and it isn't already being done. */
    void wantPcm() {
        Pcm p = pcm;
        String song = visual.isEmpty() || order.isEmpty() || pos < 0 ? null : order.get(pos).getPath();
        if (p != null && p.path.equals(song)) return;
        if (p != null) p.stop = true;
        pcm = song == null ? null : new Pcm(song);
    }

    // The player's position moves in steps, so the visuals read this clock, which runs beside it and is eased back when they part.
    private double clockMs;
    private long clockAt;

    synchronized double clock() {
        long now = SystemClock.uptimeMillis();
        int at; boolean on;
        try { at = position(); on = playing(); } catch (IllegalStateException e) { return clockMs; }
        if (on) clockMs += now - clockAt;
        clockAt = now;
        if (!on || Math.abs(clockMs - at) > 90) clockMs = at;
        else clockMs += (at - clockMs) * 0.02;
        return clockMs;
    }

    // ---- the DJ: /sdcard/Music/.dj/<art key>.ogg, with .dj/dj.tsv = key TAB year TAB artist TAB title TAB album ----

    void setDj(boolean on) {
        dj = on;
        getSharedPreferences("jukebox", MODE_PRIVATE).edit().putBoolean("dj", on).apply();
        publish();
    }

    /** Play the DJ's take on the song that just finished, through the same player so the bars dance to it. */
    boolean announce() {
        if (pos < 0 || pos >= order.size()) return false;
        String k = artKey(order.get(pos));
        File clip = k == null ? null : new File(Playlists.MUSIC, ".dj/" + k + ".ogg");
        if (clip == null || !clip.isFile()) return false;
        try {
            mp.reset();
            prepared = false;
            wantPlay = true;
            djTalking = true;
            mp.setDataSource(clip.getPath());
            mp.prepareAsync();
        } catch (Exception e) { djTalking = false; return false; }
        String[] m = djInfo(k);   // the checked answer, which can differ from the file's tags
        if (m != null) {
            year = m[0];
            if (!m[1].isEmpty()) artist = m[1];
            if (!m[2].isEmpty()) title = m[2];
            album = m[3];
        }
        publish();
        return true;
    }

    static java.util.Map<String, String[]> djInfo;
    static long djInfoAt;

    static synchronized String[] djInfo(String key) {
        long at = new File(Playlists.MUSIC, ".dj/dj.tsv").lastModified();   // clide tops it up as clips render
        if (djInfo == null || at != djInfoAt) {
            djInfoAt = at;
            djInfo = new java.util.HashMap<>();
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new java.io.FileInputStream(new File(Playlists.MUSIC, ".dj/dj.tsv")), java.nio.charset.StandardCharsets.UTF_8))) {
                for (String l; (l = r.readLine()) != null; ) {
                    String[] p = l.split("\t", -1);
                    if (p.length >= 5) djInfo.put(p[0], new String[]{p[1], p[2], p[3], p[4]});
                }
            } catch (Exception ignored) {}
        }
        return djInfo.get(key);
    }

    // ---- tags and album art ----

    void loadMeta(File f) {
        String[] g = Playlists.guess(f);
        title = g[0];
        artist = g[1];
        album = "";
        art = null;
        accent = DEFAULT_ACCENT;
        publish();
        final int at = pos;
        new Thread(() -> {
            String t = null, ar = null, al = null;
            Bitmap bm = null;
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(f.getPath());
                t = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                ar = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                al = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
                byte[] pic = r.getEmbeddedPicture();
                if (pic != null) bm = decode(pic);
            } catch (Exception ignored) {
            } finally { try { r.release(); } catch (Exception ignored) {} }
            if (bm == null) bm = folderArt(f.getParentFile());
            if (bm == null) bm = fetchedArt(f);
            String realAlbum = fetchedAlbum(f);
            if (realAlbum != null && (al == null || al.trim().isEmpty() || COMPILATION.matcher(al).find())) al = realAlbum;
            final String ft = t, far = ar, fal = al;
            final Bitmap fbm = bm;
            final int col = accentOf(fbm);
            ui.post(() -> {
                if (pos != at) return;
                if (ft != null && !ft.trim().isEmpty()) title = ft.trim();
                if (far != null && !far.trim().isEmpty()) artist = far.trim();
                tidy();
                if (fal != null) album = fal.trim();
                art = fbm;
                accent = col;
                publish();
            });
        }).start();
    }

    /** Compilation rips often tag "198 - Electric Light Orchestra - Evil Woman" by "Various Artists". */
    void tidy() {
        String t = title.replaceFirst("^\\d{1,3}\\s*[-.–_]+\\s*", "").trim();
        boolean anon = artist.isEmpty() || artist.toLowerCase().startsWith("various") || artist.equalsIgnoreCase("unknown artist")
            || artist.equalsIgnoreCase("<unknown>");
        int dash = t.indexOf(" - ");
        if (anon && dash > 0) { artist = t.substring(0, dash).trim(); t = t.substring(dash + 3).trim(); }
        title = t;
    }

    static Bitmap decode(byte[] pic) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(pic, 0, pic.length, o);
        o.inSampleSize = 1;
        while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > 900) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(pic, 0, pic.length, o);
    }

    static final java.util.regex.Pattern COMPILATION = java.util.regex.Pattern.compile(
        "top \\d+|greatest|best of|\\bhits\\b|collection|various|ultimate|compilation|mix\\b", java.util.regex.Pattern.CASE_INSENSITIVE);
    static java.util.Map<String, String> albums;

    /** The key clide's art lookup used: sha1 of the path under Music/. */
    static String artKey(File song) {
        String p = song.getPath();
        int i = p.indexOf("/Music/");
        if (i < 0) return null;
        try {
            byte[] d = java.security.MessageDigest.getInstance("SHA-1").digest(p.substring(i + 7).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder h = new StringBuilder();
            for (byte x : d) h.append(String.format("%02x", x));
            return h.toString();
        } catch (Exception e) { return null; }
    }

    /** The original album the lookup matched (.art/albums.tsv: key TAB album), for songs tagged with a compilation. */
    static synchronized String fetchedAlbum(File song) {
        if (albums == null) {
            albums = new java.util.HashMap<>();
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                    new java.io.FileInputStream(new File(Playlists.MUSIC, ".art/albums.tsv")), java.nio.charset.StandardCharsets.UTF_8))) {
                for (String l; (l = r.readLine()) != null; ) { int t = l.indexOf('\t'); if (t > 0) albums.put(l.substring(0, t), l.substring(t + 1)); }
            } catch (Exception ignored) {}
        }
        String k = artKey(song);
        return k == null ? null : albums.get(k);
    }

    /** Art looked up online by clide: /sdcard/Music/.art/<sha1 of the path under Music/>.jpg */
    static Bitmap fetchedArt(File song) {
        String h = artKey(song);
        if (h == null) return null;
        try {
            File f = new File(Playlists.MUSIC, ".art/" + h + ".jpg");
            if (!f.isFile()) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = f.length() > 600_000 ? 2 : 1;
            return BitmapFactory.decodeFile(f.getPath(), o);
        } catch (Exception e) { return null; }
    }

    static Bitmap folderArt(File dir) {
        if (dir == null) return null;
        for (String n : new String[]{"cover.jpg", "folder.jpg", "Cover.jpg", "Folder.jpg", "front.jpg", "cover.png", "AlbumArtLarge.jpg"}) {
            File f = new File(dir, n);
            if (f.isFile()) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inSampleSize = f.length() > 2_000_000 ? 4 : f.length() > 500_000 ? 2 : 1;
                Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
                if (b != null) return b;
            }
        }
        return null;
    }

    /** A bright, saturated version of the art's average colour. */
    static int accentOf(Bitmap b) {
        if (b == null) return DEFAULT_ACCENT;
        Bitmap s = Bitmap.createScaledBitmap(b, 24, 24, true);
        float[] best = null;
        double bestScore = -1;
        for (int y = 0; y < 24; y += 2) for (int x = 0; x < 24; x += 2) {
            float[] hsv = new float[3];
            Color.colorToHSV(s.getPixel(x, y), hsv);
            double score = hsv[1] * (0.3 + hsv[2]);   // favour colourful, not-too-dark pixels
            if (score > bestScore) { bestScore = score; best = hsv; }
        }
        if (best == null || best[1] < 0.15f) return DEFAULT_ACCENT;
        best[1] = Math.max(best[1], 0.55f);
        best[2] = Math.max(best[2], 0.85f);
        return Color.HSVToColor(best);
    }

    // ---- telling everyone ----

    void publish() {
        MediaMetadata.Builder m = new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, duration());
        if (art != null) m.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        session.setMetadata(m.build());
        session.setPlaybackState(new PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP
                | (djTalking ? 0 : PlaybackState.ACTION_SEEK_TO))
            .setState(playing() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, position(), 1f)
            .build());
        if (foreground || !order.isEmpty()) notifyFg();
        for (Runnable r : listeners) r.run();
    }

    private PendingIntent pi(String action, int code) {
        return PendingIntent.getService(this, code, new Intent(this, JukeboxService.class).setAction(action),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    void notifyFg() {
        if (order.isEmpty() && pos < 0 && title.isEmpty() && foreground) return;
        Intent open = new Intent(this, JukeboxActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Notification.Builder b = new Notification.Builder(this, "play")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title.isEmpty() ? "Jukebox" : title)
            .setContentText(artist)
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2))
            .addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_previous), "Previous", pi(PREV, 1)).build())
            .addAction(new Notification.Action.Builder(Icon.createWithResource(this,
                playing() ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play), playing() ? "Pause" : "Play", pi(TOGGLE, 2)).build())
            .addAction(new Notification.Action.Builder(Icon.createWithResource(this, android.R.drawable.ic_media_next), "Next", pi(NEXT, 3)).build());
        if (art != null) b.setLargeIcon(art);
        startForeground(1, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        foreground = true;
    }
}
