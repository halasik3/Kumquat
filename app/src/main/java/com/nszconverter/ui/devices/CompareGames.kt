package com.nszconverter.ui.devices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nszconverter.R
import com.nszconverter.link.GameCompare
import com.nszconverter.link.Link
import com.nszconverter.link.outFileOf
import com.nszconverter.util.Tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Compare games with a paired device: what only this one has, or has with a newer update (ticked, sent in one go), and what
 * only the other one has or has newer (listed; sent from there). This device's side is a fresh Library scan; the other's is its
 * list as of its last Library scan.
 */
@Composable
fun CompareGamesDialog(peerId: String, peerName: String, onDismiss: () -> Unit) {
    val vm: com.nszconverter.ui.library.LibraryViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val st by vm.state.collectAsState()
    LaunchedEffect(Unit) { vm.load() }
    var theirs by remember { mutableStateOf<Pair<List<GameCompare.Entry>, Long>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(peerId) {
        runCatching { withContext(Dispatchers.IO) { GameCompare.theirs(peerId) } }
            .onSuccess { theirs = it }
            .onFailure { e ->
                err = when (e.message) {
                    "no-library" -> Tr.s(R.string.cmp_no_library, peerName)
                    "old-version" -> Tr.s(R.string.cmp_old_version, peerName)
                    else -> Tr.s(R.string.cmp_failed, peerName, e.message ?: e.javaClass.simpleName)
                }
            }
    }
    val ready = !st.loading && theirs != null
    val hereGames = st.games
    val here = remember(hereGames) {
        hereGames.filter { it.appId.isNotEmpty() }.map { g ->
            val n = g.all.maxByOrNull { it.updateVersion } ?: g
            GameCompare.Entry(g.appId.lowercase(), g.name, n.updateVersion, n.update, g.all.map { it.format }.toSet(), g.all.sumOf { it.size })
        }
    }
    val diff = remember(here, theirs) { theirs?.let { GameCompare.diff(here, it.first) } }
    // ticked to send: every game only here, and every one with a newer update here
    val toSend = remember(diff) { mutableStateOf(diff?.let { (it.onlyHere + it.newerHere).map { e -> e.app }.toSet() }.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.cmp_title, peerName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    err != null -> Text(err!!, color = MaterialTheme.colorScheme.error)
                    !ready -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    diff != null -> {
                        val d = diff
                        if (d.onlyHere.isEmpty() && d.newerHere.isEmpty() && d.onlyThere.isEmpty() && d.newerThere.isEmpty())
                            Text(stringResource(R.string.cmp_same, peerName))
                        LazyColumn(Modifier.heightIn(max = 420.dp)) {
                            fun section(title: String, list: List<GameCompare.Entry>, tick: Boolean) {
                                if (list.isEmpty()) return
                                item { Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
                                items(list.size) { i -> val e = list[i]
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (tick) Checkbox(e.app in toSend.value, { on -> toSend.value = if (on) toSend.value + e.app else toSend.value - e.app })
                                        Column(Modifier.weight(1f).padding(start = if (tick) 0.dp else 12.dp, top = 4.dp, bottom = 4.dp)) {
                                            Text(e.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (e.update.isNotEmpty()) Text(stringResource(R.string.library_update_1_s, e.update), style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                            section(Tr.s(R.string.cmp_only_here, peerName), d.onlyHere, true)
                            section(Tr.s(R.string.cmp_newer_here, peerName), d.newerHere, true)
                            section(Tr.s(R.string.cmp_only_there, peerName), d.onlyThere, false)
                            section(Tr.s(R.string.cmp_newer_there, peerName), d.newerThere, false)
                            if (d.onlyThere.isNotEmpty() || d.newerThere.isNotEmpty()) item {
                                Text(stringResource(R.string.cmp_from_there, peerName), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                            }
                            theirs?.second?.takeIf { it > 0 }?.let { at -> item {
                                Text(stringResource(R.string.cmp_as_of, peerName, com.nszconverter.util.DateStyle.dateTime(at)), style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                            } }
                        }
                    }
                }
            }
        },
        confirmButton = {
            val n = toSend.value.size
            if (ready && n > 0) Button(onClick = {
                // one file per game: the one with the newest update; of those, its .nup, else its .nsz, else the game file
                val files = hereGames.filter { it.appId.lowercase() in toSend.value }.mapNotNull { g ->
                    val order = listOf("nup", "nsz", "nsp", "xci")
                    g.all.sortedWith(compareBy({ -it.updateVersion }, { order.indexOf(it.format).let { i -> if (i < 0) 9 else i } })).firstOrNull()
                        ?.let { outFileOf(it.path, it.format, g.appId) }
                }
                Link.send(peerId, Tr.s(R.string.link_n_games, files.size), files)
                onDismiss()
            }) { Text(stringResource(R.string.cmp_send, n)) }
            else TextButton(onClick = onDismiss) { Text(stringResource(R.string.art_close)) }
        },
        dismissButton = { if (ready && toSend.value.isNotEmpty()) TextButton(onClick = onDismiss) { Text(stringResource(R.string.art_close)) } },
    )
}
