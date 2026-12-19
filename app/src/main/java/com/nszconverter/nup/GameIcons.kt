package com.nszconverter.nup

import android.content.Context
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.chaquo.python.Python
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Game icons, read once from the game's own files and kept in the app's cache: a .nup's meta block (the JPEG the
 * packer stored), or an NSP / NSZ / XCI / XCZ's control data (decrypted with the keys, made a PNG natively).
 * A file with no icon is remembered as such, so it isn't read again until it changes.
 */
object GameIcons {
    private val lock = Mutex()
    /** Decoded icons in memory: the most recent ones, up to 1/16 of the app's memory (they're re-read from the cache files after). */
    private val mem = object {
        private val lru = object : android.util.LruCache<String, ImageBitmap>((Runtime.getRuntime().maxMemory() / 16).toInt().coerceAtLeast(8 shl 20)) {
            override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
        }
        operator fun get(k: String): ImageBitmap? = lru.get(k)
        operator fun set(k: String, v: ImageBitmap) { lru.put(k, v) }
    }
    @Volatile private var keysLoaded = false

    private fun key(f: File) = MessageDigest.getInstance("SHA-1")
        .digest("${f.absolutePath}|${f.length()}|${f.lastModified()}".toByteArray())
        .joinToString("") { "%02x".format(it) }

    /** The icon of [path] (titleId: which title in a multi-game file; "" = the first), or null. Reads files: call from a coroutine. */
    /** The kept picture of a game (by its ID), shared with the device link. */
    fun gameFile(ctx: Context, game: String) = File(File(ctx.cacheDir, "icons").apply { mkdirs() }, "game-${game.lowercase()}.img")

    /** Artwork the user picked for a game: shown instead of anything else. */
    fun customFile(ctx: Context, game: String) = File(File(ctx.cacheDir, "icons").apply { mkdirs() }, "custom-${game.lowercase()}.img")
    /** The picture shown for a game: the user's pick, else the kept one. */
    fun shownFile(ctx: Context, game: String) = customFile(ctx, game).takeIf { it.isFile } ?: gameFile(ctx, game)
    private fun missFile(ctx: Context, game: String) = File(File(ctx.cacheDir, "icons").apply { mkdirs() }, "game-${game.lowercase()}.miss")

    /** Bumped when a game's artwork changes (picked, removed, found online), so shown icons re-read. */
    private val _changed = kotlinx.coroutines.flow.MutableStateFlow(0)
    val changed: kotlinx.coroutines.flow.StateFlow<Int> = _changed

    private const val ONLINE_KEY = "artwork_online"
    fun onlineEnabled(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean(ONLINE_KEY, true)
    fun setOnlineEnabled(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean(ONLINE_KEY, on).apply()
        if (on) retryOnline(ctx)
    }

    /** [src] as a JPEG of at most 512 px into [out] (small enough to travel with a send). */
    private fun saveScaled(src: android.graphics.Bitmap, out: File): Boolean {
        val s = 512f / maxOf(src.width, src.height)
        val b = if (s < 1f) android.graphics.Bitmap.createScaledBitmap(src, (src.width * s).toInt().coerceAtLeast(1), (src.height * s).toInt().coerceAtLeast(1), true) else src
        val tmp = File(out.path + ".tmp")
        tmp.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        return tmp.renameTo(out)
    }

    /** Keeps [uri]'s image as [game]'s artwork. Blocking. */
    fun setCustom(ctx: Context, game: String, uri: android.net.Uri): Boolean = runCatching {
        val src = ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) } ?: return false
        saveScaled(src, customFile(ctx, game)).also { _changed.value++ }
    }.getOrDefault(false)

    /** Keeps an image (e.g. one picked from SteamGridDB) as [game]'s artwork. Blocking. */
    fun setCustom(ctx: Context, game: String, bytes: ByteArray): Boolean = runCatching {
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return false
        saveScaled(src, customFile(ctx, game)).also { _changed.value++ }
    }.getOrDefault(false)

    /** Forget the "not found online" marks, so games are looked up again (e.g. after a SteamGridDB key is added). */
    fun retryOnline(ctx: Context) { File(ctx.cacheDir, "icons").listFiles { f -> f.name.endsWith(".miss") }?.forEach { it.delete() }; _changed.value++ }

    /** Something changed a game's artwork outside these (e.g. written into its .nup): shown icons re-read. */
    fun bump() { _changed.value++ }

    fun removeCustom(ctx: Context, game: String) { customFile(ctx, game).delete(); _changed.value++ }

    /**
     * A game with no artwork of its own: looked up online by its ID (api.nlib.cc, which serves Nintendo's eShop icons).
     * A Switch 2 Edition tries the Switch 1 game's ID too. Not found: not asked again for a week. Blocking.
     */
    private fun fetchOnline(ctx: Context, game: String): Boolean {
        if (!onlineEnabled(ctx)) return false
        val miss = missFile(ctx, game)
        if (miss.isFile && System.currentTimeMillis() - miss.lastModified() < 7L * 24 * 3600 * 1000) return false
        val id = game.uppercase()
        val ids = listOfNotNull(id, if (id.startsWith("04")) "01" + id.drop(2) else null)
        for (t in ids) {
            val bytes = runCatching {
                val c = java.net.URL("https://api.nlib.cc/nx/$t/icon/256").openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 10000
                c.setRequestProperty("User-Agent", "Kumquat")
                try { if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else null } finally { c.disconnect() }
            }.getOrNull() ?: continue
            if (bytes.size in 1..(1 shl 20) && BitmapFactory.decodeByteArray(bytes, 0, bytes.size) != null) {
                gameFile(ctx, game).writeBytes(bytes); miss.delete(); return true
            }
        }
        // SteamGridDB, with the user's key: by the game's name (only a close match is used)
        if (SteamGrid.enabled(ctx)) SteamGrid.nameOf(ctx, game)?.let { n ->
            SteamGrid.autoPick(ctx, n)?.let { b -> BitmapFactory.decodeByteArray(b, 0, b.size) }?.let { bmp ->
                if (saveScaled(bmp, gameFile(ctx, game))) { miss.delete(); return true }
            }
        }
        runCatching { miss.writeText(""); miss.setLastModified(System.currentTimeMillis()) }
        return false
    }

    private fun decodeKept(g: File): ImageBitmap? =
        mem["g" + g.name + g.lastModified()] ?: runCatching { BitmapFactory.decodeFile(g.absolutePath)?.asImageBitmap() }.getOrNull()?.also { mem["g" + g.name + g.lastModified()] = it }

    suspend fun load(ctx: Context, path: String, titleId: String = "", game: String? = null): ImageBitmap? = withContext(Dispatchers.IO) {
        game?.takeIf { it.isNotBlank() }?.let { customFile(ctx, it) }?.takeIf { it.isFile }?.let { c -> decodeKept(c)?.let { return@withContext it } }
        val got = load0(ctx, path, titleId, game)
        if (got != null || game.isNullOrBlank() || !Regex("^[0-9a-fA-F]{16}$").matches(game)) return@withContext got
        // no artwork in the game's files: online, once
        if (fetchOnline(ctx, game.lowercase())) decodeKept(gameFile(ctx, game)) else null
    }

    private suspend fun load0(ctx: Context, path: String, titleId: String = "", game: String? = null): ImageBitmap? = withContext(Dispatchers.IO) {
        val f = File(path)
        // a file that's gone (renamed, deleted): the game's icon kept from an earlier read, for History
        val byGame = game?.takeIf { it.isNotBlank() }?.let { File(File(ctx.cacheDir, "icons").apply { mkdirs() }, "game-${it.lowercase()}.img") }
        if (!f.isFile) return@withContext byGame?.takeIf { it.isFile }?.let { g ->
            mem["g" + g.name] ?: runCatching { BitmapFactory.decodeFile(g.absolutePath)?.asImageBitmap() }.getOrNull()?.also { mem["g" + g.name] = it }
        }
        val k = key(f) + titleId.lowercase()
        mem[k]?.let { return@withContext it }
        val dir = File(ctx.cacheDir, "icons").apply { mkdirs() }
        val img = File(dir, "$k.img"); val none = File(dir, "$k.none")
        if (none.exists()) return@withContext byGame?.takeIf { it.isFile }?.let { g ->
            mem["g" + g.name] ?: runCatching { BitmapFactory.decodeFile(g.absolutePath)?.asImageBitmap() }.getOrNull()?.also { mem["g" + g.name] = it }
        }
        if (!img.exists()) lock.withLock {
            if (img.exists() || none.exists()) return@withLock
            val tmp = File(dir, "$k.tmp")
            val ok = runCatching {
                if (f.extension.equals("nup", true)) {
                    val r = JSONObject(com.nszconverter.util.Py.get().getModule("nup_tools").callAttr("nup_icon", path, tmp.absolutePath).toString())
                    r.optBoolean("found")
                } else {
                    if (!keysLoaded) {
                        val keys = File(ctx.filesDir, "keys/prod.keys")
                        keysLoaded = keys.isFile && NupNative.loadKeys(keys.absolutePath).isEmpty()
                    }
                    keysLoaded && NupNative.icon(path, titleId, tmp.absolutePath).isEmpty()
                }
            }.getOrDefault(false)
            if (ok && tmp.length() > 0) tmp.renameTo(img) else { tmp.delete(); none.createNewFile() }
        }
        if (!img.exists()) return@withContext byGame?.takeIf { it.isFile }?.let { g ->
            mem["g" + g.name] ?: runCatching { BitmapFactory.decodeFile(g.absolutePath)?.asImageBitmap() }.getOrNull()?.also { mem["g" + g.name] = it }
        }
        if (byGame != null && !byGame.isFile) runCatching { img.copyTo(byGame) }
        runCatching { BitmapFactory.decodeFile(img.absolutePath)?.asImageBitmap() }.getOrNull()?.also { mem[k] = it }
    }
}

/** A game's icon as a rounded square, or a controller glyph while it loads or when the file has none. */
@Composable
fun GameIcon(path: String?, modifier: Modifier = Modifier, size: Dp = 40.dp, titleId: String = "", game: String? = null) {
    val ctx = LocalContext.current
    val ch by GameIcons.changed.collectAsState()
    val bmp by produceState<ImageBitmap?>(null, path, titleId, game, ch) { value = (path ?: "").let { GameIcons.load(ctx, it, titleId, game) } }
    val shape = RoundedCornerShape(size / 5)
    Box(modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b, null, Modifier.size(size), contentScale = ContentScale.Crop)
        else Icon(Icons.Outlined.SportsEsports, null, Modifier.size(size * 0.55f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
