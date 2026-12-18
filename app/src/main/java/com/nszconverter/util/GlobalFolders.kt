package com.nszconverter.util

import android.content.Context
import kotlinx.coroutines.launch
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File

/**
 * The two game folders set once in setup / Settings: Switch 1 games (NSP / NSZ / XCI / .nup — Peanuts Native,
 * Eden) and Switch 2 games and dumps (Banana Native). Used as the default output, searched by Clean up and
 * "Found in your folders", and where the file pickers open.
 */
object GlobalFolders {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("global_folders", Context.MODE_PRIVATE)

    fun switch1(ctx: Context): String? = sp(ctx).getString("switch1", null)?.takeIf { File(it).isDirectory }
    fun switch2(ctx: Context): String? = sp(ctx).getString("switch2", null)?.takeIf { File(it).isDirectory }
    fun setSwitch1(ctx: Context, path: String?) = sp(ctx).edit().putString("switch1", path).apply()
    fun setSwitch2(ctx: Context, path: String?) = sp(ctx).edit().putString("switch2", path).apply()
    /** Where .nsz files for Eden go (optional; unset: next to the .nup or in the job's output folder). */
    fun eden(ctx: Context): String? = sp(ctx).getString("eden", null)?.takeIf { File(it).isDirectory }
    fun setEden(ctx: Context, path: String?) = sp(ctx).edit().putString("eden", path).apply()
    /** Where Extract puts a .nup's files (optional; unset: next to the .nup or the folder picked in Convert files). */
    fun extract(ctx: Context): String? = sp(ctx).getString("extract", null)?.takeIf { File(it).isDirectory }
    fun setExtract(ctx: Context, path: String?) = sp(ctx).edit().putString("extract", path).apply()
    /** The native players' saves folder (Peanuts / cherry-native: Settings › Library › Saves), as picked in Saves. */
    fun nativeSaves(ctx: Context): String? = sp(ctx).getString("native_saves", null)?.takeIf { File(it).isDirectory }
    fun setNativeSaves(ctx: Context, path: String?) = sp(ctx).edit().putString("native_saves", path).apply()
    /** The output folder last picked by hand in Convert files (for anything but a .nup to a folder / separate files). */
    fun convOut(ctx: Context): String? = sp(ctx).getString("conv_out", null)?.takeIf { File(it).isDirectory }
    fun setConvOut(ctx: Context, path: String?) = sp(ctx).edit().putString("conv_out", path).apply()
    /** The folder a .nsz for Eden goes to: the Eden folder when set, else [fallback]. */
    fun nszOut(ctx: Context, fallback: String): String = eden(ctx) ?: fallback
    fun all(ctx: Context): List<String> = listOfNotNull(switch1(ctx), switch2(ctx), eden(ctx)).distinct()

    fun allFilesAccess(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    fun allFilesIntent(ctx: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))
        else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))

    /** A folder picked in the system picker (a tree URI) as a real path, for the phone storage and SD cards. */
    fun treeToPath(uri: Uri): String? = runCatching {
        if (uri.authority != "com.android.externalstorage.documents") return null
        val id = DocumentsContract.getTreeDocumentId(uri)
        val vol = id.substringBefore(':'); val rel = id.substringAfter(':', "")
        val root = if (vol.equals("primary", true)) Environment.getExternalStorageDirectory().absolutePath else "/storage/$vol"
        File(root, rel).absolutePath
    }.getOrNull()

    /** A path as the picker's starting place (EXTRA_INITIAL_URI). */
    fun initialUri(path: String?): Uri? {
        val f = File(path ?: return null)
        val primary = Environment.getExternalStorageDirectory().absolutePath
        val id = when {
            f.absolutePath.startsWith("$primary/") || f.absolutePath == primary -> "primary:" + f.absolutePath.removePrefix(primary).trimStart('/')
            f.absolutePath.startsWith("/storage/") -> f.absolutePath.removePrefix("/storage/").let { it.substringBefore('/') + ":" + it.substringAfter('/', "") }
            else -> return null
        }
        return DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", id)
    }
}

/** Which game folder a picker opens in. */
enum class StartIn { SWITCH1, SWITCH2 }

private fun startPath(ctx: Context, s: StartIn) = when (s) {
    StartIn.SWITCH1 -> GlobalFolders.switch1(ctx) ?: GlobalFolders.switch2(ctx)
    StartIn.SWITCH2 -> GlobalFolders.switch2(ctx) ?: GlobalFolders.switch1(ctx)
}

/** Pick one file, opening in the Switch 1 / Switch 2 game folder. */
class OpenFileIn(private val start: StartIn) : ActivityResultContract<Array<String>, Uri?>() {
    private val base = ActivityResultContracts.OpenDocument()
    override fun createIntent(context: Context, input: Array<String>): Intent = base.createIntent(context, input).apply {
        GlobalFolders.initialUri(startPath(context, start))?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
    }
    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = base.parseResult(resultCode, intent)
}

/** Pick several files, opening in the Switch 1 / Switch 2 game folder. */
class OpenFilesIn(private val start: StartIn) : ActivityResultContract<Array<String>, List<Uri>>() {
    private val base = ActivityResultContracts.OpenMultipleDocuments()
    override fun createIntent(context: Context, input: Array<String>): Intent = base.createIntent(context, input).apply {
        GlobalFolders.initialUri(startPath(context, start))?.let { putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
    }
    override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> = base.parseResult(resultCode, intent)
}

/** Pick a folder, opening in the Switch 1 / Switch 2 game folder. */
class OpenFolderIn(private val start: StartIn) : ActivityResultContract<Uri?, Uri?>() {
    private val base = ActivityResultContracts.OpenDocumentTree()
    override fun createIntent(context: Context, input: Uri?): Intent = base.createIntent(context, input ?: GlobalFolders.initialUri(startPath(context, start)))
    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = base.parseResult(resultCode, intent)
}

/** Temp folders and files Kumquat creates next to your files (Eden installs' .eden_tmp…), noted so Clean up finds them if a job is cut off. */
object TempDirs {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("tempdirs", Context.MODE_PRIVATE)
    fun note(ctx: Context, path: String) { val p = prefs(ctx); p.edit().putStringSet("all", p.getStringSet("all", emptySet()).orEmpty() + path).apply() }
    fun all(ctx: Context): Set<String> = prefs(ctx).getStringSet("all", emptySet()).orEmpty()
    fun forget(ctx: Context, paths: Collection<String>) { if (paths.isEmpty()) return; val p = prefs(ctx); p.edit().putStringSet("all", p.getStringSet("all", emptySet()).orEmpty() - paths.toSet()).apply() }
}

/**
 * Kumquat's own temporary files left by a job that was cut off (app closed, phone restarted): Eden installs' .eden_tmp folders and the
 * hidden ".<name>.nup.tmp" a build writes before its .nsz. None of those jobs continue after a restart, so on start, with nothing
 * queued, they're deleted — and listed in Queue → Clean up like any deletion.
 */
object Leftovers {
    /** Every leftover in the game folders, the extra search folders, any folder picked for output, and the noted temp folders. */
    fun find(ctx: Context): List<java.io.File> {
        val picked = ctx.contentResolver.persistedUriPermissions.mapNotNull { GlobalFolders.treeToPath(it.uri) }
        val roots = (GlobalFolders.all(ctx) + com.nszconverter.nup.FileFinder.extraFolders(ctx) + picked).distinct().map { java.io.File(it) }
        val found = LinkedHashMap<String, java.io.File>()
        fun look(d: java.io.File, depth: Int) {
            val l = d.listFiles() ?: return
            for (f in l) when {
                f.isDirectory && f.name == ".eden_tmp" -> found[f.canonicalPath] = f
                f.isDirectory -> if (depth < 5) look(f, depth + 1)
                f.name.startsWith(".") && f.name.endsWith(".nup.tmp") -> found[f.canonicalPath] = f
            }
        }
        roots.forEach { look(it, 0) }
        val noted = TempDirs.all(ctx)
        noted.map { java.io.File(it) }.filter { it.exists() }.forEach { found[it.canonicalPath] = it }
        TempDirs.forget(ctx, noted.filter { !java.io.File(it).exists() })
        return found.values.toList()
    }

    fun sizeOf(f: java.io.File) = if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length()

    /** On start: deletes them as a Clean up job (so they're on record), only when nothing is queued. */
    fun sweepOnStart(ctx: Context) {
        val app = ctx.applicationContext
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            kotlinx.coroutines.delay(3000)
            if (com.nszconverter.tasks.TaskQueue.tasks.value.any { it.active }) return@launch
            val l = runCatching { find(app) }.getOrDefault(emptyList())
            if (l.isEmpty()) return@launch
            com.nszconverter.tasks.TaskQueue.add("Clean up: Kumquat's leftover temp files", "CLEANUP") {
                var freed = 0L
                for (f in l) {
                    val sz = sizeOf(f)
                    if (if (f.isDirectory) f.deleteRecursively() else f.delete()) {
                        freed += sz
                        com.nszconverter.tasks.TaskQueue.log("Deleted ${f.absolutePath} · ${com.nszconverter.util.humanBytesOf(sz)} · Temporary files from a job that was cut off")
                    } else com.nszconverter.tasks.TaskQueue.log("✗ Couldn't delete ${f.absolutePath}")
                }
                TempDirs.forget(app, l.map { it.absolutePath })
                com.nszconverter.tasks.TaskQueue.log("Freed about ${com.nszconverter.util.humanBytesOf(freed)}")
            }
        }
    }
}
