package com.nszconverter.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nszconverter.R
import com.nszconverter.ui.components.readableWidth
import com.nszconverter.ui.repack.BackArrow
import com.nszconverter.util.Lang

/** Settings → Language: the phone's language, or one of the languages Kumquat has. */
@Composable
fun LanguageScreen(padding: PaddingValues, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val langs = remember { Lang.available(ctx) }
    var current by remember { mutableStateOf(Lang.current(ctx)) }
    fun activity(): android.app.Activity? {
        var x: android.content.Context? = ctx
        while (x is android.content.ContextWrapper) { if (x is android.app.Activity) return x; x = x.baseContext }
        return null
    }
    fun pick(tag: String) { current = tag; Lang.set(ctx, tag, activity()) }

    Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.readableWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
                BackArrow(onBack)
                Text(stringResource(R.string.settings_language), style = MaterialTheme.typography.titleLarge)
            }
            LangRow(stringResource(R.string.language_phone), null, current.isEmpty()) { pick("") }
            for (t in langs) {
                val selected = current.isNotEmpty() && (current == t || current.substringBefore(',') == t)
                val english = java.util.Locale.forLanguageTag(t).getDisplayName(java.util.Locale.ENGLISH)
                // a machine translation says so here ("MTL by …, not proof-read"), from its own strings.xml
                val note = remember(t) { runCatching {
                    val c = android.content.res.Configuration(ctx.resources.configuration).apply { setLocale(java.util.Locale.forLanguageTag(t)) }
                    ctx.createConfigurationContext(c).getString(R.string.language_note)
                }.getOrDefault("") }
                val sub = listOfNotNull(english.takeIf { it != Lang.name(t) }, note.takeIf { it.isNotBlank() }).joinToString(" · ")
                LangRow(Lang.name(t), sub.ifEmpty { null }, selected) { pick(t) }
            }
            Text(stringResource(R.string.language_more), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
        }
    }
}

@Composable
private fun LangRow(name: String, sub: String?, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
