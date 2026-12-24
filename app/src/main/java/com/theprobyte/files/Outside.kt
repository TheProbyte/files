package com.theprobyte.files

import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

/**
 * How another app reads a file Crate hands it (to open, or to share): a link only that app may follow,
 * for that one file, read only. Nothing outside the phone's own storage is ever handed out.
 */
class FileShare : ContentProvider() {
    companion object {
        const val AUTHORITY = "com.theprobyte.files.share"

        fun uriOf(f: File): Uri = Uri.Builder().scheme("content").authority(AUTHORITY).appendPath("f").appendPath(f.path).build()

        fun fileOf(u: Uri): File? {
            val segs = u.pathSegments
            if (segs.size != 2 || segs[0] != "f") return null
            val f = File(segs[1])
            return if (f.isFile && Folders.inside(f)) f else null
        }
    }

    override fun onCreate() = true

    override fun getType(uri: Uri): String? = fileOf(uri)?.let { Kind.mime(it.name) }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val f = fileOf(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val c = MatrixCursor(cols, 1)
        c.addRow(cols.map { when (it) { OpenableColumns.DISPLAY_NAME -> f.name; OpenableColumns.SIZE -> f.length(); else -> null } }.toTypedArray())
        return c
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        // Read only, always: another app can look at the file, never change it through Crate.
        if (mode != "r") throw SecurityException("Read only")
        val f = fileOf(uri) ?: throw java.io.FileNotFoundException()
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}

/** Files handed to other apps: opened in the app that usually opens them, opened with one you pick, or shared. */
object Outside {
    /**
     * Files another app opened in Crate and Crate only holds a copy of (in its cache, never on the phone's
     * storage), by that copy's path: the app's own link and type, so Share and Open with pass those on.
     */
    val came = java.util.concurrent.ConcurrentHashMap<String, Pair<Uri, String>>()

    /** A copy Crate made only to show something (from another app, from Drive, from inside a zip): not one of your files. */
    fun copyOnly(f: File) = !Folders.inside(f)

    private fun uriOf(f: File): Uri = came[f.path]?.first ?: FileShare.uriOf(f)
    private fun mimeOf(f: File): String = came[f.path]?.second ?: Kind.mime(f.name)

    private fun view(f: File): Intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uriOf(f), mimeOf(f))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    /** Opens [f] the usual way (an app file goes to Android's installer). */
    fun open(a: MainActivity, f: File) = a.launchOutside(view(f))

    /** Android's own list of apps that can open [f] (Crate's own viewer left off it: you're in Crate already). */
    fun openWith(a: MainActivity, f: File) =
        a.launchOutside(Intent.createChooser(view(f), "Open ${f.name} with").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(a, ViewActivity::class.java))))

    /** Shares [files] (only files: a folder is shared as what's in it, one level down). */
    fun share(a: MainActivity, files: List<File>) {
        val list = files.flatMap { if (it.isDirectory) it.listFiles()?.filter { f -> f.isFile && !f.name.startsWith(".") }.orEmpty() else listOf(it) }
        if (list.isEmpty()) { a.note("Nothing in there to share"); return }
        val uris = ArrayList(list.map { uriOf(it) })
        val types = list.map { mimeOf(it) }.distinct()
        val type = types.singleOrNull() ?: types.map { it.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
            else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        i.type = type
        val clip = ClipData.newRawUri(list[0].name, uris[0])
        for (u in uris.drop(1)) clip.addItem(ClipData.Item(u))
        i.clipData = clip
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        a.launchOutside(Intent.createChooser(i, if (list.size == 1) "Share ${list[0].name}" else "Share ${list.size} files").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // "Save to Crate" is for other apps: in here that's Copy to….
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(a, SaveActivity::class.java))))
    }
}
