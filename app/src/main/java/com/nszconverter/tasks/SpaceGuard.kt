package com.nszconverter.tasks

import com.nszconverter.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nszconverter.util.humanBytes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Checks free space before jobs are queued, so a build doesn't stop 20 minutes in. The estimates are upper
 * bounds ("could need up to"); when they don't fit, the user decides: add anyway, or cancel and free space or
 * pick another folder. Jobs already waiting in the queue are counted too, by what they were estimated at.
 */
object SpaceGuard {
    data class Ask(val lines: List<String>, val go: () -> Unit)

    private val _ask = MutableStateFlow<Ask?>(null)
    val ask = _ask.asStateFlow()

    /** Estimates of jobs queued and not finished yet: job title → (volume, bytes). Cleared as the queue empties. */
    private val queued = mutableMapOf<String, Pair<String, Long>>()

    /** The storage a path is on: the phone's storage or one SD card. */
    fun volume(path: String): String {
        val p = File(path).absolutePath
        return when {
            p.startsWith("/storage/emulated/") -> p.split('/').take(4).joinToString("/")
            p.startsWith("/storage/") -> p.split('/').take(3).joinToString("/")
            p.startsWith("/sdcard") -> "/storage/emulated/0"
            else -> p.split('/').take(3).joinToString("/")
        }
    }

    private fun name(vol: String) = if (vol.startsWith("/storage/emulated")) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_phone_storage) else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_sd_card_n, vol.substringAfterLast('/'))

    private fun free(path: String): Long {
        var f: File? = File(path)
        while (f != null && !f.exists()) f = f.parentFile
        return runCatching { android.os.StatFs((f ?: File(path)).absolutePath).availableBytes }.getOrDefault(-1L)
    }

    /**
     * [needs]: folder → bytes the new jobs could need there (several folders on one storage add up). [titles]: the
     * jobs' titles, to count them while they wait. Runs [go] at once when everything fits, else asks.
     */
    fun check(needs: Map<String, Long>, titles: List<String>, go: () -> Unit) {
        val active = TaskQueue.tasks.value.filter { it.active }.map { it.title }.toSet()
        synchronized(queued) { queued.keys.retainAll(active) }
        val byVol = needs.entries.groupBy({ volume(it.key) }, { it }).mapValues { (_, l) -> l.first().key to l.sumOf { it.value } }
        val lines = mutableListOf<String>()
        for ((vol, pv) in byVol) {
            val (path, need) = pv
            val ahead = synchronized(queued) { queued.values.filter { it.first == vol }.sumOf { it.second } }
            val f = free(path)
            if (f < 0 || need + ahead <= f) continue
            lines += if (ahead > 0) com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_space_need_ahead, name(vol), need.humanBytes(), ahead.humanBytes(), f.humanBytes())
                else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_space_need, name(vol), need.humanBytes(), f.humanBytes())
        }
        val commit = {
            synchronized(queued) {
                val per = titles.size.coerceAtLeast(1)
                byVol.forEach { (vol, pv) -> titles.forEach { t -> queued[t] = vol to pv.second / per } }
            }
            go()
        }
        if (lines.isEmpty()) commit() else _ask.value = Ask(lines, commit)
    }

    fun answer(goAhead: Boolean) {
        val a = _ask.value ?: return
        _ask.value = null
        if (goAhead) a.go()
    }
}

/** Shown over every screen while [SpaceGuard] waits for an answer. */
@Composable
fun SpaceDialog() {
    val a by SpaceGuard.ask.collectAsStateWithLifecycle()
    val ask = a ?: return
    AlertDialog(
        onDismissRequest = { SpaceGuard.answer(false) },
        title = { Text(stringResource(R.string.dialog_might_not_fit)) },
        text = {
            Column {
                ask.lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.dialog_these_are_upper_estimates_compressed_output) +
                        stringResource(R.string.dialog_but_it_s_quicker_to_free),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = { SpaceGuard.answer(true) }) { Text(stringResource(R.string.dialog_add_anyway)) } },
        dismissButton = { TextButton(onClick = { SpaceGuard.answer(false) }) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}
