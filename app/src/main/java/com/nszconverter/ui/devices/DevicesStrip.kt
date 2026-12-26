package com.nszconverter.ui.devices

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nszconverter.R
import com.nszconverter.link.Link
import com.nszconverter.ui.theme.handheldClickable
import com.nszconverter.util.humanBytes

@Composable
private fun okColor(): Color = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) com.nszconverter.ui.theme.LeafCyan else com.nszconverter.ui.theme.LeafCyanDeep

/**
 * The paired devices in one compact strip (the Library's Sync tab): a chip per device with its online dot, Send games, Pair, and any
 * transfer running. No paired device yet: one quiet "Pair another device" line. Nothing with Settings › Other devices on "This
 * device only". The full Devices screen ([onDevices]) has the rest: other files, folders, index sync, forgetting, options.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DevicesStrip(onDevices: () -> Unit) {
    if (!com.nszconverter.util.Opts.linkEnabled) return
    val peers by Link.peers.collectAsState()
    val nearby by Link.nearby.collectAsState()
    val transfers by Link.transfers.collectAsState()
    var pickFor by remember { mutableStateOf<String?>(null) }
    var choose by remember { mutableStateOf(false) }
    val online = peers.filter { p -> nearby.any { it.id == p.id } }

    if (peers.isEmpty()) {
        TextButton(onClick = onDevices) {
            Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.strip_pair_another))
        }
        return
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.link_title), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                peers.forEach { p ->
                    val on = online.any { it.id == p.id }
                    AssistChip(onClick = onDevices, label = { Text(p.name) }, leadingIcon = {
                        Box(Modifier.size(10.dp).background(if (on) okColor() else MaterialTheme.colorScheme.outline, CircleShape))
                    })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box {
                    Button(onClick = { if (online.size == 1) pickFor = online[0].id else choose = true }, enabled = online.isNotEmpty()) {
                        Icon(Icons.Outlined.SportsEsports, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.link_send_games))
                    }
                    DropdownMenu(choose, { choose = false }) {
                        online.forEach { p -> DropdownMenuItem(text = { Text(p.name) }, onClick = { choose = false; pickFor = p.id }) }
                    }
                }
                OutlinedButton(onClick = onDevices) { Text(stringResource(R.string.strip_more)) }
            }
            if (online.isEmpty()) Text(stringResource(R.string.strip_none_online), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // transfers going on right now, and sends that gave up (with Resume right here)
            transfers.filter { it.state == "running" || it.state == "waiting" || it.state == "reconnecting" || (it.sending && it.state == "failed" && it.resumable) }.forEach { t ->
                Row(Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.small, onClick = onDevices).padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (t.art.isNotEmpty() || t.game.isNotEmpty()) com.nszconverter.nup.GameIcon(t.art.ifEmpty { null }, size = 32.dp, game = t.game.ifEmpty { null })
                    else Icon(if (t.sending) Icons.Outlined.ArrowUpward else Icons.Outlined.ArrowDownward, null)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(if (t.sending) R.string.link_sending_to else R.string.link_receiving_from, t.peer) + ": " + t.label, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        LinearProgressIndicator(progress = { if (t.total > 0) t.done.toFloat() / t.total else 0f }, modifier = Modifier.fillMaxWidth().height(4.dp))
                        Text(when (t.state) {
                            "failed" -> stringResource(R.string.link_stopped_at, t.done.humanBytes(), t.total.humanBytes())
                            "reconnecting" -> stringResource(R.string.link_reconnecting, t.done.humanBytes(), t.total.humanBytes())
                            "waiting" -> stringResource(R.string.link_waiting)
                            else -> listOfNotNull("${if (t.total > 0) t.done * 100 / t.total else 0}%", t.speed.takeIf { it > 0 }?.let { "${it.humanBytes()}/s" }).joinToString(" · ")
                        }, style = MaterialTheme.typography.labelSmall, color = if (t.state == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (t.state == "failed") Button(onClick = { Link.resume(t.key) }, modifier = Modifier.padding(start = 8.dp)) { Text(stringResource(R.string.link_resume)) }
                }
            }
        }
    }
    pickFor?.let { id -> GamePickerDialog(id, peers.firstOrNull { it.id == id }?.name ?: "", onSend = { label, files -> Link.send(id, label, files); pickFor = null }, onDismiss = { pickFor = null }) }
}
