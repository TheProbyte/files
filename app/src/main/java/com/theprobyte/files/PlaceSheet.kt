package com.theprobyte.files

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.io.File

/**
 * Where to? Opened by Move and Copy without leaving where you are: the phone and any drive (with the room each
 * has left), the last places files went, pinned folders and the usual ones. A tap looks inside, a folder at a
 * time; the button at the bottom puts them in the folder shown. A new folder can be made on the way.
 * [button] is what the button says over a folder ("Move here"); [carry], if given, is the other way: take
 * them along and put them down by hand. [gone] hears when it closes, picked or not.
 */
@SuppressLint("ViewConstructor")
class PlaceSheet(private val host: MainActivity, heading: String, private val button: String, private val files: List<File>,
                 private val move: Boolean, private val carry: (() -> Unit)? = null, gone: () -> Unit = {}, private val done: (File) -> Unit) : Sheet(host, gone) {
    private val prefs = CrateApp.prefs(host)
    private val where = Ui.text(context, "Where to?", 13.5f, Fonts.body, Retro.DIM).apply {
        isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.START
    }
    private val list = FileList(context)
    private val scroll = ScrollView(context)
    private val stage = FrameLayout(context)
    private val none = Ui.text(context, "No folders in here", 14.5f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER; visibility = View.GONE }
    private val upButton = RoundButton(context, Glyphs.G.BACK) { up() }
    private val newButton = RoundButton(context, Glyphs.G.PLUS) { newFolder() }
    private val go: LensButton = Ui.button(context, "Pick a place", filled = true, glyph = if (move) Glyphs.G.CUT else Glyphs.G.COPY) { choose() }
    /** The folder shown, or null for the places. */
    private var at: File? = null
    /** How it was got to: Back goes the same way back, a place's own trail or not. */
    private val path = ArrayList<File>()
    private var looks = 0
    private val moving = files.map { it.path }.toHashSet()
    private var alreadyHere = false

    init {
        val head = Ui.hbox(context)
        head.gravity = Gravity.CENTER_VERTICAL
        head.addView(Ui.text(context, heading, 22f, Fonts.display).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (carry != null) head.addView(Chip(context, if (files.size == 1) "Carry it" else "Carry them", Glyphs.G.OPEN) { close(); carry.invoke() })
        body.addView(head, Ui.lp())
        body.addView(where, Ui.lp(top = (3 * d).toInt(), bottom = (8 * d).toInt()))
        list.frame = this
        list.onOpen = { it, _ -> into(it.file) }
        scroll.isVerticalScrollBarEnabled = false
        scroll.isVerticalFadingEdgeEnabled = true
        scroll.setFadingEdgeLength((28 * d).toInt())
        scroll.addView(list, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> list.scrolled() }
        stage.addView(scroll, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        stage.addView(none, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.CENTER))
        // The same height whatever's in it, so going in and out of folders never moves the button under the thumb.
        body.addView(stage, Ui.lp().apply { height = minOf(resources.displayMetrics.heightPixels * 0.46f, 400 * d).toInt() })
        val foot = Ui.hbox(context)
        foot.gravity = Gravity.CENTER_VERTICAL
        foot.addView(upButton)
        foot.addView(newButton, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (10 * d).toInt() })
        foot.addView(go, LinearLayout.LayoutParams(0, (54 * d).toInt(), 1f).apply { leftMargin = (12 * d).toInt() })
        body.addView(foot, Ui.lp(top = (12 * d).toInt()))
        places(first = true)
        // A drive plugged in since anyone last looked.
        val app = context.applicationContext
        Jobs.read({ Folders.findDrives(app) }) { changed -> if (changed && at == null && !closing) places(first = false) }
    }

    // ---- The places ----

    private fun places(first: Boolean) {
        at = null
        path.clear()
        said("Where to?", first)
        val g = ++looks
        val from = files.firstOrNull()?.parentFile?.path
        val showHidden = prefs.showHidden
        Jobs.read({ gather(from, showHidden) }) { got ->
            if (g != looks) return@read
            list.set(got, false, cascade = true)
            scroll.scrollTo(0, 0)
            none.visibility = View.GONE
        }
        foot()
    }

    private fun gather(from: String?, showHidden: Boolean): List<Item> {
        val out = ArrayList<Item>()
        val have = HashSet<String>()
        fun add(f: File, note: String, mark: Glyphs.G? = null, tone: Int = 0) {
            if (!f.isDirectory || f.path in moving || !have.add(f.path)) return
            out.add(Item(f, Folders.nameOf(f), true, 0L, 0L, Kind.FOLDER).also { it.note = note; it.mark = mark; it.tone = tone })
        }
        add(Folders.root, "${Sizes.words(Folders.root.usableSpace)} free", Glyphs.G.PHONE, Retro.TEAL)
        for (dr in Folders.drives) add(dr.dir, "${Sizes.words(dr.dir.usableSpace)} free", if (dr.usb) Glyphs.G.USB else Glyphs.G.SD, Retro.TEAL)
        fun trail(f: File) = Folders.trail(f).dropLast(1).joinToString(" › ") { Folders.nameOf(it) }
        for (p in prefs.places) File(p).let { if (p != from && Folders.rootOf(it) != null) add(it, "Used lately · ${trail(it)}", Glyphs.G.CLOCK, Retro.ORANGE) }
        for (p in prefs.pinned) File(p).let { if (p != from) add(it, "Pinned · ${trail(it)}", Glyphs.G.PIN, Retro.MUSTARD) }
        for (n in USUAL) File(Folders.root, n).let { if (it.path != from) add(it, "Phone") }
        return out
    }

    // ---- Looking inside ----

    private fun into(f: File) {
        path.add(f)
        show(f)
    }

    private fun show(f: File) {
        at = f
        said(Folders.trail(f).joinToString("  ›  ") { Folders.nameOf(it) })
        val g = ++looks
        Folders.list(f, prefs.showHidden, Order.NAME) { l ->
            if (g != looks || closing) return@list
            // Folders only; what's being moved can't go into itself, and the Android folder is the apps' own.
            val dirs = l.items.filter { it.dir && it.path !in moving && !Guard.kept(it.file) }
            list.set(dirs, false, cascade = true)
            scroll.scrollTo(0, 0)
            if (dirs.isEmpty()) none.text = if (l.ok) "No folders in here" else "Android keeps this folder to itself"
            if ((none.visibility == View.VISIBLE) != dirs.isEmpty()) Motion.show(none, dirs.isEmpty())
        }
        foot()
    }

    /** Up a folder, the way it was come in; from the first one, back to the places; from those, closed. */
    private fun up() {
        when {
            at == null -> close()
            path.size > 1 -> { path.removeAt(path.size - 1); show(path.last()) }
            else -> places(first = false)
        }
    }

    override fun back(): Boolean { if (at == null) return false; up(); return true }

    private fun said(s: String, first: Boolean = false) {
        if (first) where.text = s else if (where.text.toString() != s) Motion.retell(listOf(where)) { where.text = s }
    }

    /** The buttons, for where it is now. */
    private fun foot() {
        val f = at
        alreadyHere = f != null && move && files.isNotEmpty() && files.all { it.parentFile?.path == f.path }
        upButton.glyph = if (f == null) Glyphs.G.CLOSE else Glyphs.G.BACK
        upButton.contentDescription = if (f == null) "Close" else "Up a folder"
        upButton.invalidate()
        if ((newButton.visibility == View.VISIBLE) != (f != null)) newButton.visibility = if (f != null) View.VISIBLE else View.GONE
        go.swap(when { f == null -> "Pick a place"; alreadyHere -> "Already here"; else -> button }, if (f == null || alreadyHere) null else if (move) Glyphs.G.CUT else Glyphs.G.COPY)
        go.alpha = if (f == null || alreadyHere) 0.45f else 1f
    }

    private fun choose() {
        val f = at
        if (f == null || alreadyHere) { Buzz.buzz(go, Buzz.Kind.REJECT); Ui.shake(go); return }
        close()
        done(f)
    }

    private fun newFolder() {
        val f = at ?: return
        val on = parent as? FrameLayout ?: return
        val s = NameSheet(host, "New folder in ${Folders.nameOf(f)}", "", "Make it") { name ->
            val made = File(f, name)
            when {
                made.exists() -> "There's already something called that here"
                !made.mkdir() -> "Android didn't let Crate make it here"
                else -> { into(made); null }
            }
        }
        on.addView(s, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        s.open()
    }

    // For screenshots (debug builds only).
    fun demoInto(f: File) = into(f)
    fun demoChoose(f: File) { into(f); choose() }

    companion object {
        private val USUAL = listOf(Places.DOWNLOADS, "Documents", "Pictures", "DCIM", "Movies", "Music")

        /** Asks where [files] go and puts them there; with [carry], it also offers to take them along instead. */
        fun ask(host: MainActivity, files: List<File>, move: Boolean, carry: (() -> Unit)? = null, chosen: () -> Unit = {}, after: () -> Unit) {
            if (files.isEmpty()) return
            val verb = if (move) "Move" else "Copy"
            val name = if (files.size == 1) files[0].name.let { if (it.length > 16) Jobs.count(files) else it } else Jobs.count(files)
            host.showSheet(PlaceSheet(host, "$verb $name", "$verb here", files, move, carry) { into -> chosen(); Jobs.send(host, files, into, move, after = after) })
        }
    }
}

/**
 * Some names are taken where files are going: keep both (the new ones get a number), replace the ones there
 * (they go to the trash, and Undo brings them back), or leave those out. Folders are put together with the one
 * of the same name for the last two.
 */
@SuppressLint("ViewConstructor")
class ClashSheet(host: MainActivity, taken: List<File>, all: Int, into: File, move: Boolean, private val chosen: (Moves.Clash) -> Unit) : Sheet(host) {
    init {
        val one = taken.singleOrNull()
        val where = Folders.nameOf(into)
        body.addView(Ui.text(context, if (one != null) "${short(one.name)} is already in $where" else "${taken.size} names are taken in $where", 21f, Fonts.display), Ui.lp())
        val there = if (one != null) File(into, one.name) else null
        val said = if (one != null && there != null) {
            fun of(f: File) = if (f.isDirectory) "a folder" else "${Sizes.words(f.length())}, ${Ago.say(f.lastModified())}"
            if (one.isDirectory && there.isDirectory) "Replace and Skip put the two folders together: nothing else in $where goes"
            else "The one there: ${of(there)}\nThis one: ${of(one)}"
        } else taken.take(3).joinToString(", ") { short(it.name) } + (if (taken.size > 3) " and ${taken.size - 3} more" else "")
        body.addView(Ui.text(context, said, 14.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }, Ui.lp(top = (8 * d).toInt()))
        body.addView(Ui.text(context, "Anything replaced goes to the trash, and Undo brings it back", 13f, Fonts.body, Retro.DIM), Ui.lp(top = (6 * d).toInt(), bottom = (16 * d).toInt()))
        val row = Ui.hbox(context)
        val h = (52 * d).toInt()
        row.addView(Ui.button(context, "Replace", glyph = Glyphs.G.RESTORE) { pick(Moves.Clash.REPLACE) }, LinearLayout.LayoutParams(0, h, 1f).apply { rightMargin = (10 * d).toInt() })
        row.addView(Ui.button(context, if (taken.size == all && one != null) "Leave it" else "Skip", glyph = Glyphs.G.CLOSE) { pick(Moves.Clash.SKIP) }, LinearLayout.LayoutParams(0, h, 1f))
        body.addView(row, Ui.lp(bottom = (10 * d).toInt()))
        body.addView(Ui.button(context, "Keep both", filled = true, glyph = if (move) Glyphs.G.CUT else Glyphs.G.COPY) { pick(Moves.Clash.KEEP) }, Ui.lp(h = h))
    }

    private fun short(n: String) = if (n.length > 26) n.take(12) + "…" + n.takeLast(11) else n

    private fun pick(c: Moves.Clash) { close(); chosen(c) }
}
