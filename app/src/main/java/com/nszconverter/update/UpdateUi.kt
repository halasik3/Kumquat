package com.nszconverter.update

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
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
            title = { Text(stringResource(R.string.update_kumquat_1_s_is_out, s.r.versionName)) },
            text = { Text(stringResource(R.string.update_you_have_1_s_download_it, Updater.current)) },
            confirmButton = { Button(onClick = { scope.launch { Updater.download(ctx, s.r) } }) { Text(stringResource(R.string.update_download)) } },
            dismissButton = { TextButton(onClick = Updater::dismiss) { Text(stringResource(R.string.update_later)) } },
        )
        is Updater.State.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.update_downloading_1_s, s.r.versionName)) },
            text = { LinearProgressIndicator(progress = { s.fraction }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {},
        )
        is Updater.State.Ready -> AlertDialog(
            onDismissRequest = Updater::dismiss,
            title = { Text(stringResource(R.string.update_ready_to_install)) },
            text = { Text(stringResource(R.string.update_kumquat_1_s_is_downloaded_android, s.r.versionName)) },
            confirmButton = { Button(onClick = { Updater.install(ctx, s.apk) }) { Text(stringResource(R.string.update_install)) } },
            dismissButton = { TextButton(onClick = Updater::dismiss) { Text(stringResource(R.string.update_later)) } },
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
            Text(stringResource(R.string.update_updates), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.update_this_is_kumquat_1_s, Updater.current), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                when (val s = st) {
                    Updater.State.Checking -> stringResource(R.string.update_checking)
                    Updater.State.UpToDate -> stringResource(R.string.update_you_have_the_newest_build)
                    is Updater.State.Available -> stringResource(R.string.update_1_s_is_available, s.r.versionName)
                    is Updater.State.Downloading -> stringResource(R.string.update_downloading_1_s_2, s.r.versionName)
                    is Updater.State.Ready -> stringResource(R.string.update_1_s_is_downloaded, s.r.versionName)
                    is Updater.State.Failed -> s.message
                    Updater.State.Idle -> stringResource(R.string.update_kumquat_checks_for_a_newer_build)
                },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            when (val s = st) {
                is Updater.State.Available -> Button(onClick = { scope.launch { Updater.download(ctx, s.r) } }) { Text(stringResource(R.string.update_download_1_s, s.r.versionName)) }
                is Updater.State.Ready -> Button(onClick = { Updater.install(ctx, s.apk) }) { Text(stringResource(R.string.update_install_1_s, s.r.versionName)) }
                is Updater.State.Downloading -> LinearProgressIndicator(progress = { s.fraction }, modifier = Modifier.fillMaxWidth())
                else -> OutlinedButton(onClick = { scope.launch { Updater.check(ctx) } }, enabled = st != Updater.State.Checking) { Text(stringResource(R.string.update_check_for_updates)) }
            }
        }
    }
}
