package com.theprobyte.arrowgame

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.theprobyte.arrowgame.game.LevelCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiPlaythroughTest {

    private val shotDir: File? = System.getProperty("arrowgame.shots")?.let { File(it).apply { mkdirs() } }
    private var scratch: Bitmap? = null

    private var act: MainActivity? = null

    /** Advances the main looper; first lets any background level generation finish. */
    private fun idle(ms: Long) {
        val deadline = System.currentTimeMillis() + 20_000
        while (act?.isLoadingForTest == true && System.currentTimeMillis() < deadline) {
            Thread.sleep(2)
            shadowOf(Looper.getMainLooper()).idle()
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    /** Draws the screen (which drives time-based animations) and optionally saves it. */
    private fun frame(root: View, name: String? = null) {
        if (name == null || shotDir == null) {
            // Full-size target: views outside the canvas clip are skipped and would never animate.
            val s = scratch?.takeIf { it.width == root.width && it.height == root.height }
                ?: Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { scratch = it }
            root.draw(Canvas(s)); return
        }
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        FileOutputStream(File(shotDir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Advances time in small steps, drawing each step like the display would. */
    private fun play(root: View, ms: Long) {
        var left = ms
        while (left > 0) { val s = minOf(50L, left); idle(s); frame(root); left -= s }
    }

    private fun <T : View> find(v: View, cls: Class<T>): T? {
        if (cls.isInstance(v)) return cls.cast(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), cls)?.let { return it }
        return null
    }

    private fun findText(v: View, prefix: String): TextView? {
        if (v is TextView && v.text.toString().startsWith(prefix)) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findText(v.getChildAt(i), prefix)?.let { return it }
        return null
    }

    private fun findIcon(v: View, kind: IconView.Kind): IconView? {
        if (v is IconView && v.contentDescription == kind.name.lowercase()) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) findIcon(v.getChildAt(i), kind)?.let { return it }
        return null
    }

    private fun event(action: Int, x: Float, y: Float, down: Long): MotionEvent =
        MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)

    private fun tap(view: View, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        view.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, x, y, t))
        view.dispatchTouchEvent(event(MotionEvent.ACTION_UP, x, y, t))
    }

    private fun drag(view: View, x: Float, y: Float, dx: Float, dy: Float) {
        val t = SystemClock.uptimeMillis()
        view.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, x, y, t))
        for (i in 1..6) {
            idle(16)
            view.dispatchTouchEvent(event(MotionEvent.ACTION_MOVE, x + dx * i / 6, y + dy * i / 6, t))
        }
        view.dispatchTouchEvent(event(MotionEvent.ACTION_UP, x + dx, y + dy, t))
    }

    /** Plays the current level to the end; taps one blocked arrow first to exercise bumping. */
    private fun solve(root: View, game: GameView, shotPrefix: String?) {
        val board = game.boardForTest!!
        val blocked = board.level.arrows.indices.firstOrNull { board.alive[it] && !board.canExit(it) }
        if (blocked != null) {
            val (x, y) = game.cellCenterForTest(board.level.arrows[blocked].head)
            tap(game, x, y)
            play(root, 110)
            if (shotPrefix != null) frame(root, "$shotPrefix-bump")
        }
        var taps = 0
        while (board.remaining > 0) {
            val free = board.freeArrows()
            assertTrue("stuck with ${board.remaining} arrows left", free.isNotEmpty())
            val a = free.first()
            val (x, y) = game.cellCenterForTest(board.level.arrows[a].head)
            tap(game, x, y)
            assertTrue("tap at head did not remove arrow", !board.alive[a])
            if (shotPrefix != null && ++taps == 4) {
                play(root, 110); frame(root, "$shotPrefix-sliding")
            }
            if (taps > 500) error("too many taps")
        }
        play(root, 3000) // exit animations, ripple, then the win card
    }

    @Test
    fun menuLevelsAndPlaythrough() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get().also { act = it }
        val root = activity.window.decorView
        play(root, 2600) // let the background demo play a little
        frame(root, "01-menu")

        findText(root, "LEVELS")!!.performClick()
        play(root, 400)
        frame(root, "02-levels")

        @Suppress("DEPRECATION") activity.onBackPressed()
        play(root, 300)
        findText(root, "PLAY")!!.performClick()
        play(root, 140)
        frame(root, "03-level1-intro")
        play(root, 900)
        frame(root, "03-level1")
        var game = find(root, GameView::class.java)!!
        solve(root, game, "04-level1")
        frame(root, "05-win")
        assertNotNull("win card missing", findText(root, "Cleared"))
        assertNotNull(findText(root, "1 bump"))

        findText(root, "NEXT LEVEL")!!.performClick()
        play(root, 1000)
        assertNotNull(findText(root, "LEVEL 2"))
        assertEquals('1', Progress(activity).state(1))

        // Hint glow.
        findIcon(root, IconView.Kind.HINT)!!.performClick()
        play(root, 300)
        frame(root, "06-level2-hint")

        // A late, big level.
        activity.startLevel(750)
        play(root, 1600)
        frame(root, "07-level750")
        game = find(root, GameView::class.java)!!
        solve(root, game, "08-level750")
        assertNotNull(findText(root, "Cleared"))

        activity.startLevel(49)
        play(root, 1200)
        frame(root, "09-level49")

        activity.startRandom(LevelCatalog.RandomSize.HUGE)
        play(root, 1600)
        frame(root, "10-random-huge")
        game = find(root, GameView::class.java)!!
        solve(root, game, null)
        assertNotNull(findText(root, "NEW PUZZLE"))
    }

    @Test
    fun zoomPanAndTapsMapCorrectly() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get().also { act = it }
        val root = activity.window.decorView
        activity.startLevel(900)
        play(root, 1600)
        val game = find(root, GameView::class.java)!!
        val board = game.boardForTest!!
        val fit = findIcon(root, IconView.Kind.FIT)!!
        assertEquals(View.GONE, fit.visibility)

        // Robolectric stubs out ScaleGestureDetector, so drive the same zoom path the pinch uses.
        // Zoom around a free arrow so it stays under the "finger".
        val target = board.freeArrows().first()
        val (fx, fy) = game.cellCenterForTest(board.level.arrows[target].head)
        game.zoomForTest(2.5f, fx, fy)
        play(root, 100)
        assertTrue("pinch did not zoom: ${game.zoomForTest}", game.zoomForTest > 1.5f)
        assertEquals(View.VISIBLE, fit.visibility)
        frame(root, "11-zoomed")

        // A one-finger drag pans and never fires an arrow, even if it starts on one.
        val free = target
        val before = game.cellCenterForTest(board.level.arrows[free].head)
        val (hx, hy) = before
        val dx = if (hx < game.width / 2f) 120f else -120f
        val dy = if (hy < game.height / 2f) 90f else -90f
        drag(game, hx, hy, dx, dy)
        play(root, 600)
        assertTrue("drag fired an arrow", board.alive[free])
        assertNotEquals("drag did not pan", before, game.cellCenterForTest(board.level.arrows[free].head))
        frame(root, "12-panned")

        // While zoomed and panned, a tap still hits the right arrow.
        val visibleFree = board.freeArrows().first { a ->
            val (x, y) = game.cellCenterForTest(board.level.arrows[a].head)
            x in 10f..(game.width - 10f) && y in 10f..(game.height - 10f)
        }
        val (vx, vy) = game.cellCenterForTest(board.level.arrows[visibleFree].head)
        val others = board.level.arrows.indices.count { board.alive[it] }
        tap(game, vx, vy)
        assertFalse("zoomed tap missed", board.alive[visibleFree])
        assertEquals(others - 1, board.level.arrows.indices.count { board.alive[it] })

        // Zoom goes deep on big boards.
        assertTrue("max zoom too shallow: ${game.maxZoomForTest}", game.maxZoomForTest >= 4f)
        game.zoomForTest(100f, game.width / 2f, game.height / 2f)
        assertEquals(game.maxZoomForTest, game.zoomForTest, 0.001f)
        game.zoomForTest(2.5f / game.zoomForTest * game.zoomForTest, game.width / 2f, game.height / 2f)

        // When zoomed you can pull the board's corner well into the screen (breathing room).
        repeat(4) { drag(game, game.width * 0.2f, game.height * 0.3f, game.width * 0.6f, game.height * 0.5f) }
        play(root, 800)
        val (cx0, cy0) = game.cellCenterForTest(0)
        assertTrue("no space left of board: $cx0", cx0 > game.width * 0.25f)
        assertTrue("no space above board: $cy0", cy0 > game.height * 0.25f)
        frame(root, "13-edge-space")

        // Reset button returns to the whole board.
        fit.performClick()
        play(root, 800)
        assertEquals(1f, game.zoomForTest, 0.001f)
        assertEquals(View.GONE, fit.visibility)
    }

    @Test
    fun longPressPreviewDoubleTapZoomAndRubberBand() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get().also { act = it }
        val root = activity.window.decorView
        activity.startLevel(300)
        play(root, 1600)
        val game = find(root, GameView::class.java)!!
        val board = game.boardForTest!!

        // Long-press on a blocked arrow previews its path and does not fire it.
        val blocked = board.level.arrows.indices.first { board.alive[it] && !board.canExit(it) }
        val (bx, by) = game.cellCenterForTest(board.level.arrows[blocked].head)
        val t = SystemClock.uptimeMillis()
        game.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN, bx, by, t))
        play(root, 520)
        frame(root, "14-long-press-preview")
        game.dispatchTouchEvent(event(MotionEvent.ACTION_UP, bx, by, t))
        play(root, 400)
        assertTrue(board.alive[blocked])
        assertNotNull("a long press must not count as a bump", findText(root, "LEVEL 300"))

        // Rubber band: at the whole-board view a drag stretches, then springs back.
        val before = game.cellCenterForTest(0)
        drag(game, game.width * 0.5f, game.height * 0.5f, game.width * 0.3f, 0f)
        play(root, 900)
        val after = game.cellCenterForTest(0)
        assertEquals(before.first, after.first, 1.5f)

        // Double-tap empty space (the corner padding) zooms in, again zooms out.
        tap(game, 4f, 4f); idle(80); tap(game, 4f, 4f)
        play(root, 900)
        assertTrue("double-tap did not zoom: ${game.zoomForTest}", game.zoomForTest > 2f)
        tap(game, 4f, 4f); idle(80); tap(game, 4f, 4f)
        play(root, 900)
        assertEquals(1f, game.zoomForTest, 0.01f)
    }

    @Test
    fun settingsSheetAndLevelTransition() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get().also { act = it }
        val root = activity.window.decorView
        play(root, 600)
        findText(root, "SETTINGS")!!.performClick()
        play(root, 500)
        frame(root, "15-settings")
        assertNotNull(findText(root, "Ambience"))
        assertNotNull(findText(root, "Reduce motion"))
        findText(root, "DONE")!!.performClick()
        play(root, 400)

        findText(root, "PLAY")!!.performClick()
        play(root, 1200)
        val game = find(root, GameView::class.java)!!
        solve(root, game, null)
        findText(root, "NEXT LEVEL")!!.performClick()
        play(root, 220)
        frame(root, "16-next-level-morph")
        play(root, 1200)
        assertNotNull(findText(root, "LEVEL 2"))
    }

    @Test
    fun bigBoardsRenderAndStayPlayableAtDeepZoom() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get().also { act = it }
        val root = activity.window.decorView
        for (n in listOf(10, 25, 100, 1000)) {
            activity.startLevel(n)
            play(root, 1800)
            frame(root, "20-level$n")
        }
        val game = find(root, GameView::class.java)!!
        val board = game.boardForTest!!
        assertTrue("level 1000 should be huge: ${board.level.w}x${board.level.h}", board.level.w >= 45)
        assertTrue("deep zoom available: ${game.maxZoomForTest}", game.maxZoomForTest >= 10f)
        // Zoom all the way in on a free arrow and tap it there.
        val target = board.freeArrows().first()
        val (fx, fy) = game.cellCenterForTest(board.level.arrows[target].head)
        game.zoomForTest(100f, fx, fy)
        play(root, 300)
        frame(root, "21-level1000-deep-zoom")
        val (x, y) = game.cellCenterForTest(board.level.arrows[target].head)
        tap(game, x, y)
        assertFalse("tap at deep zoom missed", board.alive[target])
        play(root, 600)

        activity.startRandom(LevelCatalog.RandomSize.GIANT)
        play(root, 1800)
        frame(root, "22-random-giant")
        assertTrue(find(root, GameView::class.java)!!.boardForTest!!.level.w >= 40)
    }

    private fun tapArrow(game: GameView, a: Int) {
        val b = game.boardForTest!!
        val (x, y) = game.cellCenterForTest(b.level.arrows[a].head)
        tap(game, x, y)
    }

    @Test
    fun satisfactionEffects() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get().also { act = it }
        val root = activity.window.decorView

        // Cascade shimmer + flow trails on a mid-size board.
        activity.startLevel(40)
        play(root, 1600)
        var game = find(root, GameView::class.java)!!
        var board = game.boardForTest!!
        var guard = 0
        while (board.freedCount == 0 && board.remaining > 5 && guard++ < 200) {
            tapArrow(game, board.freeArrows().first())
            play(root, 30)
        }
        play(root, 160)
        frame(root, "30-cascade-shimmer")
        repeat(4) { tapArrow(game, board.freeArrows().first()); idle(90) }
        play(root, 120)
        frame(root, "31-flow-trails")

        // The last arrow leaves in slow motion; the clear finish follows.
        while (board.remaining > 1) { tapArrow(game, board.freeArrows().first()); idle(16) }
        play(root, 1200)
        tapArrow(game, board.freeArrows().first())
        play(root, 220)
        frame(root, "32-last-arrow")
        play(root, 900)
        frame(root, "33-clear-finish")
        play(root, 1500)

        // Off-screen pointers when only a few remain on a zoomed big board.
        activity.startLevel(100)
        play(root, 1800)
        game = find(root, GameView::class.java)!!
        board = game.boardForTest!!
        while (board.remaining > 8) { tapArrow(game, board.freeArrows().first()); idle(10) }
        play(root, 1500)
        val (cx0, cy0) = game.cellCenterForTest(0)
        game.zoomForTest(5f, cx0, cy0)
        play(root, 300)
        frame(root, "34-offscreen-pointers")

        // Culling: deep in a huge board only a few chunks are drawn.
        activity.startLevel(1000)
        play(root, 2000)
        game = find(root, GameView::class.java)!!
        game.zoomForTest(6f, game.width / 2f, game.height / 2f)
        play(root, 200)
        assertTrue(
            "culling: ${game.visibleChunksForTest}/${game.totalChunksForTest} chunks drawn",
            game.visibleChunksForTest * 4 < game.totalChunksForTest,
        )

        // A perfect clear: golden star on the win card.
        activity.startLevel(3)
        play(root, 1400)
        game = find(root, GameView::class.java)!!
        board = game.boardForTest!!
        while (board.remaining > 0) { tapArrow(game, board.freeArrows().first()); idle(16) }
        play(root, 3200)
        assertNotNull(findText(root, "perfect, no bumps"))
        assertNotNull(find(root, com.theprobyte.arrowgame.ui.StarView::class.java))
        frame(root, "35-perfect-gold-star")

        // A solved showcase level shows its silhouette in the grid.
        activity.startLevel(25)
        play(root, 1800)
        game = find(root, GameView::class.java)!!
        board = game.boardForTest!!
        while (board.remaining > 0) { tapArrow(game, board.freeArrows().first()); idle(8) }
        play(root, 3000)
        findIcon(root, IconView.Kind.BACK)!!.performClick()
        play(root, 1500)
        frame(root, "36-grid-silhouettes")
    }
}
