# Jukebox: code walkthrough

Four Java files and no libraries: plain `android.*` APIs, built without Gradle. The design in one line: **the
service owns the music, and the views only read it.** `JukeboxService` plays, keeps the queue, and runs the FFT.
`JukeboxActivity` and `TvView` read its fields and redraw when it calls them back. Search for the method names
given; line numbers drift.

**Reading order:** `AndroidManifest.xml` → `JukeboxActivity` (`onCreate`, `aliasPlaylist`, `maybeStart`) →
`JukeboxService` (`onStartCommand`, `load`, `playAt`, `loadMeta`, `startViz`/`fold`, `announce`, `publish`) →
`TvView` (`onDraw`, `scene`, `bars`) → `Playlists`.

---

## 1. Icons that start a playlist

`AndroidManifest.xml` has the real `.JukeboxActivity` (landscape, single task) and `<activity-alias>` entries
like **Good Stuff TV**, each with:

```xml
<meta-data android:name="playlist" android:value="/sdcard/Music/Good Stuff.m3u8" />
```

`aliasPlaylist(intent)` reads that (or a `playlist` extra), and `resolve()` copes with a playlist that was
renamed with a prefix on another phone ("Someone - Good Stuff.m3u8").

## 2. The activity: `onCreate` → bind → `maybeStart`

1. `build()` lays out the screen in code: a `TvView(tv=false)` preview on the left, the button grid and up next
   on the right.
2. `bindService(JukeboxService)`. When it connects, the activity adds `onChange` to `svc.listeners` and calls
   `refresh()`.
3. It asks for all-files access (`ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`) and `RECORD_AUDIO`. Android
   requires the mic permission for `Visualizer`, even on our own audio session.
4. `maybeStart()` plays the alias's playlist unless it's already the one playing. With nothing playing and no
   alias, it opens the playlist picker (`pick()`).

Starting playback is an intent, not a method call:

```java
startForegroundService(new Intent(this, JukeboxService.class)
    .setAction(JukeboxService.PLAY).putExtra(JukeboxService.EXTRA_LIST, list));
```

`PLAY / TOGGLE / NEXT / PREV / STOP` are the only commands. The buttons, the notification and the
`MediaSession` all send the same ones.

**Volume and exit:** the volume row is a `SeekBar` on `STREAM_MUSIC` plus − / + buttons (`nudgeVolume`, no system
panel over the scene). `setVolumeControlStream` points the phone's keys at music, and `dispatchKeyEvent` moves the
slider to match. **Exit** (`exit()`) sends `STOP`, dismisses the TV `Presentation` and calls `finishAndRemoveTask()`.

**TV:** `attachTv()` finds a `DISPLAY_CATEGORY_PRESENTATION` display and shows a `Presentation` holding a second
`TvView(tv=true)` wired to the same service. The activity is a `DisplayListener`, so plugging in HDMI attaches
it on the spot.

## 3. The service: queue and player

- **`load(path, song)`** reads the playlist (`Playlists.read`) into `order`, shuffles if shuffle is on, and
  starts at `song` when one was picked.
- **`playAt(i)`** → `ensurePlayer()` (one `MediaPlayer`, reused) → `setDataSource` → `prepareAsync`. Audio focus
  is taken in `takeFocus()`.
- **Completion:** `if (djTalking || !dj || !announce()) step(1);`. With DJ on, a finished song first plays its
  announcer clip (section 5), and that clip's own completion moves on.
- **`upNext(n)`** feeds both the "Up next" list and the scene.

## 4. Tags and art: `loadMeta(f)`

It publishes a guess from the file name right away (`Playlists.guess`: "07 Artist - Title.mp3"). Then, off the
main thread, it reads the real tags with `MediaMetadataRetriever` and looks for art in order:

1. the picture embedded in the file
2. `cover.jpg`, `folder.jpg`, … in the song's folder (`folderArt`)
3. `/sdcard/Music/.art/<sha1 of the path under Music/>.jpg` (`fetchedArt`), for art looked up elsewhere and
   copied to the phone

`tidy()` fixes compilation rips tagged "Various Artists", and `fetchedAlbum` swaps in the original album from
`.art/albums.tsv`. `accentOf(bitmap)` turns the art's average colour into a bright accent, which tints the
whole scene.

## 5. The spectrum: `startViz()` and `fold()`

The service attaches `android.media.audiofx.Visualizer` to **its own player's audio session**. That's reliable,
where the whole-system mix is deprecated and flaky. Each FFT capture goes to `fold()`:

- bin edges are log-spaced from ~45 Hz to ~14 kHz across `BANDS = 48`, but never narrower than one bin, so the
  bass bars don't move as one
- each band takes its strongest bin, tilted up a little toward the treble so the right side moves too
- `log10(1 + m) / log10(101)` maps it to 0..1 in `bands[]`

`TvView` reads `bands[]` every frame. Without the mic permission `vizOk` is false and the scene draws a gentle
fake beat instead.

## 6. The DJ: `announce()`

With DJ on, when a song ends the service plays `/sdcard/Music/.dj/<artKey>.ogg`, a short back-announce for that
song, **through the same player**, so the bars dance to the voice too. `djInfo` reads `.dj/dj.tsv` (key, year,
artist, title, album) for the checked answer, and while `djTalking`, the scene shows the year where the progress
bar was. The clips are made elsewhere and copied over; the app only plays them.

## 7. Telling everyone: `publish()`

One method pushes state everywhere:

- `MediaSession` metadata (title, artist, album, art, duration) and playback state (lock screen, headset, car)
- the foreground notification (`notifyFg`)
- every listener in `listeners`: the activity's `refresh()` and the views

## 8. The scene: `TvView`

- Everything is drawn on a **1920x1080 virtual canvas**, then scaled to fit.
- **TV mode** keeps a 3% overscan margin and stretches horizontally by `width / (16:9 width)`, for phones that
  only output 4096x2160 (the TV squeezes it back).
- `onDraw` → `scene()` draws the art card (with a fallback record, `record()`), the playlist · position · shuffle
  line, title, artist and album with `fit()` ellipsizing, `progress()` (or `dj()` while the DJ talks), up next,
  and `bars()`: 48 bars with falling peak caps and a faint reflection.
- **Redraw loop:** `postInvalidateOnAnimation()` while playing or while the bars are still falling, and once
  every 400 ms when idle.
- **Touch** (phone only, `onTouchEvent`): a touch that starts on the progress bar scrubs and seeks on release.
  Anywhere else, a tap (not a drag) is a zone (`zone()`): left third `PREV`, middle `TOGGLE`, right third `NEXT`, sent
  as the same intents the buttons use. A glyph fades over the zone for `FLASH_MS`. The bar's own area never skips,
  even while the DJ talks and it can't seek.

## 9. Full-screen visuals: `Milk`, `MilkView`, `native/milk.cpp`

- The service's `visual` is `""` (the scene above), `"milk"` (every preset) or `"milk:<folder>"`. The ✨ Visuals
  list (`pickVisual()`) sets it; `vizSkip++` asks for another preset.
- `MilkView` is a `GLSurfaceView` placed **under** `TvView` (`placeMilk()`, `attachTv()`): on the TV when one is
  attached, otherwise in the phone's preview. `TvView` then draws only `caption()`, and the visual shows through.
  On the TV it is drawn at 1280x720 (`setFixedSize`) and the compositor stretches it.
- Each frame (`onDrawFrame`): pick a new preset when the song changed, after `HOLD_MS`, or on a skip; hand
  projectM the service's latest `wave[]` (the `Visualizer` waveform, 8-bit mono) when `waveSeq` moved; render.
  A preset that fails to load, or draws fewer than 120 frames in its first 5 seconds, is replaced.
- `Pcm` decodes the playing song again with `MediaCodec`, many times faster than it plays (`JukeboxService.wantPcm()`
  starts it while a visual is on). `Shape` turns the samples into what the visuals draw: the wave's outline, a
  loudness and spectrum row every 2048 samples, and the low and high hits. `Analysis` rates the whole song and
  cuts it into parts. `JukeboxService.clock()` is the smooth playback time they all read.
- `Flight` and `Buggy` are drawn by `TvView` itself (no native code), with `drawVertices` ribbons: stroked
  anti-aliased lines cost 80 ms a frame on a 4K display.
- "Fits the song" (`match`): `MilkView.pick()` takes a preset from `match.tsv` near the current part's intensity.
- `Milk` holds the JNI calls and finds the presets: `/sdcard/Music/.milk` when it exists, otherwise
  `assets/milk.zip` unpacked into the app's files on first use (`root()`).
- `native/milk.cpp` is the whole native side: create, resize, load, pcm, render, destroy, each a few lines over
  projectM's C API.

## 10. Playlists: `Playlists`

`find()` walks `/sdcard/Music` a few levels deep for `.m3u`/`.m3u8` files, with "All music" first. `read()`
resolves each line relative to the playlist and skips files that don't exist. `guess()` pulls {title, artist}
out of a file name, so a song with no tags still shows something sensible.

## Where to start changing things

| want to | look at |
|---|---|
| a launcher icon for another playlist | add an `<activity-alias>` + icon |
| the look of the scene | `TvView.scene()`, `bars()` |
| how long a visual stays, how it's chosen | `MilkView.HOLD_MS`, `next()` |
| the presets in the APK | `native/presets.sh`, then bump `Milk.BUNDLE` |
| more or fewer bars, a different frequency range | `JukeboxService.BANDS`, `fold()` |
| where art comes from | `loadMeta()`, `folderArt()`, `fetchedArt()` |
| the button grid | `JukeboxActivity.build()` |
