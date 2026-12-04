package com.nszconverter.data.eden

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
    private var loadedTree: Uri? = null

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

    private data class Doc(val id: String, val name: String, val isDir: Boolean, val size: Long)

    private fun children(tree: Uri, parentId: String): List<Doc> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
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

    /** Breadth-first search for a "registered" dir under …/user/Contents. */
    private fun findRegistered(tree: Uri, rootId: String, rootName: String): Pair<Doc, String>? {
        if (rootName.equals("registered", true)) return Doc(rootId, rootName, true, 0) to rootName
        walkPath(tree, rootId, "nand", "user", "Contents", "registered")?.let {
            return it to "nand/user/Contents/registered"
        }
        // The user may have picked a parent or a sub-folder: look a few levels down.
        val queue = ArrayDeque(listOf(Triple(rootId, "", 0)))
        while (queue.isNotEmpty()) {
            val (id, path, depth) = queue.removeFirst()
            for (d in children(tree, id).filter { it.isDir }) {
                val p = if (path.isEmpty()) d.name else "$path/${d.name}"
                if (d.name.equals("registered", true) && path.endsWith("user/Contents", true)) return d to p
                if (depth < 5) queue.addLast(Triple(d.id, p, depth + 1))
            }
        }
        return null
    }

    /** Find the Eden user dir root (the one holding nand/ and keys/) from a picked tree. */
    private fun userRootId(tree: Uri, rootId: String, registeredPath: String, registered: Doc): String? {
        // registeredPath ends with nand/user/Contents/registered — climb back by path walking.
        val segs = registeredPath.split('/')
        if (segs.size >= 4 && segs.takeLast(4).joinToString("/").equals("nand/user/Contents/registered", true)) {
            var id = rootId
            for (seg in segs.dropLast(4)) id = child(tree, id, seg)?.id ?: return null
            return id
        }
        return null
    }

    /** title.keys* in keys/ of a tree (at its root, or one folder down). */
    private fun keysTextIn(tree: Uri): String? {
        val root = DocumentsContract.getTreeDocumentId(tree)
        val keys = child(tree, root, "keys") ?: children(tree, root).filter { it.isDir }.firstNotNullOfOrNull { child(tree, it.id, "keys") } ?: return null
        return children(tree, keys.id).filter { !it.isDir && it.name.startsWith("title.keys", ignoreCase = true) }
            .joinToString("\n") { readText(tree, it.id) }
    }

    private fun openFd(tree: Uri, docId: String): ParcelFileDescriptor? = runCatching {
        context.contentResolver.openFileDescriptor(DocumentsContract.buildDocumentUriUsingTree(tree, docId), "r")
    }.getOrNull()?.also { synchronized(open) { open += it } }

    private fun readText(tree: Uri, docId: String): String = runCatching {
        context.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, docId))
            ?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
    }.getOrDefault("")

    /** Walk the picked tree and open every NCA. Call [closeAll] when done. */
    fun load(tree: Uri, onStatus: (String) -> Unit): EdenTree {
        closeAll()
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val rootName = runCatching {
            context.contentResolver.query(
                DocumentsContract.buildDocumentUriUsingTree(tree, rootId),
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null,
            )?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull().orEmpty()

        onStatus("Looking for nand/user/Contents/registered…")
        val (registered, regPath) = findRegistered(tree, rootId, rootName)
            ?: throw IllegalStateException(
                "No nand/user/Contents/registered folder in the picked folder. Pick Eden's root folder (the one with nand/ and keys/)."
            )

        val ncas = JSONArray()
        ncaDocs.clear()
        ncaFds.clear()
        loadedTree = tree
        generation++
        fun walk(dirId: String, rel: String) {
            for (d in children(tree, dirId)) {
                val name = d.name
                val path = if (rel.isEmpty()) name else "$rel/$name"
                if (name.endsWith(".nca", ignoreCase = true)) {
                    ncaDocs[name.substringBefore('.').lowercase()] = d.id to d.isDir
                    val parts = JSONArray()
                    val files = if (d.isDir) children(tree, d.id).filter { !it.isDir }.sortedBy { it.name } else listOf(d)
                    var ok = files.isNotEmpty()
                    for (f in files) {
                        val pfd = openFd(tree, f.id)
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
            onStatus("Found ${ncas.length()} NCAs…")
        }
        walk(registered.id, "")

        // keys/ and the ES ticket saves sit next to nand/ in the user dir.
        val userRoot = userRootId(tree, rootId, regPath, registered)
        val titleKeys = StringBuilder()
        val tickets = JSONArray()
        var keysWhere: String? = null
        if (userRoot != null) {
            child(tree, userRoot, "keys")?.let { keysDir ->
                children(tree, keysDir.id)
                    .filter { !it.isDir && it.name.startsWith("title.keys", ignoreCase = true) }
                    .forEach { titleKeys.append(readText(tree, it.id)).append('\n'); keysWhere = "in the picked folder" }
            }
            walkPath(tree, userRoot, "nand", "system", "save")?.let { save ->
                for (d in children(tree, save.id)) {
                    if (!d.name.startsWith("80000000000000e", ignoreCase = true)) continue
                    val files = if (d.isDir) children(tree, d.id).filter { !it.isDir } else listOf(d)
                    for (f in files) openFd(tree, f.id)?.let { pfd ->
                        tickets.put(JSONObject().put("fd", pfd.fd).put("size", if (f.size > 0) f.size else pfd.statSize))
                    }
                }
            }
        }

        // NAND moved (e.g. to an SD card): the keys stay in Eden's app folder — read them from Eden's own file
        // provider when Kumquat has access to it
        if (keysWhere == null) for (p in detectProviders()) {
            if (p.authority == tree.authority) continue
            val g = grantedTree(p.authority) ?: continue
            val t = runCatching { keysTextIn(g) }.getOrNull()
            if (!t.isNullOrBlank()) { titleKeys.append(t).append('\n'); keysWhere = "${p.label}'s app folder"; break }
        }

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
            requestJson = req.toString(),
        )
    }

    /**
     * Delete NCAs (by id) from the Eden folder loaded last — what uninstalling a title in Eden does.
     * Eden must be closed. Returns how many were deleted; the others are left as they were.
     */
    fun deleteNcas(ids: Collection<String>): Int {
        val tree = loadedTree ?: return 0
        closeAll()
        var n = 0
        for (id in ids) {
            val (docId, isDir) = ncaDocs[id.lowercase()] ?: continue
            val ok = runCatching {
                if (isDir) children(tree, docId).forEach { c ->
                    DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, c.id))
                }
                DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, docId))
            }.getOrDefault(false)
            if (ok) { n++; ncaDocs.remove(id.lowercase()) }
        }
        return n
    }

    /** Removes these NCAs from Eden while the rest stay open (export-and-remove, one title after another).
     *  The scan's data for them is stale afterwards; [generation] makes the next tap scan again. */
    fun deleteNcasKeepOpen(ids: Collection<String>): Int {
        val tree = loadedTree ?: return 0
        var n = 0
        for (id in ids.map { it.lowercase() }) {
            ncaFds.remove(id)?.forEach { pfd -> synchronized(open) { open.remove(pfd) }; runCatching { pfd.close() } }
            val (docId, isDir) = ncaDocs[id] ?: continue
            val ok = runCatching {
                if (isDir) children(tree, docId).forEach { c ->
                    DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, c.id))
                }
                DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, docId))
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
