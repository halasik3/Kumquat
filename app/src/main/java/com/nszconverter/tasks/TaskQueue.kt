package com.nszconverter.tasks

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.chaquo.python.Python
import com.nszconverter.MainActivity
import com.nszconverter.NSZConverterApp
import com.nszconverter.R
import com.nszconverter.nup.NupNative
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import com.nszconverter.util.humanBytes

/**
 * Every long Repack job (a game into a .nup / .nsz, Eden installs, edit, compress, a dump folder, .nup -> .nsz)
 * waits here and runs one after another in the background, kept alive by a foreground service with a
 * notification — so a batch can be lined up and left running with the screen off.
 *
 * A job is a suspend block run in the app's process. Its log lines and progress go to the job, shown in
 * the Queue tab. Jobs live as long as the app's process; the service keeps that alive while any run.
 */
object TaskQueue {
    enum class State { WAITING, RUNNING, DONE, FAILED, STOPPED }

    data class Task(
        val id: String,
        val title: String,
        val kind: String,
        val state: State = State.WAITING,
        val progress: Float = 0f,
        val phase: String = "",
        val log: List<String> = emptyList(),
        /** When each [log] line was written. */
        val stamps: List<Long> = emptyList(),
        val added: Long = System.currentTimeMillis(),
        val started: Long? = null,
        val finished: Long? = null,
        /** The error's stack trace when the job failed, for the exported log. */
        val trace: String? = null,
        /** Size of what went in and of what came out, for "space saved" (0 when the job doesn't make a smaller copy). */
        val before: Long = 0,
        val after: Long = 0,
        /** The running step can stop at any point and carry on from there later (Dump folder, compressing in place). */
        val resumable: Boolean = false,
        /** The game it was about (its application id) and the file it made, for History's cards (icon, Show in Library). */
        val game: String? = null,
        val output: String? = null,
        /** A failure in the app's language (the log has it in English), for the History card. */
        val shownError: String? = null,
    ) {
        /** Bytes saved by a finished job, or 0. */
        val saved get() = if (state == State.DONE && before > after && after > 0) before - after else 0L
        val active get() = state == State.WAITING || state == State.RUNNING
    }

    private val _tasks = MutableStateFlow<List<Task>>(emptyList())
    val tasks = _tasks.asStateFlow()

    private val blocks = mutableMapOf<String, suspend () -> Unit>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var runner: Job? = null
    private var current: Job? = null
    @Volatile private var runningId: String? = null
    private lateinit var app: Context

    /** The job whose code is running on this coroutine (see [log]). */
    private val local = ThreadLocal<String?>()

    /** True while Kumquat is on screen. */
    @Volatile var visible = false

    fun init(ctx: Context) { app = ctx.applicationContext; _savedTotal.value = savedTotal(app) }

    /** Adds a job; it starts when the ones before it are done. Returns its id. */
    fun add(title: String, kind: String, block: suspend () -> Unit): String {
        val id = UUID.randomUUID().toString()
        if (!busy) batteryWarning()
        synchronized(blocks) { blocks[id] = block }
        _tasks.update { it + Task(id, title, kind) }
        start()
        return id
    }

    private val _paused = MutableStateFlow(false)
    /** Paused: the running job finishes, the waiting ones stay until [resume]. Not kept over an app restart. */
    val paused = _paused.asStateFlow()
    fun pause() { _paused.value = true }

    @Volatile private var requeueId: String? = null

    /**
     * Pauses inside the running job when its step can continue later ([Task.resumable]): it stops at the next safe
     * point and goes back to the top of the queue; Resume carries on from there. Other jobs: pause after them.
     */
    fun pauseNow() {
        val t = _tasks.value.firstOrNull { it.state == State.RUNNING }
        _paused.value = true
        if (t?.resumable != true) return
        requeueId = t.id
        cancelNative(); current?.cancel()
    }

    /** Called by a job: which game it is about and the file it made (History shows the game's icon and offers Show in Library). */
    fun tag(game: String? = null, output: String? = null) {
        val id = local.get() ?: return
        edit(id) { it.copy(game = game?.lowercase() ?: it.game, output = output ?: it.output) }
    }

    /** Failed or stopped jobs of this session can run again with the same settings (their code is kept until the app closes). */
    private val retryBlocks = mutableMapOf<String, Pair<Task, suspend () -> Unit>>()
    fun canRetry(id: String) = synchronized(retryBlocks) { id in retryBlocks }
    fun retry(id: String): Boolean {
        val (t, b) = synchronized(retryBlocks) { retryBlocks.remove(id) } ?: return false
        add(t.title, t.kind, b)
        return true
    }

    /** Called by a job when it enters a step that can stop and continue later. */
    fun markResumable(on: Boolean = true) {
        val id = local.get() ?: return
        edit(id) { it.copy(resumable = on) }
    }
    fun resume() { _paused.value = false; if (_tasks.value.any { it.state == State.WAITING }) start() }

    /** Unplugged and under 30%: a long job could run the battery flat halfway (it can be continued, but still). */
    private fun batteryWarning() {
        if (!::app.isInitialized) return
        val bm = app.getSystemService(Context.BATTERY_SERVICE) as? android.os.BatteryManager ?: return
        val pct = bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (pct in 1 until 30 && !bm.isCharging) android.os.Handler(android.os.Looper.getMainLooper()).post {
            android.widget.Toast.makeText(app, com.nszconverter.util.Tr.s(R.string.msg_battery_at_1_s_and_not, pct), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** A log line for the job running this code; false when not inside a job. */
    fun log(line: String): Boolean {
        val id = local.get() ?: return false
        edit(id) { it.copy(log = (it.log + line).takeLast(MAX_LOG), stamps = (it.stamps + System.currentTimeMillis()).takeLast(MAX_LOG)) }
        return true
    }

    /** Records what went in and what came out of the job running this code (added up over several calls). */
    fun sizes(before: Long, after: Long) {
        val id = local.get() ?: return
        edit(id) { it.copy(before = it.before + before, after = it.after + after) }
    }

    /** Space saved by every finished job since the app was installed. */
    fun savedTotal(ctx: Context): Long = ctx.getSharedPreferences("queue", Context.MODE_PRIVATE).getLong("saved_total", 0)
    private val _savedTotal = MutableStateFlow(0L)
    val savedTotalFlow = _savedTotal.asStateFlow()

    /** The running job's progress (one job runs at a time). */
    fun progress(fraction: Float, phase: String? = null) {
        lastOwn = System.currentTimeMillis()
        set(fraction, phase)
    }
    /** When the running job last reported its own progress: the queue's fallback poller stays quiet while it does. */
    @Volatile private var lastOwn = 0L
    private fun set(fraction: Float, phase: String? = null) {
        val id = runningId ?: return
        edit(id) { it.copy(progress = fraction.coerceIn(0f, 1f), phase = phase ?: it.phase) }
    }

    fun stop(id: String) {
        val t = _tasks.value.firstOrNull { it.id == id } ?: return
        when (t.state) {
            State.WAITING -> { synchronized(blocks) { blocks.remove(id) }; edit(id) { it.copy(state = State.STOPPED, finished = System.currentTimeMillis()) } }
            State.RUNNING -> { cancelNative(); current?.cancel() }
            else -> {}
        }
    }

    fun remove(id: String) {
        if (_tasks.value.firstOrNull { it.id == id }?.state == State.RUNNING) return
        synchronized(blocks) { blocks.remove(id) }
        _tasks.update { l -> l.filter { it.id != id } }
    }

    /** Empties History: every finished, failed or stopped job. Also done when the app is closed. */
    fun clearFinished() = _tasks.update { l -> l.filter { it.active } }

    /** A job's full log as text, with the device and app version, for saving or sending with a bug report. */
    fun report(t: Task): String {
        val f = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        val tf = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
        val ver = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).let { "${it.versionName} (${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it)})" } }.getOrDefault("?")
        return buildString {
            appendLine("Kumquat $ver — Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}, ${Build.SUPPORTED_ABIS.firstOrNull()}")
            appendLine("Job: ${t.title}")
            appendLine("Kind: ${t.kind}   Result: ${t.state}")
            appendLine("Id: ${t.id}")
            t.game?.let { appendLine("Game: $it") }
            t.output?.let { appendLine("Output: $it") }
            t.shownError?.let { appendLine("Shown: ${it.replace('\n', ' ')}") }
            if (t.before > 0 && t.after > 0) appendLine("Size: ${t.before} → ${t.after} bytes")
            appendLine("Added: ${f.format(t.added)}" + (t.started?.let { "   Started: ${f.format(it)}" } ?: "") + (t.finished?.let { "   Finished: ${f.format(it)}" } ?: ""))
            appendLine()
            t.log.forEachIndexed { i, l -> appendLine((t.stamps.getOrNull(i)?.let { "[${tf.format(it)}] " } ?: "") + l) }
            t.trace?.let { appendLine(); appendLine("Stack trace:"); appendLine(it) }
        }
    }

    fun moveUp(id: String) = _tasks.update { l ->
        val i = l.indexOfFirst { it.id == id }
        if (i <= 0 || l[i].state != State.WAITING || l[i - 1].state != State.WAITING) l
        else l.toMutableList().also { m -> val x = m[i]; m[i] = m[i - 1]; m[i - 1] = x }
    }

    fun moveDown(id: String) = _tasks.update { l ->
        val i = l.indexOfFirst { it.id == id }
        if (i < 0 || i >= l.lastIndex || l[i].state != State.WAITING || l[i + 1].state != State.WAITING) l
        else l.toMutableList().also { m -> val x = m[i]; m[i] = m[i + 1]; m[i + 1] = x }
    }

    /** A short buzz when a job ends while Kumquat is on screen: one for done, two for failed. */
    private fun buzz(failed: Boolean) = runCatching {
        if (!com.nszconverter.util.Opts.vibrate) return@runCatching
        val v = if (Build.VERSION.SDK_INT >= 31) (app.getSystemService(android.os.VibratorManager::class.java))?.defaultVibrator
            else @Suppress("DEPRECATION") app.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator
        if (v?.hasVibrator() != true) return@runCatching
        val e = if (failed) android.os.VibrationEffect.createWaveform(longArrayOf(0, 60, 90, 60), -1) else android.os.VibrationEffect.createOneShot(40, android.os.VibrationEffect.DEFAULT_AMPLITUDE)
        v.vibrate(e)
    }

    /** Jobs of this kind waiting or running. */
    fun pending(kind: String) = _tasks.value.any { it.kind == kind && (it.state == State.WAITING || it.state == State.RUNNING) }

    val busy get() = _tasks.value.any { it.active }

    private const val MAX_LOG = 3000

    private fun edit(id: String, f: (Task) -> Task) = _tasks.update { l -> l.map { if (it.id == id) f(it) else it } }

    private fun cancelNative() {
        runCatching { NupNative.cancel() }
        runCatching { com.nszconverter.util.Py.get().getModule("nup_tools").callAttr("cancel") }
    }

    @Synchronized
    private fun start() {
        if (runner?.isActive == true || _paused.value) return
        if (::app.isInitialized) ContextCompat.startForegroundService(app, Intent(app, TaskService::class.java))
        runner = scope.launch {
            while (true) {
                if (_paused.value) break
                val next = _tasks.value.firstOrNull { it.state == State.WAITING } ?: break
                val block = synchronized(blocks) { blocks.remove(next.id) }
                if (block == null) { edit(next.id) { it.copy(state = State.STOPPED) }; continue }
                runningId = next.id
                edit(next.id) { it.copy(state = State.RUNNING, phase = com.nszconverter.util.Tr.s(R.string.queue_starting), started = System.currentTimeMillis()) }
                val poll = launch { pollProgress() }
                var failed: String? = null
                var shownFailed: String? = null
                var trace: String? = null
                val j = launch(local.asContextElement(next.id)) {
                    try { block() } catch (e: CancellationException) { throw e } catch (e: Throwable) {
                        failed = e.message ?: e.javaClass.simpleName; trace = e.stackTraceToString().take(8000)
                        shownFailed = (e as? com.nszconverter.util.UserError)?.shown
                    }
                }
                current = j
                j.join()
                poll.cancel()
                if (requeueId == next.id) {
                    // paused partway: back to the top, the same block runs again on Resume and picks up its own progress
                    requeueId = null
                    synchronized(blocks) { blocks[next.id] = block }
                    edit(next.id) { it.copy(state = State.WAITING, phase = com.nszconverter.util.Tr.s(R.string.queue_paused_partway), resumable = false,
                        log = (it.log + "Paused here — Resume continues from this point").takeLast(MAX_LOG),
                        stamps = (it.stamps + System.currentTimeMillis()).takeLast(MAX_LOG)) }
                    _tasks.update { l -> l.filter { it.id == next.id } + l.filter { it.id != next.id } }
                    runningId = null; current = null
                    continue
                }
                val stopped = j.isCancelled && failed == null
                edit(next.id) {
                    it.copy(
                        state = if (failed != null) State.FAILED else if (stopped) State.STOPPED else State.DONE,
                        progress = if (failed == null && !stopped) 1f else it.progress, phase = "",
                        log = if (failed != null) (it.log + "✗ $failed").takeLast(MAX_LOG) else if (stopped) (it.log + "Stopped").takeLast(MAX_LOG) else it.log,
                        stamps = if (failed != null || stopped) (it.stamps + System.currentTimeMillis()).takeLast(MAX_LOG) else it.stamps,
                        finished = System.currentTimeMillis(), trace = trace, shownError = shownFailed,
                    )
                }
                runningId = null
                current = null
                if (failed != null || stopped) _tasks.value.firstOrNull { it.id == next.id }?.let { t -> synchronized(retryBlocks) { retryBlocks[t.id] = t to block } }
                if (::app.isInitialized) _tasks.value.firstOrNull { it.id == next.id }?.let { t ->
                    if (t.saved > 0) {
                        val p = app.getSharedPreferences("queue", Context.MODE_PRIVATE)
                        val total = p.getLong("saved_total", 0) + t.saved
                        p.edit().putLong("saved_total", total).apply()
                        _savedTotal.value = total
                    }
                    LogStore.save(app, t)
                    if (visible) buzz(t.state == State.FAILED)
                    notifyFinished(t)
                }
            }
            if (::app.isInitialized) app.stopService(Intent(app, TaskService::class.java))
        }
    }

    /** Whatever engine is busy reports here: the native importer, the .nup tools, nsz, Eden export. */
    private suspend fun pollProgress() {
        val py = runCatching { com.nszconverter.util.Py.get() }.getOrNull()
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            runCatching {
                // only a fallback for jobs that don't report their own progress: two readers with different words take turns,
                // and the card's lines jump (the GB line vanishing, "Adding packages" and its detail swapping places)
                if (System.currentTimeMillis() - lastOwn < 2000) return@runCatching
                if (NupNative.progress().substringBefore('\t').isNotEmpty()) { Progress.native()?.let { (f, l) -> set(f, l) }; return@runCatching }
                py ?: return@runCatching
                Progress.nupTools()?.let { (f, l) -> set(f, l); return@runCatching }
                val c = py.getModule("converter").callAttr("get_progress")
                val cp = c.callAttr("get", "phase")?.toString() ?: "idle"
                if (cp != "idle") { set(c.callAttr("get", "fraction")?.toFloat() ?: 0f, if (cp == "verifying") com.nszconverter.util.Tr.s(com.nszconverter.R.string.progress_checking) else com.nszconverter.util.Tr.s(com.nszconverter.R.string.progress_compressing)); return@runCatching }
                val e = JSONObject(py.getModule("eden_export").callAttr("get_progress").toString())
                if (e.optString("phase", "idle") != "idle") set(e.optDouble("fraction", 0.0).toFloat(), com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_taking_out_of_eden))
            }
            delay(500)
        }
    }

    @android.annotation.SuppressLint("MissingPermission")   // without it Android simply shows nothing
    private fun notifyFinished(t: Task) {
        if (t.state == State.STOPPED) return
        val ok = t.state == State.DONE
        val text = if (ok) (if (t.saved > 0) com.nszconverter.util.Tr.s(R.string.notify_saved, t.saved.humanBytes(), t.before.humanBytes(), t.after.humanBytes()) else t.log.lastOrNull()?.removePrefix("✓ ") ?: com.nszconverter.util.Tr.s(R.string.notify_done))
            else t.shownError ?: t.log.lastOrNull()?.removePrefix("✗ ") ?: com.nszconverter.util.Tr.s(R.string.notify_failed)
        val left = _tasks.value.count { it.active }
        val tap = PendingIntent.getActivity(app, 2, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(app, NSZConverterApp.DONE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(com.nszconverter.util.Tr.s(if (ok) R.string.notify_done_title else R.string.notify_failed_title, t.title))
            .setContentText(text + if (left > 0) " · " + com.nszconverter.util.Tr.p(R.plurals.notify_more_in_queue, left) else "")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text + if (left > 0) "\n" + com.nszconverter.util.Tr.p(R.plurals.notify_more_in_queue, left) else ""))
            .setAutoCancel(true).setContentIntent(tap)
            .build()
        runCatching { androidx.core.app.NotificationManagerCompat.from(app).notify(t.id.hashCode(), n) }   // no permission: nothing shown
    }

    /** The notification's text. */
    internal fun headline(): Pair<String, Int> {
        val l = _tasks.value
        val run = l.firstOrNull { it.state == State.RUNNING }
        val waiting = l.count { it.state == State.WAITING }
        val title = run?.title ?: com.nszconverter.util.Tr.s(if (_paused.value) R.string.notify_queue_paused else R.string.notify_queue)
        val more = if (waiting > 0) " · " + com.nszconverter.util.Tr.p(R.plurals.notify_waiting, waiting) else ""
        return "$title${run?.phase?.takeIf { it.isNotEmpty() }?.let { " — $it" } ?: ""}$more" to ((run?.progress ?: 0f) * 100).toInt()
    }
}

/** Keeps the app's process alive and shows the queue's progress while jobs run. */
class TaskService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(ID, n)
        if (wake == null) wake = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kumquat:queue").apply { setReferenceCounted(false); acquire(12 * 60 * 60 * 1000L) }
        scope.launch {
            val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
            while (isActive) { delay(1500); nm.notify(ID, build()) }
        }
        return START_NOT_STICKY
    }

    private fun build(): Notification {
        val (text, pct) = TaskQueue.headline()
        val tap = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, NSZConverterApp.NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(com.nszconverter.util.Tr.s(R.string.notify_kumquat_queue))
            .setContentText(text.take(90))
            .setProgress(100, pct.coerceIn(0, 100), false)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(tap)
            .build()
    }

    override fun onDestroy() {
        scope.coroutineContext[Job]?.cancel()
        runCatching { wake?.release() }
        super.onDestroy()
    }

    companion object { const val ID = 2042 }
}
