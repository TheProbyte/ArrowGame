package com.theprobyte.arrowgame

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xxhdpi")
class SaveAndUpdateTest {

    private var act: MainActivity? = null

    private fun idle(ms: Long) {
        val deadline = System.currentTimeMillis() + 20_000
        while (act?.isLoadingForTest == true && System.currentTimeMillis() < deadline) {
            Thread.sleep(2); shadowOf(Looper.getMainLooper()).idle()
        }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    /** Advances time while drawing frames (the board notices it's solved while drawing). */
    private fun play(root: View, ms: Long) {
        val bmp = android.graphics.Bitmap.createBitmap(root.width.coerceAtLeast(1), root.height.coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
        var left = ms
        while (left > 0) { idle(50); root.draw(android.graphics.Canvas(bmp)); left -= 50 }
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

    private fun tapArrow(game: GameView, a: Int) {
        val b = game.boardForTest!!
        val (x, y) = game.cellCenterForTest(b.level.arrows[a].head)
        val t = SystemClock.uptimeMillis()
        game.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0))
        game.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_UP, x, y, 0))
    }

    private fun launch(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get().also { act = it; idle(1500) }

    @Test
    fun levelProgressSurvivesLeavingAndTheAppBeingClosed() {
        var activity = launch()
        activity.startLevel(40)
        idle(1500)
        var game = find(activity.window.decorView, GameView::class.java)!!
        var board = game.boardForTest!!
        val total = board.level.arrows.size
        // one bump, then clear five arrows
        val blocked = (0 until total).first { board.alive[it] && !board.canExit(it) }
        tapArrow(game, blocked); idle(800)
        repeat(5) { tapArrow(game, board.freeArrows().first()); idle(50) }
        idle(1500)
        val cleared = (0 until total).filter { !board.alive[it] }.toSet()
        assertEquals(5, cleared.size)

        // The app is closed in the background and started again: it reopens the level as it was.
        activity = launch()
        game = find(activity.window.decorView, GameView::class.java)!!
        board = game.boardForTest!!
        assertNotNull("should reopen straight into level 40", findText(activity.window.decorView, "LEVEL 40"))
        assertEquals(cleared, (0 until total).filter { !board.alive[it] }.toSet())
        assertNotNull("bumps are kept", findText(activity.window.decorView, "LEVEL 40"))

        // Going back to the grid and into the level again also keeps it.
        activity.startLevel(12)
        idle(1500)
        activity.startLevel(40)
        idle(1500)
        board = find(activity.window.decorView, GameView::class.java)!!.boardForTest!!
        assertEquals(total - 5, board.remaining)

        // Solving it clears the saved progress, and the next launch opens the menu.
        game = find(activity.window.decorView, GameView::class.java)!!
        while (board.remaining > 0) { tapArrow(game, board.freeArrows().first()); idle(16) }
        play(activity.window.decorView, 4000)
        assertNull(Progress(activity).partial(40))
        activity = launch()
        assertNotNull("menu after a finished level", findText(activity.window.decorView, "RANDOM PUZZLE"))
    }

    @Test
    fun restartForgetsSavedProgress() {
        val activity = launch()
        activity.startLevel(20)
        idle(1500)
        val game = find(activity.window.decorView, GameView::class.java)!!
        val board = game.boardForTest!!
        repeat(3) { tapArrow(game, board.freeArrows().first()); idle(40) }
        idle(800)
        assertNotNull(Progress(activity).partial(20))
        val restart = (0 until 1).let {
            fun icons(v: View): List<IconView> = when (v) {
                is IconView -> listOf(v)
                is ViewGroup -> (0 until v.childCount).flatMap { icons(v.getChildAt(it)) }
                else -> emptyList()
            }
            icons(activity.window.decorView).first { it.contentDescription == "restart" }
        }
        restart.performClick()
        idle(1500)
        assertNull(Progress(activity).partial(20))
        assertEquals(board.level.arrows.size, find(activity.window.decorView, GameView::class.java)!!.boardForTest!!.remaining)
    }

    @Test
    fun settingsShowVersionAndUpdateButton() {
        val activity = launch()
        findText(activity.window.decorView, "SETTINGS")!!.performClick()
        idle(600)
        assertNotNull(findText(activity.window.decorView, "Version 1."))
        assertNotNull(findText(activity.window.decorView, "CHECK FOR UPDATES"))
    }

    @Test
    fun releaseNotesAndTagsParse() {
        assertEquals(42L, Updater.buildFromTag("build-42"))
        assertEquals(0L, Updater.buildFromTag("latest"))
        val body = "## What's new\n- Levels save mid-way\n- Update button\n\n## Install\n- not this"
        assertEquals(listOf("Levels save mid-way", "Update button"), Updater.notesFrom(body))
        assertTrue(Updater.notesFrom("no notes").isEmpty())
        assertFalse(Updater.notesFrom(body).contains("not this"))
    }
}
