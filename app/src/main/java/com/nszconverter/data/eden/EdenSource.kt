package com.nszconverter.data.eden

import com.nszconverter.R
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/** An emulator app that exposes its user folder through Android's file picker. */
data class EdenProvider(
    val label: String,
    val packageName: String,
    val authority: String,
    /** Document URI of the provider root, used as the picker's starting point. */
    val rootUri: Uri?,
)

/** What was found inside a picked Eden user folder. */
data class EdenTree(
    val ncaCount: Int,
    val registeredPath: String,
    val titleKeysFound: Boolean,
    val ticketSaves: Int,
    /** Where Eden's title.keys came from (the picked folder, or Eden's app folder), or null. */
    val titleKeysWhere: String? = null,
    /** Where the NAND (installed games) was read, and where the ticket saves came from. */
    val nandWhere: String = "",
    val ticketsWhere: String? = null,
    /** Eden's game folders and external content folders from its config, as plain paths. */
    val edenFolders: List<String> = emptyList(),
    /** Eden's config pointed the NAND somewhere Kumquat couldn't read (the path), if so. */
    val nandUnreadable: String? = null,
    /** JSON request for eden_export.scan(). */
    val requestJson: String,
)

/**
 * Finds every Eden flavour (stable, nightly, Eden Duo, forks…) and walks its
 * user folder over SAF. Eden's files live under Android/data, which other apps
 * can't open directly on Android 11+, but every yuzu-family app ships a
 * DocumentsProvider that the system picker can open — that's what we use.
 *
 * All opened file descriptors are kept here until [closeAll], because the
 * Python side reads them with os.pread.
 */
@Singleton
class EdenSource @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val open = mutableListOf<ParcelFileDescriptor>()

    /** NCA id (lower-case hex) → its document in the last loaded tree (a file, or a folder of 00/01… parts). */
    private val ncaDocs = mutableMapOf<String, Pair<String, Boolean>>()
    /** The open descriptors of each NCA (one per part), so a removed NCA's are closed and its space freed at once. */
    private val ncaFds = mutableMapOf<String, MutableList<ParcelFileDescriptor>>()
    private var loadedFs: Fs? = null

    /** Bumped on every load(): a screen whose scan is older must scan again (its file descriptors are gone). */
    @Volatile var generation = 0
        private set

    fun detectProviders(): List<EdenProvider> {
        val pm = context.packageManager
        val infos = runCatching {
            pm.queryIntentContentProviders(Intent(DocumentsContract.PROVIDER_INTERFACE), 0)
        }.getOrDefault(emptyList())
        val nameRx = Regex("eden|yuzu|sudachi|citron|torzu|suyu", RegexOption.IGNORE_CASE)
        return infos.mapNotNull { ri ->
            val p = ri.providerInfo ?: return@mapNotNull null
            val label = runCatching { p.applicationInfo.loadLabel(pm).toString() }.getOrDefault(p.packageName)
            if (!nameRx.containsMatchIn(p.packageName) && !nameRx.containsMatchIn(label)) return@mapNotNull null
            EdenProvider(label, p.packageName, p.authority, rootUriOf(p.authority))
        }.distinctBy { it.authority }.sortedBy { it.label.lowercase() }
    }

    /**
     * Where the folder picker should open. A root URI, not a document URI: the system picker opens a root
     * directly, but for a document it first asks the provider for the path to it, which Eden's provider
     * doesn't answer — and then the picker falls back to the phone's storage.
     */
    private fun rootUriOf(authority: String): Uri? = runCatching {
        context.contentResolver.query(
            DocumentsContract.buildRootsUri(authority),
            arrayOf(DocumentsContract.Root.COLUMN_ROOT_ID), null, null, null,
        )?.use { c -> if (c.moveToFirst()) DocumentsContract.buildRootUri(authority, c.getString(0)) else null }
    }.getOrNull()

    /** An Eden folder this app already has lasting access to (picked before), so it can be used without the picker. */
    fun grantedTree(authority: String): Uri? = context.contentResolver.persistedUriPermissions
        .firstOrNull { it.uri.authority == authority && it.isReadPermission }?.uri

    fun providerLabelFor(treeUri: Uri): String? =
        detectProviders().firstOrNull { it.authority == treeUri.authority }?.label

    internal data class Doc(val id: String, val name: String, val isDir: Boolean, val size: Long, val mtime: Long = 0L)

    /** Where Eden's files are read: a granted folder (SAF) or plain paths (All files access, e.g. a NAND on an SD card). */
    internal interface Fs {
        fun children(id: String): List<Doc>
        fun open(id: String): ParcelFileDescriptor?
        fun readText(id: String): String
        fun delete(id: String): Boolean
    }

    private inner class TreeFs(val tree: Uri) : Fs {
        override fun children(id: String) = this@EdenSource.children(tree, id)
        override fun open(id: String) = openFd(tree, id)
        override fun readText(id: String) = this@EdenSource.readText(tree, id)
        override fun delete(id: String) = runCatching {
            DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, id))
        }.getOrDefault(false)
    }

    private inner class FileFs : Fs {
        override fun children(id: String) = java.io.File(id).listFiles().orEmpty().map { Doc(it.absolutePath, it.name, it.isDirectory, if (it.isFile) it.length() else 0L, it.lastModified()) }
        override fun open(id: String): ParcelFileDescriptor? = runCatching { ParcelFileDescriptor.open(java.io.File(id), ParcelFileDescriptor.MODE_READ_ONLY) }
            .getOrNull()?.also { synchronized(open) { open += it } }
        override fun readText(id: String) = runCatching { java.io.File(id).readText() }.getOrDefault("")
        override fun delete(id: String) = java.io.File(id).let { if (it.isDirectory) it.deleteRecursively() else it.delete() }
    }

    private fun Fs.child(id: String, name: String) = children(id).firstOrNull { it.name.equals(name, ignoreCase = true) }
    private fun Fs.walk(id: String, vararg path: String): Doc? {
        var cur = id; var last: Doc? = null
        for (seg in path) { last = child(cur, seg) ?: return null; cur = last.id }
        return last
    }

    /** Eden's own folder settings, from config/config.ini ("Data Storage", and "UI" Paths). */
    private data class EdenConfig(val nand: String?, val save: String?, val folders: List<String>)

    private fun parseConfig(text: String): EdenConfig {
        fun value(vararg keys: String) = keys.firstNotNullOfOrNull { k ->
            Regex("""(?m)^\Q$k\E=(.*)$""").find(text)?.groupValues?.get(1)?.trim()?.trim('"')?.takeIf { it.isNotEmpty() }
        }
        val folders = Regex("""(?m)^Paths\\(?:gamedirs|external_content_dirs)\\\d+\\path=(.*)$""").findAll(text)
            .mapNotNull { plainPath(it.groupValues[1].trim().trim('"')) }.distinct().toList()
        return EdenConfig(value("nand_directory", "Paths\\nand_directory"), value("save_directory", "Paths\\save_directory"), folders)
    }

    /** content://com.android.externalstorage.documents/tree/7FB6-B640%3ARoms%2FSwitch → /storage/7FB6-B640/Roms/Switch */
    private fun plainPath(s: String): String? {
        if (s.startsWith("/")) return s
        val u = runCatching { Uri.parse(s) }.getOrNull() ?: return null
        if (u.authority != "com.android.externalstorage.documents") return null
        val id = runCatching { DocumentsContract.getTreeDocumentId(u) }.getOrNull() ?: return null
        val vol = id.substringBefore(':'); val rel = id.substringAfter(':', "")
        val base = if (vol.equals("primary", true)) "/storage/emulated/0" else "/storage/$vol"
        return if (rel.isEmpty()) base else "$base/$rel"
    }

    /** config/config.ini of a granted Eden app folder (at its root, or one folder down), if there is one. */
    private fun configIn(fs: Fs, rootId: String): String? {
        val cfgDir = fs.child(rootId, "config") ?: fs.children(rootId).filter { it.isDir }.firstNotNullOfOrNull { fs.child(it.id, "config") } ?: return null
        return fs.child(cfgDir.id, "config.ini")?.let { fs.readText(it.id) }?.takeIf { it.isNotBlank() }
    }

    /** A path from Eden's config inside its own app folder (…/Android/data/<pkg>/files/X) as the relative path X. */
    private fun relInApp(path: String): String? =
        Regex("/Android/data/[^/]+/files/?(.*)$").find(path)?.groupValues?.get(1)?.trimEnd('/')

    private fun children(tree: Uri, parentId: String): List<Doc> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val out = mutableListOf<Doc>()
        context.contentResolver.query(uri, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val mime = c.getString(2).orEmpty()
                out += Doc(
                    id = c.getString(0),
                    name = c.getString(1).orEmpty(),
                    isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                    size = if (c.isNull(3)) 0L else c.getLong(3),
                    mtime = if (c.isNull(4)) 0L else c.getLong(4),
                )
            }
        }
        return out
    }

    private fun child(tree: Uri, parentId: String, name: String): Doc? =
        children(tree, parentId).firstOrNull { it.name.equals(name, ignoreCase = true) }

    private fun walkPath(tree: Uri, startId: String, vararg path: String): Doc? {
        var id = startId
        var last: Doc? = null
        for (seg in path) {
            last = child(tree, id, seg) ?: return null
            id = last.id
        }
        return last
    }

    /** Breadth-first search for a "registered" dir under …/user/Contents (a NAND folder, or a folder above one). */
    private fun findRegistered(fs: Fs, rootId: String, rootName: String): Pair<Doc, String>? {
        if (rootName.equals("registered", true)) return Doc(rootId, rootName, true, 0) to rootName
        fs.walk(rootId, "user", "Contents", "registered")?.let { return it to "user/Contents/registered" }
        fs.walk(rootId, "nand", "user", "Contents", "registered")?.let { return it to "nand/user/Contents/registered" }
        val queue = ArrayDeque(listOf(Triple(rootId, "", 0)))
        while (queue.isNotEmpty()) {
            val (id, path, depth) = queue.removeFirst()
            for (d in fs.children(id).filter { it.isDir }) {
                val p = if (path.isEmpty()) d.name else "$path/${d.name}"
                if (d.name.equals("registered", true) && path.endsWith("user/Contents", true)) return d to p
                if (depth < 5) queue.addLast(Triple(d.id, p, depth + 1))
            }
        }
        return null
    }

    /** The Eden user dir (holding nand/ and keys/) above a registered path ending in nand/user/Contents/registered. */
    private fun userRootOf(fs: Fs, rootId: String, registeredPath: String): String? {
        val segs = registeredPath.split('/')
        if (segs.size < 4 || !segs.takeLast(4).joinToString("/").equals("nand/user/Contents/registered", true)) return null
        var id = rootId
        for (seg in segs.dropLast(4)) id = fs.child(id, seg)?.id ?: return null
        return id
    }

    private fun openFd(tree: Uri, docId: String): ParcelFileDescriptor? = runCatching {
        context.contentResolver.openFileDescriptor(DocumentsContract.buildDocumentUriUsingTree(tree, docId), "r")
    }.getOrNull()?.also { synchronized(open) { open += it } }

    private fun readText(tree: Uri, docId: String): String = runCatching {
        context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, docId))
            ?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
    }.getOrDefault("")

    // ---------------------------------------------------------------- game saves

    /** One of Eden's user profiles: its ID (the save folder's name) and, when Eden's profile list was readable, its name. */
    data class EdenUser(val id: String, val name: String)

    /**
     * Eden's game saves: user/save/0000000000000000/<profile ID>/<title ID>/, the device saves under the all-zero profile.
     * Under Eden's save folder setting when it has one, else its NAND. Read and written through the same access as the installs
     * (Eden's DocumentsProvider, or plain paths), so the files are copied in and out of plain staging folders.
     */
    inner class EdenSaves internal constructor(private val fs: Fs, private val rootId: String, private val sysSaveId: String?, private val tree: Uri?, val where: String) {
        private val zeroUser = "0".repeat(32)

        /** The profiles that have a save folder (not the device saves' zero profile), with names from Eden's profile list. */
        fun users(): List<EdenUser> {
            val names = profileNames()
            return fs.children(rootId).filter { it.isDir && it.name.length == 32 && it.name != zeroUser && it.name.all { c -> c.isLetterOrDigit() } }
                .map { EdenUser(it.name.uppercase(), names[it.name.uppercase()].orEmpty()) }.sortedBy { it.id }
        }

        /** The games a profile has a save of (title IDs, upper case); the device saves' games too. */
        fun titles(userId: String): Set<String> {
            fun ids(u: String) = fs.child(rootId, u)?.let { d -> fs.children(d.id).filter { it.isDir && it.name.length == 16 }.map { it.name.uppercase() } }.orEmpty()
            return (ids(userId) + ids(zeroUser)).toSet()
        }

        /** A game's save copied out into dest/main and dest/device (each only when Eden has it); false when Eden has neither. */
        /** Folder listings of this read, so each folder is asked for once (cleared by every write). */
        private val listed = HashMap<String, List<Doc>>()
        private fun kids(id: String) = listed.getOrPut(id) { fs.children(id) }
        private fun kid(id: String, name: String) = kids(id).firstOrNull { it.name.equals(name, ignoreCase = true) }

        /**
         * Eden's save of [tid] as plain files in dest/main and dest/device. [dest] is kept between reads: a file with the same size
         * and time as its copy there isn't copied again, files Eden no longer has are removed, a part Eden lacks is removed.
         */
        fun copyOut(userId: String, tid: String, dest: java.io.File): Boolean {
            var any = false
            for ((u, part) in listOf(userId to "main", zeroUser to "device")) {
                val to = java.io.File(dest, part)
                val d = kid(rootId, u)?.let { kid(it.id, tid) }
                if (d == null) { to.deleteRecursively(); continue }
                syncOut(d.id, to.apply { mkdirs() }); any = true
            }
            if (!any) dest.deleteRecursively()
            return any
        }

        private fun syncOut(dirId: String, to: java.io.File) {
            val items = kids(dirId)
            val names = items.map { it.name }.toSet()
            to.listFiles()?.forEach { if (it.name !in names) it.deleteRecursively() }
            for (c in items) {
                val t = java.io.File(to, c.name)
                if (c.isDir) { if (t.isFile) t.delete(); t.mkdirs(); syncOut(c.id, t); continue }
                // unchanged since the last copy (Eden's size and time, kept on the copy): not copied again
                if (t.isFile && c.mtime > 0 && t.length() == c.size && t.lastModified() == c.mtime) continue
                if (t.isDirectory) t.deleteRecursively()
                val tmp = java.io.File(to, c.name + ".kumquat-in")
                (fs.open(c.id) ?: error("can't read ${c.name} in Eden's save")).use { pfd ->
                    java.io.FileInputStream(pfd.fileDescriptor).use { i -> tmp.outputStream().use { o -> i.copyTo(o, 1 shl 16) } }
                }
                if (!tmp.renameTo(t)) { t.delete(); if (!tmp.renameTo(t)) { tmp.delete(); error("can't copy ${c.name}") } }
                if (c.mtime > 0) t.setLastModified(c.mtime)
            }
        }

        /**
         * A save written into Eden: each part the source has (main → the profile's folder, device → the zero profile's) gets exactly
         * the source's files: missing folders made, files written over, files the source lacks removed. Eden must be closed.
         */
        fun writeIn(userId: String, tid: String, srcMain: java.io.File, srcDevice: java.io.File) {
            listed.clear()   // what's read back after this must be Eden as it is then
            for ((u, src) in listOf(userId to srcMain, zeroUser to srcDevice)) {
                if (!src.isDirectory || src.walkTopDown().none { it.isFile }) continue
                val userDir = fs.child(rootId, u)?.id ?: mkdir(rootId, u)
                val gameDir = fs.child(userDir, tid)?.id ?: mkdir(userDir, tid)
                syncTree(src, gameDir)
            }
        }

        private fun syncTree(src: java.io.File, dirId: String) {
            val have = fs.children(dirId).associateBy { it.name }
            val want = src.listFiles().orEmpty().associateBy { it.name }
            for ((n, d) in have) if (n !in want || want.getValue(n).isDirectory != d.isDir) if (!fs.delete(d.id)) error("can't remove $n from Eden's save")
            for ((n, f) in want) {
                val cur = fs.children(dirId).firstOrNull { it.name == n }
                if (f.isDirectory) syncTree(f, cur?.id ?: mkdir(dirId, n))
                else writeFile(dirId, cur?.id, n, f)
            }
        }

        private fun mkdir(parentId: String, name: String): String = when (fs) {
            is FileFs -> java.io.File(parentId, name).apply { mkdirs() }.absolutePath
            else -> DocumentsContract.createDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree!!, parentId),
                DocumentsContract.Document.MIME_TYPE_DIR, name)?.let { DocumentsContract.getDocumentId(it) } ?: error("can't make the folder $name in Eden's saves")
        }

        private fun writeFile(parentId: String, existingId: String?, name: String, from: java.io.File) {
            when (fs) {
                is FileFs -> from.copyTo(java.io.File(parentId, name), overwrite = true)
                else -> {
                    val uri = existingId?.let { DocumentsContract.buildDocumentUriUsingTree(tree!!, it) }
                        ?: DocumentsContract.createDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree!!, parentId), "application/octet-stream", name)
                        ?: error("can't write $name into Eden's save")
                    (context.contentResolver.openOutputStream(uri, "wt") ?: error("can't write $name into Eden's save")).use { o -> from.inputStream().use { it.copyTo(o) } }
                }
            }
        }

        /** Profile names from Eden's profile list (system save 8000000000000010, su/avators/profiles.dat): ID → name. */
        private fun profileNames(): Map<String, String> = runCatching {
            val su = sysSaveId?.let { fs.walk(it, "8000000000000010", "su", "avators", "profiles.dat") } ?: return emptyMap()
            val b = (fs.open(su.id) ?: return emptyMap()).use { pfd -> java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes() } }
            val out = mutableMapOf<String, String>()
            var off = 0x10
            while (off + 0xC8 <= b.size) {
                val raw = b.copyOfRange(off, off + 16)
                val name = String(b, off + 0x28, 0x20, Charsets.UTF_8).substringBefore('\u0000').trim()
                if (raw.any { it.toInt() != 0 } && name.isNotEmpty()) {
                    // the folder's name is the ID as two 64-bit halves, high one first: both byte orders, the folder decides which is right
                    fun hex(a: ByteArray) = a.joinToString("") { "%02X".format(it) }
                    val lo = raw.copyOfRange(0, 8).reversedArray(); val hi = raw.copyOfRange(8, 16).reversedArray()
                    out[hex(hi) + hex(lo)] = name; out[hex(raw)] = name
                }
                off += 0xC8
            }
            out
        }.getOrDefault(emptyMap())
    }

    /** Eden's game saves through a granted folder (its app folder, or one holding a NAND), or null when they can't be found there. */
    fun saves(tree: Uri): EdenSaves? = runCatching {
        val treeFs = TreeFs(tree)
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val cfg = configIn(treeFs, rootId)?.let { parseConfig(it) }
        val label = providerLabelFor(tree) ?: "Eden"
        fun under(fs: Fs, base: String, where: String, tr: Uri?): EdenSaves? {
            val s = fs.walk(base, "user", "save", "0000000000000000") ?: return null
            return EdenSaves(fs, s.id, fs.walk(base, "system", "save")?.id, tr, where)
        }
        // Eden's save folder setting first, then its NAND, then the picked folder itself (a NAND, or a folder above one)
        cfg?.save?.let { sd ->
            val rel = relInApp(sd)
            if (rel != null) treeFs.walk(rootId, *rel.split('/').filter { it.isNotEmpty() }.toTypedArray())?.let { d -> under(treeFs, d.id, label, tree)?.let { return@runCatching it } }
            else if (java.io.File(sd).isDirectory) under(FileFs(), java.io.File(sd).absolutePath, sd, null)?.let { return@runCatching it }
            Unit
        }
        cfg?.nand?.let { n ->
            val rel = relInApp(n)
            if (rel != null) treeFs.walk(rootId, *rel.split('/').filter { it.isNotEmpty() }.toTypedArray())?.let { d -> under(treeFs, d.id, label, tree)?.let { return@runCatching it } }
            else if (java.io.File(n).isDirectory) under(FileFs(), java.io.File(n).absolutePath, n, null)?.let { return@runCatching it }
            Unit
        }
        under(treeFs, rootId, label, tree) ?: treeFs.walk(rootId, "nand")?.let { under(treeFs, it.id, label, tree) }
    }.getOrNull()

    /**
     * Walk Eden's folders and open every NCA. Call [closeAll] when done.
     *
     * [tree] is either Eden's app folder (from its own file picker) or a folder holding a NAND. When Eden's
     * config/config.ini is reachable (in [tree], or in an Eden app folder granted before), its nand_directory /
     * save_directory decide where the NAND and the ticket saves are — a NAND on an SD card is read by its plain path
     * (All files access) — and the title keys come from the app folder's keys/.
     */
    fun load(tree: Uri, onStatus: (String) -> Unit): EdenTree {
        closeAll()
        val treeFs = TreeFs(tree)
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val rootName = runCatching {
            context.contentResolver.query(
                DocumentsContract.buildDocumentUriUsingTree(tree, rootId),
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null,
            )?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull().orEmpty()

        // Eden's app folder: the picked one when it has a config, else one granted earlier through Eden's picker
        onStatus(com.nszconverter.util.Tr.s(R.string.msg_reading_eden_s_settings))
        var appFs: Fs? = null; var appRoot = ""; var appLabel = ""
        var cfgText = configIn(treeFs, rootId)
        if (cfgText != null) { appFs = treeFs; appRoot = rootId; appLabel = providerLabelFor(tree)?.let { com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_app_folder_of, it) } ?: com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_the_picked_folder) }
        else for (p in detectProviders()) {
            if (p.authority == tree.authority) continue
            val g = grantedTree(p.authority) ?: continue
            val fs = TreeFs(g); val r = runCatching { DocumentsContract.getTreeDocumentId(g) }.getOrNull() ?: continue
            val t = runCatching { configIn(fs, r) }.getOrNull() ?: continue
            appFs = fs; appRoot = r; appLabel = com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_app_folder_of, p.label); cfgText = t; break
        }
        val cfg = cfgText?.let { parseConfig(it) }
        val app: Fs? = appFs

        // the NAND: where Eden's config says, when that's outside its app folder and readable by path
        var nandFs: Fs = treeFs
        var nandRoot = rootId; var nandRootName = rootName
        var nandWhere = providerLabelFor(tree)?.let { com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_app_folder_of, it) } ?: com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_the_picked_folder)
        var nandUnreadable: String? = null
        cfg?.nand?.let { n ->
            val rel = relInApp(n)
            when {
                rel != null && app != null -> app.walk(appRoot, *rel.split('/').filter { it.isNotEmpty() }.toTypedArray())?.let {
                    nandFs = app; nandRoot = it.id; nandRootName = it.name; nandWhere = appLabel
                }
                rel == null && java.io.File(n).isDirectory && java.io.File(n).canRead() -> {
                    nandFs = FileFs(); nandRoot = java.io.File(n).absolutePath; nandRootName = java.io.File(n).name; nandWhere = n
                }
                rel == null -> nandUnreadable = n
                else -> {}
            }
            Unit
        }

        onStatus(com.nszconverter.util.Tr.s(R.string.msg_looking_for_user_contents_registered))
        val reg = findRegistered(nandFs, nandRoot, nandRootName)
            ?: throw IllegalStateException(
                nandUnreadable?.let { com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_eden_nand_unreadable, it) }
                    ?: com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_eden_no_registered)
            )
        val (registered, regPath) = reg

        val ncas = JSONArray()
        ncaDocs.clear()
        ncaFds.clear()
        loadedFs = nandFs
        generation++
        fun walk(dirId: String, rel: String) {
            for (d in nandFs.children(dirId)) {
                val name = d.name
                val path = if (rel.isEmpty()) name else "$rel/$name"
                if (name.endsWith(".nca", ignoreCase = true)) {
                    ncaDocs[name.substringBefore('.').lowercase()] = d.id to d.isDir
                    val parts = JSONArray()
                    val files = if (d.isDir) nandFs.children(d.id).filter { !it.isDir }.sortedBy { it.name } else listOf(d)
                    var ok = files.isNotEmpty()
                    for (f in files) {
                        val pfd = nandFs.open(f.id)
                        if (pfd == null) { ok = false; break }
                        ncaFds.getOrPut(name.substringBefore('.').lowercase()) { mutableListOf() }.add(pfd)
                        val size = if (f.size > 0) f.size else pfd.statSize
                        parts.put(JSONObject().put("fd", pfd.fd).put("size", size))
                    }
                    if (ok) ncas.put(JSONObject().put("name", path).put("parts", parts))
                } else if (d.isDir) {
                    walk(d.id, path)
                }
            }
            onStatus(com.nszconverter.util.Tr.s(R.string.msg_found_1_s_ncas, ncas.length()))
        }
        walk(registered.id, "")

        // title keys: keys/ in Eden's app folder (or next to the NAND)
        val titleKeys = StringBuilder()
        var keysWhere: String? = null
        fun keysFrom(fs: Fs, root: String, where: String) {
            if (keysWhere != null) return
            val k = fs.child(root, "keys") ?: return
            fs.children(k.id).filter { !it.isDir && it.name.startsWith("title.keys", ignoreCase = true) }
                .forEach { titleKeys.append(fs.readText(it.id)).append('\n'); keysWhere = where }
        }
        app?.let { keysFrom(it, appRoot, appLabel) }
        userRootOf(nandFs, nandRoot, regPath)?.let { keysFrom(nandFs, it, nandWhere) }

        // ticket saves (ES, 80000000000000e1/e2): under save_directory, and the NAND's own system/save
        val tickets = JSONArray()
        var ticketsWhere: String? = null
        fun ticketsFrom(fs: Fs, saveDirId: String, where: String) {
            for (d in fs.children(saveDirId)) {
                if (!d.name.startsWith("80000000000000e", ignoreCase = true)) continue
                val files = if (d.isDir) fs.children(d.id).filter { !it.isDir } else listOf(d)
                for (f in files) fs.open(f.id)?.let { pfd ->
                    tickets.put(JSONObject().put("fd", pfd.fd).put("size", if (f.size > 0) f.size else pfd.statSize))
                    ticketsWhere = ticketsWhere ?: where
                }
            }
        }
        cfg?.save?.let { sd ->
            val rel = relInApp(sd)
            if (rel != null && app != null) app.walk(appRoot, *(rel.split('/').filter { it.isNotEmpty() } + listOf("system", "save")).toTypedArray())
                ?.let { ticketsFrom(app, it.id, com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_eden_save_folder, appLabel)) }
            else if (rel == null && java.io.File(sd, "system/save").isDirectory) ticketsFrom(FileFs(), java.io.File(sd, "system/save").absolutePath, sd)
            Unit
        }
        nandFs.walk(nandRoot, "system", "save")?.let { ticketsFrom(nandFs, it.id, com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_the_nand)) }
            ?: userRootOf(nandFs, nandRoot, regPath)?.let { u -> nandFs.walk(u, "nand", "system", "save")?.let { ticketsFrom(nandFs, it.id, com.nszconverter.util.Tr.s(com.nszconverter.R.string.m_the_nand)) } }

        val req = JSONObject()
            .put("ncas", ncas)
            .put("title_keys", titleKeys.toString())
            .put("ticket_files", tickets)
        return EdenTree(
            ncaCount = ncas.length(),
            registeredPath = regPath,
            titleKeysFound = titleKeys.isNotBlank(),
            titleKeysWhere = keysWhere,
            ticketSaves = tickets.length(),
            nandWhere = nandWhere,
            ticketsWhere = ticketsWhere,
            edenFolders = cfg?.folders.orEmpty(),
            nandUnreadable = nandUnreadable,
            requestJson = req.toString(),
        )
    }

    /**
     * Delete NCAs (by id) from the Eden folder loaded last — what uninstalling a title in Eden does.
     * Eden must be closed. Returns how many were deleted; the others are left as they were.
     */
    fun deleteNcas(ids: Collection<String>): Int {
        val fs = loadedFs ?: return 0
        closeAll()
        var n = 0
        for (id in ids) {
            val (docId, isDir) = ncaDocs[id.lowercase()] ?: continue
            val ok = runCatching {
                if (isDir) fs.children(docId).forEach { c -> fs.delete(c.id) }
                fs.delete(docId)
            }.getOrDefault(false)
            if (ok) { n++; ncaDocs.remove(id.lowercase()) }
        }
        return n
    }

    /** Removes these NCAs from Eden while the rest stay open (export-and-remove, one title after another).
     *  The scan's data for them is stale afterwards; [generation] makes the next tap scan again. */
    fun deleteNcasKeepOpen(ids: Collection<String>): Int {
        val fs = loadedFs ?: return 0
        var n = 0
        for (id in ids.map { it.lowercase() }) {
            ncaFds.remove(id)?.forEach { pfd -> synchronized(open) { open.remove(pfd) }; runCatching { pfd.close() } }
            val (docId, isDir) = ncaDocs[id] ?: continue
            val ok = runCatching {
                if (isDir) fs.children(docId).forEach { c -> fs.delete(c.id) }
                fs.delete(docId)
            }.getOrDefault(false)
            if (ok) { n++; ncaDocs.remove(id) }
        }
        if (n > 0) generation++
        return n
    }

    fun closeAll() {
        synchronized(open) {
            open.forEach { runCatching { it.close() } }
            open.clear()
        }
    }
}
