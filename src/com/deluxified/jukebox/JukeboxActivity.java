package com.deluxified.jukebox;

import java.io.File;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Presentation;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.content.res.ColorStateList;
import android.hardware.display.DisplayManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The phone side: a preview of the TV scene on the left, the controls on the right. With an HDMI /
 * presentation display attached the full scene goes there too. Music keeps playing in
 * JukeboxService when this screen is left; coming back reattaches.
 */
public class JukeboxActivity extends Activity implements DisplayManager.DisplayListener {
    JukeboxService svc;
    DisplayManager dm;
    AudioManager am;
    Presentation pres;
    TvView phoneView, tvView;
    Button playBtn, shuffleBtn, djBtn;
    TextView nextList;
    SeekBar vol;      // the media volume, which is also what goes out over HDMI
    String pending;   // playlist from the launcher alias, started once the service is bound
    String pendingVisual;     // "visual" intent extra, for adb: bars, milk, milk:<folder> or next
    MilkView phoneMilk, tvMilk;   // the full-screen visual goes on the TV when there is one, else on the phone
    FrameLayout phoneBox;
    String pendingSong;   // a song opened from another app: play it, with its folder as the queue
    boolean opening;      // still finding that song; don't offer the playlist picker meanwhile
    final Runnable onChange = this::refresh;

    final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName n, IBinder b) {
            svc = ((JukeboxService.Local) b).get();
            svc.listeners.add(onChange);
            phoneView.svc = svc;
            if (tvView != null) tvView.svc = svc;
            if (phoneMilk != null) phoneMilk.svc = svc;
            if (tvMilk != null) tvMilk.svc = svc;
            maybeStart();
            refresh();
        }
        @Override public void onServiceDisconnected(ComponentName n) { svc = null; }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        dm = getSystemService(DisplayManager.class);
        am = getSystemService(AudioManager.class);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);   // the hardware keys change the music even between songs
        pending = aliasPlaylist(getIntent());
        pendingVisual = getIntent().getStringExtra("visual");
        opened(getIntent());
        build();
        bindService(new Intent(this, JukeboxService.class), conn, BIND_AUTO_CREATE);
        // Android 13+ (the OnePlus) never grants READ_EXTERNAL_STORAGE and ColorOS blocks `pm grant`, so ask on
        // screen: all-files access (music + the hidden .art folder), the mic for the visualizer, notifications.
        if (Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager())
            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                android.net.Uri.parse("package:" + getPackageName())));
        String[] need = Build.VERSION.SDK_INT >= 33
            ? new String[]{"android.permission.RECORD_AUDIO", "android.permission.POST_NOTIFICATIONS"}
            : new String[]{"android.permission.READ_EXTERNAL_STORAGE", "android.permission.RECORD_AUDIO"};
        List<String> ask = new ArrayList<>();
        for (String p : need) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) ask.add(p);
        if (!ask.isEmpty()) requestPermissions(ask.toArray(new String[0]), 1);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        String p = aliasPlaylist(i);
        pendingVisual = i.getStringExtra("visual");
        if (p != null) pending = p;
        if (p != null || pendingVisual != null) maybeStart();
        opened(i);
    }

    /** "Open with Jukebox" from a file manager: find the file off the main thread (it may need copying), then play. */
    void opened(Intent i) {
        if (!Intent.ACTION_VIEW.equals(i.getAction()) || i.getData() == null) return;
        android.net.Uri u = i.getData();
        opening = true;
        new Thread(() -> {
            File f = Opened.file(this, u);
            runOnUiThread(() -> {
                opening = false;
                if (f == null) { android.widget.Toast.makeText(this, "Can't open that file", android.widget.Toast.LENGTH_LONG).show(); return; }
                if (Playlists.playlist(f.getName())) { pending = f.getPath(); pendingSong = null; }
                else { pending = f.getParent(); pendingSong = f.getPath(); }
                maybeStart();
            });
        }).start();
    }

    String aliasPlaylist(Intent i) {
        if (i.getStringExtra("playlist") != null) return i.getStringExtra("playlist");
        try {
            if (i.getComponent() != null) {
                ActivityInfo ai = getPackageManager().getActivityInfo(i.getComponent(), PackageManager.GET_META_DATA);
                if (ai.metaData != null) return resolve(ai.metaData.getString("playlist"));
            }
        } catch (PackageManager.NameNotFoundException ignored) {}
        return null;
    }

    /** An alias's playlist, or a same-named one elsewhere: the OnePlus calls it "Shawn - Good Stuff.m3u8". */
    static String resolve(String path) {
        if (path == null || path.startsWith(Playlists.ALL) || new File(path).exists()) return path;
        String want = new File(path).getName();
        for (String p : Playlists.find())
            if (p.endsWith(" " + want) || p.endsWith("/" + want)) return p;
        return path;
    }

    /** Start the alias's playlist unless it's already the one playing; with nothing at all, offer the picker. */
    void maybeStart() {
        if (svc == null) return;
        if (pendingVisual != null) {
            if (pendingVisual.equals("next")) svc.vizSkip++;
            else svc.setVisual(pendingVisual.equals("bars") ? "" : pendingVisual);
            pendingVisual = null;
        }
        if (pendingSong != null) {
            startForegroundService(new Intent(this, JukeboxService.class).setAction(JukeboxService.PLAY)
                .putExtra(JukeboxService.EXTRA_LIST, pending).putExtra(JukeboxService.EXTRA_SONG, pendingSong));
            pending = pendingSong = null;
        } else if (pending != null) {
            if (!pending.equals(svc.listPath) || svc.order.isEmpty()) play(pending);
            pending = null;
        } else if (svc.order.isEmpty() && !opening) pick();
    }

    void play(String list) {
        startForegroundService(new Intent(this, JukeboxService.class)
            .setAction(JukeboxService.PLAY).putExtra(JukeboxService.EXTRA_LIST, list));
    }

    /** Every song of the playlist that's on (All music when none is), A to Z, with a search box; tap one to play it. */
    void pickSong() {
        String list = svc != null && svc.listPath != null && !svc.order.isEmpty() ? svc.listPath : Playlists.ALL;
        List<File> songs = Playlists.read(list);
        List<String> labels = new ArrayList<>();
        List<Integer> sorted = new ArrayList<>();
        for (int i = 0; i < songs.size(); i++) {
            String[] g = Playlists.guess(songs.get(i));
            labels.add(g[1].isEmpty() ? g[0] : g[0] + " — " + g[1]);
            sorted.add(i);
        }
        Collections.sort(sorted, (a, b) -> labels.get(a).compareToIgnoreCase(labels.get(b)));
        List<Integer> shown = new ArrayList<>(sorted);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>());
        Runnable fill = () -> { adapter.clear(); for (int i : shown) adapter.add(labels.get(i)); };
        fill.run();

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(32, 8, 32, 0);
        EditText search = new EditText(this);
        search.setHint("Search " + songs.size() + " songs");
        search.setSingleLine(true);
        // landscape keyboards go full screen by default and hide the list being searched
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
            | android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN | android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        box.addView(search);
        ListView lv = new ListView(this);
        lv.setAdapter(adapter);
        lv.setFastScrollEnabled(true);
        box.addView(lv, new LinearLayout.LayoutParams(-1, -1));
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(Playlists.name(list))
            .setView(box)
            .setNegativeButton("Close", null)
            .create();
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence t, int a, int b, int c) {}
            public void onTextChanged(CharSequence t, int a, int b, int c) {}
            public void afterTextChanged(Editable e) {
                String q = e.toString().trim().toLowerCase();
                shown.clear();
                for (int i : sorted) if (q.isEmpty() || labels.get(i).toLowerCase().contains(q)) shown.add(i);
                fill.run();
            }
        });
        lv.setOnItemClickListener((parent, v, w, id) -> {
            startForegroundService(new Intent(this, JukeboxService.class).setAction(JukeboxService.PLAY)
                .putExtra(JukeboxService.EXTRA_LIST, list).putExtra(JukeboxService.EXTRA_SONG, songs.get(shown.get(w)).getPath()));
            d.dismiss();
        });
        d.show();
    }

    void send(String action) {
        startForegroundService(new Intent(this, JukeboxService.class).setAction(action));
    }

    void pick() {
        List<String> lists = Playlists.find();
        String[] names = new String[lists.size()];
        for (int i = 0; i < names.length; i++) names[i] = Playlists.name(lists.get(i));
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Play a playlist")
            .setItems(names, (d, w) -> play(lists.get(w)))
            .show();
    }

    /** Choose what the scene shows. The list stays open so each one can be tried, and Next visual
     *  moves on from a preset that isn't doing much. */
    void pickVisual() {
        if (svc == null) return;
        List<String> ids = new ArrayList<>(), names = new ArrayList<>();
        ids.add(""); names.add("Now playing (bars)");
        ids.add("flight"); names.add("🚀 Flight");
        ids.add("buggy"); names.add("🌙 Moon buggy");
        for (int g = 0; g < Games.IDS.length; g++) { ids.add(Games.IDS[g]); names.add(Games.NAMES[g]); }
        if (Milk.OK) {
            ids.add("match"); names.add("✨ Fits the song");
            ids.add("milk"); names.add("✨ Everything");
            for (String f : Milk.folders(this)) { ids.add("milk:" + f); names.add("✨ " + f); }
        }
        AlertDialog d = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Visuals")
            .setSingleChoiceItems(names.toArray(new String[0]), ids.indexOf(svc.visual), (x, w) -> svc.setVisual(ids.get(w)))
            .setNeutralButton("⏭ Next visual", null)
            .setPositiveButton("Done", null)
            .create();
        d.show();
        d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> svc.vizSkip++);
    }

    /** One MilkView under the scene: on the TV when it's attached, otherwise in the phone's preview. */
    void placeMilk() {
        phoneView.visuals = pres == null;
        if (!Milk.OK) return;
        if (pres != null && phoneMilk != null) {
            phoneMilk.release();
            phoneBox.removeView(phoneMilk);
            phoneMilk = null;
        } else if (pres == null && phoneMilk == null) {
            phoneMilk = new MilkView(this, 0, 0);
            phoneMilk.svc = svc;
            phoneBox.addView(phoneMilk, 0, new FrameLayout.LayoutParams(-1, -1));
        }
        showMilk();
    }

    void showMilk() {
        boolean on = svc != null && Milk.uses(svc.visual);
        if (phoneMilk != null) phoneMilk.setVisibility(on ? View.VISIBLE : View.GONE);
        if (tvMilk != null) tvMilk.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    // ---- layout ----

    void build() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundColor(Color.BLACK);
        phoneView = new TvView(this, false);
        phoneBox = new FrameLayout(this);
        phoneBox.addView(phoneView, new FrameLayout.LayoutParams(-1, -1));
        row.addView(phoneBox, new LinearLayout.LayoutParams(0, -1, 1));

        LinearLayout side = new LinearLayout(this);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setGravity(Gravity.CENTER);
        side.setPadding(16, 16, 24, 16);
        LinearLayout transport = new LinearLayout(this);
        transport.setGravity(Gravity.CENTER);
        transport.addView(button("⏮", 150, () -> send(JukeboxService.PREV)));
        playBtn = button("⏯", 150, () -> send(JukeboxService.TOGGLE));
        transport.addView(playBtn);
        transport.addView(button("⏭", 150, () -> send(JukeboxService.NEXT)));
        side.addView(transport);
        LinearLayout modes = new LinearLayout(this);
        modes.setGravity(Gravity.CENTER);
        shuffleBtn = button("🔀 Shuffle", 232, () -> { if (svc != null) svc.setShuffle(!svc.shuffle); });
        modes.addView(shuffleBtn);
        djBtn = button("🎙 DJ off", 232, () -> { if (svc != null) svc.setDj(!svc.dj); });
        modes.addView(djBtn);
        side.addView(modes);
        LinearLayout lists = new LinearLayout(this);
        lists.setGravity(Gravity.CENTER);
        lists.addView(button("📂 Playlists", 232, this::pick));
        lists.addView(button("🎵 Songs", 232, this::pickSong));
        side.addView(lists);
        nextList = new TextView(this);
        nextList.setTextColor(0xffb8b3c9);
        nextList.setTextSize(13);
        nextList.setPadding(12, 18, 12, 18);
        nextList.setMaxLines(6);
        nextList.setOnClickListener(v -> pickSong());
        side.addView(nextList, new LinearLayout.LayoutParams(480, -2));
        LinearLayout volRow = new LinearLayout(this);
        volRow.setGravity(Gravity.CENTER_VERTICAL);
        volRow.addView(button("−", 110, () -> nudgeVolume(-1)));
        vol = new SeekBar(this);
        vol.setMax(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        vol.setMinHeight(10);       // a thin track; the stock one filled the row
        vol.setMaxHeight(10);
        android.graphics.drawable.GradientDrawable knob = new android.graphics.drawable.GradientDrawable();
        knob.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        knob.setSize(44, 44);
        knob.setColor(Color.WHITE);  // tinted with the album's accent in refresh()
        vol.setThumb(knob);
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar b, int v, boolean user) { if (user) am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0); }
            @Override public void onStartTrackingTouch(SeekBar b) {}
            @Override public void onStopTrackingTouch(SeekBar b) {}
        });
        volRow.addView(vol, new LinearLayout.LayoutParams(0, -2, 1));
        volRow.addView(button("+", 110, () -> nudgeVolume(1)));
        side.addView(volRow, new LinearLayout.LayoutParams(480, -2));
        LinearLayout end = new LinearLayout(this);
        end.setGravity(Gravity.CENTER);
        end.addView(button("■ Stop", 140, () -> { send(JukeboxService.STOP); }));
        end.addView(button("✨ Visuals", 172, this::pickVisual));
        end.addView(button("✕ Exit", 140, this::exit));
        side.addView(end);
        row.addView(side, new LinearLayout.LayoutParams(-2, -1));
        setContentView(row);
        attachTv();
    }

    /** One step down (-1) or up (+1), without the system's volume panel over the scene. */
    void nudgeVolume(int d) {
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, d > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
        showVolume();
    }

    void showVolume() { if (vol != null) vol.setProgress(am.getStreamVolume(AudioManager.STREAM_MUSIC)); }

    // The phone's own volume keys: let them through, then move the slider to match.
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        boolean r = super.dispatchKeyEvent(e);
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_MUTE) vol.post(this::showVolume);
        return r;
    }

    /** Stop the music, take the scene off the TV and close the app (out of Recents too). */
    void exit() {
        send(JukeboxService.STOP);
        dropTv();
        finishAndRemoveTask();
    }

    Button button(String label, int w, Runnable r) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(18);
        b.setMaxLines(1);               // "🔀 Shuffle" wrapped to a second line and got cut off; shrink instead
        b.setAutoSizeTextTypeUniformWithConfiguration(10, 18, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        b.setPadding(6, 0, 6, 0);
        b.setTextColor(0xffeef0f4);
        b.setBackgroundColor(0xff222633);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, 130);
        lp.setMargins(8, 8, 8, 8);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    void dropTv() {
        if (tvMilk != null) { tvMilk.release(); tvMilk = null; }
        if (pres != null) { pres.dismiss(); pres = null; tvView = null; }
    }

    void attachTv() {
        dropTv();
        Display[] tv = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION);
        if (tv.length > 0) {
            pres = new Presentation(this, tv[0]) {
                @Override protected void onCreate(Bundle b) {
                    super.onCreate(b);
                    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    FrameLayout box = new FrameLayout(getContext());
                    if (Milk.OK) {
                        // drawn at 720p and stretched over the display: 4096x2160 of shader is far too much for a phone, and at
                        // 1080p the S10e managed 38 fps
                        tvMilk = new MilkView(getContext(), 1280, 720);
                        tvMilk.svc = svc;
                        box.addView(tvMilk, new FrameLayout.LayoutParams(-1, -1));
                    }
                    tvView = new TvView(getContext(), true);
                    tvView.svc = svc;
                    tvView.visuals = true;
                    box.addView(tvView, new FrameLayout.LayoutParams(-1, -1));
                    setContentView(box);
                }
            };
            pres.show();
        }
        placeMilk();
    }

    void refresh() {
        if (svc == null) return;
        playBtn.setText(svc.playing() ? "⏸" : "▶");
        shuffleBtn.setText(svc.shuffle ? "🔀 Shuffle" : "➡ In order");
        djBtn.setText(svc.dj ? "🎙 DJ on" : "🎙 DJ off");
        djBtn.setBackgroundColor(svc.dj ? 0xff5b3fa8 : 0xff222633);
        List<String> next = svc.upNext(5);
        StringBuilder sb = new StringBuilder(next.isEmpty() ? "" : "UP NEXT\n");
        for (String s : next) sb.append("• ").append(s).append('\n');
        nextList.setText(sb.toString().trim());
        ColorStateList tint = ColorStateList.valueOf(svc.accent);
        vol.setProgressTintList(tint);
        vol.setThumbTintList(tint);
        showVolume();
        showMilk();
        phoneView.invalidate();
        if (tvView != null) tvView.invalidate();
    }

    @Override protected void onResume() {
        super.onResume();
        dm.registerDisplayListener(this, null);
        if (pres == null) attachTv();
        showVolume();   // it may have changed while we were away
    }

    @Override protected void onPause() {
        super.onPause();
        dm.unregisterDisplayListener(this);
    }

    @Override protected void onDestroy() {
        if (svc != null) svc.listeners.remove(onChange);
        unbindService(conn);
        if (phoneMilk != null) phoneMilk.release();
        dropTv();
        super.onDestroy();
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus) return;
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.hide(WindowInsets.Type.systemBars());
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    public void onDisplayAdded(int id) { attachTv(); }
    public void onDisplayRemoved(int id) { attachTv(); }
    public void onDisplayChanged(int id) {}
}
