package com.theprobyte.files

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.ThumbnailUtils
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.Size
import java.io.File
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Small pictures of files: a photo, a video's frame, an album's cover, an app's icon, a PDF's first page.
 * Made in the background, what's on screen now first and top to bottom (each moment's asks in the order
 * they came, the newest moment before older ones, rows drawn ahead off screen last), kept in memory only,
 * and never written anywhere.
 */
object Thumbs {
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    /** Files that have no picture to show (or failed): asked once, not again until they change. */
    private val none = HashSet<String>()
    private val asked = HashSet<String>()
    /** Who's waiting for each picture (and for whom: a folder's list, so leaving it lets only its own go). */
    private val waiting = HashMap<String, MutableList<Pair<Any?, (Bitmap?) -> Unit>>>()
    private val tasks = HashMap<String, Runnable>()

    /** One picture to make: asked [later] (ahead of the screen) or now, in moment [batch], [seq]th. */
    private class Job(val later: Boolean, val batch: Long, val seq: Long, val work: Runnable) : Runnable, Comparable<Job> {
        override fun run() = work.run()
        override fun compareTo(other: Job): Int = when {
            later != other.later -> if (later) 1 else -1
            batch != other.batch -> if (batch > other.batch) -1 else 1
            else -> seq.compareTo(other.seq)
        }
    }
    // Asks that come together (one frame's rows) are one moment, made in the order asked (top to bottom);
    // a newer moment (scrolled on) comes before an older one.
    private var batch = 0L
    private var seq = 0L
    private var lastAsk = 0L
    @Suppress("UNCHECKED_CAST")
    private val pool = ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS,
        java.util.concurrent.PriorityBlockingQueue<Runnable>() as java.util.concurrent.BlockingQueue<Runnable>).apply { allowCoreThreadTimeOut(true) }
    /** The size each file's picture was last made at, so another size can stand in while one is made. */
    private val madeAt = HashMap<String, Int>()

    /** Whether a file of this kind can have a picture. */
    fun can(it: Item): Boolean = !it.dir && !it.path.startsWith("/drive/") && when (it.kind) {
        Kind.PHOTO, Kind.VIDEO, Kind.AUDIO, Kind.APK -> true
        Kind.DOC -> Kind.ext(it.name) == "pdf"
        else -> false
    }

    private fun base(it: Item) = "${it.path}|${it.modified}|${it.size}"
    private fun key(it: Item, px: Int) = "${base(it)}|$px"

    /** A picture of [it] already made at any size (to stand in, scaled, while the right one is made), or null. */
    fun any(it: Item): Bitmap? {
        val b = base(it)
        return madeAt[b]?.let { px -> cache.get("$b|$px") }
    }

    /**
     * The picture if it's ready; else null, and [ready] hears once it is (on the main thread). [later]: for
     * rows drawn ahead of the screen, made after everything on it.
     */
    fun get(it: Item, px: Int, owner: Any? = null, later: Boolean = false, ready: (Bitmap?) -> Unit): Bitmap? {
        if (!can(it)) return null
        val k = key(it, px)
        cache.get(k)?.let { b -> return b }
        if (k in none) return null
        waiting.getOrPut(k) { ArrayList() }.add(owner to ready)
        if (!asked.add(k)) return null
        val item = it
        val task = Runnable {
            val b = try { make(item, px) } catch (e: Throwable) { null }
            main.post {
                asked.remove(k)
                tasks.remove(k)
                if (b != null) { cache.put(k, b); madeAt[base(item)] = px } else none.add(k)
                waiting.remove(k)?.forEach { (_, f) -> f(b) }
            }
        }
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastAsk > 120) batch++
        lastAsk = now
        val job = Job(later, batch, seq++, task)
        tasks[k] = job
        pool.execute(job)
        return null
    }

    /** Whether [it] is known to have no picture (so its glyph stays). */
    fun missing(it: Item, px: Int) = key(it, px) in none

    /** A folder was left: forgets what its list asked for and nobody else wants, if it isn't started yet. */
    fun drop(owner: Any) {
        for (k in waiting.keys.toList()) {
            val w = waiting[k] ?: continue
            w.removeAll { it.first === owner }
            if (w.isNotEmpty()) continue
            val t = tasks[k]
            if (t != null && pool.queue.remove(t)) {
                tasks.remove(k); asked.remove(k); waiting.remove(k)
            }
        }
    }

    private fun make(it: Item, px: Int): Bitmap? {
        val f = it.file
        val sz = Size(px, px)
        return when (it.kind) {
            Kind.PHOTO -> photo(f, px)
            // Android usually has a video's picture made already (its media index keeps them): much quicker
            // than reading a frame out of the video, which is the fallback.
            Kind.VIDEO -> indexed(f, sz) ?: ThumbnailUtils.createVideoThumbnail(f, sz, null)
            Kind.AUDIO -> ThumbnailUtils.createAudioThumbnail(f, sz, null)
            Kind.APK -> app(f, px)
            Kind.DOC -> pdf(f, px)
            else -> null
        }?.let { crop(it, px) }
    }

    /** A video's picture as it is (not cropped), up to [px] across, for it to show while it gets ready to play. Blocking. */
    fun frame(f: File, px: Int): Bitmap? {
        val sz = Size(px, px)
        return try { indexed(f, sz) ?: ThumbnailUtils.createVideoThumbnail(f, sz, null) } catch (e: Exception) { null }
    }

    // The first frames of the last few videos opened, so opening one again (or swiping back) shows it at once.
    private val firsts = android.util.LruCache<String, Bitmap>(6)
    fun firstKept(f: File): Bitmap? = firsts.get(f.path + "|" + f.lastModified())
    fun keepFirst(f: File, b: Bitmap) { firsts.put(f.path + "|" + f.lastModified(), b) }

    /** A video's very first frame, up to [px] across (the picture it starts on, so it can give way to it unseen). Blocking. */
    fun first(f: File, px: Int): Bitmap? {
        val r = android.media.MediaMetadataRetriever()
        return try {
            r.setDataSource(f.path)
            r.getScaledFrameAtTime(0L, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px)
        } catch (e: Exception) { null } finally { try { r.release() } catch (e: Exception) {} } ?: frame(f, px)
    }

    /**
     * [it]'s picture whole (not cropped to a square), no bigger than fits [w] by [h], made in memory, for a card
     * that shows all of it. Blocking.
     */
    fun whole(it: Item, w: Int, h: Int): Bitmap? {
        val px = maxOf(w, h)
        val b = try {
            when (it.kind) {
                Kind.PHOTO -> photo(it.file, px)
                Kind.VIDEO -> frame(it.file, px)
                Kind.APK -> app(it.file, px)
                Kind.DOC -> pdf(it.file, px)
                else -> null
            }
        } catch (e: Exception) { null } ?: return null
        val s = minOf(w / b.width.toFloat(), h / b.height.toFloat())
        if (s >= 0.8f) return b
        return Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true)
    }

    /** The picture Android's media index keeps for [f], if it's in the index. */
    private fun indexed(f: File, sz: Size): Bitmap? = try {
        val cr = CrateApp.instance.contentResolver
        val files = android.provider.MediaStore.Files.getContentUri("external")
        cr.query(files, arrayOf(android.provider.MediaStore.MediaColumns._ID), "${android.provider.MediaStore.MediaColumns.DATA} = ?", arrayOf(f.path), null)?.use { c ->
            if (!c.moveToFirst()) null
            else cr.loadThumbnail(android.content.ContentUris.withAppendedId(android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)), sz, null)
        }
    } catch (e: Exception) { null }

    private fun photo(f: File, px: Int): Bitmap? {
        val ext = Kind.ext(f.name)
        if (ext == "svg") return null
        return try { ThumbnailUtils.createImageThumbnail(f, Size(px, px), null) } catch (e: Exception) {
            // Some files Android's own way can't read: decoded small by hand.
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, o)
            if (o.outWidth <= 0) return null
            var s = 1
            while (o.outWidth / (s * 2) >= px && o.outHeight / (s * 2) >= px) s *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s })
        }
    }

    /** An app file's own icon, as the phone would draw it once installed. */
    private fun app(f: File, px: Int): Bitmap? {
        val pm = CrateApp.instance.packageManager
        val info = pm.getPackageArchiveInfo(f.path, 0) ?: return null
        val ai = info.applicationInfo ?: return null
        ai.sourceDir = f.path
        ai.publicSourceDir = f.path
        val dr = ai.loadIcon(pm) ?: return null
        val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        dr.setBounds(0, 0, px, px)
        dr.draw(Canvas(b))
        return b
    }

    /** A PDF's first page, on white like paper. */
    private fun pdf(f: File, px: Int): Bitmap? {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                if (r.pageCount == 0) return null
                r.openPage(0).use { p ->
                    val s = px * 2f / maxOf(p.width, p.height)
                    val b = Bitmap.createBitmap((p.width * s).toInt().coerceAtLeast(1), (p.height * s).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    b.eraseColor(Color.WHITE)
                    p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    return b
                }
            }
        }
    }

    /** Square, from the middle (a PDF from the top, where its title is), no bigger than asked. */
    private fun crop(b: Bitmap, px: Int): Bitmap {
        if (b.width == px && b.height == px) return b
        val s = minOf(b.width, b.height)
        val x = (b.width - s) / 2
        val y = if (b.height > b.width) 0 else (b.height - s) / 2
        val sq = Bitmap.createBitmap(b, x, y, s, s)
        val out = if (s > px) Bitmap.createScaledBitmap(sq, px, px, true) else sq
        if (out !== b && b !== sq) b.recycle()
        return out
    }
}
