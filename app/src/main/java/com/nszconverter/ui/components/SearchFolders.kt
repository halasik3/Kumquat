package com.nszconverter.ui.components

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nszconverter.nup.FileFinder

/**
 * "Other folders to search": Download (always) and the extra folders every tool searches for game files —
 * base games, updates, DLC — besides the Switch 1 / Switch 2 folders. Add and remove here.
 */
@Composable
fun SearchFoldersEditor(onChange: () -> Unit = {}) {
    val ctx = LocalContext.current
    var serial by remember { mutableIntStateOf(0) }
    val folders = remember(serial) { FileFinder.extraFolders(ctx) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        val f = uri?.let { com.nszconverter.util.FileManager(ctx.applicationContext).resolveTreeToDir(it) }
        if (uri != null && (f == null || !f.isDirectory)) Toast.makeText(ctx, com.nszconverter.util.Tr.s(R.string.msg_that_folder_can_t_be_read), Toast.LENGTH_LONG).show()
        if (f != null && f.isDirectory) { FileFinder.addFolder(ctx, f.absolutePath); serial++; onChange() }
    }
    Column {
        Text(
            stringResource(R.string.settings_searched_for_base_games_updates_and),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FolderRow(FileFinder.downloads(), stringResource(R.string.ui_download_always_searched), null)
        folders.forEach { f -> FolderRow(f, null) { FileFinder.removeFolder(ctx, f); serial++; onChange() } }
        FilledTonalButton(onClick = { pick.launch(null) }) { Text(stringResource(R.string.settings_add_folder)) }
    }
}

@Composable
private fun FolderRow(path: String, note: String?, onRemove: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Folder, null, tint = MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(path.removePrefix(stringResource(R.string.settings_storage_emulated_0)), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (onRemove != null) IconButton(onClick = onRemove) { Icon(Icons.Outlined.Close, stringResource(R.string.ui_remove)) }
    }
}

/** The same list as a dialog, for the found-files box while building. */
@Composable
fun SearchFoldersDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_other_folders_to_search)) },
        text = { SearchFoldersEditor() },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_done)) } },
    )
}
