package com.nszconverter.ui.history

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nszconverter.tasks.LogStore
import com.nszconverter.tasks.shareLogFile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/** Saved logs of past jobs — kept when the app is closed, unlike History. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogsScreen(padding: PaddingValues, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val files = remember(refresh) { LogStore.list(ctx) }
    var confirmAll by remember { mutableStateOf(false) }
    var toSave by remember { mutableStateOf<File?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val f = toSave
        if (uri != null && f != null) runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } }
            Toast.makeText(ctx, "Log saved", Toast.LENGTH_SHORT).show()
        }.onFailure { Toast.makeText(ctx, "Couldn't save: ${it.message}", Toast.LENGTH_LONG).show() }
        toSave = null
    }

    Scaffold(
        modifier = Modifier.padding(padding),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("Logs", style = MaterialTheme.typography.titleLarge) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { if (files.isNotEmpty()) TextButton(onClick = { confirmAll = true }) { Text("Delete all") } },
            )
        },
    ) { inner ->
        LazyColumn(Modifier.padding(inner).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text(
                    "Every finished job's log is saved here and kept when the app is closed (the newest 200). " +
                        "Share or save one to attach it to a bug report.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (files.isEmpty()) item {
                Text("No logs yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp))
            }
            items(files, key = { it.name }) { f ->
                LogFileCard(f, onShare = { shareLogFile(ctx, f) }, onSave = { toSave = f; save.launch(f.name) }, onDelete = { f.delete(); refresh++ })
            }
        }
    }

    if (confirmAll) AlertDialog(
        onDismissRequest = { confirmAll = false },
        title = { Text("Delete all ${files.size} logs?") },
        text = { Text("They can't be brought back. History isn't affected.") },
        confirmButton = { TextButton(onClick = { files.forEach { it.delete() }; confirmAll = false; refresh++ }) { Text("Delete all") } },
        dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Cancel") } },
    )
}

@Composable
private fun LogFileCard(f: File, onShare: () -> Unit, onSave: () -> Unit, onDelete: () -> Unit) {
    var open by remember(f.name) { mutableStateOf(false) }
    // the report's header: line 2 "Job: …", line 3 "Kind: …   Result: …"
    val head = remember(f.name) { runCatching { f.bufferedReader().use { r -> List(3) { r.readLine().orEmpty() } } }.getOrDefault(emptyList()) }
    val title = head.getOrNull(1)?.removePrefix("Job: ")?.takeIf { it.isNotBlank() } ?: f.name
    val result = head.getOrNull(2)?.substringAfter("Result: ", "")?.trim().orEmpty()
    val failed = result == "FAILED"
    val date = remember(f.name) { SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(f.lastModified()) }
    Card(
        Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    when (result) { "FAILED" -> Icons.Outlined.ErrorOutline; "DONE" -> Icons.Outlined.CheckCircle; else -> Icons.Outlined.Description },
                    null, tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(listOf(result.lowercase().replaceFirstChar { it.uppercase() }, date, "${f.length() / 1024 + 1} KB").filter { it.isNotEmpty() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (open) {
                val text = remember(f.name) { runCatching { f.readLines().takeLast(1500).joinToString("\n") }.getOrDefault("") }
                Surface(Modifier.fillMaxWidth().padding(top = 8.dp), shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
                    Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()).padding(10.dp)) {
                        Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                    }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = { open = !open }) { Text(if (open) "Hide" else "View") }
                TextButton(onClick = onShare) { Text("Share") }
                TextButton(onClick = onSave) { Text("Save…") }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}
