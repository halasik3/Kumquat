package com.nszconverter.link

import android.content.Context
import com.nszconverter.ui.library.LibGame
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Comparing games between paired devices: each device keeps a short list of its games from its last Library scan (game,
 * name, the update it has, its formats), answers a paired device's "games-list" with it, and the asking side lines both up.
 * Only the list goes over: no files, no artwork.
 */
object GameCompare {
    private fun file(ctx: Context) = File(ctx.filesDir, "library-games.json")

    /** One game on one device: the newest update among its files, and which formats it has (nup / nsz / nsp / xci). */
    data class Entry(val app: String, val name: String, val version: Long, val update: String, val formats: Set<String>, val size: Long)

    fun remember(ctx: Context, games: List<LibGame>) = runCatching {
        val a = JSONArray()
        for (g in games) {
            if (g.appId.isEmpty()) continue
            val newest = g.all.maxByOrNull { it.updateVersion } ?: g
            a.put(JSONObject().put("app", g.appId.lowercase()).put("name", g.name).put("version", newest.updateVersion).put("update", newest.update)
                .put("formats", JSONArray(g.all.map { it.format }.distinct())).put("size", g.all.sumOf { it.size }))
        }
        val tmp = File(file(ctx).path + ".tmp")
        tmp.writeText(JSONObject().put("at", System.currentTimeMillis()).put("games", a).toString())
        tmp.renameTo(file(ctx))
    }

    /** This device's list as last scanned; null if the Library was never opened here. */
    fun mine(ctx: Context): JSONObject? = runCatching { JSONObject(file(ctx).readText()) }.getOrNull()

    fun parse(o: JSONObject): List<Entry> = o.optJSONArray("games")?.let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.map { g ->
            Entry(g.getString("app"), g.optString("name"), g.optLong("version"), g.optString("update"),
                g.optJSONArray("formats")?.let { f -> (0 until f.length()).map { f.getString(it) }.toSet() }.orEmpty(), g.optLong("size"))
        }
    }.orEmpty()

    /** Asks a paired device for its list: (its games, when it scanned), or an error when it has none yet. Blocking. */
    fun theirs(peerId: String): Pair<List<Entry>, Long> = Link.withPeer(peerId) { ch ->
        ch.send(JSONObject().put("t", "games-list"))
        val m = ch.recvJson()
        when (m.optString("t")) {
            "games" -> parse(m) to m.optLong("at")
            "games-none" -> error("no-library")
            else -> error("old-version")
        }
    }

    fun answer(ctx: Context, ch: Channel) {
        val o = mine(ctx)
        ch.send(if (o == null) JSONObject().put("t", "games-none") else o.put("t", "games"))
    }

    data class Diff(val onlyHere: List<Entry>, val onlyThere: List<Entry>, val newerHere: List<Entry>, val newerThere: List<Entry>)

    fun diff(here: List<Entry>, there: List<Entry>): Diff {
        val h = here.associateBy { it.app }; val t = there.associateBy { it.app }
        return Diff(
            onlyHere = here.filter { it.app !in t }.sortedBy { it.name.lowercase() },
            onlyThere = there.filter { it.app !in h }.sortedBy { it.name.lowercase() },
            newerHere = here.filter { e -> t[e.app]?.let { e.version > it.version } == true }.sortedBy { it.name.lowercase() },
            newerThere = there.filter { e -> h[e.app]?.let { e.version > it.version } == true }.sortedBy { it.name.lowercase() },
        )
    }
}
