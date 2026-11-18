# Arrow Unwind

An Android arrow-escape puzzle. Every arrow is a winding line with an arrowhead.
Tap an arrow and it slides along its own body and off the board, but only if
nothing sits in the straight line ahead of its head. Clear the whole board to win.
There are no lives and no failing: a blocked arrow just bumps and slides back.

![Screenshots](docs/screenshots.png)

## Features
- **1000 campaign levels**, generated from fixed seeds so they're identical on every
  device. Boards grow from 3×3 to 12×18, arrows get longer and twistier,
  and the solution chains get deeper. Some boards come in shapes (heart, ring, diamond,
  cross, hourglass, arch, circle…).
- **Random puzzles**: endless boards in Small / Medium / Large / Huge.
- **Hints** (unlimited), restart, level select showing solved and ★ perfect (no bumps) levels.
- **Pinch to zoom (up to ~6× on big boards), drag with one finger to pan** (with momentum). When
  zoomed you can pull the board's edges into the screen for breathing room; a reset button
  appears while zoomed.
- **Calm sound effects** (toggle on the menu): soft plucks that climb a pentatonic scale as the
  board empties, a muted thud on a bump, a gentle chime for hints and a short arpeggio on a
  clear. All synthesized in code (`Sfx.kt`), no audio files.
  Arrows fire when you lift your finger, so a drag never triggers one by accident.
- Minimal monochrome look: white arrows on true black. Arrows trace in at level start, leave a
  trail and a spark as they escape, and the board ripples when cleared. The only colour is a
  brief red flash on the arrow that blocked you.
- Progress is saved on the device. Optional vibration.

Every level is **guaranteed solvable**: the generator adds arrows one at a time, and each
new arrow must have a clear escape line at the moment it's added, so removing them in
reverse order always works. `LevelGeneratorTest` checks all 1000 levels.

## Install
Grab `ArrowUnwind.apk` from the **latest** release (built by GitHub Actions on every push)
and open it on your phone. Allow "install unknown apps" for your browser if asked.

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
- `GameView.kt`: rendering, animations, zoom/pan, touch handling
- `MainActivity.kt`: menu (with a self-playing demo board), level select, random mode, win screen
- `IconView.kt`: the hand-drawn line icons
