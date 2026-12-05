package com.theprobyte.files

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.RectF
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import java.io.File
import java.util.concurrent.Executors

/**
 * Search, grown out of a search circle: everywhere on the phone from home, or in one folder (and the
 * folders in it), or among one kind. The field sits low in the dock, by the thumb and the keyboard; what
 * it finds is above, best first. Before anything is typed it shows what changed lately. Tap to open (a
 * folder grows out of its line), hold for Open with, Share and the folder it's in.
 */
@SuppressLint("ViewConstructor")
class SearchScreen(host: MainActivity, val within: File, val kind: Kind?, from: RectF?) :
    GrowScreen(host, keyFor(within, kind), from), Opener {
    private val prefs = CrateApp.prefs(context)
    private val where = Ui.text(context, "", 13f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.START }
    private val title = Ui.title(context, "Search", 34f)
    private val meta = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val list = FileList(context)
    private val empty = Ui.vbox(context)
    private val emptyMark = EmptyMark(context).apply { glyph = Glyphs.G.SEARCH }
    private val emptyWords = Ui.text(context, "", 15f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER }
    private val field = Ui.input(context, if (kind != null) "Search ${kind.many.lowercase()}" else "Search names").apply {
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
    }
    private val clear = GlyphTap(context, Glyphs.G.CLOSE) { field.setText("") }
    private var names: Names.Index? = null
    private var walkedAt = 0L
    private var shownFor: String? = null
    @Volatile private var gen = 0
    private val later = Runnable { look() }
    private var menu: MenuPop? = null
    private var anchor: View? = null
    /** Screenshots ask for the keyboard to stay down. */
    private var quiet = false

    companion object {
        private val pool = Executors.newSingleThreadExecutor()
        fun keyFor(within: File, kind: Kind?) = "search:" + (kind?.name ?: within.path)
    }

    init {
        val col = page.content
        col.setPadding((10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        val head = Ui.vbox(context)
        head.setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (14 * d).toInt())
        head.addView(where, Ui.lp())
        head.addView(title, Ui.lp(top = (2 * d).toInt()))
        head.addView(meta, Ui.lp(top = (4 * d).toInt()))
        col.addView(head, Ui.lp())
        empty.gravity = Gravity.CENTER_HORIZONTAL
        empty.addView(emptyMark, Ui.lp())
        empty.addView(emptyWords, Ui.lp(top = (10 * d).toInt()))
        empty.visibility = View.GONE
        col.addView(empty, Ui.lp(top = (40 * d).toInt(), bottom = (40 * d).toInt()))
        col.addView(list, Ui.lp())
        where.text = when {
            kind != null -> "Every one on the phone"
            within == Folders.root -> "Everywhere on the phone"
            Folders.driveAt(within) != null -> "Everywhere on ${Folders.nameOf(within)}"
            else -> "In ${Folders.nameOf(within)} and the folders in it"
        }

        // The dock: back, and the field (its glass sunk in, like every place to type).
        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (66 * d).toInt()
        row.addView(RoundButton(context, Glyphs.G.BACK) { host.hideKeyboard(); host.pop() })
        val well = Ui.pill(context, null, field, clear)
        well.setPadding((14 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
        well.addView(GlyphTap(context, Glyphs.G.SEARCH, Retro.DIM) { host.showKeyboard(field) }, 0,
            LinearLayout.LayoutParams((30 * d).toInt(), (40 * d).toInt()).apply { rightMargin = (4 * d).toInt() })
        row.addView(well, LinearLayout.LayoutParams(0, (54 * d).toInt(), 1f).apply { leftMargin = (12 * d).toInt() })
        page.dock.addView(row, Ui.lp())
        clear.visibility = View.INVISIBLE

        list.frame = this
        list.subOf = { it -> sub(it) }
        list.onOpen = { it, r -> open(it, r) }
        list.onHold = { it, r, _, _ -> Buzz.buzz(list, Buzz.Kind.LONG); holdMenu(it, r) }
        page.scroll.onScrolled { list.scrolled() }

        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                clear.visibility = if (s.isNullOrEmpty()) View.INVISIBLE else View.VISIBLE
                // Typing quickly, it waits for a pause (80 ms) before it looks.
                removeCallbacks(later)
                postDelayed(later, 80)
            }
        })
        field.setOnEditorActionListener { _, _, _ -> host.hideKeyboard(); true }
        lately()
        readNames()
    }

    /** "PDF · 2.4 MB · in Taxes 2025": what it is and where, since results come from everywhere. */
    private fun sub(it: Item): String {
        val home = Folders.nameOf(it.file.parentFile ?: it.file)
        return if (it.dir) "Folder · in $home" else "${Sizes.words(it.size)} · in $home"
    }

    /** Every name it can find, read in the background (a kind's from Android's index, as home has them). */
    private fun readNames() {
        val k = kind
        val showHidden = prefs.showHidden
        if (k != null) {
            Library.refresh(context) { s -> val items = s.shelf(k).items; pool.execute { val ix = Names.Index(items); post { names = ix; look() } } }
            return
        }
        val me = this
        walkedAt = android.os.SystemClock.uptimeMillis()
        pool.execute {
            val got = Names.walk(within, showHidden, Folders.rootOf(within) ?: Folders.root) { !me.isAttachedToWindow && me.shownFor != null }
            val ix = Names.Index(got)
            post { names = ix; look() }
        }
    }

    override fun landed() { if (!quiet) host.showKeyboard(field) }
    // Back from something opened: names are read again only if it's been a while (what's gone is left out anyway).
    override fun shownAgain() { if (android.os.SystemClock.uptimeMillis() - walkedAt > 30_000) readNames() else look() }

    /** Before anything's typed: what changed in the last 30 days here (from home's Recent). */
    private fun lately() {
        val snap = Library.last
        val root = within.path + "/"
        val recent = snap?.recent?.filter { (kind == null || it.kind == kind) && it.path.startsWith(root) }.orEmpty()
        shownFor = ""
        meta.text = if (recent.isEmpty()) "Type a name, or part of one" else "Changed lately"
        show(recent, if (recent.isEmpty()) "Type a name, or part of one, and it's found as you go" else null)
    }

    private fun look() {
        val q = field.text.toString()
        if (Search.words(q).isEmpty()) { if (shownFor != "") lately(); return }
        val all = names
        if (all == null) { meta.text = "Looking through the phone…"; return }
        val g = ++gen
        pool.execute {
            // Typing on, a search already overtaken by a newer one stops where it is.
            val found = Names.find(all, q) { g != gen }?.filter { it.file.exists() } ?: return@execute
            post {
                if (g != gen || field.text.toString() != q) return@post
                shownFor = q
                meta.text = when (found.size) { 0 -> "Nothing found"; 1 -> "1 found"; in 300..Int.MAX_VALUE -> "The best 300"; else -> "${found.size} found" }
                show(found, "Nothing called “${q.trim()}”" + if (kind == null && !prefs.showHidden) "\nHidden files aren't searched" else "")
            }
        }
    }

    private var shownNow: List<Item> = emptyList()

    private fun show(items: List<Item>, none: String?) {
        shownNow = items
        val nothing = items.isEmpty()
        list.set(items, grid = false, cascade = false)
        list.visibility = if (nothing) View.GONE else View.VISIBLE
        empty.visibility = if (nothing && none != null) View.VISIBLE else View.GONE
        if (nothing && none != null) { emptyWords.text = none; emptyMark.breathe() }
    }

    private fun open(it: Item, r: RectF) {
        host.hideKeyboard()
        if (it.dir) host.push(FolderScreen(host, it.file, r))
        else Preview.open(host, it, r, shownNow)
    }

    // ---- Growing out of (and back into) a line ----

    override fun spotOf(key: String): RectF? = list.spotOf(key)
    override fun drawSpot(key: String, c: Canvas): Boolean = list.drawRowOf(key, c)
    override fun lift(key: String?) { list.lifted = key }

    // ---- Holding one ----

    private fun holdMenu(it: Item, r: RectF): Held? {
        if (menu != null) return null
        host.hideKeyboard()
        val a = View(context)
        addView(a, LayoutParams(r.width().toInt(), r.height().toInt()).apply { leftMargin = r.left.toInt(); topMargin = r.top.toInt() })
        anchor = a
        val f = it.file
        val tiles = listOf(
            if (it.dir) MenuPop.Row("Open", Glyphs.G.OPEN, Retro.MUSTARD) { open(it, r) }
            else MenuPop.Row("Open with", Glyphs.G.OPEN, Retro.MUSTARD) { Outside.openWith(host, f) },
            MenuPop.Row("Share", Glyphs.G.SHARE, Retro.TEAL) { Outside.share(host, listOf(f)) },
        )
        val parent = f.parentFile
        val rows = if (parent == null) emptyList() else listOf(
            MenuPop.Row("Show in ${Folders.nameOf(parent)}", Glyphs.G.FOLDER) { host.push(FolderScreen(host, parent, r)) },
        )
        lateinit var m: MenuPop
        m = MenuPop(context, a, rows, { host.note(it) }, {
            if (menu === m) { menu = null; Motion.blurBehind(page, false); anchor?.let { v -> Ui.detach(v); anchor = null } }
        }, tiles, beside = true)
        menu = m
        Motion.blurBehind(page, true)
        m.open(this)
        return m
    }

    override fun onBack(): Boolean {
        menu?.let { if (!it.closing) { it.close(); return true } }
        host.hideKeyboard()
        return false
    }

    // For screenshots (debug builds only).
    fun demoSearch(q: String) { quiet = true; field.setText(q); field.setSelection(q.length); removeCallbacks(later); host.hideKeyboard(); postDelayed({ look() }, 400) }
}
