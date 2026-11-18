# Arrow Unwind: the next 10× in satisfaction

> **Status:** implemented, except the parts left out on request: the mini-map (C1), the
> unwind replay and gallery (D1, D5, F4), the daily board and Zen mode (E).
> - "Frame remaining" (C3/C4) lives on the fit button rather than a two-finger gesture.
> - Perfect clears got a *golden* star, the one other colour besides the bump red.
> - The frame-time readout is toggled by long-pressing the Settings title.

The core stays exactly as it is: tap an arrow, it leaves if its path is clear, clear the
board. No lives, no timers, no currencies. Everything here makes that loop *feel*
better: smoother, more rewarding to watch, easier to navigate on huge boards. Same
look: white on black, one red, thin lines.

Ordered by impact. Efficiency comes first, because a stutter undoes every other bit of polish.

---

## A. Butter-smooth on huge boards (fixes the zoom lag)

**Why big boards lag today.** On a ~880-arrow board, every pinch frame:
1. Redraws every arrow and dot at the new scale, including the ones off screen.
2. Every ~120 ms, rebuilds the cached static layer on the UI thread, which causes periodic hitches.

| # | Change | Effect |
|---|---|---|
| A1 | **Chunked board.** Split the board into chunks of ~8×8 cells. Each chunk has its own cached render layer, recorded once and re-recorded only when an arrow in it changes. | Removing an arrow touches 1–4 chunks instead of all 880 arrows. |
| A2 | **Viewport culling.** Draw only chunks that intersect the screen. | At 4× zoom only ~1/16 of the board is drawn. |
| A3 | **Snapshot while pinching.** On pinch start, show a GPU texture snapshot of the board, rendered at ~2× the current zoom, and transform it. On release, re-record crisp vector chunks and crossfade over 120 ms. | Pinch costs one textured quad per frame, whatever the board size. |
| A4 | **Dots in one call.** Replace ~4,000 `drawCircle` calls with a single `drawPoints` (round caps), cached per chunk. | Big cut in draw calls. |
| A5 | **Merged chunk paths.** Combine idle arrow bodies in a chunk into one `Path`, and their heads into another. | ~880 draw calls become ~2 per visible chunk. |
| A6 | **Incremental "free arrows".** Keep a reverse index of which arrows' escape lines cross each cell. When an arrow leaves, re-check only arrows whose lines crossed its cells. | Hints, previews and the effects in B become O(1)-ish instead of a full scan. |
| A7 | **Live-draw budget.** Cap per-frame live work. The intro on huge boards reveals chunk by chunk, not arrow by arrow, and sparks are pooled with a hard limit. | No frame spikes on giant boards. |
| A8 | **Debug frame overlay.** Hidden: long-press the Settings title. Shows frame time p50/p95 and dropped frames, so lag reports become numbers. | Measurable. |

**Done when:** on a mid-range phone, pinching and panning the 56×78 finale holds 60 fps
(120 where available), and tapping and escaping never drop a frame.

---

## B. Every tap feels great

1. **Cascade shimmer.** When an escape frees other arrows, those arrows glint once: a
   soft light sweeps along them 80 ms later. You *see* what you just unlocked, which is the
   core "unwinding" pleasure made visible. Uses A6.
2. **Flow.** Quick successive escapes (under 0.8 s apart) build a gentle *flow*:
   - Each note climbs a scale step.
   - Trails get slightly longer.
   - Haptics get a touch crisper.
   Flow fades when you pause. No score and no pressure: it simply sounds and feels like
   playing a run.
3. **The last arrow.** When one arrow is left:
   - The camera eases to frame it.
   - Tapping it plays its exit at half speed with a longer trail.
   - The final note rings out before the clear ripple.
   It's a small "final blow" moment.
4. **Length-aware feedback.**
   - Long arrows rumble with a soft rolling haptic tick as they slide out, and get a deeper note.
   - Short ones are a crisp tap.
5. **Settling dust.** When a chunk of the board empties completely, its dots do a tiny
   one-time fade-pulse, a quiet "that area's done" signal.
6. **Idle breath (optional).** After ~6 s of no input, free arrows breathe very
   faintly, once, then stop. It's a gentle nudge, not a hint. Off with Reduce motion.

## C. Navigating huge boards

1. **Mini-map.** When zoomed in on big boards, a small translucent overview sits in a
   corner. It shows remaining arrows as dots and the current viewport as an outline.
   Drag on it to fly anywhere.
2. **Off-screen pointers.** When ≤ 12 arrows remain, small chevrons at the screen
   edges point toward arrows you can't see, with free ones brighter. No more hunting for
   the last few.
3. **Frame remaining.** Double-tap with two fingers, or tap the fit button while zoomed,
   to frame all remaining arrows. On a nearly-cleared giant board this zooms right to them.
4. **Smart reset.** The reset button frames the *remaining* arrows rather than the whole
   board once most are gone.

## D. Rewarding clears

1. **Unwind replay.** Behind the win card, the board you just cleared rewinds: every
   arrow flies back in, then out again in your exact order, at 6–10× speed, as a
   3-second time-lapse. It's the single most satisfying thing to watch, and it stays in
   the same visual language.
2. **Clear variations.** Rotate between a few finishes:
   - The current radial ripple.
   - A spiral sweep.
   - A wave from the last arrow's direction.
   - Dots briefly tracing the board's shape outline.
   Showcase (every 25th) levels always get the outline trace.
3. **Perfect clears.** A thin star stroke draws itself on the win card, with a high glass
   note on top of the cadence you liked.
4. **Level select with silhouettes.** Solved tiles show a tiny silhouette of that
   level's shape (heart, star, windows…), so the grid becomes a collection. Milestone
   tiles are slightly larger.
5. **Gallery.** The menu gets a "Gallery" of cleared showcase shapes, drawn as
   thin-line portraits of each board. Tap one to watch its unwind replay.

## E. Calm ways to play (still the same rules)

1. **Daily board.** One shared random board per day, in a size that grows through the
   week, with a quiet streak count. No penalties for missing a day.
2. **Zen mode.** Endless random boards that flow straight into each other (dots glide,
   new arrows draw on) with no win cards. Good with ambience on.

## F. Sound: build on what works

The win cadence stays.

1. **Flow melody** (B2): runs walk up the current chord. Pausing lets the chord resolve.
2. **Cascade glints** (B1): each newly freed arrow adds a very soft, high glass note, slightly delayed.
3. **Last arrow** (B3): the final escape note is held longer and the reverb tail opens up.
4. **Replay** (D1): the time-lapse plays your clear as a fast, quiet music-box arpeggio.
5. **Progression over the campaign:** chord colours deepen as levels rise (add9s and maj7s
   early, suspended and lydian shades late). Showcase levels get their own key.
6. **Clear variations** (D2) each get a matching flourish (ripple, spiral, wave).

---

## Phases

| Phase | Contents | You'll notice |
|---|---|---|
| 1 | A1–A8 | Zoom/pan on giant boards is smooth; nothing stutters |
| 2 | B1–B4, F1–F3 | Every tap feels more rewarding; runs make music |
| 3 | C1–C4 | Big boards are easy to get around; no hunting for the last arrows |
| 4 | D1–D3, F4, F6 | Clears are a little show: replay, varied finishes |
| 5 | D4–D5, B5–B6, F5 | The level grid and gallery become a collection |
| 6 | E1–E2 | Daily board and Zen mode |

Each phase keeps the current tests green and adds new ones:
- frame-budget checks on the 56×78 finale
- screenshot checks for each new effect
- audio quality checks for each new sound

## Guardrails
- The rules never change, and nothing can be failed or lost.
- **Visuals:** no new colours; white on black plus the one red.
- **Respect Reduce motion:** every new animation has a calm fallback, and the replay,
  idle breath and camera moves are skippable.
- **Speed:**
  - Effects never delay the result of a tap.
  - The win card can be dismissed instantly.
- **Efficiency:** zero work at rest, as now, for both drawing and audio.

## Decisions for you
1. Mini-map: always on when zoomed (proposed), or only on boards above a size?
2. Unwind replay: automatic behind the win card (proposed), or a "Replay" button?
3. Daily board and Zen mode: include both (proposed), or keep the menu as it is?
