package com.theprobyte.arrowgame

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Checks this repo's GitHub Releases for a newer build, downloads it and installs it over
 * the game (progress is kept: it is the same app, signed with the same key).
 *
 * CI publishes every build on the default branch as a release tagged "build-N", where N is
 * the commit count, the same number the app uses as its versionCode. On Android 12+ the
 * install needs no extra tap once "Install unknown apps" is allowed for the game.
 * The releases must be readable without signing in, i.e. the repository must be public.
 */
object Updater {
    private const val REPO = "https://api.github.com/repos/TheProbyte/ArrowGame"
    private const val LATEST = "$REPO/releases/latest"
    private const val EVERY_MS = 6L * 60 * 60 * 1000

    @Volatile private var busy = false

    /** A newer build on GitHub: its number, where its APK is, and what's new in it. */
    class Found(val build: Long, val url: String, val notes: List<String> = emptyList())

    /** The newest build seen on the last check, when it is newer than this one. */
    @Volatile var found: Found? = null
        private set

    fun build(ctx: Context): Long = ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode

    fun versionName(ctx: Context): String = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    /** The "What's new" bullet lines CI writes into a release's notes. */
    fun notesFrom(body: String): List<String> {
        val lines = body.lines()
        val start = lines.indexOfFirst { it.trim().equals("## What's new", ignoreCase = true) }
        if (start < 0) return emptyList()
        return lines.drop(start + 1).takeWhile { !it.startsWith("## ") }
            .map { it.trim() }.filter { it.startsWith("- ") }.map { it.removePrefix("- ").trim() }.filter { it.isNotEmpty() }
    }

    /** The build number in a release tag like "build-42", or 0. */
    fun buildFromTag(tag: String): Long = tag.substringAfter("build-", "").toLongOrNull() ?: 0L

    /**
     * Looks for a newer build. With [report] (from Settings) it says what it found; on its own
     * it runs at most every few hours and only tells [onFound]. Results arrive on the main thread.
     */
    fun check(ctx: Context, force: Boolean, report: ((String) -> Unit)? = null, onFound: ((Found) -> Unit)? = null) {
        val app = ctx.applicationContext
        val prefs = app.getSharedPreferences("updates", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("last_check", 0L) < EVERY_MS) {
            found?.let { f -> onFound?.invoke(f) }
            return
        }
        if (busy) return
        busy = true
        prefs.edit().putLong("last_check", now).apply()
        val main = Handler(Looper.getMainLooper())
        report?.invoke("Checking…")
        Thread {
            try {
                val json = JSONObject(get(LATEST))
                val remote = buildFromTag(json.optString("tag_name"))
                val mine = build(app)
                if (remote <= mine) {
                    found = null
                    main.post { report?.invoke("You're on the latest version (build $mine).") }
                } else {
                    val assets = json.getJSONArray("assets")
                    var url: String? = null
                    for (i in 0 until assets.length()) {
                        val a = assets.getJSONObject(i)
                        if (a.optString("name").endsWith(".apk")) url = a.optString("browser_download_url")
                    }
                    if (url == null) throw IllegalStateException("no apk")
                    val f = Found(remote, url, notesFrom(json.optString("body")))
                    found = f
                    main.post {
                        report?.invoke("Build $remote is ready.")
                        onFound?.invoke(f)
                    }
                }
            } catch (e: Exception) {
                main.post { report?.invoke("Couldn't reach the updates page.") }
            } finally {
                busy = false
            }
        }.start()
    }

    /** Downloads [f] and installs it over the game, which then restarts on its own. */
    fun update(ctx: Context, f: Found, report: (String) -> Unit) {
        if (busy) return
        busy = true
        val app = ctx.applicationContext
        val main = Handler(Looper.getMainLooper())
        report("Downloading build ${f.build}…")
        Thread {
            try {
                val file = File(app.cacheDir, "update.apk")
                download(f.url, file)
                main.post { install(app, file, report) }
            } catch (e: Exception) {
                main.post { report("The download didn't finish. Try again in a moment.") }
            } finally {
                busy = false
            }
        }.start()
    }

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "ArrowUnwind")
        c.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.instanceFollowRedirects = true
        return c
    }

    private fun get(url: String): String {
        val c = open(url)
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    private fun download(url: String, to: File) {
        var c = open(url)
        // Follow GitHub's redirect to its file host by hand, in case the hop isn't followed.
        var hops = 0
        while (c.responseCode in 300..399 && hops < 5) {
            val next = c.getHeaderField("Location") ?: break
            c.disconnect()
            c = open(next)
            hops++
        }
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            c.inputStream.use { input -> to.outputStream().use { input.copyTo(it) } }
        } finally {
            c.disconnect()
        }
    }

    private fun install(ctx: Context, apk: File, report: (String) -> Unit) {
        if (!ctx.packageManager.canRequestPackageInstalls()) {
            report("Allow Arrow Unwind to install updates, then tap Update again.")
            val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(i) } catch (_: Exception) { }
            return
        }
        try {
            val installer = ctx.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= 31) {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("update.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val status = Intent(ctx, InstallReceiver::class.java)
                val pending = PendingIntent.getBroadcast(
                    ctx, id, status, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                session.commit(pending.intentSender)
            }
            report("Installing… the game restarts by itself in a moment.")
        } catch (e: Exception) {
            report("The update didn't install.")
        }
    }
}

/** Receives the installer's result: shows the system's confirm screen if Android still wants a tap. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try { context.startActivity(confirm) } catch (_: Exception) { }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error"
                Toast.makeText(context, "Update didn't install: $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}
