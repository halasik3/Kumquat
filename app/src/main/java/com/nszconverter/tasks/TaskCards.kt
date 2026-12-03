package com.nszconverter.tasks

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** One queued job: what it is, where it stands, its log, and stop / remove / move up. */
@Composable
fun TaskCard(t: TaskQueue.Task, modifier: Modifier = Modifier) {
    var open by remember(t.id) { mutableStateOf(false) }
    val (label, color) = when (t.state) {
        TaskQueue.State.WAITING -> "WAITING" to MaterialTheme.colorScheme.onSurfaceVariant
        TaskQueue.State.RUNNING -> "RUNNING" to MaterialTheme.colorScheme.secondary
        TaskQueue.State.DONE -> "DONE" to MaterialTheme.colorScheme.tertiary
        TaskQueue.State.FAILED -> "FAILED" to MaterialTheme.colorScheme.error
        TaskQueue.State.STOPPED -> "STOPPED" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = color)
                Spacer(Modifier.width(8.dp))
                Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            if (t.state == TaskQueue.State.RUNNING) {
                Spacer(Modifier.height(6.dp))
                if (t.progress > 0f) LinearProgressIndicator(progress = { t.progress }, modifier = Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
                if (t.phase.isNotEmpty()) Text(t.phase + if (t.progress > 0f) " · ${(t.progress * 100).toInt()} %" else "", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            t.log.lastOrNull()?.takeIf { !open }?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            if (open) t.log.forEach { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
            Row {
                if (t.log.size > 1 || (t.log.isNotEmpty() && open)) TextButton(onClick = { open = !open }) { Text(if (open) "Less" else "Log (${t.log.size})") }
                Spacer(Modifier.weight(1f))
                when (t.state) {
                    TaskQueue.State.WAITING -> {
                        TextButton(onClick = { TaskQueue.moveUp(t.id) }) { Text("Move up") }
                        TextButton(onClick = { TaskQueue.stop(t.id) }) { Text("Cancel") }
                    }
                    TaskQueue.State.RUNNING -> TextButton(onClick = { TaskQueue.stop(t.id) }) { Text("Stop") }
                    else -> TextButton(onClick = { TaskQueue.remove(t.id) }) { Text("Remove") }
                }
            }
        }
    }
}
