package com.nszconverter.nup

import android.content.Context
import java.io.File

/**
 * What game version each DLC needs (its CNMT's RequiredApplicationVersion), remembered whenever Kumquat reads a DLC — from a file, Eden or a
 * build — so the check still works after the DLC's file was cleaned up: a .nup keeps the DLC's data, not that number. Kept next to the indexes
 * (Documents/Kumquat), one "titleid version required" per line.
 */
object DlcNeeds {
    private var cache: MutableMap<String, Long>? = null
    private fun file(ctx: Context) = File(Kmaps.dir(ctx).parentFile ?: Kmaps.dir(ctx), "dlc-needs.tsv")
    private fun key(tid: String, ver: Long) = "${tid.lowercase()} $ver"

    @Synchronized private fun load(ctx: Context): MutableMap<String, Long> = cache ?: mutableMapOf<String, Long>().also { m ->
        runCatching { file(ctx).forEachLine { l -> l.split(' ').takeIf { it.size == 3 }?.let { m[key(it[0], it[1].toLong())] = it[2].toLong() } } }
        cache = m
    }

    /** Adds (title id, version, required) entries; 0 = unknown, not stored. */
    @Synchronized fun remember(ctx: Context, items: List<Triple<String, Long, Long>>) {
        val m = load(ctx); var changed = false
        for ((t, v, r) in items) if (r > 0 && m[key(t, v)] != r) { m[key(t, v)] = r; changed = true }
        if (changed) runCatching { file(ctx).writeText(m.entries.joinToString("\n") { "${it.key} ${it.value}" } + "\n") }
    }

    /** The version this DLC needs: that exact version's, else the highest known for the title; null unknown. */
    fun needs(ctx: Context, titleId: String, version: Long): Long? {
        val m = load(ctx)
        m[key(titleId, version)]?.let { return it }
        val p = titleId.lowercase() + " "
        return m.filterKeys { it.startsWith(p) }.values.maxOrNull()
    }
}
