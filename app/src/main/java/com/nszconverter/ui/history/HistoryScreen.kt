package com.nszconverter.ui.history

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nszconverter.nup.GameIcon
import com.nszconverter.tasks.LogStore
import com.nszconverter.tasks.TaskQueue
import com.nszconverter.tasks.shareLogFile
import com.nszconverter.ui.theme.Amber
import com.nszconverter.util.ago
import com.nszconverter.util.dayLabel
import com.nszconverter.util.durationText
import com.nszconverter.util.humanBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Which half of History: what was made, or what was deleted. */
enum class HistoryKind { REPACKS, CLEANUP }

/**
 * Finished jobs, kept when the app closes (their logs, see [LogStore]): searchable, grouped by day, each card opening into its log.
 * Repacks show the game, the sizes and what to do next; Clean up shows every deleted file with why it went.
 */
@Composable
fun HistoryPane(kind: HistoryKind, onShowInLibrary: (String) -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val tasks by TaskQueue.tasks.collectAsStateWithLifecycle()
    val finishedNow = tasks.count { !it.active }
    var refresh by remember { mutableIntStateOf(0) }
    var query by rememberSaveable(kind) { mutableStateOf("") }
    var failedOnly by rememberSaveable(kind) { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val all by produceState<List<LogStore.Entry>?>(null, refresh, finishedNow, kind) {
        value = withContext(Dispatchers.IO) { LogStore.entries(ctx).filter { (kind == HistoryKind.CLEANUP) == it.cleanup } }
    }
    var toSave by remember { mutableStateOf<File?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val f = toSave
        if (uri != null && f != null) runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
            Toast.makeText(ctx, com.nszconverter.util.Tr.s(R.string.msg_log_saved), Toast.LENGTH_SHORT).show()
        }.onFailure { Toast.makeText(ctx, com.nszconverter.util.Tr.s(R.string.msg_couldn_t_save_1_s, it.message), Toast.LENGTH_LONG).show() }
        toSave = null
    }

    val list = all ?: return
    val q = query.trim().lowercase()
    val shown = list.filter { e ->
        (!failedOnly || e.failed) && (q.isEmpty() || e.title.lowercase().contains(q) || LogStore.lines(e).any { it.lowercase().contains(q) })
    }

    if (list.isEmpty()) { EmptyHistory(kind, modifier); return }

    val full: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope) -> androidx.compose.foundation.lazy.grid.GridItemSpan =
        { androidx.compose.foundation.lazy.grid.GridItemSpan(it.maxLineSpan) }
    // one column in portrait, two or more in landscape
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(minSize = 380.dp),
        modifier = modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(span = full) { Column {
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth().padding(top = 4.dp),
                placeholder = { Text(if (kind == HistoryKind.REPACKS) stringResource(R.string.history_search_games_or_files) else stringResource(R.string.history_search_deleted_files)) },
                leadingIcon = { Icon(Icons.Outlined.Search, null) },
                trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, stringResource(R.string.ui_clear_search)) } },
                singleLine = true, shape = MaterialTheme.shapes.extraLarge,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (kind == HistoryKind.REPACKS) {
                    val failed = list.count { it.failed }
                    FilterChip(!failedOnly, { failedOnly = false }, { Text(stringResource(R.string.history_all_1_s, list.size)) })
                    Spacer(Modifier.width(8.dp))
                    if (failed > 0) FilterChip(failedOnly, { failedOnly = true }, { Text(stringResource(R.string.history_failed_1_s, failed)) })
                } else {
                    Text(summaryFreed(list), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { confirmClear = true }) { Text(stringResource(R.string.history_clear_2)) }
            }
            if (kind == HistoryKind.REPACKS) {
                val savedAll by TaskQueue.savedTotalFlow.collectAsStateWithLifecycle()
                if (savedAll > 0) Text(stringResource(R.string.history_1_s_saved_since_you_installed, savedAll.humanBytes()),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        } }
        if (shown.isEmpty()) item(span = full) {
            Text(stringResource(R.string.history_nothing_matches), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 24.dp).fillMaxWidth(), textAlign = TextAlign.Center)
        }
        var day = ""
        shown.forEach { e ->
            val d = e.finished.dayLabel()
            if (d != day) {
                day = d
                item(key = "day-$d-${e.file.name}", span = full) {
                    Text(d.uppercase(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 10.dp, start = 4.dp))
                }
            }
            item(key = e.file.name) {
                if (kind == HistoryKind.REPACKS) RepackCard(e, onShowInLibrary, onSave = { toSave = it.file; save.launch(it.file.name) }, onDeleted = { refresh++ })
                else CleanupCard(e, onSave = { toSave = it.file; save.launch(it.file.name) }, onDeleted = { refresh++ })
            }
        }
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text(if (kind == HistoryKind.REPACKS) stringResource(R.string.history_clear_repack_history) else stringResource(R.string.history_clear_the_record_of_deletions)) },
        text = { Text(com.nszconverter.ui.components.plural(R.plurals.history_clear_entries, list.size)) },
        confirmButton = { TextButton(onClick = { list.forEach { LogStore.delete(ctx, it) }; confirmClear = false; refresh++ }) { Text(stringResource(R.string.history_clear_2)) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.history_cancel)) } },
    )
}

@Composable
private fun summaryFreed(list: List<LogStore.Entry>): String {
    val items = list.sumOf { e -> cleanupItems(e).size }
    return stringResource(R.string.history_deleted_in_runs,
        com.nszconverter.ui.components.plural(R.plurals.history_items_n, items), com.nszconverter.ui.components.plural(R.plurals.history_runs_n, list.size))
}

/** What a tool's kind is called on a card. */
private fun kindLabel(kind: String) = when (kind) {
    "GAME" -> com.nszconverter.util.Tr.s(R.string.tool_game_files); "EDIT" -> com.nszconverter.util.Tr.s(R.string.tool_edit); "FOLDER" -> com.nszconverter.util.Tr.s(R.string.tool_dump_folder)
    "COMPRESS" -> com.nszconverter.util.Tr.s(R.string.tool_compress); "TO_EDEN", "CONVERT" -> com.nszconverter.util.Tr.s(R.string.tool_convert_files)
    "EDEN" -> com.nszconverter.util.Tr.s(R.string.tool_eden_installs); "CLEANUP" -> com.nszconverter.util.Tr.s(R.string.tool_clean_up); else -> kind.lowercase().replaceFirstChar { it.uppercase() }
}

@Composable
private fun EmptyHistory(kind: HistoryKind, modifier: Modifier) {
    Column(modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(if (kind == HistoryKind.REPACKS) Icons.Outlined.History else Icons.Outlined.DeleteSweep, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Text(if (kind == HistoryKind.REPACKS) stringResource(R.string.history_no_finished_jobs_yet) else stringResource(R.string.history_nothing_deleted_yet), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(
            if (kind == HistoryKind.REPACKS) stringResource(R.string.history_builds_edits_and_conversions_show_up)
            else stringResource(R.string.history_everything_clean_up_deletes_or_removes),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun RepackCard(e: LogStore.Entry, onShowInLibrary: (String) -> Unit, onSave: (LogStore.Entry) -> Unit, onDeleted: () -> Unit) {
    var open by rememberSaveable(e.file.name) { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = if (e.failed) c.errorContainer.copy(alpha = 0.35f) else c.surfaceContainer)) {
        Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                GameIcon(e.output, size = 44.dp, game = e.game)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val sizes = if (e.before > 0 && e.after > 0) " · ${e.before.humanBytes()} → ${e.after.humanBytes()}" else ""
                    Text(kindLabel(e.kind) + sizes, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                    if (e.saved > 0) Text(stringResource(R.string.history_saved_1_s, e.saved.humanBytes()), style = MaterialTheme.typography.bodySmall, color = c.primary, fontWeight = FontWeight.Medium)
                    if (e.failed) e.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.error, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                }
                ResultIcon(e.result)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val took = e.started?.let { (e.finished - it).takeIf { d -> d > 0 }?.durationText() }
                Text(listOfNotNull(e.finished.ago(), took).joinToString(" · "), style = MaterialTheme.typography.labelSmall,
                    color = c.onSurfaceVariant, modifier = Modifier.padding(start = 56.dp).weight(1f))
                val out = e.output?.let { File(it) }?.takeIf { it.isFile && (it.extension == "nup" || it.extension == "nsz") }
                if (out != null) TextButton(onClick = { onShowInLibrary(out.absolutePath) }) { Text(stringResource(R.string.history_library)) }
                if ((e.failed || e.result == "STOPPED") && TaskQueue.canRetry(e.id)) TextButton(onClick = { TaskQueue.retry(e.id) }) { Text(stringResource(R.string.history_try_again)) }
                TextButton(onClick = { open = !open }) { Text(if (open) stringResource(R.string.history_log) else stringResource(R.string.history_log_2)) }
            }
            AnimatedVisibility(open) { LogView(e, onSave, onDeleted) }
        }
    }
}

/** One deleted item, from a Clean up log line ("Deleted <path> · <size> · <why>" or "From Eden: <what> · <size>"). */
private data class Gone(val name: String, val where: String, val size: String, val why: String)

private fun cleanupItems(e: LogStore.Entry): List<Gone> = LogStore.lines(e).mapNotNull { l ->
    when {
        l.startsWith("Deleted ") -> {
            val p = l.removePrefix("Deleted ").split(" · ")
            val f = File(p[0]); Gone(f.name, f.parent.orEmpty(), p.getOrNull(1).orEmpty(), p.drop(2).joinToString(" · "))
        }
        l.startsWith("✓ Deleted ") -> {   // deleting base game files after a build: "✓ Deleted <name> · freed <size>"
            val p = l.removePrefix("✓ Deleted ").split(" · ")
            Gone(p[0], "", p.getOrNull(1)?.removePrefix("freed ").orEmpty(), com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_h_base_after))
        }
        l.startsWith("From Eden: ") -> { val p = l.removePrefix("From Eden: ").split(" · "); Gone(p[0], "Eden", p.getOrNull(1).orEmpty(), "") }
        else -> null
    }
}

@Composable
private fun CleanupCard(e: LogStore.Entry, onSave: (LogStore.Entry) -> Unit, onDeleted: () -> Unit) {
    var open by rememberSaveable(e.file.name) { mutableStateOf(false) }
    var log by rememberSaveable(e.file.name) { mutableStateOf(false) }
    val c = MaterialTheme.colorScheme
    val items = remember(e.file.name) { cleanupItems(e) }
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = if (e.failed) c.errorContainer.copy(alpha = 0.35f) else c.surfaceContainer)) {
        Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.DeleteSweep, null, Modifier.size(28.dp), tint = c.secondary)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(e.freed?.let { stringResource(R.string.history_freed_1_s, it) }, com.nszconverter.ui.components.plural(R.plurals.history_items_n, items.size)).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = c.primary)
                    if (e.failed) e.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = c.error) }
                }
                ResultIcon(e.result)
            }
            AnimatedVisibility(open) {
                Column(Modifier.padding(start = 40.dp, top = 6.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items.forEach { g ->
                        Column {
                            Row { Text(g.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(g.size, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant) }
                            if (g.where.isNotEmpty()) Text(g.where, style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (g.why.isNotEmpty()) Text(g.why, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(e.finished.ago(), style = MaterialTheme.typography.labelSmall, color = c.onSurfaceVariant, modifier = Modifier.padding(start = 40.dp).weight(1f))
                if (items.isNotEmpty()) TextButton(onClick = { open = !open }) { Text(if (open) stringResource(R.string.history_items) else stringResource(R.string.history_items_2)) }
                TextButton(onClick = { log = !log }) { Text(if (log) stringResource(R.string.history_log) else stringResource(R.string.history_log_2)) }
            }
            AnimatedVisibility(log) { LogView(e, onSave, onDeleted) }
        }
    }
}

@Composable
private fun ResultIcon(result: String) {
    val c = MaterialTheme.colorScheme
    when (result) {
        "DONE" -> Icon(Icons.Outlined.CheckCircle, stringResource(R.string.ui_done), tint = c.primary, modifier = Modifier.padding(horizontal = 8.dp))
        "FAILED" -> Icon(Icons.Outlined.ErrorOutline, stringResource(R.string.ui_failed), tint = c.error, modifier = Modifier.padding(horizontal = 8.dp))
        else -> Icon(Icons.Outlined.StopCircle, stringResource(R.string.ui_stopped), tint = c.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
    }
}

/** The log, colored: ✓ green, ✗ red, ⚠ amber; with Copy, Share, Save and Delete. */
@Composable
private fun LogView(e: LogStore.Entry, onSave: (LogStore.Entry) -> Unit, onDeleted: () -> Unit) {
    val ctx = LocalContext.current
    val c = MaterialTheme.colorScheme
    val lines = remember(e.file.name) { LogStore.lines(e).takeLast(1500) }
    Column(Modifier.padding(end = 8.dp, top = 4.dp)) {
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = c.surfaceContainerLowest) {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(10.dp)) {
                lines.forEach { l ->
                    val col = when {
                        l.startsWith("✗") -> c.error
                        l.startsWith("⚠") -> Amber
                        l.startsWith("✓") -> c.primary
                        else -> c.onSurface
                    }
                    Text(l, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = col)
                }
                if (lines.isEmpty()) Text(stringResource(R.string.history_empty_log), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = {
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Kumquat log", e.file.readText()))
                Toast.makeText(ctx, com.nszconverter.util.Tr.s(R.string.msg_log_copied), Toast.LENGTH_SHORT).show()
            }) { Text(stringResource(R.string.history_copy)) }
            TextButton(onClick = { shareLogFile(ctx, e.file) }) { Text(stringResource(R.string.history_share)) }
            TextButton(onClick = { onSave(e) }) { Text(stringResource(R.string.history_save)) }
            TextButton(onClick = { LogStore.delete(ctx, e); onDeleted() }, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = c.error)) { Text(stringResource(R.string.history_delete)) }
        }
    }
}
