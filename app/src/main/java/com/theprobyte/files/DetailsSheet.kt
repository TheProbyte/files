package com.theprobyte.files

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Everything about one file or folder, in a sheet: what it is, how big, when it changed, where it is, and
 * what's inside it (a photo's size and when it was taken, a PDF's pages, a song's length, a folder's
 * whole size). The slow parts are worked out in the background and fill in as they come.
 */
class DetailsSheet(private val host: MainActivity, private val item: Item) : Sheet(host) {
    private val rows = Ui.vbox(context)
    private val said = HashMap<String, TextView>()

    init {
        body.addView(Ui.text(context, item.name, 22f, Fonts.display).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE },
            Ui.lp(bottom = (12 * d).toInt()))
        body.addView(rows, Ui.lp())
        val f = item.file
        val where = Folders.trail(f.parentFile ?: f).joinToString("  ›  ") { Folders.nameOf(it) }
        row("What", if (item.dir) "Folder" else item.kind.one + Kind.ext(item.name).takeIf { it.isNotEmpty() }?.let { " · .$it" }.orEmpty())
        row("Size", if (item.dir) "Counting…" else Sizes.words(item.size))
        // The full date and time; lately, with how long ago first ("3 days ago · Dec 2, 2026, 9:14 AM").
        val full = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.modified))
        val ago = System.currentTimeMillis() - item.modified
        val lately = Ago.say(item.modified).replaceFirstChar { it.uppercase() }
        // "Today, 3:06 PM" has its time already: only the date goes after it.
        val rest = if (lately.contains(", ")) DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(item.modified)) else full
        row("Changed", if (ago in 0 until 7 * 86_400_000L) "$lately · $rest" else full)
        row("Where", where)
        body.addView(Ui.button(context, "Copy where it is", glyph = Glyphs.G.COPY) {
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Where it is", f.path))
            Buzz.buzz(it, Buzz.Kind.CONFIRM)
            host.undo.note("Copied")
        }, Ui.lp(top = (16 * d).toInt(), h = (52 * d).toInt()))
        // Its own thread: a long copy waiting in Jobs mustn't hold it up.
        Thread { val extra = more(f); post { for ((k, v) in extra) row(k, v) } }.start()
    }

    /** One line: a quiet label and its value (filled in again if it's said twice). */
    private fun row(label: String, value: String) {
        said[label]?.let { it.text = value; return }
        val r = Ui.hbox(context)
        r.gravity = Gravity.TOP
        r.setPadding(0, (7 * d).toInt(), 0, (7 * d).toInt())
        r.addView(Ui.text(context, label, 14f, Fonts.body, Retro.DIM), LinearLayout.LayoutParams((92 * d).toInt(), Ui.WRAP))
        val v = Ui.text(context, value, 14.5f).apply { fontFeatureSettings = "tnum"; setTextIsSelectable(true) }
        r.addView(v, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        said[label] = v
        rows.addView(r, Ui.lp())
    }

    /** What only reading the file can tell (in the background). */
    private fun more(f: File): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        try {
            when {
                item.dir -> {
                    var files = 0
                    var folders = 0
                    var bytes = 0L
                    f.walkTopDown().onFail { _, _ -> }.forEach { x ->
                        if (x == f) return@forEach
                        if (x.isDirectory) folders++ else { files++; bytes += x.length() }
                    }
                    out.add("Size" to Sizes.words(bytes))
                    out.add("Inside" to listOfNotNull(
                        if (files == 1) "1 file" else "$files files",
                        if (folders == 0) null else if (folders == 1) "1 folder" else "$folders folders",
                    ).joinToString(" · "))
                }
                item.kind == Kind.PHOTO -> {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(f.path, o)
                    if (o.outWidth > 0) out.add("Pixels" to "${o.outWidth} × ${o.outHeight} · ${"%.1f".format(o.outWidth * o.outHeight / 1_000_000f)} MP")
                    try {
                        val e = ExifInterface(f.path)
                        e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { t -> out.add("Taken" to t.replaceFirst(':', '-').replaceFirst(':', '-')) }
                        val cam = listOfNotNull(e.getAttribute(ExifInterface.TAG_MAKE), e.getAttribute(ExifInterface.TAG_MODEL)).joinToString(" ").trim()
                        if (cam.isNotEmpty()) out.add("Camera" to cam)
                    } catch (e: Exception) {}
                }
                item.kind == Kind.VIDEO || item.kind == Kind.AUDIO -> {
                    val m = MediaMetadataRetriever()
                    try {
                        m.setDataSource(f.path)
                        m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { out.add("Length" to length(it)) }
                        val w = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        val h = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        if (w != null && h != null) out.add("Pixels" to "$w × $h")
                        m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.let { out.add("Artist" to it) }
                        m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.let { out.add("Album" to it) }
                    } finally { m.release() }
                }
                Kind.ext(item.name) == "pdf" -> {
                    ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                        PdfRenderer(fd).use { r -> out.add("Pages" to "${r.pageCount}") }
                    }
                }
                item.kind == Kind.APK -> {
                    val pm = context.packageManager
                    pm.getPackageArchiveInfo(f.path, 0)?.let { info ->
                        info.applicationInfo?.let { ai -> ai.sourceDir = f.path; ai.publicSourceDir = f.path; out.add("App" to ai.loadLabel(pm).toString()) }
                        out.add("Version" to (info.versionName ?: "${info.longVersionCode}"))
                        val have = try { pm.getPackageInfo(info.packageName, 0) } catch (e: Exception) { null }
                        out.add("On the phone" to (have?.let { h -> "Version ${h.versionName ?: h.longVersionCode}" } ?: "Not installed"))
                    }
                }
                Zips.canOpen(item.name) -> {
                    val n = java.util.zip.ZipFile(f).use { z -> z.size() }
                    out.add("Inside" to (if (n == 1) "1 thing" else "$n things") + " · ${Sizes.words(Zips.sizeInside(f))} unzipped")
                }
            }
        } catch (e: Exception) {}
        return out
    }

    /** "3:07", "1:02:45". */
    private fun length(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }
}
