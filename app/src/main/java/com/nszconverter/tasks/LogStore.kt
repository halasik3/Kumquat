package com.nszconverter.tasks

import android.content.Context
import java.io.File

/**
 * Every finished job's log, written as a text file in the app's storage and kept when the app closes: this is History.
 * Repacks keep the newest [KEEP_REPACKS], deletions (Clean up, removing from Eden) the newest [KEEP_CLEANUP] on their own,
 * so a busy week of builds never pushes the record of what was deleted out.
 */
object LogStore {
    private const val KEEP_REPACKS = 300
    private const val KEEP_CLEANUP = 500

    fun dir(ctx: Context) = File(ctx.filesDir, "logs").apply { mkdirs() }

    /** A job that deleted something: Clean up, removing from Eden, deleting base game files. */
    fun isCleanup(kind: String, title: String) =
        kind == "CLEANUP" || title.startsWith("Remove ") || title.startsWith("Delete ") || title.startsWith("Clean up")

    fun save(ctx: Context, t: TaskQueue.Task) {
        runCatching {
            File(dir(ctx), logFileName(t)).writeText(TaskQueue.report(t))
            val (clean, rest) = entries(ctx).partition { it.cleanup }
            clean.drop(KEEP_CLEANUP).forEach { it.file.delete() }
            rest.drop(KEEP_REPACKS).forEach { it.file.delete() }
            synchronized(cache) { cache.keys.retainAll(dir(ctx).list().orEmpty().toSet()) }
        }
    }

    /** Newest first. */
    fun list(ctx: Context): List<File> = dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".txt") }.orEmpty().sortedByDescending { it.lastModified() }

    /** One finished job, read from its log's header (cached by file name and size). */
    data class Entry(
        val file: File, val id: String, val title: String, val kind: String, val result: String,
        val before: Long, val after: Long, val started: Long?, val finished: Long, val game: String?, val output: String?,
        /** The line that explains a failure ("✗ …"), shown on the card. */
        val error: String?,
    ) {
        val cleanup get() = isCleanup(kind, title)
        val failed get() = result == "FAILED"
        val saved get() = if (result == "DONE" && before > after && after > 0) before - after else 0L
        /** For deletion records: "Freed about 23.4 GB". */
        val freed: String? get() = lines.lastOrNull { it.contains("Freed about ") }?.substringAfter("Freed about ")
        internal var lines: List<String> = emptyList()
    }

    private val cache = HashMap<String, Pair<Long, Entry>>()

    fun entries(ctx: Context): List<Entry> = list(ctx).mapNotNull { entry(it) }

    fun entry(f: File): Entry? {
        synchronized(cache) { cache[f.name]?.takeIf { it.first == f.length() }?.let { return it.second } }
        val e = runCatching { parse(f) }.getOrNull() ?: return null
        synchronized(cache) { cache[f.name] = f.length() to e }
        return e
    }

    private val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)

    private fun parse(f: File): Entry {
        val all = f.readLines()
        val head = all.takeWhile { it.isNotBlank() }
        fun field(k: String) = head.firstOrNull { it.startsWith("$k: ") }?.removePrefix("$k: ")?.trim()
        val kr = field("Kind").orEmpty()
        val kind = kr.substringBefore("   Result:").trim()
        val result = kr.substringAfter("Result: ", "").trim()
        val size = field("Size")?.removeSuffix(" bytes")?.split(" → ")
        val times = head.firstOrNull { it.startsWith("Added: ") }.orEmpty()
        fun time(k: String) = Regex("$k: (\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d)").find(times)?.groupValues?.get(1)?.let { runCatching { stamp.parse(it)?.time }.getOrNull() }
        val body = all.drop(head.size).map { it.replace(Regex("^\\[\\d\\d:\\d\\d:\\d\\d] "), "") }
        return Entry(
            f, field("Id") ?: f.name, field("Job") ?: f.name, kind, result,
            size?.getOrNull(0)?.toLongOrNull() ?: 0, size?.getOrNull(1)?.toLongOrNull() ?: 0,
            time("Started"), time("Finished") ?: f.lastModified(), field("Game"), field("Output"),
            field("Shown") ?: body.lastOrNull { it.startsWith("✗ ") }?.removePrefix("✗ "),
        ).also { it.lines = body }
    }

    /** The log's lines (no header), for the viewer and for search. */
    fun lines(e: Entry): List<String> = e.lines

    fun delete(ctx: Context, e: Entry) { e.file.delete(); synchronized(cache) { cache.remove(e.file.name) } }
}
