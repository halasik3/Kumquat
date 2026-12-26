package com.nszconverter.ui.eden

import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nszconverter.R
import com.nszconverter.ui.theme.handheldClickable
import com.nszconverter.ui.nup.GameTitle
import com.nszconverter.ui.nup.sameGame
import com.nszconverter.util.humanBytes
import org.json.JSONObject
import java.io.File

/** An Eden install as a title of Build › Files: its "file" is eden:<meta id>, taken out of Eden into a temporary file when the job runs. */
const val EDEN_PREFIX = "eden:"

fun EdenTitle.asGameTitle() = GameTitle(titleId.lowercase(), appId.lowercase(), if (type == "Update") 1 else 2, version.toLong(), name, size,
    EDEN_PREFIX + metaId, displayVersion, required)

/** Takes one Eden install out into [dir] as an .nsp (Eden must have been read in this run). Throws with the reason. */
fun exportFromEden(metaId: String, dir: File): File {
    val py = com.nszconverter.util.Py.get().getModule("eden_export")
    dir.mkdirs()
    val f = File(dir, py.callAttr("suggested_name", metaId).toString().replace(Regex("[\\\\/:*?\"<>|]"), "_"))
    val res = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
        .use { JSONObject(py.callAttr("export_title", metaId, it.fd).toString()) }
    val warnings = res.optJSONArray("warnings")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
    warnings.forEach { com.nszconverter.tasks.TaskQueue.log("⚠ $it") }
    if (!res.optBoolean("ok") || warnings.any { it.startsWith("no title key") }) {
        f.delete(); error("Eden: " + (res.optString("error").ifEmpty { warnings.firstOrNull() ?: "couldn't take it out of Eden" }))
    }
    return f
}

/**
 * Build › Files: the updates and DLC installed in Eden for the game picked, to tick into the build like files.
 * Reading Eden is the same as in Eden installs (same app folder, remembered).
 */
@Composable
fun EdenInFiles(appId: String?, picked: Set<String>, inFiles: List<GameTitle>, enabled: Boolean, onToggle: (GameTitle) -> Unit,
                viewModel: EdenExportViewModel = hiltViewModel()) {
    val st by viewModel.state.collectAsStateWithLifecycle()
    val pickSource = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) viewModel.onSourcePicked(uri) }
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(stringResource(R.string.files_eden_title), style = MaterialTheme.typography.labelLarge)
        when {
            st.busy && st.titles.isEmpty() -> {
                Text(st.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 4.dp))
            }
            st.sourceUri == null || st.titles.isEmpty() -> {
                Text(stringResource(R.string.files_eden_read), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                st.providers.forEach { p ->
                    OutlinedButton(onClick = { if (!viewModel.useGranted(p)) pickSource.launch(p.rootUri) }, enabled = enabled && st.keysOk, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.FolderOpen, null); Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.eden_open_1_s, p.label), maxLines = 1)
                    }
                }
                TextButton(onClick = { pickSource.launch(null) }, enabled = enabled && st.keysOk) { Text(stringResource(R.string.eden_other_folder)) }
                if (st.sourceUri != null && !st.busy) Text(stringResource(R.string.files_eden_none_installed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            appId == null -> Text(stringResource(R.string.files_eden_pick_game, st.titles.count { it.type != "Base" }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                val mine = st.titles.filter { it.type != "Base" && sameGame(it.appId, appId) }.sortedWith(compareBy({ it.type != "Update" }, { -it.version }))
                if (mine.isEmpty()) Text(stringResource(R.string.files_eden_none_for_game), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    val readable = mine.filter { t -> t.missingNcas == 0 && t.missingTitleKeys == 0 &&
                        inFiles.none { it.titleId.equals(t.titleId, true) && it.version >= t.version } && !(t.type == "Update" && inFiles.any { it.kind == 1 && it.version >= t.version }) }
                    if (readable.size > 1) TextButton(onClick = { readable.map { it.asGameTitle() }.filter { it.file !in picked }.forEach(onToggle) }, enabled = enabled) {
                        Text(stringResource(R.string.eden_all))
                    }
                    mine.forEach { t ->
                        val g = t.asGameTitle()
                        val ok = t.missingNcas == 0 && t.missingTitleKeys == 0
                        // a file of the same update or DLC, as new or newer, is used instead
                        val covered = inFiles.any { it.titleId.equals(g.titleId, true) && it.version >= g.version } ||
                            (g.kind == 1 && inFiles.any { it.kind == 1 && it.version >= g.version })
                        val can = enabled && ok && !covered
                        Row(Modifier.fillMaxWidth().handheldClickable(MaterialTheme.shapes.small, can) { onToggle(g) }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = g.file in picked && !covered, onCheckedChange = null, enabled = can)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(if (g.kind == 1) R.string.eden_update_v else R.string.eden_dlc_v, t.displayVersion.ifEmpty { "v${t.version}" }) +
                                    (if (g.kind == 2 && t.name.isNotEmpty()) " · ${t.name}" else ""), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(when {
                                    t.missingNcas > 0 -> stringResource(R.string.files_eden_incomplete)
                                    t.missingTitleKeys > 0 -> stringResource(R.string.files_eden_no_key)
                                    covered -> t.size.humanBytes() + " · " + stringResource(R.string.files_eden_covered)
                                    else -> t.size.humanBytes()
                                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
