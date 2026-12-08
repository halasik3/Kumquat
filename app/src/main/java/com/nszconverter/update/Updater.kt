package com.nszconverter.update

import com.nszconverter.R
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.nszconverter.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates from the newest published version release (vX.Y.Z — GitHub's "Latest" release, never the rolling
 * "latest" pre-release of every push, which is for testing): CI publishes Kumquat.apk with a version.json
 * ({"versionCode", "versionName", "commit"}). The app compares versionCode with its own, downloads the
 * APK into its cache and hands it to Android's installer, which updates in place when the APK is
 * signed with the same key (release builds signed from the repo's secrets).
 */
object Updater {
    private const val BASE = "https://github.com/halasik3/Kumquat/releases/latest/download/"
    private const val DAY = 24L * 3600 * 1000

    data class Release(val versionCode: Int, val versionName: String, val commit: String, val signed: Boolean)

    sealed class State {
        data object Idle : State()
        data object Checking : State()
        data object UpToDate : State()
        data class Available(val r: Release) : State()
        data class Downloading(val r: Release, val fraction: Float) : State()
        data class Ready(val r: Release, val apk: File) : State()
        data class Failed(val message: String) : State()
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state = _state.asStateFlow()

    val current get() = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("updates", Context.MODE_PRIVATE)

    private fun open(url: String): HttpURLConnection {
        var u = URL(url)
        repeat(5) {
            val c = u.openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 30000
            c.instanceFollowRedirects = false
            c.setRequestProperty("User-Agent", "Kumquat/${BuildConfig.VERSION_NAME}")
            val code = c.responseCode
            if (code in 300..399) { u = URL(u, c.getHeaderField("Location")); c.disconnect(); return@repeat }
            if (code != 200) { c.disconnect(); error("HTTP $code") }
            return c
        }
        error("too many redirects")
    }

    /** Looks for a newer build. quiet: on app start, at most once a day, no "up to date" message. */
    suspend fun check(ctx: Context, quiet: Boolean = false): State = withContext(Dispatchers.IO) {
        if (quiet && System.currentTimeMillis() - prefs(ctx).getLong("checked", 0) < DAY) return@withContext _state.value
        if (_state.value is State.Downloading) return@withContext _state.value
        if (!quiet) _state.value = State.Checking
        val s = runCatching {
            val o = open(BASE + "version.json").inputStream.use { JSONObject(it.readBytes().decodeToString()) }
            prefs(ctx).edit().putLong("checked", System.currentTimeMillis()).apply()
            val r = Release(o.getInt("versionCode"), o.optString("versionName"), o.optString("commit"), o.optBoolean("signed"))
            // an unsigned (throwaway-key) build can't install over this one: not offered
            if (r.versionCode > BuildConfig.VERSION_CODE && r.signed) State.Available(r) else State.UpToDate
        }.getOrElse { if (it.message == "HTTP 404") State.UpToDate else State.Failed(com.nszconverter.util.Tr.s(R.string.msg_couldn_t_check_for_updates_1, it.message)) }   // a release from before version.json was attached
        if (quiet && s !is State.Available) return@withContext _state.value
        _state.value = s
        s
    }

    suspend fun download(ctx: Context, r: Release) = withContext(Dispatchers.IO) {
        _state.value = State.Downloading(r, 0f)
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val apk = File(dir, "Kumquat-${r.versionCode}.apk")
        runCatching {
            val c = open(BASE + "Kumquat.apk")
            val total = c.contentLengthLong
            c.inputStream.use { inp ->
                apk.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16); var done = 0L; var last = 0L
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        if (total > 0 && done - last > (1 shl 20)) { last = done; _state.value = State.Downloading(r, done.toFloat() / total) }
                    }
                }
            }
            if (total > 0 && apk.length() != total) error("download incomplete")
            _state.value = State.Ready(r, apk)
        }.onFailure { apk.delete(); _state.value = State.Failed(com.nszconverter.util.Tr.s(R.string.msg_download_failed_1_s, it.message)) }
    }

    /** Android's installer for the downloaded APK (asks for "install unknown apps" first if needed). */
    fun install(ctx: Context, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", apk)
        ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun dismiss() { _state.value = State.Idle }
}
