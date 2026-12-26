package com.nszconverter.util

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Small choices that used to be fixed (Settings and the screens they belong to). Compose state, so screens follow a change at once.
 * Each default is the behaviour from before the option existed.
 */
object Opts {
    private var ctx: Context? = null
    private fun sp() = ctx!!.getSharedPreferences("options", Context.MODE_PRIVATE)

    /** While the screen is kept on for work and nobody touches it: "off", "dim", or "black" (a dark progress screen, for AMOLED). */
    var waitScreen by mutableStateOf("off"); private set
    /** Buzz when a job finishes. */
    var vibrate by mutableStateOf(true); private set
    /** "auto": download and open Android's installer; "ask": Kumquat asks first; "manual": only from Settings › Check. */
    var updates by mutableStateOf("ask"); private set
    /** Worker threads: 0 = auto (2–8 by the CPU). */
    var threads by mutableStateOf(0); private set
    /** .nup compression level (zstd), 1–19. */
    var nupLevel by mutableStateOf(3); private set
    /** Clean up: "delete" for good, or "trash" (Kumquat trash folder on the same storage, emptied by hand). */
    var cleanup by mutableStateOf("delete"); private set
    /** Clean up's suggestions come ticked. */
    var cleanupTick by mutableStateOf(true); private set
    /** Save backups kept per game: 0 = all. */
    var saveBackups by mutableStateOf(10); private set
    /** A received file whose name exists: "both" (name (2)), "replace", "skip". */
    var onExists by mutableStateOf("both"); private set
    /** Files from paired devices: "ask" where, or "bygame" (game folders without asking; other files still ask). */
    var receive by mutableStateOf("ask"); private set
    /** Indexes sync by themselves when a paired device shows up. */
    var indexAuto by mutableStateOf(true); private set
    /** Names of new .nup / .nsz files: "detailed", "id" (title ID after the title), "plain" (title only). */
    var nameStyle by mutableStateOf("detailed"); private set
    /** Title-only names: a new file whose name is taken "replace"s the older one (after it's written) or gets a "number". */
    var nameTaken by mutableStateOf("replace"); private set
    /** Reachable for paired devices: "screens" (Devices and Saves only), "open" (while Kumquat is open), "always" (background too). */
    var linkVisible by mutableStateOf("open"); private set
    /** Hours an unfinished received transfer (its partial files) is kept for resuming, then deleted. */
    var partialHours by mutableStateOf(24); private set
    /** Other devices: on, or "this device only" (no pairing, sending or network use; Saves for this device alone). */
    var linkEnabled by mutableStateOf(true); private set

    fun load(c: Context) {
        ctx = c.applicationContext
        val p = sp()
        vibrate = p.getBoolean("vibrate", true)
        waitScreen = p.getString("wait_screen", "off") ?: "off"
        updates = p.getString("updates", "ask") ?: "ask"
        threads = p.getInt("threads", 0)
        nupLevel = p.getInt("nup_level", 3).coerceIn(1, 19)
        cleanup = p.getString("cleanup", "delete") ?: "delete"
        cleanupTick = p.getBoolean("cleanup_tick", true)
        saveBackups = p.getInt("save_backups", 10)
        onExists = p.getString("on_exists", "both") ?: "both"
        receive = p.getString("receive", "ask") ?: "ask"
        indexAuto = p.getBoolean("index_auto", true)
        nameStyle = p.getString("name_style", "detailed") ?: "detailed"
        nameTaken = p.getString("name_taken", "replace") ?: "replace"
        linkVisible = p.getString("link_visible", "open") ?: "open"
        partialHours = p.getInt("partial_hours", 24)
        linkEnabled = p.getBoolean("link_enabled", true)
    }

    fun useWaitScreen(v: String) { waitScreen = v; sp().edit().putString("wait_screen", v).apply() }
    fun useVibrate(v: Boolean) { vibrate = v; sp().edit().putBoolean("vibrate", v).apply() }
    fun useUpdates(v: String) { updates = v; sp().edit().putString("updates", v).apply() }
    fun useThreads(v: Int) { threads = v; sp().edit().putInt("threads", v).apply() }
    fun useNupLevel(v: Int) { nupLevel = v.coerceIn(1, 19); sp().edit().putInt("nup_level", nupLevel).apply() }
    fun useCleanup(v: String) { cleanup = v; sp().edit().putString("cleanup", v).apply() }
    fun useCleanupTick(v: Boolean) { cleanupTick = v; sp().edit().putBoolean("cleanup_tick", v).apply() }
    fun useSaveBackups(v: Int) { saveBackups = v; sp().edit().putInt("save_backups", v).apply() }
    fun useOnExists(v: String) { onExists = v; sp().edit().putString("on_exists", v).apply() }
    fun useReceive(v: String) { receive = v; sp().edit().putString("receive", v).apply() }
    fun useIndexAuto(v: Boolean) { indexAuto = v; sp().edit().putBoolean("index_auto", v).apply() }
    fun useLinkEnabled(v: Boolean) { linkEnabled = v; sp().edit().putBoolean("link_enabled", v).apply(); com.nszconverter.link.Link.applyEnabled() }
    fun usePartialHours(v: Int) { partialHours = v; sp().edit().putInt("partial_hours", v).apply(); com.nszconverter.link.Link.sweepPartials() }
    fun useLinkVisible(v: String) { linkVisible = v; sp().edit().putString("link_visible", v).apply(); com.nszconverter.link.Link.applyVisibility() }
    fun useNameTaken(v: String) { nameTaken = v; sp().edit().putString("name_taken", v).apply() }
    fun useNameStyle(v: String) { nameStyle = v; sp().edit().putString("name_style", v).apply() }

    /** Threads for a job: the set number, or (auto) the cores within that job's own range. */
    fun threadsOr(min: Int, max: Int): Int = if (threads > 0) threads else Runtime.getRuntime().availableProcessors().coerceIn(min, max)
    /** Threads to use now. */
    fun threadsNow(): Int = if (threads > 0) threads else Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
    fun cores(): Int = Runtime.getRuntime().availableProcessors()
}
