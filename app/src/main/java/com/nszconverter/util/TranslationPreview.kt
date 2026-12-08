package com.nszconverter.util

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.util.Locale

/**
 * Settings → Language → Try a translation: a translator picks the strings.xml they're working on and Kumquat shows itself with
 * it at once, no build needed. Texts the file doesn't have stay English. Kept until Stop (the file is copied into the app).
 */
object TranslationPreview {
    @Volatile var strings: Map<String, String> = emptyMap(); private set
    @Volatile var plurals: Map<String, Map<String, String>> = emptyMap(); private set
    val active get() = strings.isNotEmpty() || plurals.isNotEmpty()

    private fun file(ctx: Context) = File(ctx.filesDir, "translation-preview.xml")

    /** On start: the file picked earlier, if any. */
    fun init(ctx: Context) { file(ctx).takeIf { it.isFile }?.let { runCatching { parse(it.readText()) } } }

    /** Loads a picked strings.xml; returns how many texts it has, or throws with what's wrong in it. */
    fun load(ctx: Context, uri: Uri): Int {
        val text = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } ?: error("Can't read that file")
        parse(text)
        if (!active) error("No texts found — is it a strings.xml?")
        file(ctx).writeText(text)
        return strings.size + plurals.size
    }

    fun stop(ctx: Context) { strings = emptyMap(); plurals = emptyMap(); file(ctx).delete() }

    private fun parse(xml: String) {
        val s = HashMap<String, String>(); val p = HashMap<String, Map<String, String>>()
        val x = Xml.newPullParser().apply { setInput(xml.reader()) }
        var name: String? = null; var plural: String? = null; var qty: String? = null; var forms = HashMap<String, String>()
        val buf = StringBuilder()
        while (x.next() != XmlPullParser.END_DOCUMENT) {
            when (x.eventType) {
                XmlPullParser.START_TAG -> when (x.name) {
                    "string" -> { name = x.getAttributeValue(null, "name"); buf.setLength(0) }
                    "plurals" -> { plural = x.getAttributeValue(null, "name"); forms = HashMap() }
                    "item" -> { qty = x.getAttributeValue(null, "quantity"); buf.setLength(0) }
                }
                XmlPullParser.TEXT -> buf.append(x.text)
                XmlPullParser.END_TAG -> when (x.name) {
                    "string" -> { name?.let { s[it] = unescape(buf.toString()) }; name = null }
                    "item" -> { if (plural != null && qty != null) forms[qty!!] = unescape(buf.toString()); qty = null }
                    "plurals" -> { plural?.let { p[it] = forms }; plural = null }
                }
            }
        }
        strings = s; plurals = p
    }

    /** Android's escapes in strings.xml: \' \" \n \t \\, and quotes around the whole text. */
    private fun unescape(t: String): String {
        var v = t.trim()
        if (v.length >= 2 && v.startsWith('"') && v.endsWith('"')) v = v.substring(1, v.length - 1)
        val o = StringBuilder(); var i = 0
        while (i < v.length) {
            val c = v[i]
            if (c == '\\' && i + 1 < v.length) {
                when (val n = v[i + 1]) { 'n' -> o.append('\n'); 't' -> o.append('\t'); else -> o.append(n) }
                i += 2; continue
            }
            o.append(c); i++
        }
        return o.toString()
    }

    /** The text for [id] from the picked file, or null to use Kumquat's own. */
    fun string(res: Resources, id: Int): String? = if (!active) null else runCatching { strings[res.getResourceEntryName(id)] }.getOrNull()

    fun quantity(res: Resources, id: Int, n: Int): String? {
        if (!active) return null
        val forms = runCatching { plurals[res.getResourceEntryName(id)] }.getOrNull() ?: return null
        val loc = res.configuration.locales[0] ?: Locale.getDefault()
        val q = runCatching { android.icu.text.PluralRules.forLocale(loc).select(n.toDouble()) }.getOrDefault(if (n == 1) "one" else "other")
        return forms[q] ?: forms["other"]
    }

    /** The screens' context: its resources answer from the picked file first. */
    fun wrap(base: Context): Context = if (!active) base else object : ContextWrapper(base) {
        private val r by lazy { PreviewResources(base.resources) }
        override fun getResources(): Resources = r
    }

    @Suppress("DEPRECATION")
    private class PreviewResources(private val base: Resources) : Resources(base.assets, base.displayMetrics, base.configuration) {
        override fun getText(id: Int): CharSequence = string(base, id) ?: base.getText(id)
        override fun getString(id: Int): String = string(base, id) ?: base.getString(id)
        override fun getString(id: Int, vararg formatArgs: Any?): String =
            string(base, id)?.let { runCatching { String.format(base.configuration.locales[0], it, *formatArgs) }.getOrDefault(it) } ?: base.getString(id, *formatArgs)
        override fun getQuantityText(id: Int, quantity: Int): CharSequence = quantity(base, id, quantity) ?: base.getQuantityText(id, quantity)
        override fun getQuantityString(id: Int, quantity: Int): String = quantity(base, id, quantity) ?: base.getQuantityString(id, quantity)
        override fun getQuantityString(id: Int, quantity: Int, vararg formatArgs: Any?): String =
            quantity(base, id, quantity)?.let { runCatching { String.format(base.configuration.locales[0], it, *formatArgs) }.getOrDefault(it) }
                ?: base.getQuantityString(id, quantity, *formatArgs)
    }
}
