# Jukebox

An Android music player built to drive a TV. It plays `.m3u`/`.m3u8` playlists from `/sdcard/Music` and draws a
now-playing scene: album art, title, artist, a progress bar and a live 48-band spectrum. With an HDMI display
attached, the scene goes full screen on the TV and the phone becomes the remote. Optional **DJ mode** has a
late-night announcer back-announce each song after it ends, radio style.

<img src="docs/screenshots/icons.png" width="200" alt="Launcher icons: Jukebox and Good Stuff TV">

<p>
  <img src="docs/screenshots/now-playing.png" width="420" alt="Now playing: art, title, artist, spectrum bars, controls, volume and up next">
  <img src="docs/screenshots/playlists.png" width="420" alt="Play a playlist: All music, Front Porch, Road Trip">
</p>

*Screenshots are from an emulator with generated demo songs.*

## Features

- **Playlists.** Every `.m3u`/`.m3u8` under `/sdcard/Music` (up to a few folders deep), plus "All music". Missing
  entries are skipped.
- **Open with Jukebox.** It registers for audio files and `.m3u`/`.m3u8`, so a file manager can open songs in it
  and it can be set as the default player ("Always"). An opened song plays with the rest of its folder queued
  A to Z; a song that only exists inside another app (an attachment, say) is copied to the cache and plays alone.
- **A launcher icon per playlist.** An `<activity-alias>` with `<meta-data android:name="playlist">` starts that
  playlist directly. "Good Stuff TV" is one.
- **The scene** (`TvView`): drawn on a 1920x1080 canvas. The accent colour comes from the album art, the bars come
  from a real FFT of the playing audio with falling peak caps, and up next is listed.
- **TV output.** On an HDMI / presentation display, the scene fills the TV with a 3% overscan margin and the
  wide-mode stretch for phones that only send 4096x2160. The phone shows the scene small with the controls
  beside it.
- **Full-screen visuals.** ✨ Visuals swaps the scene for one of these, with the song in a line along the bottom
  ("Now playing (bars)" stays the default). With a TV attached the visual is on the TV and the phone keeps the
  scene and controls.
  - **🚀 Flight**: the song as a landscape, Zaxxon style. Each ridge is the sound wave at one moment and the next
    few seconds lie ahead, on ground that rises with the loudness. Low hits are pylons in the path of a ship,
    which swerves round each as it lands; high hits are sparks it shoots.
  - **🌙 Moon buggy**: 15 seconds of the song from the side. The ground is its loudness (flat when quiet, a plateau
    when loud), the wave runs underneath, and a buggy hops the rocks (low hits) and shoots the sparks (high hits).
  - **Arcade games that play themselves in time** (`Game` and its subclasses): 🧱 Breakout (every hit takes a
    brick), 🛸 Defender (mountains are the loudness, a lander for every high hit, the whole song on the scanner),
    🟡 Pac-Man, 🏓 Pong (the ball meets a paddle on every low hit), 🌀 Tempest (hits climb
    the tube to the rim), 💥 Missile Command (a burst for every hit over a skyline of the spectrum), ☄️ Asteroids
    (a rock for every hit, shot as it sounds) and 🍄 Mario (he stomps a walker on every low hit and bumps a block
    on every high one). Pac-Man is a maze: he reaches the next corner, and its pellet, on every hit.
  - **✨ Fits the song**: MilkDrop presets drawn by [projectM](https://github.com/projectM-visualizer/projectm),
    from a list of ones that answer the beat and leave most of the screen dark, calm ones for the quiet parts
    of a song and wild ones for the loud parts, changing when the song does.
  - **✨ Everything**, or one folder (Fractal, Hypnotic, Supernova…): any MilkDrop preset, a new one with each song
    and every 45 seconds. Next visual moves on now; presets the phone can't draw at 24 fps are skipped.

  The visuals work from the song's real samples: it is decoded a second time, ahead of the player (`Pcm`).
- **Controls.** Prev, Play/Pause, Next, Shuffle, DJ, Playlists, a song picker with search, Visuals, Stop, and Exit
  (stops the music and closes the app). Notification, lock screen and headset controls come from a `MediaSession`.
- **Tap zones.** On the phone, tap the left third of the scene for the previous song, the middle to play or pause,
  the right third for the next; a glyph flashes where you tapped. The progress bar keeps its own touch: tap or drag
  it to seek.
- **Volume.** A thin slider with − / + step buttons for the media volume, which is also the HDMI volume. It tracks the
  phone's own volume keys, which always control the music while Jukebox is open.
- **Keeps playing.** Music lives in a foreground service, so it carries on when you leave the app or turn the
  screen off.
- **Album art**, in this order: embedded in the file, then `cover.jpg`/`folder.jpg` in the album folder, then
  `/sdcard/Music/.art/<sha1 of the path>.jpg` (art looked up elsewhere and copied over).
- **DJ mode.** After each song, it plays that song's clip, `/sdcard/Music/.dj/<key>.ogg`, when one exists.
  The clip gives the year, artist, title and album; the year comes from `.dj/dj.tsv` and replaces the progress
  bar while the DJ talks.

## Build

No Gradle: `build.sh` runs aapt2 → javac → d8 → zipalign → apksigner.

```bash
./build.sh                          # → deluxified-jukebox.apk
adb install -r deluxified-jukebox.apk
```

It expects the Android SDK at `~/Android/Sdk` with build-tools 36.0.0 and platform android-35, and signs with
the standard debug keystore. Min SDK 29.

The visuals' native library (`libs/arm64-v8a/libjukeviz.so`) and presets (`assets/milk.zip`) are checked in, so
the build above needs nothing more. To rebuild them: `native/build.sh` (NDK, cmake, ninja; it clones and builds
projectM) and `native/presets.sh`. On other CPUs the library is absent and the Visuals list has only the bars.

### More visuals

The APK carries 240 presets from the
[Cream of the Crop](https://github.com/projectM-visualizer/presets-cream-of-the-crop) pack. To use all 9,795,
or your own, put them on the phone and Jukebox uses that folder instead:

```
/sdcard/Music/.milk/presets/<Folder>/…​.milk     each folder is an entry in the Visuals list
/sdcard/Music/.milk/textures/                   the MilkDrop texture pack
/sdcard/Music/.milk/match.tsv                   the presets "Fits the song" uses, calm to wild (tools/match.tsv)
```

`tools/` is how that list was made: `score.cpp` and `score-all.py` draw every preset offscreen against a test
beat and then silence (`scores.tsv`), and `pick.py` keeps the ones that react, don't strobe and stay mostly dark.

From adb: `am start -n com.deluxified.jukebox/.JukeboxActivity --es visual milk` (or `flight`, `buggy`, `breakout`, `defender`, `pacman`, `pong`, `tempest`, `missiles`, `asteroids`, `mario`, `match`, `milk:Fractal`, `bars`, `next`),
and `--es playlist /sdcard/Music/Some.m3u8` starts a playlist.

## Setup on the device

```bash
adb push Music/. /sdcard/Music/            # Artist/Album/NN Title.mp3 + playlists (*.m3u8)
```

On first launch it asks for all-files access (to read the music and the hidden `.art` folder) and the
microphone. Android requires the microphone permission for the visualizer; nothing is recorded. Without it,
the bars fall back to a gentle beat.

## Code

A guided tour: [docs/walkthrough.md](docs/walkthrough.md).

| file | lines | what |
|---|---|---|
| `JukeboxActivity.java` | ~450 | the phone screen: scene preview, controls, pickers, TV attach |
| `JukeboxService.java` | ~545 | the player, queue, shuffle, visualizer, DJ, tags and art, MediaSession |
| `TvView.java` | ~370 | draws the now-playing scene (phone and TV), or the caption over a visual |
| `MilkView.java` | ~110 | the GL surface for a full-screen visual: feeds it the audio, changes presets |
| `Milk.java` | ~110 | the native calls and the preset folders |
| `Pcm.java`, `Shape.java`, `Analysis.java` | ~360 | the song decoded for the visuals: wave, loudness, hits, parts |
| `Flight.java`, `Buggy.java` | ~400 | the two visuals that draw the song itself |
| `Game.java` + `Breakout`, `Defender`, `PacMan`, `Pong`, `Tempest`, `Missiles`, `Asteroids`, `Plumber` | ~800 | the arcade visuals; `Games.java` lists them |
| `native/milk.cpp` | ~70 | JNI glue to projectM |
| `Playlists.java` | ~85 | finds and reads playlists, guesses tags from file names |

## License

MIT. See [LICENSE](LICENSE).

`libs/arm64-v8a/libjukeviz.so` contains [projectM](https://github.com/projectM-visualizer/projectm), which is
LGPL 2.1 ([native/projectM-LICENSE.txt](native/projectM-LICENSE.txt)); `native/build.sh` names the exact
revision and rebuilds the library from source, so you can relink it against a changed projectM. The presets in
`assets/milk.zip` are by their MilkDrop authors, collected in the Cream of the Crop pack, which treats them as
public domain.
