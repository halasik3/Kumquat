package com.nszconverter.link

import android.content.Context
import com.nszconverter.nup.FileFinder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Repairing a .nup from a paired device: a check here finds damaged files (by their fingerprints); the other device looks in its
 * own .nup files of the same game for files with those fingerprints, checks them, and sends just those; they're swapped in here.
 */
object NupRepair {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("nup_damage", Context.MODE_PRIVATE)

    /** The damaged files a check found in [f] (kept while the file is unchanged since). */
    fun remember(ctx: Context, f: File, shas: List<String>) =
        prefs(ctx).edit().putString(f.absolutePath, JSONObject().put("size", f.length()).put("mtime", f.lastModified()).put("shas", JSONArray(shas)).toString()).apply()

    fun forget(ctx: Context, f: File) = prefs(ctx).edit().remove(f.absolutePath).apply()

    fun damaged(ctx: Context, f: File): List<String>? = runCatching {
        val o = JSONObject(prefs(ctx).getString(f.absolutePath, null) ?: return null)
        if (o.optLong("size") != f.length() || o.optLong("mtime") != f.lastModified()) return null
        o.getJSONArray("shas").let { a -> (0 until a.length()).map { a.getString(it) } }.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun appOf(tid: String) = com.nszconverter.nup.UpdateFinder.appOf(tid)

    /** The other side: this device's .nup files of game [app] tried in turn until one has every file asked for, then those sent. */
    fun answer(ctx: Context, ch: Channel, m: JSONObject) {
        val app = m.optString("app").lowercase()
        val shas = m.optJSONArray("shas") ?: JSONArray()
        val tools = com.nszconverter.util.Py.get().getModule("nup_tools")
        // each candidate into its own file; the one with the most of them kept (all of them: stop looking)
        var best: Triple<JSONArray, JSONArray, File>? = null
        for ((i, n) in FileFinder.nups(ctx).withIndex()) {
            val info = runCatching { JSONObject(tools.callAttr("library_info", n.absolutePath).toString()) }.getOrNull() ?: continue
            val pk = info.optJSONArray("packages") ?: continue
            if ((0 until pk.length()).none { appOf(pk.getJSONObject(it).getString("title_id")).equals(app, true) }) continue
            val out = File(ctx.cacheDir, "repair-out-$i.bin")
            val r = runCatching { JSONObject(tools.callAttr("pieces_by_sha", n.absolutePath, shas.toString(), out.absolutePath).toString()) }.getOrNull()
            if (r == null || !r.optBoolean("ok")) { out.delete(); continue }
            val pieces = r.getJSONArray("pieces")
            if (best == null || pieces.length() > best.first.length()) { best?.third?.delete(); best = Triple(pieces, r.getJSONArray("missing"), out) } else out.delete()
            if (best.second.length() == 0) break
        }
        if (best == null) { ch.send(JSONObject().put("t", "nup-none")); return }
        val tmp = best.third
        val size = tmp.length()
        ch.send(JSONObject().put("t", "nup-pieces").put("pieces", best.first).put("missing", best.second).put("size", size))
        val buf = ByteArray(1 shl 20)
        tmp.inputStream().use { ins -> var left = size; while (left > 0) { val n = ins.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (n <= 0) break; ch.send(2, buf, 0, n); left -= n } }
        ch.send(JSONObject().put("t", "nup-end"))
        tmp.delete()
    }

    /** This side: asks [peerId] for the files with [shas] of game [app]; (pieces, missing, the file they're in). Blocking. */
    fun fetch(ctx: Context, peerId: String, app: String, shas: List<String>, progress: (Long, Long) -> Unit): Triple<JSONArray, JSONArray, File> = Link.withPeer(peerId) { ch ->
        ch.send(JSONObject().put("t", "nup-files").put("app", app.lowercase()).put("shas", JSONArray(shas)))
        ch.readTimeout(330_000)        // the other device reads its own copies first, which can take minutes for a big game
        val m = ch.recvJson()
        ch.readTimeout(60_000)         // then data flows: silence means it's gone
        when (m.optString("t")) {
            "nup-pieces" -> {}
            "nup-none" -> error("none")
            else -> error("old-version")
        }
        val size = m.optLong("size")
        val blob = File(ctx.cacheDir, "repair-in.bin")
        blob.outputStream().use { o -> var got = 0L; while (got < size) { val (k, b) = ch.recv(); require(k == 2); o.write(b); got += b.size; progress(got, size) } }
        ch.recvJson()   // nup-end
        Triple(m.getJSONArray("pieces"), m.getJSONArray("missing"), blob)
    }
}
