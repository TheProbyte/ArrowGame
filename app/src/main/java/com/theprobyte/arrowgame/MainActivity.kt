package com.theprobyte.arrowgame

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.TextView
import com.theprobyte.arrowgame.game.Level
import com.theprobyte.arrowgame.game.LevelCatalog
import com.theprobyte.arrowgame.game.LevelCatalog.RandomSize

class MainActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var progress: Progress
    private lateinit var sfx: Sfx
    private var onBack: (() -> Unit)? = null

    private val dp get() = resources.displayMetrics.density
    private val light: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        progress = Progress(this)
        sfx = Sfx(this).apply { enabled = progress.sound }
        root = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }
        setContentView(root)
        goEdgeToEdge()
        showMenu()
    }

    override fun onDestroy() {
        sfx.release()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun goEdgeToEdge() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(i.left, i.top, i.right, i.bottom)
            } else {
                v.setPadding(
                    insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight, insets.systemWindowInsetBottom,
                )
            }
            insets
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val b = onBack
        if (b != null) b() else super.onBackPressed()
    }

    private fun setScreen(view: View, back: (() -> Unit)?) {
        root.removeAllViews()
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        onBack = back
        view.alpha = 0f
        view.scaleX = 0.985f
        view.scaleY = 0.985f
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(240)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    // ------------------------------------------------------------------ menu

    private fun showMenu() {
        val frame = FrameLayout(this)

        // A dimmed board that plays itself behind the title.
        val demo = GameView(this).apply {
            alpha = 0.16f
            demoLevels = { LevelCatalog.random(RandomSize.MEDIUM, System.nanoTime()) }
        }
        frame.addView(demo, FrameLayout.LayoutParams(-1, -1))
        frame.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xE6000000.toInt(), 0xB3000000.toInt(), 0x33000000, 0x99000000.toInt(), 0xF7000000.toInt()),
            )
        }, FrameLayout.LayoutParams(-1, -1))

        val col = vertical().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(px(32), px(24), px(32), px(24))
        }
        col.addView(space(), LinearLayout.LayoutParams(1, 0, 1f))
        col.addView(text("ARROW", 44f, Palette.TEXT, light).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.42f
        })
        col.addView(text("UNWIND", 44f, Palette.TEXT, light).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.42f
        })
        col.addView(View(this).apply { setBackgroundColor(Palette.LINE) },
            LinearLayout.LayoutParams(px(36), px(1)).apply { topMargin = px(18); bottomMargin = px(14) })
        col.addView(text("TAP  ·  UNTANGLE  ·  ESCAPE", 11f, Palette.TEXT_DIM, medium).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.3f
        })
        col.addView(space(), LinearLayout.LayoutParams(1, 0, 1.3f))

        val current = progress.currentLevel()
        val allDone = progress.solvedCount() >= LevelCatalog.COUNT
        col.addView(button(if (allDone) "PLAY" else "PLAY  ·  LEVEL $current", primary = true) {
            startLevel(current)
        }, wideParams())
        col.addView(button("LEVELS") { showLevelSelect() }, wideParams())
        col.addView(button("RANDOM PUZZLE") { showRandomMenu() }, wideParams())
        // Sound and vibration toggles side by side.
        val toggles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val soundBtn = button(soundLabel()) {}
        soundBtn.setOnClickListener {
            progress.sound = !progress.sound
            sfx.enabled = progress.sound
            soundBtn.text = soundLabel()
            sfx.tap()
        }
        val hapticBtn = button(hapticLabel()) {}
        hapticBtn.setOnClickListener {
            progress.haptics = !progress.haptics
            hapticBtn.text = hapticLabel()
            sfx.tap()
        }
        toggles.addView(soundBtn, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = px(5) })
        toggles.addView(hapticBtn, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = px(5) })
        col.addView(toggles, wideParams())
        col.addView(space(), LinearLayout.LayoutParams(1, px(28)))
        col.addView(text(
            "${progress.solvedCount()} / ${LevelCatalog.COUNT} SOLVED     ★ ${progress.perfectCount()} PERFECT",
            11f, Palette.TEXT_DIM, medium,
        ).apply { gravity = Gravity.CENTER; letterSpacing = 0.2f })
        frame.addView(col, FrameLayout.LayoutParams(-1, -1))
        setScreen(frame, null)
    }

    private fun hapticLabel() = "VIBRATION  " + if (progress.haptics) "ON" else "OFF"
    private fun soundLabel() = "SOUND  " + if (progress.sound) "ON" else "OFF"

    // ---------------------------------------------------------- level select

    private fun showLevelSelect() {
        val col = vertical()
        col.addView(header("LEVELS", "${progress.solvedCount()} / ${LevelCatalog.COUNT}") { showMenu() })
        val current = progress.currentLevel()
        val grid = GridView(this).apply {
            numColumns = 5
            horizontalSpacing = px(10)
            verticalSpacing = px(10)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setPadding(px(20), px(8), px(20), px(28))
            clipToPadding = false
            selector = GradientDrawable().apply { setColor(0) }
            isVerticalScrollBarEnabled = false
        }
        grid.adapter = object : BaseAdapter() {
            override fun getCount() = LevelCatalog.COUNT
            override fun getItem(position: Int) = position + 1
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val n = position + 1
                val tv = (convertView as? TextView) ?: TextView(this@MainActivity).apply {
                    gravity = Gravity.CENTER
                    layoutParams = ViewGroup.LayoutParams(-1, px(60))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    setLineSpacing(0f, 0.8f)
                }
                val state = progress.state(n)
                val unlocked = progress.isUnlocked(n)
                when {
                    state != '0' -> {
                        tv.text = if (state == '2') "$n\n★" else "$n"
                        tv.typeface = medium
                        tv.setTextColor(Palette.BG)
                        tv.background = tile(fill = Palette.TEXT, stroke = 0)
                    }
                    unlocked -> {
                        tv.text = "$n"
                        tv.typeface = medium
                        tv.setTextColor(Palette.TEXT)
                        tv.background = tile(fill = 0, stroke = if (n == current) Palette.TEXT else Palette.LINE)
                    }
                    else -> {
                        tv.text = "$n"
                        tv.typeface = light
                        tv.setTextColor(Palette.TEXT_FAINT)
                        tv.background = tile(fill = 0, stroke = Palette.LINE_FAINT)
                    }
                }
                return tv
            }
        }
        grid.setOnItemClickListener { _, _, position, _ ->
            val n = position + 1
            if (progress.isUnlocked(n)) { sfx.tap(); startLevel(n) }
        }
        col.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        grid.setSelection((current - 11).coerceAtLeast(0))
        setScreen(col) { showMenu() }
    }

    private fun tile(fill: Int, stroke: Int) = GradientDrawable().apply {
        cornerRadius = 16 * dp
        setColor(fill)
        if (stroke != 0) setStroke((1.2f * dp).toInt().coerceAtLeast(1), stroke)
    }

    // ---------------------------------------------------------------- random

    private fun showRandomMenu() {
        val col = vertical()
        col.addView(header("RANDOM", "${progress.randomSolved} SOLVED") { showMenu() })
        val body = vertical().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(px(32), px(24), px(32), px(24))
        }
        body.addView(space(), LinearLayout.LayoutParams(1, 0, 1f))
        body.addView(text("A new board every time.", 22f, Palette.TEXT, light).apply { gravity = Gravity.CENTER })
        body.addView(text("CHOOSE A SIZE", 11f, Palette.TEXT_DIM, medium).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.3f; setPadding(0, px(12), 0, px(20))
        })
        for (size in RandomSize.entries) {
            body.addView(button("${size.label.uppercase()}  ·  ${size.w}×${size.h}") { startRandom(size) }, wideParams())
        }
        body.addView(space(), LinearLayout.LayoutParams(1, 0, 1.4f))
        col.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        setScreen(col) { showMenu() }
    }

    // ------------------------------------------------------------------ game

    private sealed class Mode {
        data class Campaign(val level: Int) : Mode()
        data class Random(val size: RandomSize) : Mode()
    }

    internal fun startLevel(n: Int) = showGame(Mode.Campaign(n), LevelCatalog.level(n))

    internal fun startRandom(size: RandomSize) =
        showGame(Mode.Random(size), LevelCatalog.random(size, System.nanoTime()))

    private fun showGame(mode: Mode, level: Level) {
        val frame = FrameLayout(this)
        val col = vertical()
        frame.addView(col, FrameLayout.LayoutParams(-1, -1))

        val title = when (mode) {
            is Mode.Campaign -> "LEVEL ${mode.level}"
            is Mode.Random -> "RANDOM  ·  ${mode.size.label.uppercase()}"
        }
        val game = GameView(this)
        game.hapticsEnabled = progress.haptics
        game.sfx = sfx

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(14), px(10), px(14), px(6))
        }
        val goBack = { if (mode is Mode.Campaign) showLevelSelect() else showRandomMenu() }
        bar.addView(icon(IconView.Kind.BACK) { goBack() })

        val titles = vertical().apply { setPadding(px(14), 0, px(8), 0) }
        titles.addView(text(title, 14f, Palette.TEXT, medium).apply { letterSpacing = 0.22f })
        val status = text("", 12f, Palette.TEXT_DIM).apply { setPadding(0, px(2), 0, 0) }
        titles.addView(status)
        bar.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))

        val fit = icon(IconView.Kind.FIT) { game.resetZoom() }.apply { visibility = View.GONE }
        bar.addView(fit)
        bar.addView(icon(IconView.Kind.HINT) { game.showHint() })
        bar.addView(icon(IconView.Kind.RESTART) { game.restart() })
        col.addView(bar)
        col.addView(game, LinearLayout.LayoutParams(-1, 0, 1f))

        val tip = (mode as? Mode.Campaign)?.level?.let { tutorialTip(it) }
        if (tip != null) {
            col.addView(text(tip, 14f, Palette.TEXT_DIM, light).apply {
                gravity = Gravity.CENTER; setPadding(px(28), px(4), px(28), px(22)); setLineSpacing(0f, 1.15f)
            })
        } else {
            col.addView(space(), LinearLayout.LayoutParams(1, px(16)))
        }

        game.listener = object : GameView.Listener {
            override fun onProgress(remaining: Int, total: Int, bumps: Int) {
                status.text = buildString {
                    append(if (remaining == 1) "1 arrow left" else "$remaining arrows left")
                    if (bumps > 0) append("  ·  $bumps bump" + if (bumps == 1) "" else "s")
                }
            }

            override fun onSolved(bumps: Int) {
                when (mode) {
                    is Mode.Campaign -> progress.complete(mode.level, bumps == 0)
                    is Mode.Random -> progress.randomSolved = progress.randomSolved + 1
                }
                showWin(frame, mode, bumps)
            }

            override fun onZoomChanged(zoomed: Boolean) {
                if (zoomed && fit.visibility != View.VISIBLE) {
                    fit.visibility = View.VISIBLE
                    fit.alpha = 0f
                    fit.animate().alpha(1f).setDuration(150).start()
                } else if (!zoomed) {
                    fit.visibility = View.GONE
                }
            }
        }
        game.setLevel(level)
        setScreen(frame) { goBack() }
    }

    private fun tutorialTip(level: Int): String? = when (level) {
        1 -> "Tap an arrow to send it flying.\nIt can only escape if its path is clear."
        2 -> "Blocked? It just bounces back.\nNo lives, no failing. Take your time."
        3 -> "Arrows slide along their own body.\nOnly the way ahead of the head matters."
        4 -> "Stuck? Tap the bulb for a hint."
        10 -> "Big board? Pinch to zoom,\nand drag with one finger to look around."
        else -> null
    }

    private fun showWin(frame: FrameLayout, mode: Mode, bumps: Int) {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Palette.SCRIM)
            isClickable = true
        }
        val card = vertical().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable().apply {
                cornerRadius = 28 * dp
                setColor(Palette.BG)
                setStroke((1 * dp).toInt().coerceAtLeast(1), Palette.LINE)
            }
            setPadding(px(28), px(32), px(28), px(24))
        }
        val perfect = bumps == 0
        card.addView(text(
            if (mode is Mode.Campaign) "LEVEL ${mode.level}" else "RANDOM  ·  ${(mode as Mode.Random).size.label.uppercase()}",
            11f, Palette.TEXT_DIM, medium,
        ).apply { gravity = Gravity.CENTER; letterSpacing = 0.3f })
        card.addView(text("Cleared", 40f, Palette.TEXT, light).apply {
            gravity = Gravity.CENTER; setPadding(0, px(6), 0, px(6))
        })
        card.addView(text(
            if (perfect) "★   perfect, no bumps" else "$bumps bump" + if (bumps == 1) "" else "s",
            14f, if (perfect) Palette.TEXT else Palette.TEXT_DIM,
        ).apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, px(22)) })

        when (mode) {
            is Mode.Campaign -> {
                if (mode.level < LevelCatalog.COUNT) {
                    card.addView(button("NEXT LEVEL", primary = true) { startLevel(mode.level + 1) }, wideParams())
                } else {
                    card.addView(text("All ${LevelCatalog.COUNT} levels complete.", 15f, Palette.TEXT, medium)
                        .apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, px(10)) })
                    card.addView(button("RANDOM PUZZLES", primary = true) { showRandomMenu() }, wideParams())
                }
                card.addView(button("REPLAY") { startLevel(mode.level) }, wideParams())
                card.addView(button("MENU") { showMenu() }, wideParams())
            }
            is Mode.Random -> {
                card.addView(button("NEW PUZZLE", primary = true) { startRandom(mode.size) }, wideParams())
                card.addView(button("MENU") { showMenu() }, wideParams())
            }
        }
        overlay.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
            leftMargin = px(28); rightMargin = px(28)
        })
        frame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(260).start()
        // Card contents rise in one after another.
        for (i in 0 until card.childCount) {
            val child = card.getChildAt(i)
            child.alpha = 0f
            child.translationY = 14 * dp
            child.animate().alpha(1f).translationY(0f).setStartDelay(120L + i * 55L).setDuration(300)
                .setInterpolator(DecelerateInterpolator()).start()
        }
        onBack = { showMenu() }
    }

    // --------------------------------------------------------------- widgets

    private fun px(v: Int) = (v * dp).toInt()

    private fun vertical() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun space() = View(this)

    private fun wideParams() = LinearLayout.LayoutParams(-1, px(54)).apply { topMargin = px(10) }

    private fun text(s: String, sp: Float, color: Int, face: Typeface? = null) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (face != null) typeface = face
    }

    private fun button(label: String, primary: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        typeface = medium
        letterSpacing = 0.2f
        setTextColor(if (primary) Palette.BG else Palette.TEXT)
        val shape = GradientDrawable().apply {
            cornerRadius = 27 * dp
            if (primary) setColor(Palette.TEXT)
            else setStroke((1 * dp).toInt().coerceAtLeast(1), Palette.LINE)
        }
        val mask = GradientDrawable().apply { cornerRadius = 27 * dp; setColor(Palette.TEXT) }
        background = RippleDrawable(ColorStateList.valueOf(if (primary) 0x33000000 else 0x26FFFFFF), shape, mask)
        isClickable = true
        setOnClickListener { sfx.tap(); onClick() }
    }

    private fun icon(kind: IconView.Kind, onClick: () -> Unit) = IconView(this, kind).apply {
        layoutParams = LinearLayout.LayoutParams(px(44), px(44)).apply { marginStart = px(8) }
        setOnClickListener { if (kind != IconView.Kind.HINT) sfx.tap(); onClick() }
    }

    private fun header(title: String, subtitle: String, back: () -> Unit): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(14), px(10), px(22), px(12))
        }
        bar.addView(icon(IconView.Kind.BACK) { back() })
        bar.addView(text(title, 15f, Palette.TEXT, medium).apply {
            letterSpacing = 0.3f; setPadding(px(14), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(text(subtitle, 11f, Palette.TEXT_DIM, medium).apply { letterSpacing = 0.2f })
        return bar
    }
}
