package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException

/**
 * Another app's "Open with" Crate: a photo, video, PDF, text file or zip shown in Crate's own viewer, over
 * that app, and Back goes straight back to it. Crate never asks for anything: it only answers what Android
 * hands it, and sends nothing anywhere.
 */
class ViewActivity : MainActivity() {
    /** The screen the file opened in: back from it leaves. */
    private var shown: Screen? = null
    /** This viewer's copy (if it needed one), taken away when it closes. */
    private var copyDir: File? = null
    private val main = Handler(Looper.getMainLooper())

    override fun start() {
        replaceAll(Blank(this))
        DebugHooks.handle(this, intent)
        look(intent)
    }

    // No welcome, no updates: just the file.
    override fun resumed() { top()?.onShown() }

    override fun pop() {
        if (depth <= 1 || top() === shown) finish() else super.pop()
    }

    private fun look(i: Intent?) {
        val u = i?.data
        if (i?.action != Intent.ACTION_VIEW || u == null) { finish(); return }
        val from = caller()
        // A big file from another app takes a moment to copy: the pill says so, rather than nothing happening.
        val slow = Runnable { undo.note("Getting it from $from…", 60_000L) }
        main.postDelayed(slow, 450)
        val app = applicationContext
        Thread {
            val got = try { Opened.onPhone(app, u)?.let { it to false } ?: (Opened.copy(app, u, i.type, from) to true) } catch (e: Exception) { null }
            main.post {
                main.removeCallbacks(slow)
                if (isDestroyed) { if (got?.second == true) got.first.parentFile?.parentFile?.let { d -> Thread { d.deleteRecursively() }.start() }; return@post }
                if (got == null) { undo.note("Couldn't open that one", 2400L); main.postDelayed({ finish() }, 2200); return@post }
                undo.dismiss()
                show(got.first, got.second, u, i.type)
            }
        }.start()
    }

    private fun show(f: File, copy: Boolean, u: Uri, type: String?) {
        if (copy) {
            copyDir = f.parentFile?.parentFile
            Outside.came[f.path] = u to (type?.takeIf { it.contains('/') && !it.endsWith("/*") } ?: Kind.mime(f.name))
        }
        val it = Item.of(f)
        when {
            Zips.canOpen(it.name) -> {
                // A zip opens over its folder (or Download, for one only the other app had), where Unzip puts what's in it.
                val home = if (copy) File(Folders.root, Places.DOWNLOADS) else f.parentFile ?: File(Folders.root, Places.DOWNLOADS)
                val base = if (Access.granted()) FolderScreen(this, home) else null
                if (base != null) replaceAll(base)
                val z = ZipScreen(this, f, null, into = if (copy) home else null) { base?.reload() }
                push(z)
                shown = z
            }
            Preview.can(it) -> { Preview.open(this, it, null, listOf(it)); shown = top() }
            // Nothing Crate shows itself: another app, then back to where you were.
            else -> { Outside.openWith(this, f); finish() }
        }
    }

    /** The app that asked, by name ("Chrome"), or "another app". */
    private fun caller(): String {
        val pkg = referrer?.takeIf { it.scheme == "android-app" }?.host ?: return "another app"
        if (pkg == packageName) return "Crate"
        return try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { "another app" }
    }

    override fun onDestroy() {
        if (isFinishing) copyDir?.let { d ->
            // A song only copied to be heard here goes quiet with its copy.
            if (Music.now?.path?.startsWith(d.path + "/") == true) Music.stop()
            Outside.came.keys.removeAll { it.startsWith(d.path + "/") }
            Thread { d.deleteRecursively() }.start()
        }
        super.onDestroy()
    }
}

/** What a viewer opened from another app stands on: nothing, until the file is ready. */
@SuppressLint("ViewConstructor")
class Blank(host: MainActivity) : Screen(host)

/** Finding the file another app named: where it is on the phone, or a copy in Crate's cache. */
object Opened {
    /** Where copies of files only another app can reach are kept while they're shown (cleared when the viewer closes, and at start). */
    fun copies(ctx: Context) = File(ctx.cacheDir, "from-apps")

    /**
     * The file [u] names, if it's one of yours on the phone's storage, read where it is (so it has its folder,
     * details and the rest). Only Android's own index and its own storage and downloads pages are taken at
     * their word; anything else is copied.
     */
    fun onPhone(ctx: Context, u: Uri): File? {
        if (!Access.granted()) return null
        val f = when (u.scheme) {
            "file" -> u.path?.let { File(it) }
            "content" -> when (u.authority) {
                MediaStore.AUTHORITY -> data(ctx, u)
                "com.android.externalstorage.documents" -> doc(u)?.let { id ->
                    val vol = id.substringBefore(':')
                    val rest = id.substringAfter(':', "")
                    if (vol == "primary") File(Folders.root, rest)
                    else Folders.drives.firstOrNull { it.dir.name == vol }?.let { File(it.dir, rest) }
                }
                "com.android.providers.downloads.documents" -> doc(u)?.takeIf { it.startsWith("raw:") }?.let { File(it.removePrefix("raw:")) }
                else -> null
            }
            else -> null
        } ?: return null
        return f.takeIf { it.isFile && Folders.inside(it) }
    }

    private fun doc(u: Uri): String? = try { DocumentsContract.getDocumentId(u) } catch (e: Exception) { null }

    @Suppress("DEPRECATION")
    private fun data(ctx: Context, u: Uri): File? = try {
        ctx.contentResolver.query(u, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.let { File(it) } else null
        }
    } catch (e: Exception) { null }

    /**
     * A copy of what [u] holds, under its own name, in "From <app>" in Crate's cache (written whole, then
     * renamed, so it's never shown half there). Only content links: a bare file path off the phone's storage
     * is refused.
     */
    fun copy(ctx: Context, u: Uri, type: String?, from: String): File {
        if (u.scheme != "content") throw IOException("Not a file Crate can read")
        val cr = ctx.contentResolver
        val n = nameOf(ctx, u, type)
        val dir = File(copies(ctx), System.nanoTime().toString(36) + "/From " + safeName(from))
        if (!dir.mkdirs() && !dir.isDirectory) throw IOException("No room")
        val part = File(dir, ".part-$n")
        val dest = File(dir, n)
        try {
            (cr.openInputStream(u) ?: throw IOException("Nothing to read")).use { i -> part.outputStream().use { o -> i.copyTo(o, 1 shl 16) } }
            if (!part.renameTo(dest)) throw IOException("Couldn't keep it")
        } catch (e: Exception) {
            dir.parentFile?.deleteRecursively()
            throw e
        }
        return dest
    }

    /** What the other app calls [u], made safe, with the ending its type says if it has none. */
    fun nameOf(ctx: Context, u: Uri, type: String?): String {
        val cr = ctx.contentResolver
        var name: String? = null
        try { cr.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) name = c.getString(0) } } catch (e: Exception) {}
        var n = safeName(name ?: u.lastPathSegment)
        // Of many shared together the type may be only a rough one ("image/*"): the app says each one's own.
        val mime = type?.takeIf { it.contains('/') && !it.contains('*') } ?: try { cr.getType(u) } catch (e: Exception) { null }
        if (Kind.ext(n).isEmpty()) MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.let { n += ".$it" }
        return n
    }

    /** A name safe to keep as a file's: no slashes or other marks a file name can't hold, not hidden, not empty. */
    fun safeName(s: String?): String =
        (s ?: "").substringAfterLast('/').replace(Regex("[\\\\:*?\"<>|\\x00-\\x1f]"), " ").trim().trimStart('.').trim().take(120).ifEmpty { "File" }

    /** Clears copies left from before (Crate closed while one was showing), never one being made now. */
    fun sweep(ctx: Context) {
        val before = System.currentTimeMillis() - 1000L
        Thread { copies(ctx).listFiles()?.filter { it.lastModified() < before }?.forEach { it.deleteRecursively() } }.start()
    }
}
