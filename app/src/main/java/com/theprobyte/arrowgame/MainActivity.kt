package com.theprobyte.arrowgame

import android.animation.ValueAnimator
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import com.theprobyte.arrowgame.game.Level
import com.theprobyte.arrowgame.game.LevelCatalog
import com.theprobyte.arrowgame.game.LevelCatalog.RandomSize
import com.theprobyte.arrowgame.ui.LineSlider
import com.theprobyte.arrowgame.ui.Silhouettes
import com.theprobyte.arrowgame.ui.StarView
import com.theprobyte.arrowgame.ui.PillToggle
import com.theprobyte.arrowgame.ui.StatusLine
import com.theprobyte.arrowgame.ui.TileDrawable
import com.theprobyte.arrowgame.ui.pressSpring

class MainActivity : Activity() {

    private lateinit var root: FrameLayout
    private lateinit var progress: Progress
    internal lateinit var sfx: Sfx
    private lateinit var haptics: Haptics
    private var onBack: (() -> Unit)? = null
    private var current: View? = null
    private var gameScreen: GameScreen? = null
    /** A level solved for the first time: its tile wipes in when the grid next opens. */
    private var freshlySolved = -1

    private val dp get() = resources.displayMetrics.density
    private val light: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        progress = Progress(this)
        sfx = Sfx(this).apply {
            effectsVolume = progress.effectsVolume
            ambienceVolume = progress.ambienceVolume
        }
        haptics = Haptics(this).apply { enabled = progress.haptics }
        root = FrameLayout(this).apply { setBackgroundColor(Palette.BG) }
        setContentView(root)
        goEdgeToEdge()
        root.post { preferHighRefreshRate() }
        // Reopen whatever game was on screen when the app was left, progress and all.
        val resume = progress.resume
        val resumeLevel = resume?.removePrefix("level:")?.toIntOrNull()
        when {
            resumeLevel != null && resumeLevel in 1..LevelCatalog.COUNT -> startLevel(resumeLevel)
            resume == "random" && progress.randomPartial() != null -> continueRandom()
            else -> showMenu()
        }
        // Quietly look for a newer build every few hours (Settings shows it).
        if (Build.FINGERPRINT != "robolectric") Updater.check(this, force = false, onFound = { onUpdateFound() })
    }

    /** A newer build exists: the menu's Settings button says so. */
    private var settingsButton: TextView? = null

    private fun onUpdateFound() {
        settingsButton?.text = settingsLabel()
    }

    private fun settingsLabel() = if (Updater.found != null) "SETTINGS  ·  UPDATE READY" else "SETTINGS"

    override fun onResume() {
        super.onResume()
        sfx.onResume()
    }

    override fun onPause() {
        sfx.onPause()
        super.onPause()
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

    /** Asks for the panel's fastest mode at the current resolution (e.g. 120 Hz). */
    private fun preferHighRefreshRate() {
        if (Build.VERSION.SDK_INT < 30) return
        val d = try { root.display } catch (_: RuntimeException) { null } ?: return
        val cur = d.mode
        val best = d.supportedModes
            .filter { it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight }
            .maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val b = onBack
        if (b != null) b() else super.onBackPressed()
    }

    private val reduce get() = progress.reduceMotion || !ValueAnimator.areAnimatorsEnabled()

    /** Crossfades to [view]: the old screen drifts up and fades as the new one settles in. */
    private fun setScreen(view: View, back: (() -> Unit)?) {
        loadToken++ // a level still being generated for an old screen is dropped
        progress.resume = null // showGame sets it again for game screens
        val old = current
        current = view
        if (old != null) {
            old.isEnabled = false
            if (reduce) root.removeView(old)
            else old.animate().alpha(0f).scaleX(1.015f).scaleY(1.015f).setDuration(180)
                .withEndAction { root.removeView(old) }.start()
            sfx.whoosh()
        }
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        onBack = back
        view.alpha = 0f
        if (!reduce) { view.scaleX = 0.985f; view.scaleY = 0.985f }
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(if (reduce) 120 else 260)
            .setStartDelay(if (old != null && !reduce) 60 else 0)
            .setInterpolator(DecelerateInterpolator()).start()
        if (view !== gameScreen?.frame) gameScreen = null
    }

    private fun windowRect(v: View): RectF {
        val loc = IntArray(2)
        v.getLocationInWindow(loc)
        return RectF(loc[0].toFloat(), loc[1].toFloat(), (loc[0] + v.width).toFloat(), (loc[1] + v.height).toFloat())
    }

    // ------------------------------------------------------------------ menu

    private fun showMenu() {
        val frame = FrameLayout(this)

        // A dimmed board that plays itself behind the title.
        val demo = GameView(this).apply {
            alpha = 0.16f
            reduceMotion = progress.reduceMotion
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
        col.addView(text("ARROW", 44f, Palette.TEXT, light).apply { gravity = Gravity.CENTER; letterSpacing = 0.42f })
        col.addView(text("UNWIND", 44f, Palette.TEXT, light).apply { gravity = Gravity.CENTER; letterSpacing = 0.42f })
        col.addView(View(this).apply { setBackgroundColor(Palette.LINE) },
            LinearLayout.LayoutParams(px(36), px(1)).apply { topMargin = px(18); bottomMargin = px(14) })
        col.addView(text("TAP  ·  UNTANGLE  ·  ESCAPE", 11f, Palette.TEXT_DIM, medium).apply {
            gravity = Gravity.CENTER; letterSpacing = 0.3f
        })
        col.addView(space(), LinearLayout.LayoutParams(1, 0, 1.3f))

        val currentLevel = progress.currentLevel()
        val allDone = progress.solvedCount() >= LevelCatalog.COUNT
        val verb = if (progress.partial(currentLevel) != null) "CONTINUE" else "PLAY"
        col.addView(button(if (allDone) "PLAY" else "$verb  ·  LEVEL $currentLevel", primary = true) {
            val from = demo.boardRectOnScreen(RectF()).also { it.offset(windowRect(demo).left, windowRect(demo).top) }
            startLevel(currentLevel, from)
        }, wideParams())
        col.addView(button("LEVELS") { showLevelSelect() }, wideParams())
        col.addView(button("RANDOM PUZZLE") { showRandomMenu() }, wideParams())
        col.addView(button(settingsLabel()) { showSettings(frame) }.also { settingsButton = it }, wideParams())
        col.addView(space(), LinearLayout.LayoutParams(1, px(28)))
        val footer = "${progress.solvedCount()} / ${LevelCatalog.COUNT} SOLVED     ★ ${progress.perfectCount()} PERFECT"
        col.addView(text("", 11f, Palette.TEXT_DIM, medium).apply {
            text = goldStars(footer, Palette.GOLD)
            gravity = Gravity.CENTER; letterSpacing = 0.2f
        })
        frame.addView(col, FrameLayout.LayoutParams(-1, -1))
        setScreen(frame, null)
    }

    // -------------------------------------------------------------- settings

    private fun showSettings(host: FrameLayout) {
        val scrim = FrameLayout(this).apply {
            setBackgroundColor(0xB3000000.toInt())
            isClickable = true
        }
        val sheet = vertical().apply {
            background = GradientDrawable().apply {
                setColor(Palette.BG)
                cornerRadii = floatArrayOf(28 * dp, 28 * dp, 28 * dp, 28 * dp, 0f, 0f, 0f, 0f)
                setStroke((1 * dp).toInt().coerceAtLeast(1), Palette.LINE)
            }
            setPadding(px(28), px(26), px(28), px(28))
            isClickable = true
        }
        sheet.addView(text(settingsTitle(), 13f, Palette.TEXT, medium).apply {
            letterSpacing = 0.3f; setPadding(0, 0, 0, px(14))
            // Hidden: long-press shows a frame-time readout in the game, for tuning smoothness.
            setOnLongClickListener {
                progress.debugOverlay = !progress.debugOverlay
                text = settingsTitle()
                sfx.tap()
                true
            }
        })

        fun label(t: String) = text(t, 15f, Palette.TEXT, light)

        // Effects volume
        val fxLabel = label("")
        fun fxText(v: Float) = "Sound effects" + if (v <= 0.001f) "  ·  off" else ""
        fxLabel.text = fxText(progress.effectsVolume)
        sheet.addView(fxLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })
        sheet.addView(LineSlider(this).apply {
            value = progress.effectsVolume
            onChange = { v -> sfx.effectsVolume = v; fxLabel.text = fxText(v) }
            onRelease = { v -> progress.effectsVolume = v; sfx.tap() }
        }, LinearLayout.LayoutParams(-1, px(44)))

        // Ambience volume
        val ambLabel = label("")
        fun ambText(v: Float) = "Ambience" + if (v <= 0.001f) "  ·  off" else ""
        ambLabel.text = ambText(progress.ambienceVolume)
        sheet.addView(ambLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })
        sheet.addView(LineSlider(this).apply {
            value = progress.ambienceVolume
            onChange = { v -> sfx.ambienceVolume = v; ambLabel.text = ambText(v) }
            onRelease = { v -> progress.ambienceVolume = v }
        }, LinearLayout.LayoutParams(-1, px(44)))

        fun toggleRow(title: String, initial: Boolean, onToggle: (Boolean) -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(label(title), LinearLayout.LayoutParams(0, -2, 1f))
            val t = PillToggle(this).apply {
                setInitial(initial)
                this.onToggle = { v -> sfx.tap(); onToggle(v) }
            }
            row.addView(t, LinearLayout.LayoutParams(px(60), px(44)))
            row.setOnClickListener { t.performClick() }
            sheet.addView(row, LinearLayout.LayoutParams(-1, px(52)).apply { topMargin = px(6) })
        }
        toggleRow("Vibration", progress.haptics) { progress.haptics = it; haptics.enabled = it }
        toggleRow("Reduce motion", progress.reduceMotion) { progress.reduceMotion = it }

        val close = {
            onBack = null
            if (reduce) host.removeView(scrim)
            else {
                sheet.animate().translationY(sheet.height.toFloat()).setDuration(220).start()
                scrim.animate().alpha(0f).setDuration(220).withEndAction { host.removeView(scrim) }.start()
            }
        }
        // Updates: like the launcher's, checks GitHub Releases and installs over the game.
        sheet.addView(View(this).apply { setBackgroundColor(Palette.LINE_FAINT) },
            LinearLayout.LayoutParams(-1, px(1)).apply { topMargin = px(14); bottomMargin = px(12) })
        val versionLine = text("Version ${Updater.versionName(this)}  ·  build ${Updater.build(this)}", 13f, Palette.TEXT_DIM)
        sheet.addView(versionLine)
        val updateStatus = text("", 13f, Palette.TEXT_DIM).apply { visibility = View.GONE; setPadding(0, px(4), 0, 0) }
        sheet.addView(updateStatus)
        val notes = text("", 13f, Palette.TEXT_DIM, light).apply { visibility = View.GONE; setPadding(0, px(6), 0, 0); setLineSpacing(0f, 1.15f) }
        sheet.addView(notes)
        lateinit var updateButton: TextView
        fun say(msg: String) { updateStatus.text = msg; updateStatus.visibility = View.VISIBLE }
        fun showFound(f: Updater.Found) {
            updateButton.text = "UPDATE TO BUILD ${f.build}"
            if (f.notes.isNotEmpty()) {
                notes.text = f.notes.take(6).joinToString("\n") { "·  $it" }
                notes.visibility = View.VISIBLE
            }
        }
        updateButton = button(if (Updater.found != null) "UPDATE TO BUILD ${Updater.found!!.build}" else "CHECK FOR UPDATES") {
            val f = Updater.found
            if (f != null) Updater.update(this, f) { say(it) }
            else Updater.check(this, force = true, report = { say(it) }, onFound = { showFound(it); onUpdateFound() })
        }
        Updater.found?.let { showFound(it) }
        sheet.addView(updateButton, wideParams())
        sheet.addView(button("DONE", primary = true) { close() }, wideParams().apply { topMargin = px(12) })
        scrim.setOnClickListener { close() }
        scrim.addView(sheet, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        host.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        scrim.alpha = 0f
        scrim.animate().alpha(1f).setDuration(200).start()
        sheet.translationY = 600 * dp
        sheet.animate().translationY(0f).setDuration(if (reduce) 120 else 320)
            .setInterpolator(DecelerateInterpolator(2f)).start()
        onBack = { close() }
    }

    // ---------------------------------------------------------- level select

    private fun showLevelSelect() {
        val col = vertical()
        col.addView(header("LEVELS", "${progress.solvedCount()} / ${LevelCatalog.COUNT}") { showMenu() })
        val currentLevel = progress.currentLevel()
        val openedAt = SystemClock.uptimeMillis()
        val wipe = freshlySolved
        freshlySolved = -1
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
        val first = (currentLevel - 11).coerceAtLeast(0)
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
                    background = TileDrawable(dp)
                }
                tv.animate().cancel()
                tv.alpha = 1f; tv.translationY = 0f
                val bg = tv.background as TileDrawable
                bg.partial = if (progress.state(n) == '0') progress.partial(n)?.fraction ?: 0f else 0f
                val state = progress.state(n)
                val unlocked = progress.isUnlocked(n)
                tv.text = if (state == '2') goldStars("$n\n★", Palette.GOLD_DEEP) else "$n"
                bg.silhouette = if (state != '0') Silhouettes.forLevel(n) else null
                when {
                    state != '0' -> {
                        tv.typeface = medium
                        bg.stroke = Palette.LINE
                        if (n == wipe && !reduce) {
                            bg.fill = 0f
                            tv.setTextColor(Palette.TEXT)
                            ValueAnimator.ofFloat(0f, 1f).apply {
                                startDelay = 380; duration = 520
                                interpolator = DecelerateInterpolator()
                                addUpdateListener {
                                    val f = it.animatedValue as Float
                                    bg.fill = f
                                    tv.setTextColor(if (f > 0.45f) Palette.BG else Palette.TEXT)
                                }
                            }.start()
                        } else {
                            bg.fill = 1f
                            tv.setTextColor(Palette.BG)
                        }
                    }
                    unlocked -> {
                        tv.typeface = medium
                        tv.setTextColor(Palette.TEXT)
                        bg.fill = 0f
                        bg.stroke = if (n == currentLevel) Palette.TEXT else Palette.LINE
                    }
                    else -> {
                        tv.typeface = light
                        tv.setTextColor(Palette.TEXT_FAINT)
                        bg.fill = 0f
                        bg.stroke = Palette.LINE_FAINT
                    }
                }
                // Tiles stagger in when the grid first opens.
                val since = SystemClock.uptimeMillis() - openedAt
                if (since < 500 && !reduce) {
                    val order = (position - first).coerceIn(0, 60)
                    tv.alpha = 0f
                    tv.translationY = 10 * dp
                    tv.animate().alpha(1f).translationY(0f).setStartDelay(order * 12L).setDuration(260)
                        .setInterpolator(DecelerateInterpolator()).start()
                }
                return tv
            }
        }
        grid.setOnItemClickListener { _, view, position, _ ->
            val n = position + 1
            if (progress.isUnlocked(n)) { sfx.tap(); startLevel(n, windowRect(view)) }
        }
        col.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        grid.setSelection(first)
        setScreen(col) { showMenu() }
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
        progress.randomPartial()?.let { (sizeIdx, _, p) ->
            val size = RandomSize.entries.getOrNull(sizeIdx)
            if (size != null) {
                val left = p.total - p.removed.size
                body.addView(button("CONTINUE  ·  ${size.label.uppercase()}  ·  $left LEFT", primary = true) { continueRandom() }, wideParams())
                body.addView(space(), LinearLayout.LayoutParams(1, px(10)))
            }
        }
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
        data class Random(val size: RandomSize, val seed: Long) : Mode()
    }

    // Levels are generated off the UI thread (the biggest boards have hundreds of
    // arrows); the next campaign level is prepared in advance.
    private val generator = Executors.newSingleThreadExecutor { r -> Thread(r, "level-gen").apply { isDaemon = true } }
    private val prepared = ConcurrentHashMap<Int, Level>()
    private var loadToken = 0
    private val pendingLoads = AtomicInteger(0)
    internal val isLoadingForTest get() = pendingLoads.get() > 0

    internal fun startLevel(n: Int, fromWindowRect: RectF? = null) {
        val ready = prepared.remove(n)
        if (ready != null) {
            showGame(Mode.Campaign(n), ready, fromWindowRect)
            prepare(n + 1)
            return
        }
        load({ LevelCatalog.level(n) }) { level ->
            showGame(Mode.Campaign(n), level, fromWindowRect)
            prepare(n + 1)
        }
    }

    internal fun startRandom(size: RandomSize) {
        progress.clearRandomPartial() // a new random board replaces the one left part-way
        val seed = System.nanoTime()
        load({ LevelCatalog.random(size, seed) }) { level -> showGame(Mode.Random(size, seed), level, null) }
    }

    /** Reopens the random puzzle that was left part-way. */
    internal fun continueRandom() {
        val (sizeIdx, seed, _) = progress.randomPartial() ?: return showRandomMenu()
        val size = RandomSize.entries.getOrNull(sizeIdx) ?: return showRandomMenu()
        load({ LevelCatalog.random(size, seed) }) { level -> showGame(Mode.Random(size, seed), level, null) }
    }

    /** Generates in the background, then shows the result unless the player moved on. */
    private fun load(make: () -> Level, then: (Level) -> Unit) {
        val token = ++loadToken
        pendingLoads.incrementAndGet()
        generator.execute {
            val level = make()
            root.post {
                pendingLoads.decrementAndGet()
                if (token == loadToken && !isFinishing) then(level)
            }
        }
    }

    private fun prepare(n: Int) {
        if (n > LevelCatalog.COUNT || prepared.containsKey(n)) return
        prepared.keys.retainAll { it >= n - 1 }
        generator.execute { prepared.putIfAbsent(n, LevelCatalog.level(n)) }
    }

    /** The game screen; kept alive between consecutive levels so boards flow into each other. */
    private inner class GameScreen {
        val frame = FrameLayout(this@MainActivity)
        val game = GameView(this@MainActivity)
        val title = text("", 14f, Palette.TEXT, medium).apply { letterSpacing = 0.22f }
        val status = StatusLine(this@MainActivity)
        val tip = text("", 14f, Palette.TEXT_DIM, light).apply {
            gravity = Gravity.CENTER; setPadding(px(28), px(4), px(28), px(22)); setLineSpacing(0f, 1.15f)
        }
        val fit = icon(IconView.Kind.FIT) { game.resetZoom() }.apply { visibility = View.GONE }
        var mode: Mode = Mode.Campaign(1)
        var overlay: View? = null

        init {
            val col = vertical()
            frame.addView(col, FrameLayout.LayoutParams(-1, -1))
            val bar = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(px(14), px(10), px(14), px(6))
            }
            bar.addView(icon(IconView.Kind.BACK) { goBack() })
            val titles = vertical().apply { setPadding(px(14), 0, px(8), 0) }
            titles.addView(title)
            titles.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(2) })
            bar.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
            bar.addView(fit)
            bar.addView(icon(IconView.Kind.HINT) { game.showHint() })
            bar.addView(icon(IconView.Kind.RESTART) {
                when (val m = mode) {
                    is Mode.Campaign -> progress.clearPartial(m.level)
                    is Mode.Random -> progress.clearRandomPartial()
                }
                game.restart()
            })
            col.addView(bar)
            col.addView(game, LinearLayout.LayoutParams(-1, 0, 1f))
            col.addView(tip)

            game.sfx = sfx
            game.haptics = haptics
            game.listener = object : GameView.Listener {
                override fun onProgress(remaining: Int, total: Int, bumps: Int) {
                    status.set(remaining, bumps, animate = remaining != total || bumps > 0)
                    if (remaining > 0) saveProgress(remaining, total, bumps)
                }

                override fun onSolved(bumps: Int) {
                    when (val m = mode) {
                        is Mode.Campaign -> {
                            if (!progress.isSolved(m.level)) freshlySolved = m.level
                            progress.complete(m.level, bumps == 0)
                            progress.clearPartial(m.level)
                        }
                        is Mode.Random -> {
                            progress.randomSolved = progress.randomSolved + 1
                            progress.clearRandomPartial()
                        }
                    }
                    progress.resume = null // a finished board isn't reopened on the next launch
                    showWin(this@GameScreen, bumps)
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
        }

        fun goBack() { if (mode is Mode.Campaign) showLevelSelect() else showRandomMenu() }

        /** Writes which arrows are cleared, so leaving (or the app being closed) loses nothing. */
        fun saveProgress(remaining: Int, total: Int, bumps: Int) {
            val level = game.currentLevel ?: return
            val removed = game.removedArrows()
            when (val m = mode) {
                is Mode.Campaign -> {
                    if (removed.isEmpty() && bumps == 0) progress.clearPartial(m.level)
                    else progress.savePartial(m.level, Progress.Partial(Progress.Partial.fingerprint(level), total, bumps, removed))
                }
                is Mode.Random -> {
                    progress.saveRandomPartial(m.size.ordinal, m.seed,
                        Progress.Partial(Progress.Partial.fingerprint(level), total, bumps, removed))
                }
            }
        }

        /** Saved progress for [m] if it fits [level]'s board. */
        fun savedFor(m: Mode, level: Level): Progress.Partial? = when (m) {
            is Mode.Campaign -> progress.partial(m.level)
            is Mode.Random -> progress.randomPartial()?.takeIf { it.first == m.size.ordinal && it.second == m.seed }?.third
        }?.takeIf { it.matches(level) }

        fun bind(m: Mode) {
            mode = m
            title.text = when (m) {
                is Mode.Campaign -> "LEVEL ${m.level}"
                is Mode.Random -> "RANDOM  ·  ${m.size.label.uppercase()}"
            }
            val t = (m as? Mode.Campaign)?.level?.let { tutorialTip(it) }
            tip.text = t ?: ""
            tip.visibility = if (t == null) View.INVISIBLE else View.VISIBLE
            game.reduceMotion = progress.reduceMotion
            game.debugOverlay = progress.debugOverlay
            game.levelProgress = when (m) {
                is Mode.Campaign -> (m.level - 1) / (LevelCatalog.COUNT - 1f)
                is Mode.Random -> m.size.ordinal / (RandomSize.entries.size - 1f)
            }
            game.showcase = m is Mode.Campaign && m.level % 25 == 0
        }

        /** Removes the win card and un-blurs the board. */
        fun dismissOverlay() {
            val o = overlay ?: return
            overlay = null
            o.animate().alpha(0f).setDuration(180).withEndAction { frame.removeView(o) }.start()
            blur(game, false)
        }
    }

    private fun showGame(mode: Mode, level: Level, fromWindowRect: RectF?) {
        val existing = gameScreen
        if (existing != null && current === existing.frame) {
            // Same screen: let the new board grow out of the old one.
            existing.dismissOverlay()
            existing.bind(mode)
            val from = existing.game.boardRectOnScreen(RectF())
            val saved = existing.savedFor(mode, level)
            existing.game.setLevel(level, from, saved?.removed, saved?.bumps ?: 0)
            onBack = { existing.goBack() }
            rememberResume(mode)
            sfx.whoosh()
            return
        }
        val gs = GameScreen()
        gs.bind(mode)
        setScreen(gs.frame) { gs.goBack() }
        gameScreen = gs
        rememberResume(mode)
        // Wait for layout so the transition source can be mapped into the board's coordinates.
        gs.game.post {
            val from = fromWindowRect?.let { r ->
                val g = windowRect(gs.game)
                RectF(r).apply { offset(-g.left, -g.top) }
            }
            val saved = gs.savedFor(mode, level)
            gs.game.setLevel(level, from, saved?.removed, saved?.bumps ?: 0)
        }
    }

    private fun rememberResume(mode: Mode) {
        progress.resume = when (mode) {
            is Mode.Campaign -> "level:${mode.level}"
            is Mode.Random -> "random"
        }
    }

    private fun tutorialTip(level: Int): String? = when (level) {
        1 -> "Tap an arrow to send it flying.\nIt can only escape if its path is clear."
        2 -> "Blocked? It just bounces back.\nNo lives, no failing. Take your time."
        3 -> "Arrows slide along their own body.\nOnly the way ahead of the head matters."
        4 -> "Stuck? Tap the bulb for a hint."
        6 -> "Press and hold an arrow to see its path."
        10 -> "Big board? Pinch or double-tap to zoom,\nand drag with one finger to look around."
        else -> null
    }

    private fun blur(v: View, on: Boolean) {
        if (Build.VERSION.SDK_INT < 31 || reduce) return
        if (!on) { v.setRenderEffect(null); return }
        ValueAnimator.ofFloat(0.1f, 22f).apply {
            duration = 420
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val r = it.animatedValue as Float
                v.setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
            }
        }.start()
    }

    private fun showWin(gs: GameScreen, bumps: Int) {
        val mode = gs.mode
        val blurred = Build.VERSION.SDK_INT >= 31 && !reduce
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(if (blurred) 0x99000000.toInt() else Palette.SCRIM)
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
        var star: StarView? = null
        if (perfect) {
            star = StarView(this)
            card.addView(star, LinearLayout.LayoutParams(px(64), px(64)).apply { bottomMargin = px(6) })
        }
        card.addView(text(
            if (mode is Mode.Campaign) "LEVEL ${mode.level}" else "RANDOM  ·  ${(mode as Mode.Random).size.label.uppercase()}",
            11f, Palette.TEXT_DIM, medium,
        ).apply { gravity = Gravity.CENTER; letterSpacing = 0.3f })
        card.addView(text("Cleared", 40f, Palette.TEXT, light).apply {
            gravity = Gravity.CENTER; setPadding(0, px(6), 0, px(6))
        })
        card.addView(text(
            if (perfect) "perfect, no bumps" else "$bumps bump" + if (bumps == 1) "" else "s",
            14f, if (perfect) Palette.GOLD else Palette.TEXT_DIM,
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
        gs.frame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        gs.overlay = overlay
        blur(gs.game, true)
        overlay.alpha = 0f
        overlay.animate().alpha(1f).setDuration(260).start()
        // Card contents rise in one after another.
        for (i in 0 until card.childCount) {
            val child = card.getChildAt(i)
            child.alpha = 0f
            if (!reduce) child.translationY = 14 * dp
            child.animate().alpha(1f).translationY(0f).setStartDelay(120L + i * 55L).setDuration(300)
                .setInterpolator(DecelerateInterpolator()).start()
        }
        star?.play(if (reduce) 0L else 260L)
        onBack = { showMenu() }
    }

    // --------------------------------------------------------------- widgets

    private fun settingsTitle() = if (progress.debugOverlay) "SETTINGS  ·  FRAME TIMES ON" else "SETTINGS"

    /** Colours every ★ in [s] (stars are the one place gold appears). */
    private fun goldStars(s: String, color: Int): CharSequence {
        val sp = SpannableString(s)
        var i = s.indexOf('★')
        while (i >= 0) {
            sp.setSpan(ForegroundColorSpan(color), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            i = s.indexOf('★', i + 1)
        }
        return sp
    }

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
        background = RippleDrawable(ColorStateList.valueOf(if (primary) 0x22000000 else 0x1AFFFFFF), shape, mask)
        isClickable = true
        pressSpring()
        setOnClickListener { sfx.tap(); onClick() }
    }

    private fun icon(kind: IconView.Kind, onClick: () -> Unit) = IconView(this, kind).apply {
        layoutParams = LinearLayout.LayoutParams(px(44), px(44)).apply { marginStart = px(8) }
        pressSpring()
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
