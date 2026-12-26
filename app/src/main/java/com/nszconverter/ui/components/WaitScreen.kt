package com.nszconverter.ui.components

import android.app.Activity
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.nszconverter.R
import com.nszconverter.link.Link
import com.nszconverter.tasks.TaskQueue
import com.nszconverter.util.humanBytes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Settings › While Kumquat waits: with the screen kept on for a job or a transfer and no touch for [IDLE_MS], the backlight goes down
 * ("dim"), or the app is covered by a black screen with one dim block of progress ("black": on AMOLED the black is pixels off).
 * The screen stays on, so tools that act on screen-off (Wi-Fi off, lowest clocks) don't start. A touch or a button brings it back.
 */
object WaitScreen {
    const val IDLE_MS = 30_000L
    /** Work that holds the screen on is running (MainActivity keeps it current). */
    val keepOn = MutableStateFlow(false)
    var lastTouch by mutableLongStateOf(System.currentTimeMillis())
    /** The black screen is showing: keys go to it, not to the app below. */
    @Volatile var covering = false
    fun touched() { lastTouch = System.currentTimeMillis() }
}

@Composable
fun WaitOverlay() {
    val mode = com.nszconverter.util.Opts.waitScreen
    val keepOn by WaitScreen.keepOn.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    // shown once idle while work runs; when the work ends under it, it stays (with the result) until a touch
    var shown by remember { mutableStateOf(false) }
    val idle = now - WaitScreen.lastTouch >= WaitScreen.IDLE_MS
    if (mode == "off" || !idle) shown = false
    else if (keepOn) shown = true
    val black = shown && mode == "black"
    WaitScreen.covering = black

    val activity = LocalContext.current as? Activity
    DisposableEffect(shown, black) {
        val w = activity?.window
        if (w != null) {
            w.attributes = w.attributes.apply { screenBrightness = if (shown) 0.02f else android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
            val c = WindowCompat.getInsetsController(w, w.decorView)
            if (black) { c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE; c.hide(WindowInsetsCompat.Type.systemBars()) }
            else c.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { }
    }
    if (black) BlackWait(now, keepOn)
}

private val dim = Color(0xFF8A8A8A)
private val dimmer = Color(0xFF5A5A5A)

@Composable
private fun BlackWait(now: Long, working: Boolean) {
    val ctx = LocalContext.current
    val tasks by TaskQueue.tasks.collectAsState()
    val transfers by Link.transfers.collectAsState()
    val since = remember { System.currentTimeMillis() }
    // the block moves a little every minute, so nothing sits on the same pixels for hours
    val minute = (now / 60_000L).toInt()
    val rnd = remember(minute) { java.util.Random(minute.toLong() * 7919) }
    val fx = remember(minute) { rnd.nextFloat() }; val fy = remember(minute) { rnd.nextFloat() }
    val time = remember(now / 1000) { android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date(now)) }
    val battery = remember(now / 30_000) {
        ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.let { i ->
            val pct = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
            val charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            if (pct < 0) null else "$pct%" + if (charging) " ⚡" else ""
        }
    }
    val running = tasks.firstOrNull { it.state == TaskQueue.State.RUNNING }
    val waiting = tasks.count { it.state == TaskQueue.State.WAITING }
    val moving = transfers.filter { it.state == "running" || it.state == "waiting" || it.state == "reconnecting" }
    // finished while this screen was up: the result, so a glance on waking tells
    val endedHere = tasks.filter { (it.finished ?: 0) >= since }
    val failed = endedHere.count { it.state == TaskQueue.State.FAILED }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)
        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { WaitScreen.touched() }) {
        val blockW = minOf(maxWidth - 32.dp, 420.dp)
        val x = (maxWidth - blockW) * fx
        val y = (maxHeight * 0.55f) * fy
        Column(Modifier.offset(x, y).widthIn(max = blockW).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(time + (battery?.let { "  ·  $it" } ?: ""), color = dim, fontSize = 28.sp)
            if (running != null) {
                val p = running.progress
                val left = running.started?.let { s -> if (p > 0.02f) ((now - s) * (1 - p) / p).toLong() else null }
                Progress(running.title, running.phase, p,
                    listOfNotNull("${(p * 100).toInt()}%", left?.let { stringResource(R.string.wait_left, dur(it)) }).joinToString(" · "))
            }
            moving.forEach { t ->
                val p = if (t.total > 0) t.done.toFloat() / t.total else 0f
                val left = if (t.speed > 0) (t.total - t.done) * 1000 / t.speed else null
                Progress(stringResource(if (t.sending) R.string.link_sending_to else R.string.link_receiving_from, t.peer), t.label, p,
                    listOfNotNull("${(p * 100).toInt()}%", t.speed.takeIf { it > 0 }?.let { "${it.humanBytes()}/s" }, left?.let { stringResource(R.string.wait_left, dur(it)) }).joinToString(" · "))
            }
            if (waiting > 0) Text(stringResource(R.string.wait_more, waiting), color = dimmer, fontSize = 13.sp)
            if (!working) Text(
                if (failed > 0) stringResource(R.string.wait_done_failed, endedHere.size, failed) else stringResource(R.string.wait_done, endedHere.size.coerceAtLeast(1)),
                color = if (failed > 0) Color(0xFF9A5A5A) else dim, fontSize = 15.sp)
            // the way back, only at first
            if (now - since < 6_000) Text(stringResource(R.string.wait_tap), color = dimmer, fontSize = 12.sp)
        }
    }
}

@Composable
private fun Progress(title: String, detail: String, p: Float, line: String) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, color = dim, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (detail.isNotEmpty()) Text(detail, color = dimmer, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        LinearProgressIndicator(progress = { p.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(3.dp),
            color = dim, trackColor = Color(0xFF1C1C1C), strokeCap = androidx.compose.ui.graphics.StrokeCap.Round)
        Text(line, color = dimmer, fontSize = 12.sp)
    }
}

private fun dur(ms: Long): String {
    val m = (ms / 60_000).coerceAtLeast(1)
    return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"
}
