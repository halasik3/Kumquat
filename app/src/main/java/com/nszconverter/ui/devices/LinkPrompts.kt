package com.nszconverter.ui.devices

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nszconverter.R
import com.nszconverter.link.Link
import com.nszconverter.util.GlobalFolders
import com.nszconverter.util.humanBytes

/** Another device asking to pair, or to send files: shown over whatever screen is open (placed once at the app's root). */
@Composable
fun LinkPrompts() {
    val ctx = LocalContext.current
    val pairAsk by Link.pairAsk.collectAsState()
    val offerAsk by Link.offerAsk.collectAsState()
    val pickDest = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        val ask = Link.offerAsk.value ?: return@rememberLauncherForActivityResult
        val path = uri?.let { GlobalFolders.treeToPath(it) }
        if (path != null) ask.answer.complete(path)
    }

    pairAsk?.let { a ->
        AlertDialog(onDismissRequest = { a.answer.complete(false) },
            icon = { Icon(Icons.Outlined.Lock, null) },
            title = { Text(stringResource(R.string.link_pair_with_1_s, a.name)) },
            text = { Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(a.code, fontSize = 40.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, letterSpacing = 6.sp,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 12.dp))
                Text(stringResource(R.string.link_pair_check_1_s, a.name), style = MaterialTheme.typography.bodyMedium)
            } },
            confirmButton = { Button(onClick = { a.answer.complete(true) }) { Text(stringResource(R.string.link_codes_match)) } },
            dismissButton = { TextButton(onClick = { a.answer.complete(false) }) { Text(stringResource(R.string.link_cancel)) } })
    }

    offerAsk?.let { a ->
        val choices = listOfNotNull(
            GlobalFolders.switch1(ctx)?.let { stringResource(R.string.link_to_switch1) to it },
            GlobalFolders.switch2(ctx)?.let { stringResource(R.string.link_to_switch2) to it },
            GlobalFolders.eden(ctx)?.let { stringResource(R.string.link_to_eden) to it },
            GlobalFolders.extract(ctx)?.let { stringResource(R.string.link_to_extract) to it },
            stringResource(R.string.link_to_downloads) to Link.downloads(),
        )
        AlertDialog(onDismissRequest = {},
            icon = { Icon(Icons.Outlined.ArrowDownward, null) },
            title = { Text(stringResource(R.string.link_offer_1_s, a.peerName)) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(a.label, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.link_offer_size, a.count, a.total.humanBytes()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.link_save_to), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
                if (a.kinds.isNotEmpty()) {
                    val names = mapOf("switch1" to stringResource(R.string.link_kind_switch1), "switch2" to stringResource(R.string.link_kind_switch2), "eden" to stringResource(R.string.link_kind_eden))
                    Button(onClick = { a.answer.complete(Link.BY_GAME) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.link_by_game))
                            a.kinds.forEach { k -> Text("${names[k] ?: k} → ${Link.gameFolder(k)}", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
                choices.forEach { (label, path) ->
                    OutlinedButton(onClick = { a.answer.complete(path) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(label)
                            Text(path, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                TextButton(onClick = { pickDest.launch(null) }) { Text(stringResource(R.string.link_to_other)) }
            } },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { a.answer.complete(null) }) { Text(stringResource(R.string.link_decline)) } })
    }
}
