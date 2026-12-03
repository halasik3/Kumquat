package com.nszconverter.tasks

import com.chaquo.python.Python
import com.nszconverter.nup.NupNaming
import com.nszconverter.nup.NupNative
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The conversions the Queue tab offers besides NSP ⇄ NSZ: a .nup into an Eden .nsz, and a game file into a .nup. Run inside a queued job. */
object RepackOps {
    private fun human(b: Long) = if (b >= 1L shl 30) "%.2f GB".format(b / (1L shl 30).toDouble()) else "%.0f MB".format(b / (1L shl 20).toDouble())

    private fun free(dir: String) = runCatching { android.os.StatFs(dir).availableBytes }.getOrDefault(-1L)

    /** A .nup -> one .nsz (game with its update built in, DLC inside) in outDir. */
    fun nupToNsz(nup: File, outDir: String, keysPath: String) {
        val need = nup.length() + (256L shl 20)
        val f = free(outDir)
        if (f in 0 until need) error("Not enough free space in ${File(outDir).name}: about ${human(need)} needed, ${human(f)} free.")
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
        val r = JSONObject(Python.getInstance().getModule("nup_to_nsz").callAttr("convert", nup.absolutePath, outDir, 18, threads, keysPath).toString())
        if (!r.optBoolean("ok")) error(r.optString("error"))
        val outs = r.optJSONArray("outputs")
        if (outs != null) for (i in 0 until outs.length()) TaskQueue.log("✓ ${outs.getString(i)} · ${human(File(outDir, outs.getString(i)).length())}")
    }

    /** A game's NSZ / NSP / XCI / XCZ (one file of one game) -> a .nup in outDir. */
    fun toNup(file: File, outDir: String, keysPath: String, cacheDir: File, capMb: Int = 64) {
        val err = NupNative.loadKeys(keysPath)
        if (err.isNotEmpty()) error("Keys: $err")
        val r = NupNative.probe(file.absolutePath)
        if (r.trimStart().startsWith("{")) error(JSONObject(r).optString("error"))
        val titles = JSONArray(r).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val apps = titles.map { it.getString("app_id") }.distinct()
        if (apps.size != 1) error(if (apps.isEmpty()) "No game in it." else "More than one game in it — use Repack → Game files.")
        if (titles.none { it.getInt("kind") == 0 || it.getInt("kind") == 1 }) error("No game in it, only DLC — a .nup needs the game.")
        val name = titles.firstOrNull { it.optString("name").isNotEmpty() }?.optString("name") ?: apps[0].uppercase()
        val upd = titles.filter { it.getInt("kind") == 1 }.maxByOrNull { it.getLong("version") }
            ?: titles.firstOrNull { it.getInt("kind") == 0 && it.getLong("version") > 0 }   // an .nsz made from a .nup: update built in
        val dlcs = titles.filter { it.getInt("kind") == 2 }.map { it.getString("title_id") }.distinct().size
        val out = File(outDir, NupNaming.fileName(name, upd?.optString("display_version"), upd?.getLong("version"), dlcs))
        if (out.exists()) error("${out.name} exists already in that folder.")
        val tmp = File(cacheDir, "nup-unpack").apply { mkdirs() }
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        val e = NupNative.writeNup(out.absolutePath, arrayOf(file.absolutePath), apps[0], false, 3, capMb.toLong() shl 20, threads, tmp.absolutePath)
        tmp.deleteRecursively()
        if (e.isNotEmpty()) { out.delete(); error(e) }
        TaskQueue.log("✓ ${out.name} · ${human(out.length())}")
    }
}
