package com.nszconverter.util

import android.content.Context

/**
 * Text from strings.xml for code that isn't a screen (view models, the queue, notifications), in the app's language.
 * Logs keep their English line next to it (log(english, Tr.s(...))), so bug reports stay readable.
 */
object Tr {
    lateinit var ctx: Context
    private val res get() = TranslationPreview.wrap(ctx).resources   // a translation being tried (Settings → Language) comes first
    fun s(id: Int, vararg args: Any?): String = if (!::ctx.isInitialized) "" else res.getString(id, *args.map { it ?: "" }.toTypedArray())
    fun p(id: Int, n: Int, vararg args: Any?): String = if (!::ctx.isInitialized) "" else
        res.getQuantityString(id, n, *(if (args.isEmpty()) arrayOf<Any>(n) else args.map { it ?: "" }.toTypedArray()))
}

/** An error to show: [shown] in the app's language on screen (and History's card), [en] in the job's log. */
class UserError(val en: String, val shown: String) : Exception(en)

fun fail(en: String, shown: String): Nothing = throw UserError(en, shown)

/** What to show for an error: the translated text of a [UserError], else the message itself. */
fun Throwable.shownMessage(): String = (this as? UserError)?.shown ?: message ?: javaClass.simpleName
