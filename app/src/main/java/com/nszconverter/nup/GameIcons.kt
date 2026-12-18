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

    suspend fun load(ctx: Context, path: String, titleId: String = "", game: String? = null): ImageBitmap? = withContext(Dispatchers.IO) {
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
    val bmp by produceState<ImageBitmap?>(null, path, titleId, game) { value = (path ?: "").let { GameIcons.load(ctx, it, titleId, game) } }
    val shape = RoundedCornerShape(size / 5)
    Box(modifier.size(size).clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b, null, Modifier.size(size), contentScale = ContentScale.Crop)
        else Icon(Icons.Outlined.SportsEsports, null, Modifier.size(size * 0.55f), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
