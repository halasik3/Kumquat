package com.nszconverter.util

import android.content.Context
import android.os.Build
import android.os.LocaleList
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

/**
 * Kumquat's own language picker (Settings → Language): only the languages Kumquat really has. Android 13+ keeps the choice
 * itself (per-app language); older Android gets it from here when the app starts ([wrap]).
 */
object Lang {
    private const val PREFS = "language"

    /** Language tags Kumquat has texts for, from the list the build makes out of the values-xx folders. */
    fun available(ctx: Context): List<String> {
        val tags = mutableListOf<String>()
        runCatching {
            val id = ctx.resources.getIdentifier("_generated_res_locale_config", "xml", ctx.packageName)
            if (id != 0) ctx.resources.getXml(id).use { x ->
                while (x.next() != XmlPullParser.END_DOCUMENT)
                    if (x.eventType == XmlPullParser.START_TAG && x.name == "locale")
                        x.getAttributeValue("http://schemas.android.com/apk/res/android", "name")?.let { tags += it }
            }
        }
        if (tags.none { it.startsWith("en") }) tags.add(0, "en-US")
        return tags.distinct()
    }

    /** The chosen language, or "" for the phone's language. */
    fun current(ctx: Context): String =
        if (Build.VERSION.SDK_INT >= 33) ctx.getSystemService(android.app.LocaleManager::class.java).applicationLocales.toLanguageTags()
        else ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("tag", "").orEmpty()

    /** Sets it ("" = phone's language). Android 13+ restarts the screens itself; older ones need [activity] recreated. */
    fun set(ctx: Context, tag: String, activity: android.app.Activity?) {
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.getSystemService(android.app.LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
        } else {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("tag", tag).commit()
            activity?.recreate()
        }
    }

    /** A language's name in itself, e.g. "简体中文 (中国)" or "English (United States)". */
    fun name(tag: String): String {
        when (script(tag)) { "zh-Hans" -> return "简体中文"; "zh-Hant" -> return "繁體中文" }
        val l = Locale.forLanguageTag(tag)
        return l.getDisplayName(l).replaceFirstChar { it.titlecase(l) }
    }

    /** Its name in English, e.g. "Chinese (Simplified)". */
    fun english(tag: String): String = Locale.forLanguageTag(script(tag) ?: tag).getDisplayName(Locale.ENGLISH)

    /** Chinese goes by its writing, not its country: zh-CN → Simplified, zh-TW → Traditional. */
    private fun script(tag: String): String? = when (tag.lowercase()) {
        "zh-cn", "zh-sg", "zh-hans" -> "zh-Hans"
        "zh-tw", "zh-hk", "zh-mo", "zh-hant" -> "zh-Hant"
        else -> null
    }

    /** Older Android: the app and its screens in the chosen language. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return base
        val tag = base.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("tag", "").orEmpty()
        if (tag.isEmpty()) return base
        val l = Locale.forLanguageTag(tag)
        Locale.setDefault(l)
        val c = android.content.res.Configuration(base.resources.configuration).apply { setLocales(LocaleList(l)) }
        return base.createConfigurationContext(c)
    }
}
