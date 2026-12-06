package com.nszconverter.nup

import android.content.Context
import java.io.File

/**
 * Indexes for "updates without the base file" (cpp nx_basemap.c). One per game and update version, made from that update's file alone:
 * which base ranges the update reuses and where its files sit. A .nup built with that update holds those files, so a later update can read
 * the base data it needs from the .nup instead of the base file. The same for everyone with that update; kept in the app's storage.
 */
object Kmaps {
    /**
     * Documents/Kumquat/indexes on the phone storage (kept when Kumquat is uninstalled or its data cleared, and easy to copy to another
     * device), or the app's own storage without All files access. Indexes made before are moved there once.
     */
    fun dir(ctx: Context): File {
        val inner = File(ctx.filesDir, "kmaps")
        if (com.nszconverter.util.GlobalFolders.allFilesAccess()) {
            val out = File(android.os.Environment.getExternalStorageDirectory(), "Documents/Kumquat/indexes")
            if (out.isDirectory || out.mkdirs()) {
                inner.listFiles()?.forEach { f -> val d = File(out, f.name); if (!d.exists() && !f.renameTo(d)) runCatching { f.copyTo(d); f.delete() } }
                return out
            }
        }
        return inner.apply { mkdirs() }
    }

    fun fileFor(ctx: Context, appId: String, version: Long) = File(dir(ctx), "${appId.lowercase().padStart(16, '0')}-$version.kmap")

    fun has(ctx: Context, appId: String, version: Long) = version > 0 && fileFor(ctx, appId, version).length() > 0

    /**
     * Makes the index of [updateFile] (keys loaded first). Returns the error, or null. Quietly does nothing for an update that carries the whole
     * game (its .nup needs no base anyway). Blocking; reads only the update's tables and file list.
     */
    fun make(ctx: Context, updateFile: String): String? {
        val tmp = File(dir(ctx), "making-${System.nanoTime()}.kmap")
        val e = NupNative.makeKmap(updateFile, tmp.absolutePath)
        if (e.isNotEmpty()) { tmp.delete(); return if (e.contains("carries the whole game")) null else e }
        val head = tmp.bufferedReader().use { it.readLine(); it.readLine() }?.split(' ') ?: run { tmp.delete(); return "the index came out empty" }
        val app = head.getOrNull(1) ?: ""; val ver = head.getOrNull(3)?.toLongOrNull() ?: 0L
        val dst = fileFor(ctx, app, ver)
        dst.delete()
        if (!tmp.renameTo(dst)) { tmp.delete(); return "couldn't save the index" }
        return null
    }
}
