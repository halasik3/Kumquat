package com.nszconverter.util

import android.content.Context
import java.io.File

/**
 * Kumquat's own title.keys, beside prod.keys: read by the importer (every tool) and merged into what the Eden scan
 * finds. Filled from Settings or Eden installs → Add title keys; lines are merged, one key per rights id.
 */
object TitleKeys {
    fun file(ctx: Context) = File(File(ctx.filesDir, "keys").apply { mkdirs() }, "title.keys")

    fun text(ctx: Context): String = file(ctx).takeIf { it.isFile }?.readText().orEmpty()

    fun count(ctx: Context): Int = parse(text(ctx)).size

    /** Merge [text] (title.keys format: rights_id = key) in; returns how many keys were new. */
    fun add(ctx: Context, text: String): Int {
        val have = parse(text(ctx)).toMutableMap()
        var n = 0
        for ((k, v) in parse(text)) if (have.put(k, v) == null) n++
        file(ctx).writeText(have.entries.joinToString("\n") { "${it.key} = ${it.value}" } + "\n")
        return n
    }

    fun clear(ctx: Context) { file(ctx).delete() }

    private fun parse(t: String): Map<String, String> = t.lineSequence().mapNotNull { l ->
        val p = l.split('=', limit = 2)
        if (p.size != 2) return@mapNotNull null
        val k = p[0].trim().lowercase(); val v = p[1].trim().lowercase()
        if (k.length == 32 && v.length == 32 && (k + v).all { it in '0'..'9' || it in 'a'..'f' }) k to v else null
    }.toMap()
}
