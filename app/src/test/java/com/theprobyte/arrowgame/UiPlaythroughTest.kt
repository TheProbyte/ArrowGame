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

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun snap(root: View, name: String) {
        val dir = shotDir ?: return
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        FileOutputStream(File(dir, "$name.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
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

    private fun tap(view: View, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        val e = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0)
        view.dispatchTouchEvent(e)
        e.recycle()
    }

    /** Plays the current level to the end; taps one blocked arrow first to exercise bumping. */
    private fun solve(root: View, game: GameView, shotPrefix: String?): Int {
        val board = game.boardForTest!!
        var taps = 0
        val blocked = board.level.arrows.indices.firstOrNull { board.alive[it] && !board.canExit(it) }
        if (blocked != null) {
            val (x, y) = game.cellCenterForTest(board.level.arrows[blocked].head)
            tap(game, x, y)
            idle(120); root.draw(Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)))
            if (shotPrefix != null) snap(root, "$shotPrefix-bump")
            idle(1000)
        }
        var guard = 0
        while (board.remaining > 0) {
            val free = board.freeArrows()
            assertTrue("stuck with ${board.remaining} arrows left", free.isNotEmpty())
            val a = free.first()
            val (x, y) = game.cellCenterForTest(board.level.arrows[a].head)
            tap(game, x, y)
            taps++
            assertTrue("tap at head did not remove arrow", !board.alive[a])
            if (shotPrefix != null && taps == 3) {
                idle(90); snap(root, "$shotPrefix-sliding")
            }
            if (++guard > 500) error("too many taps")
        }
        // Let the exit animations finish; drawing drives them.
        repeat(20) { idle(200); snap(root, "_tmp"); }
        return taps
    }

    @Test
    fun menuLevelsAndPlaythrough() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val root = activity.window.decorView
        idle(500)
        snap(root, "01-menu")

        findText(root, "Levels")!!.performClick()
        idle(500)
        snap(root, "02-levels")

        // Play level 1 through the menu, bump once, then solve it.
        activity.onBackPressedDispatcherCompat()
        idle(300)
        findText(root, "Play")!!.performClick()
        idle(1000)
        snap(root, "03-level1")
        var game = find(root, GameView::class.java)!!
        solve(root, game, "04-level1")
        idle(500)
        snap(root, "05-win")
        assertNotNull("win card missing", findText(root, "Level 1 cleared"))
        assertNotNull(findText(root, "Cleared with 1 bump"))

        // Next level button goes to level 2.
        findText(root, "Next level")!!.performClick()
        idle(1000)
        assertNotNull(findText(root, "Level 2"))
        assertEquals('1', Progress(activity).state(1))

        // A late, big level.
        activity.startLevel(750)
        idle(1000)
        snap(root, "06-level750")
        game = find(root, GameView::class.java)!!
        solve(root, game, "07-level750")
        idle(500)
        assertNotNull(findText(root, "Level 750 cleared"))

        activity.startLevel(49)
        idle(1000)
        snap(root, "08-level49")

        // Random huge board.
        activity.startRandom(LevelCatalog.RandomSize.HUGE)
        idle(1000)
        snap(root, "09-random-huge")
        game = find(root, GameView::class.java)!!
        solve(root, game, null)
        idle(500)
        assertNotNull(findText(root, "New puzzle"))
        File(shotDir, "_tmp.png").delete()
    }

    private fun MainActivity.onBackPressedDispatcherCompat() {
        @Suppress("DEPRECATION") onBackPressed()
    }
}
