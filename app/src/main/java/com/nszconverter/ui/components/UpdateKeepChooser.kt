package com.nszconverter.ui.components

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

private val OPTIONS = listOf(
    UpdateKeep.BOTH to "Both — the newest and the native port's version (one file when they're the same)",
    UpdateKeep.NEWEST to "The newest only (e.g. for Eden)",
    UpdateKeep.NATIVE to "The native port's version only (Peanuts Native / BananaNative)",
    UpdateKeep.NEITHER to "Neither — Clean up may suggest removing every update file inside a .nup",
)

/** What "Keep update files" means, and the four choices. [value] null: nothing picked yet. */
@Composable
fun UpdateKeepChooser(value: String?, onPick: (String) -> Unit) {
    Column {
        Text("An update file lets you switch a .nup to that version later, without the base file. Clean up leaves the ones you keep unticked.",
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
        title = { Text("Keep update files?") },
        text = { UpdateKeepChooser(pick) { pick = it } },
        confirmButton = { TextButton(onClick = { UpdateKeep.set(ctx, pick); asked = true }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { UpdateKeep.set(ctx, UpdateKeep.NEITHER); asked = true }) { Text("Not now") } },
    )
}
