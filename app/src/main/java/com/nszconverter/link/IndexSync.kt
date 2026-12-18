package com.nszconverter.link

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Indexes (Documents/Kumquat/indexes, "<game id>-<version>.kmap") between paired devices: each side gets the ones it lacks. Only ever
 * adds; an index is the same for everyone with that update, so nothing is replaced or removed. The saved base bytes (basegaps) are game
 * data and stay on the device that made them.
 */
object IndexSync {
    private val NAME = Regex("^[0-9a-f]{16}-\\d+\\.kmap$")

    private fun mine(ctx: Context): Map<String, File> =
        com.nszconverter.nup.Kmaps.dir(ctx).listFiles().orEmpty().filter { it.isFile && NAME.matches(it.name) && it.length() > 0 }.associateBy { it.name }

    /** Runs on the device that started the sync. Returns (received, sent). */
    fun run(ctx: Context, peerId: String): Pair<Int, Int> = Link.withPeer(peerId) { ch ->
        val have = mine(ctx)
        ch.send(JSONObject().put("t", "idx-list").put("names", JSONArray(have.keys.toList())))
        val r = ch.recvJson()                       // what they want from me, what they'll send me
        val want = r.optJSONArray("want").toList().filter { it in have }
        val coming = r.optJSONArray("coming").toList()
        // theirs first, then mine
        val got = takeFiles(ctx, ch, coming)
        giveFiles(ch, want.map { have.getValue(it) })
        got to want.size
    }

    /** The other side's answer to [run]. */
    fun answer(ctx: Context, ch: Channel, m: JSONObject) {
        val have = mine(ctx)
        val theirs = m.optJSONArray("names").toList().filter { NAME.matches(it) }.toSet()
        val want = theirs.filter { it !in have }
        val coming = have.keys.filter { it !in theirs }
        ch.send(JSONObject().put("t", "idx-answer").put("want", JSONArray(want)).put("coming", JSONArray(coming)))
        giveFiles(ch, coming.map { have.getValue(it) })
        val got = takeFiles(ctx, ch, want)
        if (got > 0 || coming.isNotEmpty()) Link.log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.link_index_synced, ch.peer.name, got, coming.size))
    }

    private fun giveFiles(ch: Channel, files: List<File>) {
        val buf = ByteArray(1 shl 20)
        for (f in files) {
            // streamed in pieces, not loaded whole
            val size = f.length().toInt()
            ch.send(JSONObject().put("t", "idx-file").put("name", f.name).put("size", size))
            var left = size
            f.inputStream().use { ins -> while (left > 0) { val n = ins.read(buf, 0, minOf(buf.size, left)); if (n <= 0) break; ch.send(2, buf, 0, n); left -= n } }
            require(left == 0) { "${f.name} changed while sending" }
        }
        ch.send(JSONObject().put("t", "idx-end"))
    }

    private fun takeFiles(ctx: Context, ch: Channel, expected: List<String>): Int {
        val dir = com.nszconverter.nup.Kmaps.dir(ctx)
        var n = 0
        while (true) {
            val m = ch.recvJson()
            if (m.optString("t") == "idx-end") return n
            require(m.optString("t") == "idx-file") { "index sync out of step" }
            val name = m.getString("name"); val size = m.getInt("size")
            require(NAME.matches(name) && name in expected && size in 1..(256 shl 20)) { "unexpected index $name" }
            val tmp = File(dir, "$name.kumquat-part")
            tmp.outputStream().use { o -> var got = 0; while (got < size) { val (k, b) = ch.recv(); require(k == 2); o.write(b); got += b.size } }
            val dst = File(dir, name)
            if (dst.exists() || !tmp.renameTo(dst)) tmp.delete() else n++
        }
    }

    private fun JSONArray?.toList(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }
}
