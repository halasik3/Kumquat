package com.nszconverter.update

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Checks once a day on start; a newer build shows a dialog (download → install). */
@Composable
fun UpdatePrompt() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by Updater.state.collectAsState()
    LaunchedEffect(Unit) { Updater.check(ctx, quiet = true) }
    when (val s = st) {
        is Updater.State.Available -> AlertDialog(
            onDismissRequest = Updater::dismiss,
            title = { Text("Kumquat ${s.r.versionName} is out") },
            text = { Text("You have ${Updater.current}. Download it now? Your settings and folders stay.") },
            confirmButton = { Button(onClick = { scope.launch { Updater.download(ctx, s.r) } }) { Text("Download") } },
            dismissButton = { TextButton(onClick = Updater::dismiss) { Text("Later") } },
        )
        is Updater.State.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("Downloading ${s.r.versionName}") },
            text = { LinearProgressIndicator(progress = { s.fraction }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {},
        )
        is Updater.State.Ready -> AlertDialog(
            onDismissRequest = Updater::dismiss,
            title = { Text("Ready to install") },
            text = { Text("Kumquat ${s.r.versionName} is downloaded. Android asks to confirm the update.") },
            confirmButton = { Button(onClick = { Updater.install(ctx, s.apk) }) { Text("Install") } },
            dismissButton = { TextButton(onClick = Updater::dismiss) { Text("Later") } },
        )
        else -> {}
    }
}

/** The Settings card: version, Check for updates, result. */
@Composable
fun UpdateCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val st by Updater.state.collectAsState()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Updates", style = MaterialTheme.typography.titleMedium)
            Text("This is Kumquat ${Updater.current}.", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                when (val s = st) {
                    Updater.State.Checking -> "Checking…"
                    Updater.State.UpToDate -> "You have the newest build."
                    is Updater.State.Available -> "${s.r.versionName} is available."
                    is Updater.State.Downloading -> "Downloading ${s.r.versionName}…"
                    is Updater.State.Ready -> "${s.r.versionName} is downloaded."
                    is Updater.State.Failed -> s.message
                    Updater.State.Idle -> "Kumquat checks for a newer build once a day when it starts."
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            when (val s = st) {
                is Updater.State.Available -> Button(onClick = { scope.launch { Updater.download(ctx, s.r) } }) { Text("Download ${s.r.versionName}") }
                is Updater.State.Ready -> Button(onClick = { Updater.install(ctx, s.apk) }) { Text("Install ${s.r.versionName}") }
                is Updater.State.Downloading -> LinearProgressIndicator(progress = { s.fraction }, modifier = Modifier.fillMaxWidth())
                else -> OutlinedButton(onClick = { scope.launch { Updater.check(ctx) } }, enabled = st != Updater.State.Checking) { Text("Check for updates") }
            }
        }
    }
}
