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
data class Unlisted(val key: String, val name: String, val experimental: Boolean = false)

/**
 * Games to check before a .nup is built: experimental ones (Switch 1 games only BananaNative lists; ticked,
 * so .nup unless unticked) and ones on no list (a .nup likely plays nowhere; .nsz unless ticked).
 * OK: as ticked; ".nsz for all" / ".nup for all": every one the same way.
 * [onDone] gets the keys to build as .nup anyway.
 */
@Composable
fun UnlistedDialog(games: List<Unlisted>, nszNote: String = "They'll be built as .nsz for Eden instead.", onDone: (Set<String>) -> Unit, onCancel: () -> Unit) {
    // experimental games (only BananaNative lists them) start ticked: .nup unless unticked; games on no list start as .nsz
    var asNup by remember(games) { mutableStateOf(games.filter { it.experimental }.map { it.key }.toSet()) }
    val exp = games.count { it.experimental }
    val none = games.size - exp
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(when {
            none == 0 -> if (exp == 1) "Experimental game" else "$exp experimental games"
            exp == 0 -> if (none == 1) "Not on the .nup game lists" else "$none games aren't on the .nup game lists"
            else -> "Check these games before building"
        }) },
        text = {
            Column {
                if (exp > 0) Text(
                    "EXPERIMENTAL: only BananaNative lists ${if (exp == 1) "one" else "these"} Switch 1 game${if (exp == 1) "" else "s"} — Peanuts Native doesn't. " +
                        "As a .nup it may play in BananaNative, with glitches or not at all. Ticked games are built as .nup; untick to get a .nsz for Eden instead.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (exp > 0 && none > 0) Spacer(Modifier.height(6.dp))
                if (none > 0) Text(
                    "Peanuts Native and BananaNative don't list ${if (none == 1) "one game" else "$none games"}, so a .nup probably won't play there. $nszNote " +
                        "Tick a game to build it as .nup anyway.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(8.dp))
                if (games.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { onDone(emptySet()) }) { Text(".nsz for all") }
                    TextButton(onClick = { onDone(games.map { it.key }.toSet()) }) { Text(".nup for all") }
                }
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
                                Text((if (g.experimental) "Experimental · " else "Not listed · ") + if (on) "as .nup" else "as .nsz", style = MaterialTheme.typography.labelSmall,
                                    color = if (g.experimental) MaterialTheme.colorScheme.tertiary else if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(asNup) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
