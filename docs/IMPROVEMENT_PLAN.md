# Arrow Unwind: 10× polish plan

> **Status: implemented.** All phases below are in the app. The decisions were: ambience
> off by default, long-press preview included, double-tap zoom included. Automated checks
> cover gameplay, gestures, transitions and audio quality; frame rate, haptics and the
> real pinch gesture still need a check on a physical phone.

Goal: make the game feel far more beautiful, fluid and calming **without changing its
identity**. It stays white lines on true black, thin and minimal, with one colour (the
red bump flash). Every item below either removes a rough edge or adds motion and sound
that the player *feels* more than notices.

The plan has three tracks and is ordered so each phase ships on its own.

| Track | Today | Target |
|---|---|---|
| Smoothness | Redraws everything each frame; allocates per frame; hard-clamped camera | Zero-allocation frames, cached static layer, spring physics, 120 Hz-ready |
| Beauty & motion | Sharp polyline corners, linear-feeling slides, sine shake | Rounded flowing curves, anticipation/squash/settle, light-based hints, continuous transitions |
| Sound | 5 pre-rendered clips, pitch-shifted with `SoundPool` | Live synth with reverb, true-pitch mallet voices, chord-aware melody, stereo placement, optional ambience |

---

## 1. Smoothness foundation (do first, everything else builds on it)

**Where it stands:** `GameView.onDraw` rebuilds every arrow `Path` each frame, creates a
`HashMap` and `ArrayList` per frame, draws every dot one at a time, and times
animations with `SystemClock.uptimeMillis()`.

1. **Zero allocations per frame.** Replace the per-frame `offsets` map and `done` list
   with preallocated `FloatArray`/`BooleanArray` indexed by arrow. Store animations in
   flat arrays instead of `HashMap<Int, Anim>`. *Result: no GC pauses mid-animation.*
2. **Cached static layer.** Draw dots and every *idle* arrow once into a `Picture`
   (or `RenderNode` on API 29+). Re-record it only when an arrow starts moving or leaves.
   Each frame then draws one cached layer plus the few moving arrows. A `Picture`
   stays vector-sharp at any zoom, unlike a bitmap cache.
3. **Prebuilt paths.** Build each arrow's rounded `Path` and `PathMeasure` once per
   level (world space). Sliding arrows sample them with `getSegment()` instead of
   rebuilding.
4. **Frame-accurate time.** Drive all animation from the Choreographer frame time
   (`postFrameCallback`) rather than wall-clock reads, so motion stays evenly spaced
   when a frame is late.
5. **High refresh rate.** Request the display's peak rate while animating
   (`View.setRequestedFrameRate` on API 35, `Surface`/window preferred rate on 30+), and
   let it fall back to idle when nothing moves. Stop invalidating entirely when idle,
   as today, so battery cost is unchanged at rest.
6. **Spring-based camera.**
   - Replace hard pan clamping with *rubber-banding*: dragging past the allowed area
     resists more the further you go, then springs back on release.
   - Pinching past max zoom stretches slightly and springs back.
   - Fling uses a proper decay curve (as `OverScroller` does) and bounces softly off the limits.
   - The reset-zoom button animates with a critically damped spring instead of a fixed
     280 ms ease.
   - **Double-tap on empty space** zooms in 2× around that point, and double-tap again zooms back out.
     Arrows are never affected, since taps on arrows are excluded.
7. **Instant press feedback.** Arrows fire on finger-up (needed for panning), so show
   a *pressed* state on finger-down: the touched arrow brightens and its stroke grows
   ~8% within 60 ms. The tap then feels instant even though the action waits for release.
8. **Measure it.** Add a debug-only frame-time overlay (99th-percentile frame time,
   dropped frames) and a release-build check on a real phone: 0 dropped frames while
   clearing a 12×18 board at 120 Hz.

**Done when:** no allocations in `onDraw` (Android Studio allocation tracker),
steady 120 fps on a 120 Hz phone, and pixel-identical screenshots versus today at rest.

---

## 2. Beauty & motion

### 2.1 Line quality
- **Rounded corners.** Bends become smooth arcs (radius ≈ 0.32 cell) instead of
  sharp joins. Sliding arrows flow around the curves because they sample the same
  arc-length-parameterised path (from 1.3). This is the single biggest visual upgrade.
- **Refined arrowhead.** A slightly concave back (a sleek chevron instead of a flat
  triangle), with the tip exactly on the line's centre so it reads crisply at 1× and 6×.
- **Optical stroke width.** Keep the stroke width constant *on screen* across zoom
  levels (thin and elegant when zoomed in, never chunky). This answers the 6×
  screenshots, where lines get heavy.

### 2.2 Arrow motion (physical but calm)
- **Exit:**
  - A 40 ms anticipation pull-back of about 0.08 cell.
  - Then acceleration, with a speed-dependent trail that stretches and thins like
    light streaks.
  - The arrow fades out over ~2 cells after crossing the board edge instead of flying off-screen.
  - The edge spark becomes a tiny ring that expands and fades where it crossed.
- **Bump:**
  - The slide eases in. At impact the arrowhead *squashes* ~15% along its
    direction and recovers with a small overshoot, settled by a spring.
  - The blocking arrow takes a damped *impulse wobble* (spring) instead of a sine
    shake, and its red flash fades with a soft red halo rather than a hard recolour.
  - Haptics fire **at the moment of impact**, not at tap time.
- **Level intro:**
  - Each arrow *draws itself on* along its curve (PathMeasure-based trim), in a wave
    spreading from the centre.
  - Heads pop in with a gentle spring. The board's dots fade in first, from the centre outward.
- **Board cleared:**
  - The existing dot ripple, plus a single slow "breath" of the whole board (scale
    1.00 → 1.012 → 1.00).
  - The win card rises over a **blurred board** (`RenderEffect` blur on API 31+,
    dimmed fallback below).

### 2.3 Hints that teach
- Replace the glow-stack with a **travelling light**: a soft bright pulse that runs
  tail → head along the arrow, then continues as a faint dotted guide along its escape
  line to the edge. It shows *which* arrow and *why* it can go.
- Optional long-press on any arrow: preview its escape line, with the first blocker
  outlined.

### 2.4 Continuity between screens
- **Level tile → board.** The tapped tile expands and morphs into the board frame,
  then the arrows draw on.
- **Next level.** The board's dots glide from the old grid positions to the new
  grid's (positions interpolated), so levels flow into each other instead of cutting.
- **Menu demo.** The menu's background board fades out and zooms into the first
  level when you press Play.
- **Micro-interactions:**
  - Buttons press to 97% scale with a spring.
  - Counters ("31 arrows left") roll digit by digit.
  - Level tiles stagger in when the grid opens.
  - A newly solved tile fills with a radial wipe when you return to the grid.

### 2.5 Haptics composed with motion
On API 30+, use `VibrationEffect.Composition` primitives:
- **Escape:** `LOW_TICK`.
- **Impact:** `THUD`, timed to the visual hit.
- **Board clear:** a soft rising `TICK` pattern.
- **Fallback below API 30:** today's `performHapticFeedback` calls.

### 2.6 Respect the player
- **Reduce motion.** Honour the system animator scale and "Remove animations"
  (`ValueAnimator.areAnimatorsEnabled()`). Also add an in-app **Reduce motion**
  toggle that keeps fades but drops the springs, trails and sparks.

---

## 3. Sound: 10× richer, still calm

**Where it stands:** `Sfx.kt` renders five mono clips at startup. `SoundPool` replays
them, and each note is made by changing playback *rate*. That also changes the note's
length and timbre, and caps the musical range.

### 3.1 A real (small) audio engine
- A Kotlin mixer on `AudioTrack` with low-latency, float PCM settings:
  - It runs at the device's native rate (`AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE`)
    with a buffer of two bursts.
  - Up to 16 voices synthesize live, so every sound can vary slightly and be scheduled
    to the exact frame of its visual event.
- **Master bus:** gentle low-pass → **algorithmic reverb** (Freeverb-style, short, soft,
  with a dark room tone) → soft-knee limiter, so many fast escapes never clip or get harsh.
  The reverb alone turns "beeps" into "a calm room".
- **Idle power saving:** after ~2 s of silence the stream fades and pauses, so there's
  no battery cost at rest.
- **Fallback:** if low-latency output is unavailable, pre-render every note at *true pitch*
  with three round-robin variants each and keep `SoundPool`. This is also a good
  first step to ship before the live engine.

### 3.2 Better instruments
- **Escape note:** a soft mallet / glass-kalimba voice.
  - Partials: a fundamental plus a few *inharmonic* overtones, like a real kalimba tine.
  - Attack: a 3 ms felt-mallet noise transient.
  - Brightness scales with the arrow's length (long arrows are rounder and lower).
  - A tiny detuned double gives warmth.
- **Bump:** a muted wooden "tok", with a low body and filtered-noise knock.
  - Pitch is tied to how far the arrow slid.
  - The blocker answers with a very quiet sympathetic note.
- **Hint:** two airy glass notes that follow the travelling light (2.3).
- **UI:** soft felt clicks with slight random variation, and a barely audible filtered
  "air" sound on screen transitions.

### 3.3 Music that emerges from play
- Each level gets a **key and a slow chord progression** (e.g. Imaj7 → vi7 → IVmaj7 → Vsus),
  chosen from the level seed so it's always the same for that level.
- Escapes pick notes from the *current chord*. Arrow direction and screen position
  choose the register (upward and right arrows sit higher). The chord advances every
  few escapes, so quick clearing naturally plays arpeggios and slow play feels
  meditative.
- **Stereo placement:** pan each sound by where it happens on screen (an escape on the
  left edge sounds from the left).
- **Board cleared:** a cadence that resolves the level's progression to its home chord,
  with a long reverb tail. A **perfect** clear adds one high sparkle note.

### 3.4 Optional ambience
- **Optional "Ambience" toggle** (off by default): a very quiet evolving pad in the
  level's key, slow filter movement and soft noise texture. It crossfades between
  levels and ducks under effects.
- It automatically stays silent when the player already has music playing
  (`AudioManager.isMusicActive`), and pauses in `onPause`.
- Sound effects never take audio focus, so the player's own music keeps playing.

### 3.5 Controls
- Replace the on/off button with **Effects** and **Ambience** volume sliders on a small
  settings sheet (still minimal: two thin lines with white dots).

### 3.6 Audio quality checks (automated)
- Offline-render each voice and a 30-second simulated play session in unit tests:
  - no clipping, DC offset or clicks
  - loudness within a target window
  - every escape note belongs to the level's scale
- Export WAV previews and spectrogram PNGs to `docs/audio/` on each build, so they can
  be listened to before installing.

---

## 4. Phases

| Phase | Contents | Visible result |
|---|---|---|
| **1. Foundation** | 1.1–1.5, 1.7, 1.8 | Same look, noticeably smoother; instant press feedback |
| **2. Camera feel** | 1.6 (springs, rubber-band, double-tap zoom), 2.1 optical stroke | Zoom/pan feels native and fluid |
| **3. Curves & motion** | 2.1 rounded corners and head, 2.2, 2.5 haptics | The biggest beauty jump |
| **4. Sound engine** | 3.1, 3.2, true-pitch fallback | Rich, reverberant, calm sound |
| **5. Music** | 3.3, 3.4, 3.5 | Clearing a board plays a little piece |
| **6. Continuity & care** | 2.3, 2.4, 2.6, 3.6 | Seamless screens, teaching hints, reduce-motion |

Each phase keeps all existing tests green and adds screenshot checks for its
visuals. Feel, frame rate, haptics and audio still need a run on a real phone
before each phase is merged.

## 5. Guardrails (to keep it clean)
- **Visual style:** no new colours, no textures, no gradients on arrows. Black, white
  and the single red stay.
- **Motion:** stays under ~400 ms per event except the clear celebration, and never
  delays a tap's result.
- **Volume:** keep the average under today's levels; nothing sharp above ~4 kHz.
- **Power:** zero work at rest, both drawing and audio.
- **Settings:** every new effect has an off switch (Reduce motion, Effects volume, Ambience).

## 6. Decisions needed
1. Ambience: off by default (proposed), or on at a very low level?
2. Long-press escape preview (2.3): include, or keep the board free of extra gestures?
3. Double-tap to zoom on empty space (1.6): include?
