package com.nszconverter.ui.components

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nszconverter.ui.theme.handheldClickable
import com.nszconverter.util.UpdateKeep

private val OPTIONS get() = listOf(
    UpdateKeep.BOTH to com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_keep_both),
    UpdateKeep.NEWEST to com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_keep_newest),
    UpdateKeep.NATIVE to com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_keep_native),
    UpdateKeep.NEITHER to com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_keep_neither),
)

/** What "Keep update files" means, and the four choices. [value] null: nothing picked yet. */
@Composable
fun UpdateKeepChooser(value: String?, onPick: (String) -> Unit) {
    Column {
        Text(stringResource(R.string.settings_kept_updates_let_you_switch_versions),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OPTIONS.forEach { (k, label) ->
            Row(Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.small) { onPick(k) }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = value == k, onClick = null)
                Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

/** Asked once, after updating Kumquat to a version with this setting (new installs answer it in the first-start pages). */
@Composable
fun UpdateKeepQuestion() {
    val ctx = LocalContext.current
    var asked by remember { mutableStateOf(UpdateKeep.get(ctx) != null) }
    var pick by remember { mutableStateOf(UpdateKeep.BOTH) }
    if (asked) return
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.settings_keep_update_files_2)) },
        text = { UpdateKeepChooser(pick) { pick = it } },
        confirmButton = { TextButton(onClick = { UpdateKeep.set(ctx, pick); asked = true }) { Text(stringResource(R.string.settings_save)) } },
        dismissButton = { TextButton(onClick = { UpdateKeep.set(ctx, UpdateKeep.NEITHER); asked = true }) { Text(stringResource(R.string.settings_not_now)) } },
    )
}
