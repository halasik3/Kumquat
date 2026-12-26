package com.nszconverter.tasks

import com.nszconverter.R
import com.nszconverter.util.fail
import com.nszconverter.util.Tr
import com.chaquo.python.Python
import com.nszconverter.nup.NupNaming
import com.nszconverter.nup.NupNative
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Repack → Convert files: a .nup into an Eden .nsz, a game file into a .nup, and NSP ⇄ NSZ / XCI ⇄ XCZ. Run inside a queued job. */
object RepackOps {
    /**
     * A .nup's files out into a folder next to the output: base/, updates/<version>/, dlc/<id>/<n>/, each with exefs/ and romfs/ —
     * the layout Dump folder packs again. Every file decompressed and checked; a stopped run continues where it left off.
     */
    fun extract(file: java.io.File, outDir: String, parts: Set<String> = setOf("base", "updates", "dlc"), merged: Boolean = false,
                dest: java.io.File = java.io.File(outDir, file.nameWithoutExtension)) {
        TaskQueue.markResumable()
        // merged: the game as it plays (newest update applied) in one exefs/ + romfs/; parts are then "game" and "dlc"
        val want = if (merged) listOfNotNull("game".takeIf { "base" in parts || "updates" in parts }, "dlc".takeIf { "dlc" in parts })
            else listOf("base", "updates", "dlc").filter { it in parts }
        val r = org.json.JSONObject(kotlinx.coroutines.runBlocking {
            Progress.polling(Progress::nupTools) {
                com.nszconverter.util.Py.get().getModule("nup_tools").callAttr("extract_nup", file.absolutePath, dest.absolutePath, want.joinToString(","), merged).toString()
            }
        })
        TaskQueue.markResumable(false)
        if (!r.optBoolean("ok")) error(r.optString("error"))
        TaskQueue.log("✓ ${dest.absolutePath} · ${r.optInt("files")} files written" + (if (r.optInt("skipped") > 0) ", ${r.optInt("skipped")} already there" else "") +
            " · ${human(r.optLong("bytes"))}")
        if (!merged) TaskQueue.log("Packs back into a .nup with Repack → Build → Dump folder.")
    }

    /**
     * One game's NSP / NSZ / XCI / XCZ files (base, update, DLC — together, as an update needs its base) out into a folder, as [extract] writes
     * a .nup's. Through an uncompressed .nup in the output folder, deleted when done: the importer already reads every kind of game file.
     */
    fun unpackGame(files: List<File>, outDir: String, keysPath: String, cacheDir: File, parts: Set<String>, merged: Boolean) {
        val err = NupNative.loadKeys(keysPath)
        if (err.isNotEmpty()) fail("Keys: $err", Tr.s(R.string.jobwork_keys_1_s, err))
        val titles = files.flatMap { f ->
            val r = NupNative.probe(f.absolutePath)
            if (r.trimStart().startsWith("{")) error("${f.name}: " + JSONObject(r).optString("error"))
            JSONArray(r).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        }
        val apps = titles.map { it.getString("app_id") }.distinct()
        if (apps.size != 1) error(if (apps.isEmpty()) "No game in it." else "More than one game in these files.")
        if (titles.none { it.getInt("kind") == 0 || it.getInt("kind") == 1 })
            fail("Only DLC in it: add the game's file too, the DLC is unpacked with it.", Tr.s(R.string.jobwork_unpack_only_dlc))
        val name = titles.firstOrNull { it.optString("name").isNotEmpty() }?.optString("name") ?: apps[0].uppercase()
        val upd = titles.filter { it.getInt("kind") == 1 }.maxByOrNull { it.getLong("version") }
        val dlcs = titles.filter { it.getInt("kind") == 2 }.map { it.getString("title_id") }.distinct().size
        val dest = File(outDir, NupNaming.fileName(name, upd?.optString("display_version"), upd?.getLong("version"), dlcs, apps[0]).removeSuffix(".nup"))
        val tmpNup = File(outDir, ".${dest.name}.unpack.nup").apply { delete() }
        // the temporary .nup and the files it unpacks into, both about the size of the game
        val need = titles.sumOf { it.optLong("size") } * 2
        val free = File(outDir).usableSpace
        if (free in 1 until need) fail("Not enough free space in ${File(outDir).name}: about ${human(need)} needed, ${human(free)} free.",
            Tr.s(R.string.work_not_enough_free_space_in_1, File(outDir).name, human(need), human(free)))
        val tmp = File(cacheDir, "nup-unpack").apply { mkdirs() }
        val threads = com.nszconverter.util.Opts.threadsOr(2, 6)
        TaskQueue.log("Reading the game files…")
        try {
            // the base package only when it's wanted as it is: the writer keeps it anyway when the update can't play without it
            val e = kotlinx.coroutines.runBlocking {
                Progress.polling(Progress::native) { NupNative.writeNup(tmpNup.absolutePath, files.map { it.absolutePath }.toTypedArray(), apps[0], !merged && "base" in parts, 0, 0L, threads, tmp.absolutePath) }
            }
            if (e.isNotEmpty()) error(e)
            extract(tmpNup, outDir, parts, merged, dest)
        } finally { tmpNup.delete(); tmp.deleteRecursively() }
    }

    /** Every file of a .nup read back and checked against its stored hash (nothing is changed). Ends with the verdict in the log. */
    fun check(file: java.io.File, ctx: android.content.Context) {
        val r = org.json.JSONObject(kotlinx.coroutines.runBlocking {
            Progress.polling(Progress::nupTools) { com.nszconverter.util.Py.get().getModule("nup_tools").callAttr("check_nup", file.absolutePath).toString() }
        })
        if (!r.optBoolean("ok")) error(r.optString("error"))
        // what a repair from another device asks for (kept while the file stays as it is)
        val shas = r.optJSONArray("bad_shas")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        if (shas.isEmpty()) com.nszconverter.link.NupRepair.forget(ctx, file) else com.nszconverter.link.NupRepair.remember(ctx, file, shas)
        if (r.optBoolean("good")) {
            TaskQueue.log("✓ " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.check_good, r.optInt("files"), human(r.optLong("bytes"))))
        } else {
            // by part, with what puts it right: a damaged update or DLC can be added again in Edit; the base game means rebuilding
            val parts = r.optJSONArray("parts")
            for (i in 0 until (parts?.length() ?: 0)) {
                val p = parts!!.getJSONObject(i)
                val n = p.optInt("bad"); val of = p.optInt("files")
                TaskQueue.log("✗ " + when (p.optInt("kind")) {
                    0 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.check_part_base, n, of)
                    1 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.check_part_update, n, of)
                    2 -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.check_part_dlc, p.optString("title_id").uppercase(), n, of)
                    else -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.check_part_other, n)
                })
            }
            if ((r.optJSONArray("problems")?.length() ?: 0) > 0) TaskQueue.log("✗ " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.check_layout))
            if (shas.isNotEmpty()) TaskQueue.log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.check_repair_hint))
            error(com.nszconverter.util.Tr.s(com.nszconverter.R.string.check_bad_short))
        }
    }

    /** The damaged files of a .nup (found by Check) fetched from a paired device's copy of the game and swapped in. */
    /**
     * Repair without another device: the damaged files looked for in this device's other .nup files of the game, then in the game's
     * own files (NSP / NSZ / XCI / XCZ in your folders, read into a temporary .nup beside it, deleted after). Only exact copies go in.
     */
    fun repairHere(file: java.io.File, ctx: android.content.Context, app: String) {
        var left = com.nszconverter.link.NupRepair.damaged(ctx, file) ?: error(com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_check_first))
        val total = left.size
        var fixed = 0
        val tools = com.nszconverter.util.Py.get().getModule("nup_tools")
        val cache = ctx.externalCacheDir ?: ctx.cacheDir
        fun takeFrom(src: java.io.File, label: String) {
            val blob = java.io.File(cache, "repair-here.bin")
            try {
                val r = JSONObject(tools.callAttr("pieces_by_sha", src.absolutePath, JSONArray(left).toString(), blob.absolutePath).toString())
                if (!r.optBoolean("ok")) return
                val pieces = r.getJSONArray("pieces")
                if (pieces.length() == 0) return
                val rr = JSONObject(tools.callAttr("repair_nup", file.absolutePath, blob.absolutePath, pieces.toString()).toString())
                if (!rr.optBoolean("ok")) error(rr.optString("error"))
                val missing = r.getJSONArray("missing").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                left = left.filter { it in missing }
                fixed += pieces.length()
                TaskQueue.log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_took, pieces.length(), label))
            } finally { blob.delete() }
        }
        // 1. another .nup of this game on this device
        TaskQueue.progress(0.05f, com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_looking))
        for (n in com.nszconverter.nup.FileFinder.nups(ctx)) {
            if (left.isEmpty()) break
            if (n.absolutePath == file.absolutePath) continue
            val pk = runCatching { JSONObject(tools.callAttr("library_info", n.absolutePath).toString()).optJSONArray("packages") }.getOrNull() ?: continue
            if ((0 until pk.length()).none { com.nszconverter.nup.UpdateFinder.appOf(pk.getJSONObject(it).getString("title_id")).equals(app, true) }) continue
            takeFrom(n, n.name)
        }
        // 2. the game's own files, read into a temporary .nup (raw, base kept) to take the matching files from
        if (left.isNotEmpty()) {
            val keys = java.io.File(java.io.File(ctx.filesDir, "keys"), "prod.keys")
            val games = if (keys.isFile) com.nszconverter.nup.FileFinder.find(ctx, keys.absolutePath, app).map { it.file }.distinct().filter { java.io.File(it).isFile } else emptyList()
            if (!keys.isFile) TaskQueue.log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_no_keys))
            else if (games.isNotEmpty()) {
                val err = NupNative.loadKeys(keys.absolutePath)
                if (err.isNotEmpty()) fail("Keys: $err", Tr.s(R.string.jobwork_keys_1_s, err))
                val tmp = java.io.File(file.parentFile, ".${file.nameWithoutExtension}.repair.nup").apply { delete() }
                val need = games.sumOf { java.io.File(it).length() } * 2
                val free = file.parentFile?.usableSpace ?: 0L
                if (free in 1 until need) TaskQueue.log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_no_space, human(need), human(free)))
                else try {
                    TaskQueue.log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_reading_files, games.size))
                    val unpack = java.io.File(cache, "nup-unpack").apply { mkdirs() }
                    val e = kotlinx.coroutines.runBlocking {
                        Progress.polling(Progress::native) { NupNative.writeNup(tmp.absolutePath, games.toTypedArray(), app, true, 0, 0L, com.nszconverter.util.Opts.threadsOr(2, 6), unpack.absolutePath) }
                    }
                    unpack.deleteRecursively()
                    if (e.isNotEmpty()) TaskQueue.log("⚠ $e") else takeFrom(tmp, com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_the_game_files))
                } finally { tmp.delete() }
            }
        }
        if (fixed == 0) error(com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_none_here))
        if (left.isEmpty()) {
            com.nszconverter.link.NupRepair.forget(ctx, file)
            TaskQueue.log("✓ " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_done, fixed))
        } else {
            com.nszconverter.link.NupRepair.remember(ctx, file, left)
            TaskQueue.log("✓ " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_partly_here, fixed, left.size))
        }
    }

    fun repair(file: java.io.File, ctx: android.content.Context, peerId: String, peerName: String, app: String) {
        val shas = com.nszconverter.link.NupRepair.damaged(ctx, file) ?: error(com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_check_first))
        TaskQueue.log(com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_asking, peerName, shas.size))
        val (pieces, missing, blob) = try {
            com.nszconverter.link.NupRepair.fetch(ctx, peerId, app, shas) { got, size -> if (size > 0) TaskQueue.progress(got.toFloat() / size * 0.8f, com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_receiving)) }
        } catch (e: Exception) {
            error(when (e.message) {
                "none" -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_none, peerName)
                "old-version" -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.cmp_old_version, peerName)
                else -> com.nszconverter.util.Tr.s(com.nszconverter.R.string.cmp_failed, peerName, e.message ?: e.javaClass.simpleName)
            })
        }
        try {
            if (pieces.length() == 0) error(com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_none, peerName))
            TaskQueue.progress(0.85f, com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_fixing))
            val r = org.json.JSONObject(com.nszconverter.util.Py.get().getModule("nup_tools").callAttr("repair_nup", file.absolutePath, blob.absolutePath, pieces.toString()).toString())
            if (!r.optBoolean("ok")) error(r.optString("error"))
            val left = shas.filter { s -> (0 until missing.length()).any { missing.getString(it) == s } }
            if (left.isEmpty()) {
                com.nszconverter.link.NupRepair.forget(ctx, file)
                TaskQueue.log("✓ " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_done, r.optInt("fixed")))
            } else {
                com.nszconverter.link.NupRepair.remember(ctx, file, left)
                TaskQueue.log("✓ " + com.nszconverter.util.Tr.s(com.nszconverter.R.string.repair_partly, r.optInt("fixed"), left.size, peerName))
            }
        } finally { blob.delete() }
    }

    private fun human(b: Long) = if (b >= 1L shl 30) "%.2f GB".format(b / (1L shl 30).toDouble()) else "%.0f MB".format(b / (1L shl 20).toDouble())

    private fun free(dir: String) = runCatching { android.os.StatFs(dir).availableBytes }.getOrDefault(-1L)

    /** A .nup -> one .nsz (game with its update built in, DLC inside) in outDir. */
    /** Returns the size of what it wrote. */
    fun nupToNsz(nup: File, outDir: String, keysPath: String): Long {
        val need = nup.length() + (256L shl 20)
        val f = free(outDir)
        if (f in 0 until need) fail("Not enough free space in ${File(outDir).name}: about ${human(need)} needed, ${human(f)} free.", Tr.s(R.string.jobwork_not_enough_free_space_in_1, File(outDir).name, human(need), human(f)))
        val threads = com.nszconverter.util.Opts.threadsOr(2, 8)
        val r = kotlinx.coroutines.runBlocking {
            Progress.polling(Progress::nupTools) {
                JSONObject(com.nszconverter.util.Py.get().getModule("nup_to_nsz").callAttr("convert", nup.absolutePath, outDir, 18, threads, keysPath).toString())
            }
        }
        if (!r.optBoolean("ok")) error(r.optString("error"))
        val outs = r.optJSONArray("outputs")
        if (outs != null) for (i in 0 until outs.length()) TaskQueue.log("✓ ${outs.getString(i)} · ${human(File(outDir, outs.getString(i)).length())}")
        return if (outs == null) 0 else (0 until outs.length()).sumOf { File(outDir, outs.getString(it)).length() }
    }

    /** .nsp / .xci -> .nsz / .xcz (compress) or .nsz / .xcz -> .nsp / .xci (decompress), into outDir; the file picked stays. */
    fun zip(file: File, outDir: String, keysPath: String, compress: Boolean, level: Int, verify: Boolean) {
        val outName = com.nszconverter.util.Formats.outputName(file.name)
        val dest = File(outDir, outName)
        if (dest.exists()) fail("$outName exists already in that folder.", Tr.s(R.string.jobwork_1_s_exists_already_in_that, outName))
        val need = if (compress) file.length() / 2 else file.length() * 2
        val f = free(outDir)
        if (f in 0 until need) fail("Not enough free space in ${File(outDir).name}: about ${human(need)} needed, ${human(f)} free.", Tr.s(R.string.jobwork_not_enough_free_space_in_1, File(outDir).name, human(need), human(f)))
        val conv = com.nszconverter.util.Py.get().getModule("converter")
        conv.callAttr("setup_keys", keysPath)
        val tmp = File(outDir, ".kumquat_tmp_${System.nanoTime()}").apply { mkdirs() }
        try {
            TaskQueue.log((if (compress) "Compressing " else "Decompressing ") + "${file.name} (${human(file.length())})")
            val threads = com.nszconverter.util.Opts.threadsOr(1, 8)
            val label = if (compress) com.nszconverter.util.Tr.s(com.nszconverter.R.string.progress_compressing) else com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_decompressing)
            val r = kotlinx.coroutines.runBlocking {
                Progress.polling({ Progress.python("converter") { label } }) {
                    if (compress) conv.callAttr("compress_file", file.absolutePath, tmp.absolutePath, level, threads, verify)
                    else conv.callAttr("decompress_nsz", file.absolutePath, tmp.absolutePath)
                }
            }
            fun get(k: String) = runCatching { r.callAttr("get", k)?.toString().orEmpty() }.getOrDefault("")
            if (get("success") != "True") {
                get("stderr").lines().filter { it.isNotBlank() }.takeLast(30).forEach { TaskQueue.log(it) }
                error(get("error").ifEmpty { "nsz failed" })
            }
            val made = File(get("output_path"))
            if (!made.isFile || made.length() == 0L) fail("nsz didn't write an output file", Tr.s(R.string.jobwork_nsz_didn_t_write_an_output))
            if (!made.renameTo(dest)) { made.copyTo(dest); made.delete() }
            TaskQueue.log("✓ $outName · ${human(dest.length())}")
            if (compress) TaskQueue.sizes(file.length(), dest.length())
        } finally { tmp.deleteRecursively() }
    }

    /** A game's NSZ / NSP / XCI / XCZ (one file of one game) -> a .nup in outDir. */
    fun toNup(file: File, outDir: String, keysPath: String, cacheDir: File, capMb: Int = 64) {
        val err = NupNative.loadKeys(keysPath)
        if (err.isNotEmpty()) fail("Keys: $err", Tr.s(R.string.jobwork_keys_1_s, err))
        val r = NupNative.probe(file.absolutePath)
        if (r.trimStart().startsWith("{")) error(JSONObject(r).optString("error"))
        val titles = JSONArray(r).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val apps = titles.map { it.getString("app_id") }.distinct()
        if (apps.size != 1) error(if (apps.isEmpty()) "No game in it." else "More than one game in it — use Repack → Game files.")
        if (titles.none { it.getInt("kind") == 0 || it.getInt("kind") == 1 }) fail("No game in it, only DLC — a .nup needs the game.", Tr.s(R.string.jobwork_no_game_in_it_only_dlc))
        val name = titles.firstOrNull { it.optString("name").isNotEmpty() }?.optString("name") ?: apps[0].uppercase()
        val upd = titles.filter { it.getInt("kind") == 1 }.maxByOrNull { it.getLong("version") }
            ?: titles.firstOrNull { it.getInt("kind") == 0 && it.getLong("version") > 0 }   // an .nsz made from a .nup: update built in
        val dlcs = titles.filter { it.getInt("kind") == 2 }.map { it.getString("title_id") }.distinct().size
        val out = File(outDir, NupNaming.fileName(name, upd?.optString("display_version"), upd?.getLong("version"), dlcs))
        if (out.exists()) fail("${out.name} exists already in that folder.", Tr.s(R.string.jobwork_1_s_exists_already_in_that, out.name))
        val tmp = File(cacheDir, "nup-unpack").apply { mkdirs() }
        val threads = com.nszconverter.util.Opts.threadsOr(2, 6)
        val e = kotlinx.coroutines.runBlocking {
            Progress.polling(Progress::native) { NupNative.writeNup(out.absolutePath, arrayOf(file.absolutePath), apps[0], false, com.nszconverter.util.Opts.nupLevel, capMb.toLong() shl 20, threads, tmp.absolutePath) }
        }
        tmp.deleteRecursively()
        if (e.isNotEmpty()) { out.delete(); error(e) }
        TaskQueue.log("✓ ${out.name} · ${human(out.length())}")
        TaskQueue.sizes(file.length(), out.length())
    }
}
