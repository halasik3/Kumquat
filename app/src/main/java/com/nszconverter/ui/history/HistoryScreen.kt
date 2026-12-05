package com.nszconverter.ui.history

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nszconverter.tasks.HistoryCard
import com.nszconverter.tasks.TaskQueue
import com.nszconverter.tasks.logFileName
import com.nszconverter.util.humanBytes

/**
 * Jobs that left the queue: done, failed or stopped, newest first, each with its log to read, copy,
 * share or save. Kept in memory only — closing the app clears it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(padding: PaddingValues, onOpenLogs: () -> Unit = {}) {
    val ctx = LocalContext.current
    val tasks by TaskQueue.tasks.collectAsStateWithLifecycle()
    var failedOnly by rememberSaveable { mutableStateOf(false) }
    val finished = tasks.filter { !it.active }.sortedByDescending { it.finished ?: it.added }
    val shown = if (failedOnly) finished.filter { it.state == TaskQueue.State.FAILED } else finished

    // what "Save…" writes: one job's log, or all of them
    var toSave by remember { mutableStateOf<List<TaskQueue.Task>>(emptyList()) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null && toSave.isNotEmpty()) runCatching {
            ctx.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { w ->
                toSave.forEachIndexed { i, t -> if (i > 0) w.write("\n\n" + "=".repeat(60) + "\n\n"); w.write(TaskQueue.report(t)) }
            }
            Toast.makeText(ctx, "Log saved", Toast.LENGTH_SHORT).show()
        }.onFailure { Toast.makeText(ctx, "Couldn't save: ${it.message}", Toast.LENGTH_LONG).show() }
        toSave = emptyList()
    }

    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("History", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { if (finished.isNotEmpty()) TextButton(onClick = TaskQueue::clearFinished) { Text("Clear") } },
                actions = {
                    TextButton(onClick = onOpenLogs) {
                        Icon(Icons.Outlined.Description, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text("Logs")
                    }
                },
            )
        },
    ) { inner ->
        if (finished.isEmpty()) {
            Column(
                Modifier.padding(inner).fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Outlined.History, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Text("Nothing finished yet", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Jobs move here from the Queue when they're done, fail or are stopped — with their logs, to read, copy, share or save. " +
                        "This list is cleared when you close the app; the logs stay under Logs (top right).",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                )
            }
            return@Scaffold
        }
        LazyColumn(Modifier.padding(inner).fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    val failed = finished.count { it.state == TaskQueue.State.FAILED }
                    FilterChip(selected = !failedOnly, onClick = { failedOnly = false }, label = { Text("All (${finished.size})") })
                    Spacer(Modifier.size(8.dp))
                    FilterChip(selected = failedOnly, onClick = { failedOnly = true }, label = { Text("Failed ($failed)") })
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { toSave = shown; save.launch("kumquat-logs.txt") }) { Text("Save all logs") }
                }
                val savedNow = finished.sumOf { it.saved }
                val savedAll by TaskQueue.savedTotalFlow.collectAsStateWithLifecycle()
                if (savedAll > 0) Text(
                    buildString {
                        if (savedNow > 0) append("Saved ${savedNow.humanBytes()} in this list · ")
                        append("${savedAll.humanBytes()} since you installed Kumquat")
                    },
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
                Text(
                    "This list is cleared when you close the app; every log is also kept under Logs (top right). Something went wrong? Share or save the log and attach it to a bug report.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            items(shown, key = { it.id }) { t -> HistoryCard(t, onSave = { toSave = listOf(it); save.launch(logFileName(it)) }) }
        }
    }
}
