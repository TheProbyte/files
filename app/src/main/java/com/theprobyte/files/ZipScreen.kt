package com.theprobyte.files

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import java.io.File

/**
 * What's in a zip, before unzipping it, grown out of its row: its folders and files as a folder's would be
 * (lines or the grid, pinch between them), read from the zip's own list, nothing unpacked. Tap a folder to
 * go in; tap a photo, video, PDF or text file to look at it (just that one is copied out into Crate's cache,
 * and the cache is cleared when the zip is closed). The dock: back and Unzip.
 */
@SuppressLint("ViewConstructor")
class ZipScreen(host: MainActivity, private val zip: File, from: RectF?, private val at: String = "",
                known: List<Zips.Entry>? = null, private val into: File? = null, private val done: () -> Unit) :
    GrowScreen(host, if (at.isEmpty()) zip.path else File(zip, at).path, from), Opener {
    private val prefs = CrateApp.prefs(context)
    private val title = Ui.title(context, if (at.isEmpty()) zip.name else at.substringAfterLast('/'), 30f)
    private val meta = Ui.text(context, "Looking…", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val list = FileList(context)
    private val empty = Ui.vbox(context)
    private val emptyMark = EmptyMark(context).apply { glyph = Glyphs.G.ZIP }
    private val emptyWords = Ui.text(context, "", 15f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER }
    private val waiting = Waiting(context, "Reading the zip…")
    private val unzipButton = Ui.button(context, "Unzip", filled = true, glyph = Glyphs.G.ZIP) { unzip() }
    private var entries: List<Zips.Entry> = known ?: emptyList()
    private var items: List<Item> = emptyList()
    private var grid = prefs.grid
    // A file being looked at: where its copy is, and the row it grew out of.
    private var looking: Pair<String, String>? = null

    init {
        val col = page.content
        col.setPadding((10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        val head = Ui.vbox(context)
        head.setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (14 * d).toInt())
        val where = if (at.isEmpty()) "Inside a zip · ${Folders.nameOf(zip.parentFile ?: zip)}" else "Inside ${zip.name}" +
            at.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "  ›  " + it.replace("/", "  ›  ") }
        head.addView(Ui.text(context, where, 13f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.START }, Ui.lp())
        head.addView(title, Ui.lp(top = (2 * d).toInt()))
        head.addView(meta, Ui.lp(top = (4 * d).toInt()))
        col.addView(head, Ui.lp())
        empty.gravity = Gravity.CENTER_HORIZONTAL
        empty.addView(emptyMark, Ui.lp())
        empty.addView(emptyWords, Ui.lp(top = (10 * d).toInt()))
        empty.visibility = View.GONE
        col.addView(empty, Ui.lp(top = (40 * d).toInt(), bottom = (40 * d).toInt()))
        if (known == null) col.addView(waiting, Ui.lp())
        col.addView(list, Ui.lp())

        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (66 * d).toInt()
        row.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        row.addView(unzipButton, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (12 * d).toInt() })
        page.dock.addView(row, Ui.lp())

        list.frame = this
        list.onOpen = { it, r -> open(it, r) }
        list.onPinch = { on -> grid = on; prefs.grid = on; list.set(items, on, cascade = false) }
        page.scroll.onScrolled { list.scrolled() }

        // The top reads the zip's list (and clears what was looked at last time); folders in it are given it.
        if (known == null) {
            if (at.isEmpty()) Jobs.inBackground({ looked(context).deleteRecursively() }) {}
            Jobs.read({ try { Zips.list(zip) } catch (e: Exception) { null } }) { got -> shown(got, cascade = true) }
        } else shown(known, cascade = false)
    }

    private fun shown(got: List<Zips.Entry>?, cascade: Boolean) {
        if (waiting.parent === page.content) Motion.fadeAway(page.content, waiting)
        if (got == null) {
            meta.text = "Couldn't read it"
            emptyWords.text = "This zip can't be read here.\nIt may be damaged, or locked with a password."
            empty.visibility = View.VISIBLE
            emptyMark.breathe()
            unzipButton.isEnabled = false
            unzipButton.alpha = 0.4f
            return
        }
        entries = got
        val here = Zips.inside(got, at)
        items = Order.sort(here.map { e ->
            Item(File(zip, e.path), e.name, e.dir, if (e.dir) Zips.under(got, e.path).second else e.size, e.time, if (e.dir) Kind.FOLDER else Kind.of(e.name))
                .also { if (e.dir) it.count = Zips.inside(got, e.path).size }
        }, prefs.sort)
        val (n, bytes) = Zips.under(got, at)
        meta.text = (if (n == 1) "1 file" else "$n files") + " · ${Sizes.words(bytes)} unzipped" +
            if (at.isEmpty()) " · the zip ${Sizes.words(zip.length())}" else ""
        val none = items.isEmpty()
        if (none) { emptyWords.text = "Nothing in here"; empty.visibility = View.VISIBLE; emptyMark.breathe() }
        list.visibility = if (none) View.GONE else View.VISIBLE
        list.set(items, grid, cascade = cascade && !none)
        unzipButton.text = if (bytes > 0) "Unzip · ${Sizes.words(bytes)}" else "Unzip"
    }

    private fun rel(it: Item) = it.file.path.removePrefix(zip.path).trimStart('/')

    private fun open(it: Item, r: RectF) {
        if (it.dir) { host.push(ZipScreen(host, zip, r, rel(it), entries, into, done)); return }
        if (!Preview.can(it)) { host.note("Unzip it to open this one"); return }
        // Just this one, copied out into the cache, then shown as any file is.
        // Its folder is named for the zip, so the photo or PDF says where it's from (not a made-up name).
        val dest = File(looked(context), System.nanoTime().toString(36) + "/" + zip.name + "/" + it.name)
        Jobs.read({ try { Zips.one(zip, rel(it), dest); true } catch (e: Exception) { false } }) { ok ->
            if (!ok || !isAttachedToWindow) { host.note("Couldn't read that one"); return@read }
            val copy = Item.of(dest)
            looking = dest.path to it.path
            Preview.open(host, copy, r, listOf(copy))
        }
    }

    private fun unzip() {
        Buzz.buzz(this, Buzz.Kind.CONFIRM)
        Jobs.unzip(host, zip, into) { done() }
        host.popTo { it !is ZipScreen }
    }

    // ---- Growing out of (and back into) a row ----

    private fun row(key: String) = looking?.takeIf { it.first == key }?.second ?: key
    override fun spotOf(key: String): RectF? = list.spotOf(row(key))
    override fun drawSpot(key: String, c: Canvas): Boolean = list.drawRowOf(row(key), c)
    override fun lift(key: String?) { list.lifted = key?.let { row(it) } }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // The top one closing: what was copied out to look at goes.
        if (at.isEmpty()) { val f = looked(context); Thread { f.deleteRecursively() }.start() }
    }

    fun demoTap(name: String) {
        val it = items.firstOrNull { i -> i.name == name } ?: return
        list.spotOf(it.path)?.let { r -> open(it, r) }
    }

    companion object {
        /** Where files looked at inside zips are copied, in Crate's cache. */
        fun looked(ctx: android.content.Context) = File(ctx.cacheDir, "inside-zips")
    }
}
