# Arrow Unwind

An Android arrow-escape puzzle. Every arrow is a winding line with an arrowhead.
Tap an arrow and it slides along its own body and off the board, but only if
nothing sits in the straight line ahead of its head. Clear the whole board to win.
There are no lives and no failing: a blocked arrow just bumps and slides back.

![Screenshots](docs/screenshots.png)

## Features
- **1000 campaign levels** that ramp up fast, generated from fixed seeds so they're
  identical on every device:
  - Tiny tutorial boards for levels 1–5, ~13×18 by level 10, ~26×36 by level 100 and
    ~43×56 by level 500.
  - The finale is a 56×78 board with ~880 arrows.
  - Sizes swell towards every tenth level, and every 25th level is a big showcase shape
    (star, heart, hexagon, frame, windows, beads, arrow, wave…).
  - Boards are generated off the UI thread, and the next level is prepared in advance.
- **Random puzzles**: endless boards in Small (9×13) up to Giant (44×62), often in shapes.
- **Look:** white lines on true black, with rounded bends and sleek chevron heads.
  The only colour is a brief red glow on the arrow that blocked you.
- **Motion:**
  - Arrows draw themselves on in a wave from the centre.
  - Escapes pull back slightly, then streak off with a light trail and fade past the
    edge, leaving a small ring.
  - Bumps squash the head and spring back, and the blocker wobbles.
  - The board breathes and ripples when cleared, and the next level's dots glide
    out of the previous board.
  - The win card rises over a blurred board.
- **Hints and preview:** the hint is a travelling light that runs along the arrow and
  out along its escape path. Press and hold any arrow to preview its path and see
  what blocks it.
- **Zoom:** pinch (up to 14× on the biggest boards), double-tap empty space, or drag with one finger. Springs,
  rubber-banding and momentum give it a physical feel, and a reset button appears while
  zoomed. Arrows fire when you lift your finger and highlight the moment you touch them.
- **Sound:** a live synthesizer (`audio/`) with soft mallet notes, a wooden "tok" for
  bumps, glass chimes and a gentle room reverb.
  - Each level has its own key and chord progression, so clearing a board plays a
    little piece, ending in a resolving cadence.
  - Sounds are placed left or right where they happen.
  - Optional ambience pad, off by default. It stays silent if you're already playing music.
  - Previews are in [`docs/audio`](docs/audio).
- **Satisfaction:**
  - Arrows unblocked by an escape glint, and quick runs build a "flow" (notes walk up
    the chord, trails lengthen).
  - The last arrow leaves in slow motion with a held note.
  - Long arrows roll out with a soft haptic texture, and emptied areas of the board
    pulse once.
  - Free arrows breathe faintly after a quiet spell.
  - Edge pointers show off-screen arrows when only a few remain, and the fit button
    frames what's left.
  - Clears finish with a ripple, spiral, wave or shape-outline trace, each with its own
    musical flourish.
  - Perfect clears earn a golden star, and solved levels show their shape's silhouette
    in the grid.
- **More sound:** five melody instruments (kalimba, marimba, music box, bell, felt
  piano), with chord colours that deepen through the campaign.
- **Settings:** effects and ambience volume, vibration (with haptics composed from the
  vibrator's primitives on Android 12+), and **Reduce motion**. The system "remove
  animations" setting is honoured too.
- **Smoothness:**
  - The board is drawn in chunks (merged paths and batched dots), and only chunks on
    screen are drawn.
  - While zooming a big board, a pre-rendered texture is used.
  - Unblocked arrows are tracked incrementally, and the draw loop doesn't allocate.
  - A frame-time readout is available: long-press the Settings title.
- Progress is saved on the device.

Every level is **guaranteed solvable**: the generator adds arrows one at a time, and each
new arrow must have a clear escape line at the moment it's added, so removing them in
reverse order always works. `LevelGeneratorTest` checks all 1000 levels.

## Install & updates
Every push to the default branch builds a release tagged `build-N` (N = commit count, which
is also the app's version code), with an `ArrowUnwind-1.N.apk` and a "What's new" list.
Download the APK on your phone and open it (allow "install unknown apps" if asked).

After that, **Settings → Check for updates** finds newer builds, downloads them and
installs over the game, keeping your progress. The game also checks quietly every few
hours, and the menu's Settings button says when an update is ready. This reads GitHub
Releases without signing in, so it needs the repository to be public.

Progress inside a level is saved on every move. Leaving a level, going home, or Android
closing the app all pick up exactly where you were.

## Build
Requires JDK 17+ and the Android SDK (platform 35).

```
./gradlew testDebugUnitTest      # level generator + UI playthrough tests
./gradlew assembleRelease        # app/build/outputs/apk/release/app-release.apk
```

`app/arrowgame-sideload.keystore` is a deliberately public signing key (password
`android`) so local and CI builds can be installed over each other. Use your own
private key before publishing to an app store.

## Code map
- `game/Model.kt`: arrows, levels, board rules (`Board.blocker`, greedy solver)
- `game/LevelGenerator.kt`: solvable-by-construction generator and board shapes
- `game/LevelCatalog.kt`: difficulty curve for the 1000 levels and random sizes
- `GameView.kt`: rendering, animations, touch handling
- `render/ArrowShape.kt`: rounded, arc-length-parameterised arrow geometry
- `render/Camera.kt`: zoom/pan physics (springs, rubber-band, fling)
- `render/BoardLayer.kt`: chunked, culled board rendering and the zoom texture
- `audio/Synth.kt`, `audio/Music.kt`, `audio/AudioEngine.kt`: synthesizer, music system, AudioTrack output
- `Sfx.kt`, `Haptics.kt`: game events to sound and vibration
- `ui/Widgets.kt`: slider, toggle, rolling status line, level tiles
- `MainActivity.kt`: menu (with a self-playing demo board), level select, random mode, win screen
- `IconView.kt`: the hand-drawn line icons
