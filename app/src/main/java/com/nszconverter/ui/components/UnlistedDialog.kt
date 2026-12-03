package com.nszconverter.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nszconverter.ui.theme.handheldClickable

/** A game asked about in [UnlistedDialog]: its id (app id or file) and the name shown. */
data class Unlisted(val key: String, val name: String)

/**
 * Games that aren't on Peanuts Native's or BananaNative's game list: a .nup of them likely plays nowhere,
 * so they're built as .nsz for Eden unless ticked here. OK: as ticked; ".nup for all": every one as .nup.
 * [onDone] gets the keys to build as .nup anyway.
 */
@Composable
fun UnlistedDialog(games: List<Unlisted>, nszNote: String = "They'll be built as .nsz for Eden instead.", onDone: (Set<String>) -> Unit, onCancel: () -> Unit) {
    var asNup by remember(games) { mutableStateOf(emptySet<String>()) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(if (games.size == 1) "Not on the .nup game lists" else "${games.size} games aren't on the .nup game lists") },
        text = {
            Column {
                Text(
                    "Peanuts Native and BananaNative don't list ${if (games.size == 1) "this game" else "these games"}, so a .nup probably won't play there. $nszNote " +
                        "Tick a game to build it as .nup anyway.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(games, key = { it.key }) { g ->
                        val on = g.key in asNup
                        Row(
                            Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.small) { asNup = if (on) asNup - g.key else asNup + g.key },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.heightIn(min = 44.dp))
                            Column(Modifier.weight(1f)) {
                                Text(g.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(if (on) "as .nup" else "as .nsz", style = MaterialTheme.typography.labelSmall,
                                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onDone(games.map { it.key }.toSet()) }) { Text(".nup for all") }
                TextButton(onClick = { onDone(asNup) }) { Text("OK") }
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
