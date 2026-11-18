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
    private var onBack: (() -> Unit)? = null

    private val dp get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        progress = Progress(this)
        root = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }
        setContentView(root)
        goEdgeToEdge()
        showMenu()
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
        view.animate().alpha(1f).setDuration(160).start()
    }

    // ------------------------------------------------------------------ menu

    private fun showMenu() {
        val col = vertical().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(px(28), px(24), px(28), px(24))
        }
        col.addView(space(), LinearLayout.LayoutParams(1, 0, 1f))
        col.addView(text("➜", 64f, Palette.ACCENT, bold = true).apply { gravity = Gravity.CENTER })
        col.addView(text("ARROW", 46f, Palette.TEXT, bold = true).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.12f
        })
        col.addView(text("UNWIND", 46f, Palette.ACCENT, bold = true).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.12f
        })
        col.addView(text("Tap the arrows. Untangle the board.", 15f, Palette.TEXT_DIM).apply {
            gravity = Gravity.CENTER; setPadding(0, px(10), 0, 0)
        })
        col.addView(space(), LinearLayout.LayoutParams(1, 0, 1f))

        val current = progress.currentLevel()
        val allDone = progress.solvedCount() >= LevelCatalog.COUNT
        col.addView(button(if (allDone) "Play" else "Play  ·  Level $current", primary = true) {
            startLevel(current)
        }, wideParams())
        col.addView(button("Levels") { showLevelSelect() }, wideParams())
        col.addView(button("Random puzzle") { showRandomMenu() }, wideParams())
        val hapticBtn = button(hapticLabel()) {}
        hapticBtn.setOnClickListener {
            progress.haptics = !progress.haptics
            hapticBtn.text = hapticLabel()
        }
        col.addView(hapticBtn, wideParams())
        col.addView(space(), LinearLayout.LayoutParams(1, 0, 0.6f))
        col.addView(text(
            "${progress.solvedCount()} / ${LevelCatalog.COUNT} solved   ·   ★ ${progress.perfectCount()} perfect",
            13f, Palette.TEXT_DIM,
        ).apply { gravity = Gravity.CENTER })
        setScreen(col, null)
    }

    private fun hapticLabel() = "Vibration: " + if (progress.haptics) "On" else "Off"

    // ---------------------------------------------------------- level select

    private fun showLevelSelect() {
        val col = vertical()
        col.addView(header("Levels", "${progress.solvedCount()} / ${LevelCatalog.COUNT}") { showMenu() })
        val grid = GridView(this).apply {
            numColumns = 5
            horizontalSpacing = px(10)
            verticalSpacing = px(10)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setPadding(px(16), px(8), px(16), px(24))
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
                    layoutParams = ViewGroup.LayoutParams(-1, px(58))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    typeface = Typeface.DEFAULT_BOLD
                }
                val unlocked = progress.isUnlocked(n)
                val state = progress.state(n)
                val (bg, fg) = when {
                    state == '2' -> Palette.SURFACE_HI to Palette.STAR
                    state == '1' -> Palette.SURFACE_HI to Palette.GOOD
                    unlocked -> Palette.ACCENT to Palette.BG
                    else -> Palette.SURFACE to Palette.TEXT_DIM
                }
                tv.text = when {
                    state == '2' -> "$n\n★"
                    state == '1' -> "$n\n✓"
                    else -> "$n"
                }
                tv.setLineSpacing(0f, 0.85f)
                tv.setTextColor(fg)
                tv.alpha = if (unlocked) 1f else 0.45f
                tv.background = rounded(bg, 14f)
                return tv
            }
        }
        grid.setOnItemClickListener { _, _, position, _ ->
            val n = position + 1
            if (progress.isUnlocked(n)) startLevel(n)
        }
        col.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        grid.setSelection((progress.currentLevel() - 11).coerceAtLeast(0))
        setScreen(col) { showMenu() }
    }

    // ---------------------------------------------------------------- random

    private fun showRandomMenu() {
        val col = vertical()
        col.addView(header("Random puzzle", "${progress.randomSolved} solved") { showMenu() })
        val body = vertical().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(px(28), px(24), px(28), px(24))
        }
        body.addView(text("A brand-new board every time.\nPick a size:", 16f, Palette.TEXT_DIM).apply {
            gravity = Gravity.CENTER; setPadding(0, 0, 0, px(16))
        })
        for (size in RandomSize.entries) {
            body.addView(button("${size.label}  ·  ${size.w}×${size.h}", primary = size == RandomSize.MEDIUM) {
                startRandom(size)
            }, wideParams())
        }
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
            is Mode.Campaign -> "Level ${mode.level}"
            is Mode.Random -> "Random · ${mode.size.label}"
        }
        val game = GameView(this)
        game.hapticsEnabled = progress.haptics

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(12), px(10), px(12), px(4))
        }
        val goBack = { if (mode is Mode.Campaign) showLevelSelect() else showRandomMenu() }
        bar.addView(iconButton("←") { goBack() })
        bar.addView(text(title, 20f, Palette.TEXT, bold = true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(iconButton("💡") { game.showHint() })
        bar.addView(space(), LinearLayout.LayoutParams(px(8), 1))
        bar.addView(iconButton("↻") { game.restart() })
        col.addView(bar)

        val status = text("", 14f, Palette.TEXT_DIM).apply {
            gravity = Gravity.CENTER; setPadding(0, px(2), 0, 0)
        }
        col.addView(status)
        col.addView(game, LinearLayout.LayoutParams(-1, 0, 1f))

        val tip = (mode as? Mode.Campaign)?.level?.let { tutorialTip(it) }
        if (tip != null) {
            col.addView(text(tip, 15f, Palette.TEXT_DIM).apply {
                gravity = Gravity.CENTER; setPadding(px(24), px(4), px(24), px(20))
            })
        } else {
            col.addView(space(), LinearLayout.LayoutParams(1, px(16)))
        }

        game.listener = object : GameView.Listener {
            override fun onProgress(remaining: Int, total: Int, bumps: Int) {
                status.text = buildString {
                    append(if (remaining == 1) "1 arrow left" else "$remaining arrows left")
                    if (bumps > 0) append("   ·   $bumps bump" + if (bumps == 1) "" else "s")
                }
            }

            override fun onSolved(bumps: Int) {
                when (mode) {
                    is Mode.Campaign -> progress.complete(mode.level, bumps == 0)
                    is Mode.Random -> progress.randomSolved = progress.randomSolved + 1
                }
                showWin(frame, mode, bumps)
            }
        }
        game.setLevel(level)
        setScreen(frame) { goBack() }
    }

    private fun tutorialTip(level: Int): String? = when (level) {
        1 -> "Tap an arrow to send it flying.\nIt can only escape if its path is clear."
        2 -> "Blocked? It just bounces back.\nNo lives, no failing — take your time."
        3 -> "Arrows slide along their own body.\nOnly the way ahead of the head matters."
        4 -> "Stuck? Tap 💡 for a hint."
        else -> null
    }

    private fun showWin(frame: FrameLayout, mode: Mode, bumps: Int) {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(0xCC0B0D13.toInt())
            isClickable = true
        }
        val card = vertical().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(Palette.SURFACE, 24f)
            setPadding(px(24), px(28), px(24), px(20))
        }
        val perfect = bumps == 0
        card.addView(text(if (perfect) "★" else "✓", 54f, if (perfect) Palette.STAR else Palette.GOOD, bold = true)
            .apply { gravity = Gravity.CENTER })
        card.addView(text(
            if (mode is Mode.Campaign) "Level ${mode.level} cleared!" else "Puzzle cleared!",
            24f, Palette.TEXT, bold = true,
        ).apply { gravity = Gravity.CENTER })
        card.addView(text(
            if (perfect) "Perfect — not a single bump." else "Cleared with $bumps bump" + (if (bumps == 1) "." else "s."),
            15f, Palette.TEXT_DIM,
        ).apply { gravity = Gravity.CENTER; setPadding(0, px(6), 0, px(18)) })

        when (mode) {
            is Mode.Campaign -> {
                if (mode.level < LevelCatalog.COUNT) {
                    card.addView(button("Next level", primary = true) { startLevel(mode.level + 1) }, wideParams())
                } else {
                    card.addView(text("You finished all ${LevelCatalog.COUNT} levels!", 16f, Palette.STAR, bold = true)
                        .apply { gravity = Gravity.CENTER; setPadding(0, 0, 0, px(12)) })
                    card.addView(button("Random puzzles", primary = true) { showRandomMenu() }, wideParams())
                }
                card.addView(button("Replay") { startLevel(mode.level) }, wideParams())
                card.addView(button("Menu") { showMenu() }, wideParams())
            }
            is Mode.Random -> {
                card.addView(button("New puzzle", primary = true) { startRandom(mode.size) }, wideParams())
                card.addView(button("Menu") { showMenu() }, wideParams())
            }
        }
        overlay.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
            leftMargin = px(28); rightMargin = px(28)
        })
        frame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(220).start()
        card.scaleX = 0.85f; card.scaleY = 0.85f
        card.animate().scaleX(1f).scaleY(1f).setDuration(260).start()
        onBack = { showMenu() }
    }

    // --------------------------------------------------------------- widgets

    private fun px(v: Int) = (v * dp).toInt()

    private fun vertical() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun space() = View(this)

    private fun wideParams() = LinearLayout.LayoutParams(-1, px(56)).apply { topMargin = px(10) }

    private fun text(s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun rounded(color: Int, radiusDp: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radiusDp * dp
    }

    private fun button(label: String, primary: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (primary) Palette.BG else Palette.TEXT)
        background = RippleDrawable(
            ColorStateList.valueOf(0x33FFFFFF),
            rounded(if (primary) Palette.ACCENT else Palette.SURFACE_HI, 16f),
            null,
        )
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun iconButton(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        setTextColor(Palette.TEXT)
        background = RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), rounded(Palette.SURFACE_HI, 14f), null)
        layoutParams = LinearLayout.LayoutParams(px(48), px(48))
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun header(title: String, subtitle: String, back: () -> Unit): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(12), px(10), px(16), px(10))
        }
        bar.addView(iconButton("←") { back() })
        bar.addView(text(title, 22f, Palette.TEXT, bold = true).apply { setPadding(px(14), 0, 0, 0) },
            LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(text(subtitle, 14f, Palette.TEXT_DIM))
        return bar
    }
}
