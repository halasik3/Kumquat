package com.nszconverter.nup

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * The base game's own bytes outside its files (RomFS tables, padding, hash levels), saved whenever the base file is at hand (cpp nx_basemap.c
 * nximport_make_gaps). With them, a later update without the base file reads exact bytes instead of guessing zeros. They are game data, so they
 * stay in the app's internal storage only: not in Documents/Kumquat next to the shareable indexes, and not in backups (data_extraction_rules.xml).
 * Losing them (uninstall, clear data) only means guessing again, checked by the update's hashes.
 */
object BaseGaps {
    private fun dir(ctx: Context) = File(ctx.filesDir, "basegaps").apply { mkdirs() }

    fun fileFor(ctx: Context, appId: String) = File(dir(ctx), "${appId.lowercase().padStart(16, '0')}.kgap")

    /** Saves them from [baseFile] (keys loaded first); quietly does nothing for a file without a base game. Returns the error, or null. Blocking. */
    fun make(ctx: Context, baseFile: String): String? {
        val tmp = File(dir(ctx), "making-${System.nanoTime()}.kgap")
        val r = runCatching { JSONObject(NupNative.makeGaps(baseFile, tmp.absolutePath)) }.getOrElse { tmp.delete(); return it.message }
        if (r.has("error")) { tmp.delete(); return r.getString("error").takeUnless { it.startsWith("no base game") } }
        val dst = fileFor(ctx, r.optString("title"))
        dst.delete()
        if (!tmp.renameTo(dst)) { tmp.delete(); return "couldn't save them" }
        return null
    }

    /** For the next index loaded (setVbase / vbaseCheck): this game's saved bytes, if any. */
    fun use(ctx: Context, appId: String) = NupNative.vbaseGaps(fileFor(ctx, appId).takeIf { it.length() > 24 }?.absolutePath ?: "")
}
