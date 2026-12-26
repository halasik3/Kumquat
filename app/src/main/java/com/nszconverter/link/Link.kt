package com.nszconverter.link

import android.content.Context
import android.net.Uri
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * The Saves screen while it's open: what the other device asks for when syncing saves. Without it (screen closed), save requests are
 * answered "not open", so saves only ever move while Saves is open on both devices.
 */
interface SaveHost {
    /** This device's save of each game: key, name, fp, bytes, mtime, edenId, nativeId. */
    fun saveList(): JSONArray
    /** Copies this device's save of [key] into dir/main and dir/device; [from]: "eden" or "native" for that copy, null for the agreed one. */
    fun saveExport(key: String, dir: File, from: String?)
    /** Puts a save from [peerName] into this device (backups first); returns its fingerprint here. */
    fun saveImport(peerId: String, peerName: String, info: JSONObject, main: File, device: File, auto: Boolean): String
    /** Both fingerprints right after a sync with [peerId]. */
    fun saveRecord(peerId: String, key: String, mine: String, theirs: String)
    /** Sync by itself is on here. */
    val autoSync: Boolean
}

/** A Kumquat seen on the network (not necessarily paired). */
data class Nearby(val id: String, val name: String, val host: String, val port: Int)

/** A paired device, remembered by its public key. */
data class Peer(val id: String, val name: String, val pub: ByteArray, val lastHost: String = "", val lastPort: Int = 0)

/** A pairing waiting for the person to compare the code. */
data class PairAsk(val peerId: String, val name: String, val code: String, val incoming: Boolean, val answer: CompletableDeferred<Boolean>)

/** Files offered by another device, waiting for "where to save" (a folder, or [Link.BY_GAME]). [kinds]: game folder kinds in it. */
data class OfferAsk(val peerName: String, val label: String, val count: Int, val total: Long, val kinds: Set<String>, val answer: CompletableDeferred<String?>)

/** A transfer in progress or finished. */
data class Transfer(val key: String, val peer: String, val label: String, val sending: Boolean, val total: Long,
                    val done: Long = 0, val state: String = "running", val note: String = "", val speed: Long = 0,
                    /** A game file of it on this device (its artwork on the card): the sent one, or the received one once saved. */
                    val art: String = "", val files: Int = 1,
                    /** The game's ID: its kept artwork (sent along with the offer), shown from the start on both sides. */
                    val game: String = "",
                    /** Stopped with what arrived kept: Resume (sending side) or Delete partial (receiving side). */
                    val resumable: Boolean = false, val resumeKey: String = "")

/**
 * One file of an offer: its path inside the offer (folders kept), size, and how to read it on the sending side. [kind] says which game
 * folder it belongs in on the other device ("switch1", "switch2", "eden"), "" for other files.
 */
data class OutFile(val path: String, val size: Long, val kind: String = "", val local: String = "", val game: String = "", val stamp: Long = 0L, val open: () -> java.io.InputStream)

/** A file from the Library: its own game folder kind (a Switch 2 .nup, a Switch 1 .nup, or a file for Eden). */
fun outFileOf(path: String, format: String, appId: String): OutFile {
    val f = File(path)
    val kind = when (format) { "nup" -> if (appId.startsWith("04", true)) "switch2" else "switch1"; else -> "eden" }
    return OutFile(f.name, f.length(), kind, f.absolutePath, appId.lowercase(), f.lastModified()) { f.inputStream() }
}

/**
 * The device link: Kumquats on the same Wi-Fi find each other (Android's network service discovery), pair once by comparing a
 * code, then send files and indexes over an encrypted connection ([Channel]). It listens only while the Devices screen is open
 * or a transfer runs. Port 47820 when free, so a device can also be reached by its address.
 */
object Link {
    const val PORT = 47820
    /** The receiver's answer meaning: each game file into its own game folder. */
    const val BY_GAME = "\u0000by-game"
    private const val TYPE = "_kumquat._tcp."
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var app: Context

    private val _nearby = MutableStateFlow<List<Nearby>>(emptyList()); val nearby = _nearby.asStateFlow()
    private val _peers = MutableStateFlow<List<Peer>>(emptyList()); val peers = _peers.asStateFlow()
    private val _pairAsk = MutableStateFlow<PairAsk?>(null); val pairAsk = _pairAsk.asStateFlow()
    private val _offerAsk = MutableStateFlow<OfferAsk?>(null); val offerAsk = _offerAsk.asStateFlow()
    private val _transfers = MutableStateFlow<List<Transfer>>(emptyList()); val transfers = _transfers.asStateFlow()
    private val _log = MutableStateFlow<List<String>>(emptyList()); val log = _log.asStateFlow()
    private val _listening = MutableStateFlow<String?>(null); val listening = _listening.asStateFlow()

    private var server: ServerSocket? = null
    private var serverJob: Job? = null
    private var nsd: NsdManager? = null
    private var regListener: NsdManager.RegistrationListener? = null
    private var discListener: NsdManager.DiscoveryListener? = null
    private var users = 0
    @Volatile var saveHost: SaveHost? = null
    /** Held for "while Kumquat is open" (the app on screen) and "always" (the background service). */
    private var openHeld = false
    private var alwaysHeld = false
    @Volatile var keepVisible = false; private set
    private val running = java.util.concurrent.atomic.AtomicInteger(0)

    /** A receive in progress, by the send's resume key: a resumed send (after the sender slept or lost Wi-Fi) takes its place. */
    private class Active(val key: String, val ch: Channel, val ended: CompletableDeferred<Unit> = CompletableDeferred(), @Volatile var replaced: Boolean = false)
    private val activeIn = java.util.concurrent.ConcurrentHashMap<String, Active>()
    /** A connection with nothing arriving for this long has lost the other device (it slept or lost Wi-Fi: no goodbye comes). */
    private const val IDLE_TIMEOUT = 60_000
    /** While the other side waits for its user (a pairing code, a send to accept): their question times out first. */
    private const val ASK_TIMEOUT = 330_000

    fun init(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext; loadPeers(); applyVisibility()
        scope.launch { kotlinx.coroutines.delay(5000); sweepPartials() }
    }

    /** Kumquat came on screen / left it: reachable meanwhile when Settings say "while open" (or "always"). */
    @Synchronized
    fun appVisible(on: Boolean) {
        val want = on && com.nszconverter.util.Opts.linkVisible != "screens"
        if (want && !openHeld) { openHeld = true; start() }
        if (!want && openHeld) { openHeld = false; stop() }
    }

    /** "Always": listening in the background with the service's notification; otherwise that stops (transfers keep their own). */
    @Synchronized
    fun applyVisibility() {
        val always = com.nszconverter.util.Opts.linkVisible == "always" && com.nszconverter.util.Opts.linkEnabled
        keepVisible = always
        if (always && !alwaysHeld) {
            alwaysHeld = true; start()
            runCatching { androidx.core.content.ContextCompat.startForegroundService(app, android.content.Intent(app, LinkService::class.java)) }
        }
        if (!always && alwaysHeld) {
            alwaysHeld = false; stop()
            if (running.get() == 0) runCatching { app.stopService(android.content.Intent(app, LinkService::class.java)) }
        }
        if (com.nszconverter.util.Opts.linkVisible == "screens" && openHeld) { openHeld = false; stop() }
    }

    private val indexSynced = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Indexes with a paired device as soon as it's reachable (any screen, or the background with "Always"), when Index sync is
     * automatic: once, then again at most every 30 minutes. One side starts it (the lower id), so they don't both run it.
     */
    private fun autoIndexSync(id: String, name: String) {
        if (!com.nszconverter.util.Opts.indexAuto || !com.nszconverter.util.Opts.linkEnabled || myId() >= id) return
        val now = System.currentTimeMillis()
        val last = indexSynced[id]
        if (last != null && now - last < 30 * 60_000) return
        indexSynced[id] = now
        scope.launch {
            runCatching { IndexSync.run(app, id) }
                .onSuccess { (got, sent) -> if (got > 0 || sent > 0) log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_index_synced, name, got, sent)) }
                .onFailure { indexSynced.remove(id); log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_index_failed, name, it.message ?: "")) }
        }
    }

    /** A question from another device while Kumquat isn't on screen: a notification that opens it. */
    private fun notifyAsk(text: String) {
        if (com.nszconverter.tasks.TaskQueue.visible) return
        runCatching {
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (android.os.Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(ASK_CHANNEL) == null)
                nm.createNotificationChannel(android.app.NotificationChannel(ASK_CHANNEL, com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_ask_channel), android.app.NotificationManager.IMPORTANCE_HIGH))
            val tap = android.app.PendingIntent.getActivity(app, 3, android.content.Intent(app, com.nszconverter.MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(ASK_ID, androidx.core.app.NotificationCompat.Builder(app, ASK_CHANNEL)
                .setSmallIcon(com.nszconverter.R.drawable.ic_launcher_foreground).setContentTitle("Kumquat").setContentText(text)
                .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).setContentIntent(tap).build())
        }
    }
    private const val ASK_CHANNEL = "kumquat_link_requests"
    private const val ASK_ID = 2044
    private fun clearAsk() = runCatching { (app.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).cancel(ASK_ID) }

    fun log(s: String) = _log.update { (it + s).takeLast(80) }

    // ---------------------------------------------------------------- names and paired devices

    private fun sp() = app.getSharedPreferences("link", Context.MODE_PRIVATE)
    fun myName(): String = sp().getString("name", null)?.takeIf { it.isNotBlank() }
        ?: listOf(android.os.Build.MANUFACTURER, android.os.Build.MODEL).joinToString(" ").trim().ifEmpty { "Android" }
    fun setMyName(n: String) { sp().edit().putString("name", n.trim().take(40)).apply(); if (users > 0) { stopNsd(); startNsd() } }
    fun myId() = Identity.id(app)

    private fun loadPeers() {
        val arr = runCatching { JSONArray(sp().getString("peers", "[]")) }.getOrDefault(JSONArray())
        _peers.value = (0 until arr.length()).map { arr.getJSONObject(it) }.map {
            Peer(it.getString("id"), it.optString("name"), unb64(it.getString("pub")), it.optString("host"), it.optInt("port"))
        }
    }
    private fun savePeers() {
        val arr = JSONArray(); _peers.value.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("pub", b64(it.pub)).put("host", it.lastHost).put("port", it.lastPort)) }
        sp().edit().putString("peers", arr.toString()).apply()
    }
    private fun remember(id: String, name: String, pub: ByteArray, host: String?, port: Int?) {
        _peers.update { list ->
            val old = list.firstOrNull { it.id == id }
            val p = Peer(id, name.ifBlank { old?.name ?: id }, pub, host ?: old?.lastHost.orEmpty(), port?.takeIf { it > 0 } ?: old?.lastPort ?: 0)
            list.filter { it.id != id } + p
        }
        savePeers()
    }
    fun forget(id: String) { _peers.update { l -> l.filter { it.id != id } }; savePeers() }
    fun trusted(id: String): ByteArray? = _peers.value.firstOrNull { it.id == id }?.pub

    // ---------------------------------------------------------------- listening (while the screen is open)

    @Synchronized
    fun start() {
        users++
        if (com.nszconverter.util.Opts.linkEnabled) launchServer()
    }

    /** Listening and looking for devices (nothing with "This device only"). */
    @Synchronized
    private fun launchServer() {
        if (serverJob != null) return
        lateinit var me: Job
        me = scope.launch {
            val ss = runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT)) } }
                .getOrElse { ServerSocket(0) }
            synchronized(this@Link) { if (serverJob !== me) { runCatching { ss.close() }; return@launch }; server = ss }
            _listening.value = (localIp() ?: "?") + ":" + ss.localPort
            startNsd()
            while (!ss.isClosed) {
                val s = runCatching { ss.accept() }.getOrNull() ?: break
                scope.launch { serve(s) }
            }
        }
        serverJob = me
    }

    @Synchronized
    private fun shutdownServer() {
        val job = serverJob ?: return
        val ss = server
        serverJob = null; server = null
        scope.launch {
            // a running transfer keeps the connection it has; only new ones stop
            stopNsd()
            runCatching { ss?.close() }
            job.cancel()
            _listening.value = null; _nearby.value = emptyList()
        }
    }

    @Synchronized
    fun stop() {
        users = (users - 1).coerceAtLeast(0)
        if (users == 0) shutdownServer()
    }

    /** Settings › Other devices changed: "This device only" stops all network use; back on, it starts again where it's wanted. */
    @Synchronized
    fun applyEnabled() {
        if (!com.nszconverter.util.Opts.linkEnabled) {
            shutdownServer()
            if (alwaysHeld) { alwaysHeld = false; users = (users - 1).coerceAtLeast(0) }
            keepVisible = false
            if (running.get() == 0) runCatching { app.stopService(android.content.Intent(app, LinkService::class.java)) }
        } else {
            if (users > 0) launchServer()
            applyVisibility()
        }
    }

    private fun localIp(): String? = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is java.net.Inet4Address && !it.isLoopbackAddress }?.hostAddress
    }.getOrNull()

    private fun startNsd() {
        val m = app.getSystemService(Context.NSD_SERVICE) as NsdManager
        nsd = m
        val port = server?.localPort ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "Kumquat " + myName()
            serviceType = TYPE
            setPort(port)
            setAttribute("id", myId())
            setAttribute("name", myName())
        }
        regListener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) {}
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) { log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_announce_failed, e)) }
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) {}
        }
        runCatching { m.registerService(info, NsdManager.PROTOCOL_DNS_SD, regListener) }
        val resolving = java.util.concurrent.Semaphore(1)
        discListener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) { log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_discover_failed, e)) }
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
            override fun onServiceFound(s: NsdServiceInfo) {
                scope.launch {
                    resolving.acquire()
                    @Suppress("DEPRECATION")
                    runCatching {
                        m.resolveService(s, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(i: NsdServiceInfo, e: Int) { resolving.release() }
                            override fun onServiceResolved(i: NsdServiceInfo) {
                                resolving.release()
                                val id = i.attributes["id"]?.let { String(it) } ?: return
                                if (id == myId()) return
                                val name = i.attributes["name"]?.let { String(it) } ?: i.serviceName.removePrefix("Kumquat ")
                                val host = i.host?.hostAddress ?: return
                                _nearby.update { l -> l.filter { it.id != id } + Nearby(id, name, host, i.port) }
                                if (trusted(id) != null) { remember(id, name, trusted(id)!!, host, i.port); autoIndexSync(id, name) }
                            }
                        })
                    }.onFailure { resolving.release() }
                }
            }
            override fun onServiceLost(s: NsdServiceInfo) {
                val name = s.serviceName.removePrefix("Kumquat ")
                _nearby.update { l -> l.filter { it.name != name } }
            }
        }
        runCatching { m.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, discListener) }
    }

    private fun stopNsd() {
        val m = nsd ?: return
        regListener?.let { runCatching { m.unregisterService(it) } }; regListener = null
        discListener?.let { runCatching { m.stopServiceDiscovery(it) } }; discListener = null
    }

    // ---------------------------------------------------------------- connecting

    private fun connect(host: String, port: Int, pair: Boolean): Channel {
        val s = Socket()
        s.connect(InetSocketAddress(host, port), 8000)
        s.soTimeout = IDLE_TIMEOUT; s.tcpNoDelay = true
        return Channel.open(app, s.getInputStream(), s.getOutputStream(), s, myName(), pair, server?.localPort ?: PORT, ::trusted)
    }

    private fun where(id: String): Pair<String, Int>? =
        _nearby.value.firstOrNull { it.id == id }?.let { it.host to it.port }
            ?: _peers.value.firstOrNull { it.id == id }?.takeIf { it.lastHost.isNotEmpty() && it.lastPort > 0 }?.let { it.lastHost to it.lastPort }

    /** Pair with a device found nearby (or by address). Both screens show the code; both must confirm. */
    fun pair(host: String, port: Int) = scope.launch {
        runCatching {
            connect(host, port, true).use { ch ->
                val ok = askPair(ch, incoming = false)
                ch.send(JSONObject().put("t", if (ok) "pair-yes" else "pair-no"))
                ch.readTimeout(ASK_TIMEOUT)
                val theirs = ch.recvJson().optString("t") == "pair-yes"
                if (ok && theirs) { remember(ch.peer.id, ch.peer.name, ch.peer.pub, host, port); log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_paired, ch.peer.name)) }
                else log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_pair_cancelled, ch.peer.name))
            }
        }.onFailure { log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_pair_failed, it.message ?: it.javaClass.simpleName)); _pairAsk.value = null }
    }

    private suspend fun askPair(ch: Channel, incoming: Boolean): Boolean {
        val d = CompletableDeferred<Boolean>()
        _pairAsk.value = PairAsk(ch.peer.id, ch.peer.name, ch.code, incoming, d)
        if (incoming) notifyAsk(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_ask_pair, ch.peer.name))
        val r = withTimeoutOrNull(120_000) { d.await() } ?: false
        _pairAsk.value = null; clearAsk()
        return r
    }

    /** The other side connected. */
    private suspend fun serve(s: Socket) {
        val host = s.inetAddress?.hostAddress
        runCatching {
            s.tcpNoDelay = true; s.soTimeout = IDLE_TIMEOUT
            Channel.open(app, s.getInputStream(), s.getOutputStream(), s, myName(), false, server?.localPort ?: PORT, ::trusted).use { ch ->
                if (trusted(ch.peer.id) == null) {
                    val ok = askPair(ch, incoming = true)
                    ch.send(JSONObject().put("t", if (ok) "pair-yes" else "pair-no"))
                    ch.readTimeout(ASK_TIMEOUT)
                    val theirs = ch.recvJson().optString("t") == "pair-yes"
                    if (ok && theirs) { remember(ch.peer.id, ch.peer.name, ch.peer.pub, host, ch.peer.port); log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_paired, ch.peer.name)) }
                    else log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_pair_cancelled, ch.peer.name))
                    return
                }
                remember(ch.peer.id, ch.peer.name, ch.peer.pub, host, ch.peer.port)
                val m = ch.recvJson()
                when (m.optString("t")) {
                    "offer" -> receive(ch, m)
                    "idx-list" -> IndexSync.answer(app, ch, m)
                    "saves-list", "save-get", "save-put" -> answerSaves(ch, m)
                    "games-list" -> GameCompare.answer(app, ch)
                    "nup-files" -> NupRepair.answer(app, ch, m)
                    "ping" -> ch.send(JSONObject().put("t", "pong"))
                    else -> ch.send(JSONObject().put("t", "unknown"))
                }
            }
        }.onFailure { if (it.message != "not paired") log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_conn_failed, host ?: "?", it.message ?: it.javaClass.simpleName)) }
    }

    // ---------------------------------------------------------------- saves (the Saves screen drives; see SaveHost)

    private fun answerSaves(ch: Channel, m: JSONObject) {
        val host = saveHost ?: run { ch.send(JSONObject().put("t", "saves-closed")); return }
        when (m.optString("t")) {
            "saves-list" -> ch.send(JSONObject().put("t", "saves").put("games", host.saveList()).put("auto", host.autoSync))
            "save-get" -> {
                val dir = File(app.cacheDir, "link-saves/out-" + System.nanoTime())
                try {
                    val e = runCatching { host.saveExport(m.getString("key"), dir, m.optString("from").ifEmpty { null }) }.exceptionOrNull()
                    if (e != null) { ch.send(JSONObject().put("t", "save-error").put("why", e.message ?: "failed")); return }
                    sendTree(ch, dir)
                } finally { dir.deleteRecursively() }
                val r = ch.recvJson()   // the other side's result, so both keep the same record
                if (r.optString("t") == "save-record" && r.optBoolean("ok")) host.saveRecord(ch.peer.id, m.getString("key"), r.getString("theirs"), r.getString("mine"))
            }
            "save-put" -> {
                val dir = File(app.cacheDir, "link-saves/in-" + System.nanoTime())
                try {
                    recvTree(ch, dir)
                    if (m.optBoolean("auto") && !host.autoSync) { ch.send(JSONObject().put("t", "save-done").put("ok", false).put("why", "auto-off")); return }
                    val fp = runCatching { host.saveImport(ch.peer.id, ch.peer.name, m, File(dir, "main"), File(dir, "device"), m.optBoolean("auto")) }
                        .getOrElse { ch.send(JSONObject().put("t", "save-done").put("ok", false).put("why", it.message ?: "failed")); return }
                    host.saveRecord(ch.peer.id, m.getString("key"), fp, m.optString("fp"))
                    ch.send(JSONObject().put("t", "save-done").put("ok", true).put("fp", fp))
                } finally { dir.deleteRecursively() }
            }
        }
    }

    /** A small folder (a save: main/ and device/) over [ch]: its file list, then each file, each checked on arrival. */
    fun sendTree(ch: Channel, root: File) {
        val files = if (root.isDirectory) root.walkTopDown().filter { it.isFile }.toList() else emptyList()
        val arr = JSONArray(); files.forEach { arr.put(JSONObject().put("path", it.relativeTo(root).path).put("size", it.length())) }
        ch.send(JSONObject().put("t", "tree").put("files", arr))
        for (f in files) {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            f.inputStream().use { ins -> val buf = ByteArray(1 shl 20); while (true) { val n = ins.read(buf); if (n < 0) break; md.update(buf, 0, n); ch.send(2, buf.copyOf(n)) } }
            ch.send(JSONObject().put("t", "tree-file").put("sha", md.digest().joinToString("") { "%02x".format(it) }))
        }
    }

    fun recvTree(ch: Channel, root: File) {
        val m = ch.recvJson()
        require(m.optString("t") == "tree") { when (m.optString("t")) { "saves-closed" -> "Saves isn't open on the other device"; "save-error" -> m.optString("why"); else -> "save transfer out of step" } }
        val arr = m.getJSONArray("files")
        root.deleteRecursively(); root.mkdirs()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val rel = safePath(o.getString("path")) ?: error("bad file name")
            val size = o.getLong("size")
            require(size in 0..(4L shl 30)) { "save file too big" }
            val dst = File(root, rel); dst.parentFile?.mkdirs()
            val md = java.security.MessageDigest.getInstance("SHA-256")
            dst.outputStream().use { o2 -> var got = 0L; while (got < size) { val (k, b) = ch.recv(); require(k == 2 && got + b.size <= size) { "save transfer out of step" }; o2.write(b); md.update(b); got += b.size } }
            val end = ch.recvJson()
            require(end.optString("t") == "tree-file" && end.optString("sha") == md.digest().joinToString("") { "%02x".format(it) }) { "a save file arrived damaged" }
        }
    }

    /** Opens a connection to a paired device and runs [block] on it. */
    fun <T> withPeer(id: String, block: (Channel) -> T): T {
        val (h, p) = where(id) ?: error("not found on this network: open Devices on it")
        return connect(h, p, false).use { ch -> require(ch.peer.id == id) { "a different device answered" }; block(ch) }
    }

    // ---------------------------------------------------------------- files

    private fun safePath(p: String): String? {
        val parts = p.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.any { it == "." || it == ".." || it.contains('\u0000') }) return null
        return parts.joinToString("/") { com.nszconverter.nup.NupNaming.sanitize(it).ifEmpty { "_" } }
    }

    // ---------------------------------------------------------------- sending and receiving, resumable
    //
    // Data goes in 64 MB blocks; after each block the sender sends its fingerprint and the receiver checks the block it wrote, flushes
    // it to storage and notes it beside the partial file. A dropped connection keeps the partial file: sending the same files again
    // (the sender retries by itself for a while, or Resume) continues after the last checked block. Nothing is combined or re-read
    // at the end; the last block's check is the file's.

    private const val BLOCK = 64L shl 20

    private class NoRetry(msg: String) : Exception(msg)

    /** Outgoing sends that can be resumed or cancelled: transfer key → (peer, label, files), and the connection in use. */
    private val outgoing = java.util.concurrent.ConcurrentHashMap<String, Triple<String, String, List<OutFile>>>()
    private val sockets = java.util.concurrent.ConcurrentHashMap<String, Channel>()
    private val cancelled = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun fileKey(f: OutFile) = hex(sha((myId() + "|" + f.path + "|" + f.size + "|" + f.stamp).toByteArray())).take(20)

    /** How long a dropped send keeps reconnecting by itself, counted from the last time data got through. */
    private const val RETRY_MS = 10 * 60_000L

    /** Send [files] to a paired device; it asks there where to save them. Reconnects by itself for up to 10 minutes if the connection drops. */
    fun send(peerId: String, label: String, files: List<OutFile>, resumeOf: String? = null) = scope.launch {
        val total = files.sumOf { it.size }
        val key = resumeOf ?: ("out-" + System.nanoTime())
        val peerName = _peers.value.firstOrNull { it.id == peerId }?.name ?: peerId
        outgoing[key] = Triple(peerId, label, files); cancelled.remove(key)
        if (resumeOf != null) edit(key) { it.copy(state = "waiting", note = "") }
        else _transfers.update { it + Transfer(key, peerName, label, true, total, state = "waiting",
            art = files.firstOrNull { it.kind.isNotEmpty() && it.local.isNotEmpty() }?.local.orEmpty(), files = files.size,
            game = files.firstOrNull { it.game.isNotEmpty() }?.game.orEmpty()) }
        busy(true)
        var deadline = System.currentTimeMillis() + RETRY_MS
        try {
            while (true) {
                val before = _transfers.value.firstOrNull { it.key == key }?.done ?: 0L
                val r = runCatching { sendOnce(key, peerId, peerName, label, files) }
                if (r.isSuccess || key in cancelled) break
                val e = r.exceptionOrNull()!!
                // data got through on that try: the retry time starts again (a big send that drops late still gets it all)
                if ((_transfers.value.firstOrNull { it.key == key }?.done ?: 0L) > before) deadline = System.currentTimeMillis() + RETRY_MS
                if (e is NoRetry || System.currentTimeMillis() > deadline) {
                    edit(key) { it.copy(state = "failed", note = e.message ?: e.javaClass.simpleName, resumable = e !is NoRetry) }
                    log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_send_failed, label, e.message ?: e.javaClass.simpleName))
                    break
                }
                // the connection dropped (or the device isn't found yet): wait and try again; what arrived stays there
                edit(key) { it.copy(state = "reconnecting", note = e.message ?: e.javaClass.simpleName) }
                kotlinx.coroutines.delay(5000)
            }
            if (key in cancelled) edit(key) { it.copy(state = "failed", note = com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_cancelled), resumable = true) }
        } finally { busy(false); sockets.remove(key) }
    }

    /** Continues a send that stopped (what the other device has is kept there). */
    fun resume(key: String) { val (p, l, f) = outgoing[key] ?: return; send(p, l, f, resumeOf = key) }

    /** Stops a send; the other device keeps what it has, so Resume can continue later. */
    fun cancel(key: String) { cancelled += key; sockets[key]?.close() }

    private fun sendOnce(key: String, peerId: String, peerName: String, label: String, files: List<OutFile>) = withPeer(peerId) { ch ->
        sockets[key] = ch
        if (key in cancelled) throw NoRetry(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_cancelled))
        val total = files.sumOf { it.size }
        val keys = files.map { fileKey(it) }
        val arr = JSONArray(); files.forEachIndexed { i, it -> arr.put(JSONObject().put("path", it.path).put("size", it.size).put("kind", it.kind).put("key", keys[i])) }
        val offer = JSONObject().put("t", "offer").put("label", label).put("files", arr).put("total", total)
            .put("okey", hex(sha(keys.joinToString(",").toByteArray())).take(20)).put("block", BLOCK)
        // the game's artwork travels with the offer, so the other side shows it while it receives
        files.firstOrNull { it.game.isNotEmpty() }?.game?.let { g ->
            offer.put("game", g)
            com.nszconverter.nup.GameIcons.shownFile(app, g).takeIf { it.isFile && it.length() in 1..(256 shl 10) }
                ?.let { offer.put("icon", android.util.Base64.encodeToString(it.readBytes(), android.util.Base64.NO_WRAP)) }
        }
        ch.send(offer)
        ch.readTimeout(ASK_TIMEOUT)
        val a = ch.recvJson()
        // from here data flows all the time: silence means the other device is gone
        ch.readTimeout(IDLE_TIMEOUT)
        if (a.optString("t") != "accept") { edit(key) { it.copy(state = "declined", note = why(a.optString("why"))) }; return@withPeer }
        // what the other device already has of each file: checked bytes (a whole number of blocks), or -1 for a finished file
        val have = a.optJSONArray("have").let { h -> files.indices.map { i -> h?.optLong(i, 0L) ?: 0L } }
        var done = files.indices.sumOf { i -> if (have[i] < 0) files[i].size else have[i] }
        val startDone = done
        edit(key) { it.copy(state = "running", done = done, note = "") }
        val t0 = System.nanoTime(); var shown = done
        // a send that can't get out for a minute (the receiver slept or lost Wi-Fi) blocks for ever: the watchdog closes it, so the
        // send fails cleanly and can resume
        val lastOut = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        val watchdog = Thread {
            try { while (true) { Thread.sleep(5_000); if (System.currentTimeMillis() - lastOut.get() > IDLE_TIMEOUT) { ch.close(); break } } }
            catch (_: InterruptedException) {}
        }.apply { isDaemon = true; name = "kumquat-send-watch"; start() }
        // a reader thread reads and fingerprints ahead (4 pieces of 1 MB, reused) while this one encrypts and sends
        class Piece(val buf: ByteArray? = null, val n: Int = 0, val blk: String? = null, val end: Int = -1, val err: Throwable? = null)
        val pool = java.util.concurrent.ArrayBlockingQueue<ByteArray>(4).apply { repeat(4) { add(ByteArray(1 shl 20)) } }
        val q = java.util.concurrent.ArrayBlockingQueue<Piece>(6)
        val reader = Thread {
            try {
                for ((i, f) in files.withIndex()) {
                    if (have[i] < 0) continue
                    f.open().use { ins ->
                        var skip = have[i]
                        while (skip > 0) { val n = ins.skip(skip); if (n <= 0) { if (ins.read() < 0) error("${f.path} is shorter than before"); skip-- } else skip -= n }
                        var pos = have[i]
                        var md = java.security.MessageDigest.getInstance("SHA-256"); var inBlock = 0L
                        while (pos < f.size) {
                            val b = pool.take()
                            val want = minOf(b.size.toLong(), BLOCK - inBlock, f.size - pos).toInt()
                            val n = ins.read(b, 0, want)
                            if (n < 0) { pool.put(b); error("${f.path} is shorter than before") }
                            if (n == 0) { pool.put(b); continue }
                            md.update(b, 0, n); q.put(Piece(b, n)); pos += n; inBlock += n
                            if (inBlock == BLOCK || pos == f.size) { q.put(Piece(blk = hex(md.digest()))); md = java.security.MessageDigest.getInstance("SHA-256"); inBlock = 0 }
                        }
                    }
                    q.put(Piece(end = i))
                }
            } catch (_: InterruptedException) {
            } catch (e: Throwable) { runCatching { q.put(Piece(err = e)) } }
        }.apply { isDaemon = true; name = "kumquat-send-read"; start() }
        try {
            var left = files.indices.count { have[it] >= 0 }
            while (left > 0) {
                val p = q.take()
                p.err?.let { throw NoRetry(it.message ?: it.javaClass.simpleName) }
                when {
                    p.end >= 0 -> { ch.send(JSONObject().put("t", "file-end").put("i", p.end)); left--; lastOut.set(System.currentTimeMillis()) }
                    p.blk != null -> { ch.send(JSONObject().put("t", "blk").put("sha", p.blk)); lastOut.set(System.currentTimeMillis()) }
                    else -> {
                        ch.send(2, p.buf!!, 0, p.n); pool.put(p.buf); lastOut.set(System.currentTimeMillis())
                        done += p.n
                        if (done - shown >= (8 shl 20) || done == total) {   // the progress at most every 8 MB
                            shown = done
                            val secs = (System.nanoTime() - t0) / 1e9
                            edit(key) { it.copy(done = done, speed = if (secs > 0.5) ((done - startDone) / secs).toLong() else 0) }
                        }
                    }
                }
            }
        } finally { reader.interrupt(); watchdog.interrupt() }
        ch.send(JSONObject().put("t", "sent"))
        val r = ch.recvJson()
        if (r.optBoolean("ok")) { edit(key) { it.copy(state = "done", done = total, note = r.optString("where"), resumable = false) }; outgoing.remove(key); log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_sent, label, peerName)) }
        else { log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_send_failed_there, label, peerName, why(r.optString("why")))); error(why(r.optString("why"))) }
    }

    // ---- unfinished transfers: kept for resuming, then deleted (Devices › Keep unfinished transfers for)

    /** A partial file of an unfinished receive: the file, its size, what it was, when it was last added to. */
    data class Partial(val file: File, val size: Long, val label: String, val modified: Long)

    /** Receives still running: their partial files are never listed or deleted. */
    private fun busyParts(): Set<String> {
        val running = _transfers.value.filter { !it.sending && it.state == "running" }.map { it.resumeKey }.toSet()
        return running.flatMap { k -> runCatching { JSONObject(resumeSp().getString(k, "{}")!!).optJSONArray("parts")?.let { a -> (0 until a.length()).map { a.getString(it) } } }.getOrNull().orEmpty() }.toSet()
    }

    /** Every unfinished transfer's partial file in the folders a send can go to (and the ones remembered for resuming). */
    fun partials(): List<Partial> {
        val labels = HashMap<String, String>()
        val known = mutableSetOf<File>()
        resumeSp().all.forEach { (_, v) -> runCatching { val o = JSONObject(v as String); o.optJSONArray("parts")?.let { a -> for (i in 0 until a.length()) { val f = File(a.getString(i)); labels[f.absolutePath] = o.optString("label"); known += f } } } }
        val roots = listOfNotNull(com.nszconverter.util.GlobalFolders.switch1(app), com.nszconverter.util.GlobalFolders.switch2(app), com.nszconverter.util.GlobalFolders.eden(app),
            com.nszconverter.util.GlobalFolders.extract(app), downloads()).map { File(it) }.filter { it.isDirectory }
        val found = known.filter { it.isFile } + roots.flatMap { r -> r.walkTopDown().maxDepth(4).filter { it.isFile && it.name.startsWith(".kumquat-") && it.name.endsWith(".part") }.toList() }
        val busy = busyParts()
        return found.distinctBy { it.absolutePath }.filter { it.absolutePath !in busy }.map { Partial(it, it.length(), labels[it.absolutePath].orEmpty(), maxOf(it.lastModified(), sideOf(it).lastModified())) }
    }

    /** Deletes a partial file with its note (and the resume entry once none of its files is left). */
    fun deletePartial(f: File) {
        f.delete(); sideOf(f).delete()
        val sp = resumeSp(); val e = sp.edit()
        sp.all.forEach { (k, v) -> runCatching { val a = JSONObject(v as String).optJSONArray("parts"); if (a != null && (0 until a.length()).none { File(a.getString(it)).exists() }) e.remove(k) } }
        e.apply()
    }

    /** Unfinished transfers older than the setting are deleted (at start, on Devices, and when the setting changes). */
    fun sweepPartials() {
        if (!::app.isInitialized) return
        scope.launch {
            val limit = System.currentTimeMillis() - com.nszconverter.util.Opts.partialHours * 3_600_000L
            runCatching { partials().filter { it.modified < limit }.forEach { p -> deletePartial(p.file); log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_partial_expired, p.label.ifEmpty { p.file.name }, p.size.let { com.nszconverter.util.humanBytesOf(it) })) } }
        }
    }

    // ---- receiving: where an offer goes (kept so a resumed send needs no question) and its partial files

    private fun resumeSp() = app.getSharedPreferences("link_resume", Context.MODE_PRIVATE)
    private fun partOf(dir: File, rel: String, fkey: String): File { val w = File(dir, rel); return File(w.parentFile, ".kumquat-$fkey.part") }
    private fun sideOf(part: File) = File(part.parentFile, part.name + ".json")

    /** Deletes what a stopped receive kept (its partial files), so a later send starts over. */
    fun dropPartial(key: String) {
        val t = _transfers.value.firstOrNull { it.key == key } ?: return
        val o = runCatching { JSONObject(resumeSp().getString(t.resumeKey, "{}")!!) }.getOrDefault(JSONObject())
        o.optJSONArray("parts")?.let { a -> for (i in 0 until a.length()) deletePartial(File(a.getString(i))) }
        resumeSp().edit().remove(t.resumeKey).apply()
        edit(key) { it.copy(resumable = false, note = com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_partial_deleted)) }
    }

    private suspend fun receive(ch: Channel, m: JSONObject) {
        val arr = m.getJSONArray("files")
        data class In(val path: String, val size: Long, val kind: String, val key: String)
        val files = (0 until arr.length()).map { arr.getJSONObject(it) }.map {
            In(safePath(it.getString("path")) ?: error("bad file name"), it.getLong("size"), it.optString("kind"), it.optString("key").filter { c -> c.isLetterOrDigit() }.take(40).ifEmpty { "x" + System.nanoTime() })
        }
        val total = files.sumOf { it.size }
        val label = m.optString("label").take(120)
        val okey = m.optString("okey").filter { it.isLetterOrDigit() }.take(40)
        val block = m.optLong("block", BLOCK)
        val game = m.optString("game").lowercase().takeIf { Regex("^[0-9a-f]{16}$").matches(it) }.orEmpty()
        if (game.isNotEmpty()) runCatching {
            val f = com.nszconverter.nup.GameIcons.gameFile(app, game)
            val b = android.util.Base64.decode(m.optString("icon"), android.util.Base64.NO_WRAP)
            if (!f.isFile && b.isNotEmpty() && android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size) != null) f.writeBytes(b)
        }
        // a send that stopped before: the same place, without asking again
        val earlier = okey.takeIf { it.isNotEmpty() }?.let { k -> runCatching { JSONObject(resumeSp().getString(k, null) ?: "") }.getOrNull() }
        val pick: String? = earlier?.optString("pick")?.ifEmpty { null }
            ?: if (com.nszconverter.util.Opts.receive == "bygame" && files.all { it.kind.isNotEmpty() }) BY_GAME else {
                val d = CompletableDeferred<String?>()
                _offerAsk.value = OfferAsk(ch.peer.name, label, files.size, total, files.map { it.kind }.filter { it.isNotEmpty() }.toSet(), d)
                notifyAsk(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_ask_offer, ch.peer.name, label))
                val p = withTimeoutOrNull(300_000) { d.await() }
                _offerAsk.value = null; clearAsk()
                p
            }
        if (pick == null) { ch.send(JSONObject().put("t", "decline").put("why", "declined")); return }
        // the same send again while its earlier connection still looks alive here (the sender slept or lost Wi-Fi): that one is
        // over — close it, let it finish writing, and carry on from what it checked, under one bar instead of two
        if (okey.isNotEmpty()) activeIn[okey]?.let { old ->
            old.replaced = true; old.ch.close()
            withTimeoutOrNull(15_000) { old.ended.await() }
        }
        // where each file goes: the picked folder, or (by game) its own game folder on this device
        val dirs = files.map { f -> File(if (pick == BY_GAME) gameFolder(f.kind) else pick) }
        for (t in dirs.distinct()) if (!t.isDirectory && !t.mkdirs()) { ch.send(JSONObject().put("t", "decline").put("why", "nowrite:${t.absolutePath}")); return }
        val parts = files.mapIndexed { i, f -> partOf(dirs[i], f.path, f.key) }
        // what's here already: checked bytes of each partial file, or -1 when that file arrived completely before
        val have = files.indices.map { i ->
            val side = runCatching { JSONObject(sideOf(parts[i]).readText()) }.getOrNull()
            when {
                side == null || !parts[i].exists() && !side.optBoolean("done") -> 0L
                side.optBoolean("done") && File(side.optString("dst")).exists() -> -1L
                else -> minOf(side.optLong("verified"), parts[i].length()).let { it - it % block }.coerceAtLeast(0)
            }
        }
        // free space per storage (game folders may sit on different cards), for what's still to come
        fun volume(p: String) = p.split('/').filter { it.isNotEmpty() }.let { s -> if (s.getOrNull(1) == "emulated") s.take(3) else s.take(2) }.joinToString("/")
        for ((_, idx) in files.indices.groupBy { volume(dirs[it].absolutePath) }) {
            val dir = dirs[idx[0]]
            val free = runCatching { android.os.StatFs(dir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
            if (free < idx.sumOf { if (have[it] < 0) 0 else files[it].size - have[it] } + (64L shl 20)) {
                ch.send(JSONObject().put("t", "decline").put("why", "nospace:${dir.absolutePath}")); log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_no_space, label, dir.absolutePath)); return
            }
        }
        if (okey.isNotEmpty()) resumeSp().edit().putString(okey, JSONObject().put("pick", pick).put("label", label)
            .put("parts", JSONArray(parts.map { it.absolutePath })).toString()).apply()
        if (earlier != null) log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_resuming, label, ch.peer.name))
        val key = "in-" + System.nanoTime()
        // earlier bars of this same send (one that gave up after the sender went quiet): the new one takes their place
        if (okey.isNotEmpty()) _transfers.update { l -> l.filter { it.sending || it.resumeKey != okey || it.state == "running" } }
        val me = Active(key, ch)
        if (okey.isNotEmpty()) activeIn[okey] = me
        var done = files.indices.sumOf { i -> if (have[i] < 0) files[i].size else have[i] }
        val startDone = done
        _transfers.update { it + Transfer(key, ch.peer.name, label, false, total, done = done, files = files.size, game = game, resumeKey = okey) }
        busy(true)
        val written = mutableListOf<File>()
        try {
            ch.send(JSONObject().put("t", "accept").put("have", JSONArray(have)))
            ch.readTimeout(IDLE_TIMEOUT)
            val t0 = System.nanoTime(); var shown = done
            // a writer thread writes, checks each block against the sender's fingerprint, and notes it as safe beside the partial file
            class W(val buf: ByteArray? = null, val n: Int = 0, val open: Int = -1, val blk: String? = null, val end: Boolean = false, val stop: Boolean = false)
            val pool = java.util.concurrent.ArrayBlockingQueue<ByteArray>(4).apply { repeat(4) { add(ByteArray((1 shl 20) + 64)) } }
            val wq = java.util.concurrent.ArrayBlockingQueue<W>(8)
            val results = java.util.concurrent.ArrayBlockingQueue<Result<Long>>(2)
            val writer = Thread {
                var raf: java.io.RandomAccessFile? = null; var md = java.security.MessageDigest.getInstance("SHA-256")
                var err: Throwable? = null; var verified = 0L; var inBlock = 0L; var cur = -1
                fun note(done: Boolean = false, dst: String = "") = runCatching {
                    sideOf(parts[cur]).writeText(JSONObject().put("verified", verified).put("done", done).put("dst", dst).toString())
                }
                while (true) {
                    val w = try { wq.take() } catch (_: InterruptedException) { break }
                    if (w.stop) break
                    if (w.open >= 0) {
                        cur = w.open; err = null; md = java.security.MessageDigest.getInstance("SHA-256"); inBlock = 0; verified = have[cur]
                        raf = runCatching { parts[cur].parentFile?.mkdirs(); java.io.RandomAccessFile(parts[cur], "rw").apply { setLength(verified); seek(verified) } }.getOrElse { err = it; null }
                        if (err == null) note()
                    }
                    if (w.buf != null) {
                        if (err == null) runCatching { raf!!.write(w.buf, 1, w.n - 1); md.update(w.buf, 1, w.n - 1); inBlock += w.n - 1 }.onFailure { err = it }
                        pool.put(w.buf)
                    }
                    if (w.blk != null && err == null) {
                        if (hex(md.digest()) == w.blk) {
                            runCatching { raf!!.fd.sync() }   // on storage before it's noted as safe
                            verified += inBlock; note()
                        } else { err = IllegalStateException("a piece of ${files[cur].path} arrived damaged"); runCatching { raf!!.setLength(verified) } }
                        md = java.security.MessageDigest.getInstance("SHA-256"); inBlock = 0
                    }
                    if (w.end) {
                        runCatching { raf?.close() }.onFailure { if (err == null) err = it }
                        results.put(err?.let { Result.failure(it) } ?: Result.success(verified)); raf = null
                    }
                }
                runCatching { raf?.close() }
            }.apply { isDaemon = true; name = "kumquat-recv-write"; start() }
            try {
                for ((i, f) in files.withIndex()) {
                    if (have[i] < 0) continue   // arrived completely before
                    wq.put(W(open = i))
                    var got = have[i]
                    while (true) {
                        val b = pool.take()
                        val n = ch.recvInto(b)
                        if (b[0].toInt() == 2) {
                            if (got + (n - 1) > f.size) { pool.put(b); error("more data than announced") }
                            wq.put(W(b, n)); got += n - 1; done += n - 1
                            if (done - shown >= (8 shl 20) || done == total) {   // the progress at most every 8 MB
                                shown = done
                                val secs = (System.nanoTime() - t0) / 1e9
                                edit(key) { it.copy(done = done, speed = if (secs > 0.5) ((done - startDone) / secs).toLong() else 0) }
                            }
                            continue
                        }
                        val msg = JSONObject(String(b, 1, n - 1)); pool.put(b)
                        when (msg.optString("t")) {
                            "blk" -> wq.put(W(blk = msg.optString("sha")))
                            "file-end" -> { require(msg.optInt("i") == i) { "transfer out of step" }; break }
                            else -> error("transfer out of step")
                        }
                    }
                    wq.put(W(end = true))
                    val verified = results.take().getOrThrow()
                    require(verified == f.size) { "${f.path} arrived incomplete" }
                    // in place: Devices › When a file with that name is already there
                    val wanted = File(dirs[i], f.path)
                    val dst = when {
                        wanted.exists() && com.nszconverter.util.Opts.onExists == "skip" -> null
                        com.nszconverter.util.Opts.onExists == "replace" -> wanted
                        else -> unique(wanted)
                    }
                    if (dst == null) { parts[i].delete(); sideOf(parts[i]).delete(); continue }   // received and checked, then dropped
                    // Replace: the old file is moved aside first and removed only once the new one is in place
                    val aside = if (dst.exists()) File(dst.parentFile, dst.name + ".kumquat-old").also { it.delete(); if (!dst.renameTo(it)) error("couldn't replace ${dst.name}") } else null
                    if (!parts[i].renameTo(dst)) { aside?.renameTo(dst); error("couldn't save ${dst.name}") }
                    aside?.delete()
                    runCatching { sideOf(parts[i]).writeText(JSONObject().put("verified", f.size).put("done", true).put("dst", dst.absolutePath).toString()) }
                    written += dst
                }
            } finally { runCatching { wq.put(W(stop = true)) }; writer.join(5000) }
            require(ch.recvJson().optString("t") == "sent") { "transfer out of step" }
            // all here: the resume notes go
            parts.forEach { sideOf(it).delete() }
            if (okey.isNotEmpty()) resumeSp().edit().remove(okey).apply()
            val where = dirs.distinct().joinToString(", ") { it.absolutePath }
            ch.send(JSONObject().put("t", "saved").put("ok", true).put("where", where))
            edit(key) { it.copy(state = "done", done = total, note = where, art = written.firstOrNull { it.extension.lowercase() in setOf("nup", "nsz", "nsp", "xci", "xcz") }?.absolutePath.orEmpty()) }
            log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_received, label, ch.peer.name, where))
        } catch (e: Exception) {
            // replaced by the same send resumed: its bar goes, the new one carries on
            if (me.replaced) { _transfers.update { l -> l.filter { it.key != key } }; return }
            // what was checked stays (partial files and their notes): the same send continues from there
            runCatching { ch.send(JSONObject().put("t", "saved").put("ok", false).put("why", e.message ?: "failed")) }
            val kept = parts.any { it.exists() && it.length() > 0 }
            edit(key) { it.copy(state = "failed", note = (e.message ?: e.javaClass.simpleName) + if (kept) " · " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_partial_kept) else "", resumable = kept) }
            log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_receive_failed, label, e.message ?: e.javaClass.simpleName) + if (written.isNotEmpty()) " " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_l_kept_before, written.size) else "")
        } finally {
            busy(false)
            if (okey.isNotEmpty()) activeIn.remove(okey, me)
            me.ended.complete(Unit)
        }
    }

    /** This device's folder for a game file kind; Download/Kumquat when that folder isn't set. */
    fun gameFolder(kind: String): String = when (kind) {
        "switch1" -> com.nszconverter.util.GlobalFolders.switch1(app)
        "switch2" -> com.nszconverter.util.GlobalFolders.switch2(app)
        "eden" -> com.nszconverter.util.GlobalFolders.eden(app)
        else -> null
    } ?: downloads()

    fun downloads(): String = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "Kumquat").absolutePath

    /** A reason from the other device (a short code) in this device's language. */
    private fun why(code: String): String = when {
        code == "declined" -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_why_declined)
        code.startsWith("nospace:") -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_why_no_space, code.substringAfter(':'))
        code.startsWith("nowrite:") -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_why_no_write, code.substringAfter(':'))
        else -> code
    }

    private fun unique(f: File): File {
        if (!f.exists()) return f
        val base = f.nameWithoutExtension; val ext = f.extension.let { if (it.isEmpty()) "" else ".$it" }
        var n = 2
        while (true) { val c = File(f.parentFile, "$base ($n)$ext"); if (!c.exists()) return c; n++ }
    }

    private fun edit(key: String, f: (Transfer) -> Transfer) = _transfers.update { l -> l.map { if (it.key == key) f(it) else it } }

    /** Drops a send that gave up from the list (what the other device kept stays there; sending the same files again picks it up). */
    fun dismiss(key: String) { outgoing.remove(key); _transfers.update { l -> l.filter { it.key != key } } }

    fun clearFinished() = _transfers.update { l -> l.filter { it.state == "running" || it.state == "waiting" || it.state == "reconnecting" || it.resumable } }

    /** Keeps the app, CPU and Wi-Fi awake while anything is sent or received. */
    private fun busy(on: Boolean) {
        val n = if (on) running.incrementAndGet() else running.decrementAndGet()
        if (on && n == 1) runCatching { androidx.core.content.ContextCompat.startForegroundService(app, android.content.Intent(app, LinkService::class.java)) }
        if (!on && n == 0 && !keepVisible) runCatching { app.stopService(android.content.Intent(app, LinkService::class.java)) }
    }

    fun headline(): Pair<String, Int> {
        val t = _transfers.value.filter { it.state == "running" }
        val total = t.sumOf { it.total }.coerceAtLeast(1); val done = t.sumOf { it.done }
        return (t.firstOrNull()?.let { com.nszconverter.util.Tr.s(if (it.sending) com.nszconverter.R.string.link_sending_to else com.nszconverter.R.string.link_receiving_from, it.peer) + ": " + it.label } ?: "") to (done * 100 / total).toInt()
    }

    /** A folder picked on the sending side, as files with their paths inside it (the folder's name first). */
    fun filesOfTree(ctx: Context, tree: Uri): List<OutFile> {
        val root = androidx.documentfile.provider.DocumentFile.fromTreeUri(ctx, tree) ?: return emptyList()
        val out = mutableListOf<OutFile>()
        fun walk(d: androidx.documentfile.provider.DocumentFile, rel: String) {
            for (c in d.listFiles()) {
                val p = if (rel.isEmpty()) c.name.orEmpty() else rel + "/" + c.name
                if (c.isDirectory) walk(c, p)
                else out += OutFile(p, c.length(), "", stamp = c.lastModified()) { ctx.contentResolver.openInputStream(c.uri) ?: error("can't read ${c.name}") }
            }
        }
        walk(root, root.name.orEmpty().ifEmpty { "folder" })
        return out
    }

    fun filesOfUris(ctx: Context, uris: List<Uri>): List<OutFile> = uris.map { u ->
        var name = "file"; var size = 0L
        ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) { name = c.getString(0) ?: name; size = if (c.isNull(1)) 0 else c.getLong(1) }
        }
        val stamp = runCatching { ctx.contentResolver.query(u, arrayOf(android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L } }.getOrNull() ?: 0L
        OutFile(name, size, "", stamp = stamp) { ctx.contentResolver.openInputStream(u) ?: error("can't read $name") }
    }

    internal fun runAsync(block: suspend () -> Unit) = scope.launch { block() }
}
