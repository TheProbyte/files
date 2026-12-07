package com.theprobyte.files

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date

/**
 * Everything about one file or folder, laid out to be read at a glance: its picture, its name (tap it to
 * rename it right there) and what it is; then the numbers that matter, big, on glass (how big, when it
 * changed, and what's inside: a photo's pixels, a song's length, a PDF's pages, a folder's files); then
 * what reading it tells (when a photo was taken, on what camera); and where it is, to copy. The slow
 * parts are worked out in the background and fill in as they come.
 */
class DetailsSheet(private val host: MainActivity, private val item: Item, private val renamed: (File) -> Unit = {}) : Sheet(host) {
    private var file = item.file
    private val pic = Pic(context, item)
    private val name = Ui.text(context, item.name, 21f, Fonts.display).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
    private val nameHint = Ui.text(context, "Tap the name to rename it", 12.5f, Fonts.body, Retro.FAINT)
    private val field = Ui.input(context, "Name")
    private val fieldRow: LinearLayout
    private val why = Ui.text(context, "", 13f, Fonts.body, Retro.BRICK)
    private val what = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM)
    private val tiles = Ui.hbox(context)
    private val third = Tile()
    private val sizeTile = Tile()
    private val lines = Ui.vbox(context)
    private val whereWords = Ui.text(context, "", 14f).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.START }
    private var editing = false

    /** One number on glass: a quiet label over it, a line under it. */
    private inner class Tile {
        val box = Ui.vbox(context)
        val label = Ui.label(context, "")
        val big = Ui.text(context, "", 19f, Fonts.display).apply { fontFeatureSettings = "tnum"; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
        val small = Ui.text(context, "", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum"; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
        init {
            box.background = Glass(18 * d, d, null, Glass.Depth.WELL)
            box.setPadding((12 * d).toInt(), (11 * d).toInt(), (10 * d).toInt(), (11 * d).toInt())
            box.addView(label, Ui.lp())
            box.addView(big, Ui.lp(top = (5 * d).toInt()))
            box.addView(small, Ui.lp(top = (1 * d).toInt()))
            // Long ones ("5400 × 8000", "2 days ago, 4:26 PM") get smaller rather than cut off.
            Ui.fit(big, 19f, 12f)
            Ui.fit(small, 12.5f, 9.5f)
        }
        fun say(l: String, b: String, s: String) {
            label.text = l.uppercase(); big.text = b; small.text = s
            small.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    init {
        // Its picture, its name and what it is.
        val head = Ui.hbox(context)
        head.gravity = Gravity.CENTER_VERTICAL
        head.addView(pic, LinearLayout.LayoutParams((76 * d).toInt(), (76 * d).toInt()))
        val col = Ui.vbox(context)
        col.addView(name, Ui.lp())
        fieldRow = Ui.pill(context, null, field, RoundButton(context, Glyphs.G.CHECK, filled = true) { save() }.apply { size = 40; contentDescription = "Rename" })
        fieldRow.visibility = View.GONE
        col.addView(fieldRow, Ui.lp())
        why.visibility = View.GONE
        col.addView(why, Ui.lp(top = (4 * d).toInt()))
        col.addView(what, Ui.lp(top = (3 * d).toInt()))
        col.addView(nameHint, Ui.lp(top = (2 * d).toInt()))
        head.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (16 * d).toInt() })
        body.addView(head, Ui.lp(bottom = (16 * d).toInt()))
        // A copy only shown here (from another app, Drive or a zip) keeps its name, and has no place of its own on the phone.
        val yours = !Outside.copyOnly(item.file)
        if (yours) {
            Ui.pressable(name, 0.98f)
            name.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); edit() }
        } else nameHint.visibility = View.GONE

        what.text = if (item.dir) "Folder" else item.kind.one + Kind.ext(item.name).takeIf { it.isNotEmpty() }?.let { " · ${it.uppercase()}" }.orEmpty()

        // The numbers, three across.
        for ((i, t) in listOf(sizeTile, Tile(), third).withIndex()) {
            tiles.addView(t.box, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { if (i > 0) leftMargin = (8 * d).toInt() })
            if (i == 1) when2(t)
        }
        sizeTile.say("Size", if (item.dir) "…" else Sizes.words(item.size), if (item.dir) "counting" else "")
        third.box.visibility = View.INVISIBLE
        body.addView(tiles, Ui.lp(bottom = (12 * d).toInt()))
        body.addView(lines, Ui.lp())

        // Where it is, and Copy.
        val where = Ui.hbox(context)
        where.gravity = Gravity.CENTER_VERTICAL
        where.background = Glass(22 * d, d, null, Glass.Depth.WELL)
        where.setPadding((14 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
        where.addView(GlyphTap(context, Glyphs.G.FOLDER, Retro.DIM) {}.apply { isClickable = false }, LinearLayout.LayoutParams((24 * d).toInt(), (40 * d).toInt()))
        where.addView(whereWords, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (8 * d).toInt(); rightMargin = (6 * d).toInt() })
        where.addView(RoundButton(context, Glyphs.G.COPY) {
            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Location", file.path))
            Buzz.buzz(it, Buzz.Kind.CONFIRM)
            host.undo.note("Its location is copied")
        }.apply { size = 44; contentDescription = "Copy its location" })
        if (yours) body.addView(where, Ui.lp(top = (4 * d).toInt()))
        whereWords.text = Folders.trail(file.parentFile ?: file).joinToString("  ›  ") { Folders.nameOf(it) }

        // The field: Done renames; the field's listeners only once it's built.
        field.imeOptions = (field.imeOptions and EditorInfo.IME_MASK_ACTION.inv()) or EditorInfo.IME_ACTION_DONE
        field.setOnEditorActionListener { _, _, _ -> save(); true }

        // Its own thread: a long copy waiting in Jobs mustn't hold it up.
        Thread { val extra = more(file); post { show(extra) } }.start()
    }

    /** When it changed: "Today" and the time, "Nov 9" and the time, or "Nov 9, 2024". */
    private fun when2(t: Tile) {
        val at = item.modified
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = at }
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
        val sameYear = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
        val days = ((midnight(now) - midnight(then)) / 86_400_000L).toInt()
        val big = when {
            days == 0 -> "Today"
            days == 1 -> "Yesterday"
            else -> SimpleDateFormat("MMM d", java.util.Locale.getDefault()).format(Date(at))
        }
        val small = when {
            days in 2..6 -> "$days days ago, $time"
            sameYear || days < 2 -> time
            else -> "${then.get(Calendar.YEAR)}, $time"
        }
        t.say("Changed", big, small)
    }

    private fun midnight(c: Calendar): Long = (c.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    // ---- Renaming, in place ----

    private fun edit() {
        if (editing) return
        editing = true
        field.setText(file.name)
        name.visibility = View.GONE
        nameHint.visibility = View.GONE
        fieldRow.visibility = View.VISIBLE
        field.requestFocus()
        // Up to its ending, so typing replaces the name and keeps ".jpg".
        val dot = file.name.lastIndexOf('.')
        if (dot > 0 && !file.isDirectory) field.setSelection(0, dot) else field.selectAll()
        host.showKeyboard(field)
    }

    private fun save() {
        val n = field.text.toString().trim()
        val wrong = Rename.one(host, file, n) { now -> file = now; name.text = now.name; renamed(now) }
        if (wrong != null) {
            // What's wrong fades in under the field (or changes, if it already says something else).
            if (why.visibility == View.VISIBLE && why.text.toString() != wrong) Motion.retell(listOf(why)) { why.text = wrong }
            else { why.text = wrong; Motion.show(why, true, lift = 4f) }
            Buzz.buzz(field, Buzz.Kind.REJECT)
            Ui.shake(fieldRow)
            return
        }
        editing = false
        Motion.put(why, false)
        fieldRow.visibility = View.GONE
        name.visibility = View.VISIBLE
        nameHint.visibility = View.VISIBLE
        host.hideKeyboard()
        Buzz.buzz(name, Buzz.Kind.CONFIRM)
    }

    // ---- What reading it tells ----

    /** A quiet label and its value, in a line. */
    private fun line(label: String, value: String) {
        val r = Ui.hbox(context)
        r.setPadding((4 * d).toInt(), (6 * d).toInt(), 0, (6 * d).toInt())
        r.addView(Ui.text(context, label, 13.5f, Fonts.body, Retro.DIM), LinearLayout.LayoutParams((84 * d).toInt(), Ui.WRAP))
        r.addView(Ui.text(context, value, 14f).apply { fontFeatureSettings = "tnum"; setTextIsSelectable(true) }, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        lines.addView(r, Ui.lp())
    }

    /** What the background found: the third number, the folder's whole size, and the lines. */
    private fun show(found: Found) {
        // A folder's whole size takes the place of "counting": the old words dip out and the new come back.
        found.size?.let { (b, s) -> Motion.retell(listOf(sizeTile.big, sizeTile.small)) { sizeTile.say("Size", b, s) } }
        // The third number rises into its place on the house spring, as everything that arrives late does.
        found.tile?.let { (l, b, s) -> third.say(l, b, s); if (isAttachedToWindow) Motion.show(third.box, true, lift = 6f) else Motion.put(third.box, true) }
        if (found.lines.isNotEmpty()) lines.setPadding(0, 0, 0, (8 * d).toInt())
        for ((k, v) in found.lines) line(k, v)
        // The lines under them come in one after another rather than all at once.
        if (Motion.on && isShown && lines.childCount > 0) Motion.enter((0 until lines.childCount).map { lines.getChildAt(it) }, step = 26L)
    }

    private class Found {
        var size: Pair<String, String>? = null
        var tile: Triple<String, String, String>? = null
        val lines = ArrayList<Pair<String, String>>()
    }

    /** What only reading the file can tell (in the background). */
    private fun more(f: File): Found {
        val out = Found()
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
                    out.size = Sizes.words(bytes) to "everything in it"
                    out.tile = Triple("Inside", if (files == 1) "1 file" else "$files files",
                        if (folders == 0) "no folders" else if (folders == 1) "and 1 folder" else "and $folders folders")
                }
                item.kind == Kind.PHOTO -> {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(f.path, o)
                    if (o.outWidth > 0) out.tile = Triple("Pixels", "${o.outWidth} × ${o.outHeight}", "%.1f megapixels".format(o.outWidth * o.outHeight / 1_000_000f))
                    try {
                        val e = ExifInterface(f.path)
                        e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { t -> taken(t)?.let { out.lines.add("Taken" to it) } }
                        val cam = listOfNotNull(e.getAttribute(ExifInterface.TAG_MAKE), e.getAttribute(ExifInterface.TAG_MODEL)).joinToString(" ").trim()
                        if (cam.isNotEmpty()) out.lines.add("Camera" to cam)
                    } catch (e: Exception) {}
                }
                item.kind == Kind.VIDEO || item.kind == Kind.AUDIO -> {
                    val m = MediaMetadataRetriever()
                    try {
                        m.setDataSource(f.path)
                        val len = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                        val w = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        val h = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        if (len != null) out.tile = Triple("Length", length(len), if (w != null && h != null) "$w × $h" else "")
                        m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.let { out.lines.add("Artist" to it) }
                        m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.let { out.lines.add("Album" to it) }
                    } finally { m.release() }
                }
                Kind.ext(item.name) == "pdf" -> {
                    ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                        PdfRenderer(fd).use { r -> out.tile = Triple("Pages", "${r.pageCount}", if (r.pageCount == 1) "page" else "pages") }
                    }
                }
                item.kind == Kind.APK -> {
                    val pm = context.packageManager
                    pm.getPackageArchiveInfo(f.path, 0)?.let { info ->
                        info.applicationInfo?.let { ai -> ai.sourceDir = f.path; ai.publicSourceDir = f.path; out.lines.add("App" to ai.loadLabel(pm).toString()) }
                        out.tile = Triple("Version", info.versionName ?: "${info.longVersionCode}", "")
                        val have = try { pm.getPackageInfo(info.packageName, 0) } catch (e: Exception) { null }
                        out.lines.add("On the phone" to (have?.let { h -> "Version ${h.versionName ?: h.longVersionCode}" } ?: "Not installed"))
                    }
                }
                Zips.canOpen(item.name) -> {
                    val n = java.util.zip.ZipFile(f).use { z -> z.size() }
                    out.tile = Triple("Inside", if (n == 1) "1 thing" else "$n things", "${Sizes.words(Zips.sizeInside(f))} unzipped")
                }
            }
        } catch (e: Exception) {}
        return out
    }

    /** A camera's "2026:10:30 09:33:44" as the phone says dates. */
    private fun taken(t: String): String? = try {
        val d = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US).parse(t) ?: return null
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(d)
    } catch (e: Exception) { null }

    /** "3:07", "1:02:45". */
    private fun length(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /** The file's picture (or its kind's glyph in a well of its colour), big at the top. */
    private class Pic(ctx: android.content.Context, private val item: Item) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val r = RectF()
        private val clip = Path()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
        private var bmp: Bitmap? = null

        init {
            bmp = Thumbs.any(item)
            val px = (76 * d * 1.5f).toInt()
            Thumbs.get(item, px, this) { b -> if (b != null) { bmp = b; invalidate() } }?.let { bmp = it }
        }

        override fun onDraw(c: Canvas) {
            r.set(0f, 0f, width.toFloat(), height.toFloat())
            val rad = 18 * d
            val b = bmp
            if (b != null) {
                c.save()
                clip.reset(); clip.addRoundRect(r, rad, rad, Path.Direction.CW)
                c.clipPath(clip)
                c.drawBitmap(b, null, r, paint)
                c.restore()
                ink.style = Paint.Style.STROKE; ink.strokeWidth = d; ink.color = Retro.withAlpha(Retro.INK, 0.1f)
                c.drawRoundRect(r.left + d / 2, r.top + d / 2, r.right - d / 2, r.bottom - d / 2, rad, rad, ink)
                return
            }
            val col = item.kind.color
            ink.style = Paint.Style.FILL; ink.color = Retro.withAlpha(col, 0.15f)
            c.drawRoundRect(r, rad, rad, ink)
            ink.style = Paint.Style.STROKE; ink.strokeWidth = d; ink.color = Retro.withAlpha(col, 0.22f)
            c.drawRoundRect(r.left + d / 2, r.top + d / 2, r.right - d / 2, r.bottom - d / 2, rad, rad, ink)
            ink.color = col; ink.strokeWidth = 2.2f * d
            Glyphs.draw(c, item.kind.glyph, r.centerX(), r.centerY(), width * 0.42f, ink)
        }
    }
}
