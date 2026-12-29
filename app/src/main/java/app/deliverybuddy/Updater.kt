package app.deliverybuddy

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

object Versions {
    /** True if [tag] ("v1.2", "1.10.1") is a higher version than [current]. False if either can't be read. */
    fun newer(tag: String, current: String): Boolean {
        val a = parts(tag) ?: return false
        val b = parts(current) ?: return false
        for (i in 0 until maxOf(a.size, b.size)) {
            val d = (a.getOrElse(i) { 0 }).compareTo(b.getOrElse(i) { 0 })
            if (d != 0) return d > 0
        }
        return false
    }

    private fun parts(v: String): List<Int>? =
        Regex("""^[vV]?(\d{1,6}(?:\.\d{1,6})*)$""").find(v.trim())?.groupValues?.get(1)?.split('.')?.map { it.toInt() }
}

/**
 * Looks for a newer version in the app's GitHub releases, downloads it, and hands it to Android's
 * own installer. Never does anything during a delivery run.
 */
object Updater {
    sealed interface State {
        data object Idle : State
        data object Checking : State
        /** Something to tell the driver, only after asking. */
        data class Note(val text: String) : State
        data class Available(val version: String, val url: String) : State
        data class Downloading(val version: String, val percent: Int?) : State
        data class Ready(val version: String, val file: File) : State
        data class Failed(val version: String, val url: String, val text: String) : State
    }

    private class Refused(message: String) : Exception(message)

    private const val MAX_BYTES = 300L * 1024 * 1024
    private const val AUTO_GAP_MS = 10 * 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    private var lastAuto = 0L

    private val onRun get() = Repo.data.value.run != null
    private fun dir(ctx: Context) = File(ctx.cacheDir, "updates")

    /** Quiet check when the app opens. Says nothing unless there is an update. */
    fun checkOnOpen(ctx: Context) {
        val now = SystemClock.elapsedRealtime()
        if (BuildConfig.UPDATE_FEED.isBlank() || onRun || _state.value != State.Idle || (lastAuto != 0L && now - lastAuto < AUTO_GAP_MS)) return
        lastAuto = now
        check(ctx, asked = false)
    }

    fun check(ctx: Context, asked: Boolean) {
        val app = ctx.applicationContext
        if (_state.value is State.Checking || _state.value is State.Downloading) return
        fun say(t: String) { _state.value = if (asked) State.Note(t) else State.Idle }
        if (BuildConfig.UPDATE_FEED.isBlank()) return say("Updates aren't set up in this version of the app yet.")
        if (!app.online()) return say("There's no internet connection right now. Try again later.")
        _state.value = State.Checking
        scope.launch {
            try {
                val found = withContext(Dispatchers.IO) { dir(app).deleteRecursively(); latest() }
                if (found == null) say("You have the newest version, ${BuildConfig.VERSION_NAME}.") else _state.value = found
            } catch (e: CancellationException) { throw e }
            catch (e: Refused) { say(e.message!!) }
            catch (e: Exception) { say("Couldn't check for updates just now. Try again later.") }
        }
    }

    private fun latest(): State.Available? {
        val c = open(BuildConfig.UPDATE_FEED)
        try {
            when (c.responseCode) {
                200 -> Unit
                404 -> throw Refused("No version has been released yet.")
                403, 429 -> throw Refused("The update site is busy. Try again in an hour.")
                else -> throw IOException("error ${c.responseCode}")
            }
            val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val tag = j.getString("tag_name")
            if (!Versions.newer(tag, BuildConfig.VERSION_NAME)) return null
            val assets = j.optJSONArray("assets") ?: throw JSONException("no files")
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk", ignoreCase = true)) return State.Available(tag.trim().trimStart('v', 'V'), a.getString("browser_download_url"))
            }
            throw Refused("There's a newer version, but its app file is missing.")
        } finally { c.disconnect() }
    }

    fun download(ctx: Context, version: String, url: String) {
        val app = ctx.applicationContext
        if (_state.value is State.Downloading || onRun) return
        if (!app.online()) { _state.value = State.Failed(version, url, "There's no internet connection right now."); return }
        _state.value = State.Downloading(version, null)
        scope.launch {
            _state.value = try {
                State.Ready(version, withContext(Dispatchers.IO) { fetch(app, version, url) })
            } catch (e: CancellationException) { throw e }
            catch (e: Refused) { State.Failed(version, url, e.message!!) }
            catch (e: Exception) { State.Failed(version, url, "The download didn't finish. Check the connection and try again.") }
        }
    }

    private fun fetch(app: Context, version: String, url: String): File {
        val dir = dir(app).apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "update.apk")
        try {
            val c = open(url)
            try {
                if (c.responseCode != 200) throw IOException("error ${c.responseCode}")
                val total = c.contentLengthLong
                if (total > MAX_BYTES) throw Refused("That update file is too big, so it wasn't downloaded.")
                var got = 0L
                c.inputStream.use { from ->
                    file.outputStream().use { to ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = from.read(buf)
                            if (n < 0) break
                            got += n
                            if (got > MAX_BYTES) throw Refused("That update file is too big, so it wasn't downloaded.")
                            to.write(buf, 0, n)
                            if (total > 0) _state.value = State.Downloading(version, (got * 100 / total).toInt())
                        }
                    }
                }
                if (total > 0 && got != total) throw IOException("cut short")
            } finally { c.disconnect() }
            verify(app, file)
            return file
        } catch (e: Exception) { file.delete(); throw e }
    }

    /** Only a newer build of this same app, signed with the same key, may reach the installer. */
    private fun verify(app: Context, file: File) {
        val pm = app.packageManager
        val new = signed { pm.getPackageArchiveInfo(file.path, it) } ?: throw Refused("The downloaded file isn't a working app, so it was deleted.")
        val mine = signed { pm.getPackageInfo(app.packageName, it) } ?: throw Refused("Couldn't check the update, so it was deleted.")
        if (new.first.packageName != app.packageName) throw Refused("The downloaded file is a different app, so it was deleted.")
        if (new.second.isEmpty() || new.second != mine.second) throw Refused("The update isn't signed by the maker of this app, so it was deleted.")
        if (PackageInfoCompat.getLongVersionCode(new.first) <= PackageInfoCompat.getLongVersionCode(mine.first)) throw Refused("The downloaded version isn't newer than this one, so it was deleted.")
    }

    /** The package with its signing certificates, or null if it can't be read. */
    private fun signed(read: (Int) -> PackageInfo?): Pair<PackageInfo, Set<String>>? {
        if (Build.VERSION.SDK_INT >= 28) {
            val p = read(PackageManager.GET_SIGNING_CERTIFICATES)
            val s = p?.signingInfo?.apkContentsSigners
            if (p != null && !s.isNullOrEmpty()) return p to s.map { it.toCharsString() }.toSet()
        }
        @Suppress("DEPRECATION")
        return read(PackageManager.GET_SIGNATURES)?.let { p -> p to p.signatures.orEmpty().filterNotNull().map { it.toCharsString() }.toSet() }
    }

    fun mayInstall(ctx: Context) = ctx.packageManager.canRequestPackageInstalls()

    /** Opens Android's installer. The driver still has to tap Update there. */
    fun install(ctx: Context, file: File): Boolean {
        if (onRun) return false
        if (!file.exists()) { _state.value = State.Idle; return false } // Android cleared the cache
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        return try {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        } catch (e: Exception) { false }
    }

    fun later() { if (_state.value !is State.Downloading) _state.value = State.Idle }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000; readTimeout = 20_000
        setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream")
        setRequestProperty("User-Agent", "DeliveryBuddy")
    }

    fun unknownAppsPage(ctx: Context) = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
}
