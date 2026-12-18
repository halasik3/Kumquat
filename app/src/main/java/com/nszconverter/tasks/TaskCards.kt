package com.nszconverter.tasks

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import com.nszconverter.util.humanBytes
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/** A waiting or running job in the Queue tab: its place in line, progress, latest log line, and controls. */
@Composable
fun TaskCard(t: TaskQueue.Task, place: Int, modifier: Modifier = Modifier, last: Boolean = false) {
    var open by remember(t.id) { mutableStateOf(false) }
    val running = t.state == TaskQueue.State.RUNNING
    Card(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = if (running) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (running) stringResource(R.string.queue_now) else "#$place",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(10.dp))
                if (t.game != null || t.output != null) { com.nszconverter.nup.GameIcon(t.output, size = 32.dp, game = t.game); Spacer(Modifier.width(10.dp)) }
                Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (!running) {
                    if (place > 1) androidx.compose.material3.IconButton(onClick = { TaskQueue.moveUp(t.id) }) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.KeyboardArrowUp, stringResource(R.string.ui_move_up)) }
                    if (!last) androidx.compose.material3.IconButton(onClick = { TaskQueue.moveDown(t.id) }) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.KeyboardArrowDown, stringResource(R.string.ui_move_down)) }
                }
            }
            if (running) {
                Spacer(Modifier.height(8.dp))
                if (t.progress > 0f) LinearProgressIndicator(progress = { t.progress }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
                val left = rememberTimeLeft(t)
                // fixed places, so nothing jumps: the step and the percentage, then the amount / file and the time left
                val step = t.phase.substringBefore(" · "); val info = t.phase.substringAfter(" · ", "")
                val tab = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
                if (t.phase.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(step, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (t.progress > 0f) Text("${(t.progress * 100).toInt()} %", style = tab, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
                }
                if (info.isNotEmpty() || left != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(info, style = tab, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (left != null) Text(stringResource(R.string.queue_about_1_s_left, left), style = tab, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
                }
            }
            if (open) LogBox(t) else t.log.lastOrNull()?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (t.log.isNotEmpty()) TextButton(onClick = { open = !open }) { Text(if (open) stringResource(R.string.queue_hide_log) else stringResource(R.string.queue_log_1_s, t.log.size)) }
                Spacer(Modifier.weight(1f))
                if (running) TextButton(onClick = { TaskQueue.stop(t.id) }) { Text(stringResource(R.string.queue_stop)) }
                else TextButton(onClick = { TaskQueue.stop(t.id) }) { Text(stringResource(R.string.queue_cancel)) }
            }
        }
    }
}

/** A finished job in History: how it ended, when, and its log to read, copy, share or save. */
@Composable
fun HistoryCard(t: TaskQueue.Task, onSave: (TaskQueue.Task) -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var open by remember(t.id) { mutableStateOf(t.state == TaskQueue.State.FAILED) }
    val (label, color, icon) = when (t.state) {
        TaskQueue.State.FAILED -> Triple(com.nszconverter.util.Tr.s(com.nszconverter.R.string.notify_failed), MaterialTheme.colorScheme.error, Icons.Outlined.ErrorOutline)
        TaskQueue.State.STOPPED -> Triple(com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_stopped), MaterialTheme.colorScheme.onSurfaceVariant, Icons.Outlined.StopCircle)
        else -> Triple(com.nszconverter.util.Tr.s(com.nszconverter.R.string.notify_done), MaterialTheme.colorScheme.secondary, Icons.Outlined.CheckCircle)
    }
    val time = remember(t.finished, com.nszconverter.util.DateStyle.time) { t.finished?.let { com.nszconverter.util.DateStyle.time(it.time) }.orEmpty() }
    val took = remember(t.started, t.finished) { if (t.started != null && t.finished != null) duration(t.finished - t.started) else null }
    Card(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, null, tint = color)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(label, time.takeIf { it.isNotEmpty() }, took).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = color)
                    if (t.saved > 0) Text(
                        stringResource(R.string.queue_saved_1_s_2_s_3, t.saved.humanBytes(), t.before.humanBytes(), t.after.humanBytes()),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (open) LogBox(t) else t.log.lastOrNull()?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { open = !open }) { Text(if (open) stringResource(R.string.queue_hide_log) else stringResource(R.string.queue_log_1_s, t.log.size)) }
                TextButton(onClick = { copyLog(ctx, t) }) { Text(stringResource(R.string.queue_copy)) }
                TextButton(onClick = { shareLog(ctx, t) }) { Text(stringResource(R.string.queue_share)) }
                TextButton(onClick = { onSave(t) }) { Text(stringResource(R.string.queue_save)) }
                TextButton(onClick = { TaskQueue.remove(t.id) }) { Text(stringResource(R.string.queue_remove)) }
            }
        }
    }
}

@Composable
private fun LogBox(t: TaskQueue.Task) {
    Surface(
        Modifier.fillMaxWidth().padding(top = 8.dp),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()).padding(10.dp)) {
            if (t.log.isEmpty()) Text(stringResource(R.string.queue_nothing_logged), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            t.log.forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                    color = if (it.startsWith("✗")) MaterialTheme.colorScheme.error else if (it.startsWith("⚠")) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/**
 * Time left in the running step, from how fast the bar moved over the last ~90 seconds (a job's steps each run 0–100 %, so a jump
 * back starts over). Shown after 20 s of measuring, refreshed every 5 s, in whole minutes — the current speed, not the slow start.
 */
@Composable
private fun rememberTimeLeft(t: TaskQueue.Task): String? {
    val samples = remember(t.id) { ArrayDeque<Pair<Long, Float>>() }
    val shown = remember(t.id) { arrayOf<String?>(null); }
    val lastShown = remember(t.id) { longArrayOf(0L) }
    val now = System.currentTimeMillis()
    val p = t.progress
    if (samples.isNotEmpty() && p < samples.last().second - 0.01f) { samples.clear(); shown[0] = null }
    if (samples.isEmpty() || now - samples.last().first >= 1000) samples.addLast(now to p)
    while (samples.size > 2 && now - samples.first().first > 90_000) samples.removeFirst()
    if (now - lastShown[0] < 5000 && shown[0] != null) return shown[0]
    lastShown[0] = now
    val (t0, p0) = samples.first()
    val dt = now - t0; val dp = p - p0
    shown[0] = if (dt < 20_000 || dp < 0.005f || p >= 1f) null else {
        val ms = (dt * (1f - p) / dp).toLong()
        when {
            ms < 60_000 -> "1 min"
            ms < 3_600_000 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_n_min, (ms + 30_000) / 60_000)
            ms < 48 * 3_600_000L -> "${ms / 3_600_000} h ${(ms % 3_600_000) / 60_000} min"
            else -> null
        }
    }
    return shown[0]
}

private fun duration(ms: Long): String {
    val s = ms / 1000
    return when {
        s < 60 -> "${s}s"
        s < 3600 -> "${s / 60} min ${s % 60}s"
        else -> "${s / 3600} h ${(s % 3600) / 60} min"
    }
}

/** A file name for a job's log: kumquat-log-<time>-<title>.txt */
fun logFileName(t: TaskQueue.Task): String {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(t.finished ?: t.added)
    val name = t.title.replace(Regex("[^A-Za-z0-9 ._-]"), "").trim().replace(' ', '_').take(40)
    return "kumquat-log-$stamp-$name.txt"
}

private fun copyLog(ctx: Context, t: TaskQueue.Task) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Kumquat log", TaskQueue.report(t)))
    Toast.makeText(ctx, com.nszconverter.util.Tr.s(R.string.msg_log_copied), Toast.LENGTH_SHORT).show()
}

private fun shareLog(ctx: Context, t: TaskQueue.Task) {
    runCatching {
        val dir = File(ctx.cacheDir, "logs").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        shareLogFile(ctx, File(dir, logFileName(t)).apply { writeText(TaskQueue.report(t)) })
    }.onFailure { Toast.makeText(ctx, com.nszconverter.util.Tr.s(R.string.msg_couldn_t_share_1_s, it.message), Toast.LENGTH_LONG).show() }
}

/** Opens the share sheet for a log file (app cache or the saved logs folder). */
fun shareLogFile(ctx: Context, f: File) {
    runCatching {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".updates", f)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "Kumquat log: ${f.name}").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, com.nszconverter.util.Tr.s(R.string.msg_share_log)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Toast.makeText(ctx, com.nszconverter.util.Tr.s(R.string.msg_couldn_t_share_1_s, it.message), Toast.LENGTH_LONG).show() }
}
