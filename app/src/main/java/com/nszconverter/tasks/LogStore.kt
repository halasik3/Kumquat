package com.nszconverter.tasks

import android.content.Context
import java.io.File

/**
 * Every finished job's log, written as a text file in the app's storage. Unlike History these stay after
 * the app is closed — the newest [KEEP] are kept — so a log can still be sent after a crash or a restart.
 */
object LogStore {
    private const val KEEP = 200

    fun dir(ctx: Context) = File(ctx.filesDir, "logs").apply { mkdirs() }

    fun save(ctx: Context, t: TaskQueue.Task) {
        runCatching {
            File(dir(ctx), logFileName(t)).writeText(TaskQueue.report(t))
            list(ctx).drop(KEEP).forEach { it.delete() }
        }
    }

    /** Newest first. */
    fun list(ctx: Context): List<File> = dir(ctx).listFiles { f -> f.isFile && f.name.endsWith(".txt") }.orEmpty().sortedByDescending { it.lastModified() }
}
