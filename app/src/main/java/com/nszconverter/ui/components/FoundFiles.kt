package com.nszconverter.ui.components

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nszconverter.ui.nup.GameTitle
import java.io.File

/** "Found in your folders": this game's files from Download / ROM folders, each added only when tapped. */
@Composable
fun FoundFiles(
    found: List<GameTitle>,
    finding: Boolean,
    folders: String,
    enabled: Boolean,
    onAdd: (String) -> Unit,
    onAddFolder: (Uri) -> Unit,
    onRescan: () -> Unit,
) {
    var editing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    if (editing) SearchFoldersDialog(onDismiss = { editing = false; onRescan() })
    Column(Modifier.padding(top = 8.dp)) {
        Text(stringResource(R.string.tools_found_in_your_folders), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.tools_searched_1_s_nothing_is_added, folders.ifEmpty { stringResource(R.string.ui_nothing_yet) }),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (finding) { Spacer(Modifier.height(4.dp)); LinearProgressIndicator(Modifier.padding(vertical = 2.dp)) }
        else if (found.isEmpty()) Text(stringResource(R.string.tools_nothing_newer_for_this_game), style = MaterialTheme.typography.bodySmall)
        found.groupBy { it.file }.forEach { (file, ts) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(File(file).name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(ts.joinToString(" · ") { "${it.kindLabel} ${it.displayVersion.ifEmpty { "v${it.version}" }}" } + " · " + File(file).parentFile?.name.orEmpty(),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { onAdd(file) }, enabled = enabled) { Text(stringResource(R.string.tools_add)) }
            }
        }
        Row {
            TextButton(onClick = { editing = true }, enabled = enabled && !finding) { Text(stringResource(R.string.tools_folders)) }
            TextButton(onClick = onRescan, enabled = enabled && !finding) { Text(stringResource(R.string.tools_search_again)) }
        }
    }
}
