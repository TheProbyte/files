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
 * Search, grown out of a search circle: everywhere (the phone and any drive, [all]) from home, or in one folder (and the
 * folders in it), or among one kind. The field sits low in the dock, by the thumb and the keyboard; what
 * it finds is above, best first. Before anything is typed it shows what changed lately. Tap to open (a
 * folder grows out of its line), hold for Open with, Share and the folder it's in.
 */
@SuppressLint("ViewConstructor")
class SearchScreen(host: MainActivity, val within: File, val kind: Kind?, from: RectF?, private val all: Boolean = false) :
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
    // Narrowing it: what kind, how big, how new (each a chip over the field that opens its choices).
    private var kindIs: Kind? = null
    private var sizeAt = 0
    private var timeAt = 0
    private val filters = Ui.hbox(context)
    private val kindChip = pick("Any kind") { pickKind() }
    private val sizeChip = pick(SIZES[0].first) { pickFrom(sizeChipView, SIZES.map { it.first }, sizeAt) { sizeAt = it } }
    private val timeChip = pick(TIMES[0]) { pickFrom(timeChipView, TIMES, timeAt) { timeAt = it } }
    private val sizeChipView: View get() = sizeChip
    private val timeChipView: View get() = timeChip
    private var pop: MenuPop? = null
    private var names: Names.Index? = null
    private var walkedAt = 0L
    private var shownFor: String? = null
    @Volatile private var gen = 0
    private val later = Runnable { look() }
    private val menu = FileMenu(host, this, page)
    /** Screenshots ask for the keyboard to stay down. */
    private var quiet = false

    companion object {
        private val pool = Executors.newSingleThreadExecutor()
        private const val MB = 1_000_000L
        private val SIZES: List<Pair<String, LongRange>> = listOf("Any size" to 0L..Long.MAX_VALUE, "Under 1 MB" to 0L..MB, "Over 1 MB" to MB..Long.MAX_VALUE, "Over 10 MB" to 10 * MB..Long.MAX_VALUE,
            "Over 100 MB" to 100 * MB..Long.MAX_VALUE, "Over 1 GB" to 1000 * MB..Long.MAX_VALUE)
        private val TIMES = listOf("Any time", "Today", "Last 7 days", "Last 30 days", "This year", "Before this year")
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
            kind != null -> "Every one on ${Folders.everywhere}"
            all -> "Everywhere on ${Folders.everywhere}"
            within == Folders.root -> "Everywhere on the phone"
            Folders.driveAt(within) != null -> "Everywhere on ${Folders.nameOf(within)}"
            else -> "In ${Folders.nameOf(within)} and the folders in it"
        }

        filters.gravity = Gravity.CENTER
        for (c in listOfNotNull(if (kind == null) kindChip else null, sizeChip, timeChip))
            filters.addView(c, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (4 * d).toInt(); rightMargin = (4 * d).toInt() })
        page.dock.addView(filters, Ui.lp(bottom = (6 * d).toInt()))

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
        list.onHold = { it, r, _, _ -> Buzz.buzz(list, Buzz.Kind.LONG); menu.open(it, r, { x, rr -> open(x, rr) }) { look() } }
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
            val gone = { !me.isAttachedToWindow && me.shownFor != null }
            // The phone first, so typing finds things there while a slow drive is still being read.
            var got = Names.walk(within, showHidden, Folders.rootOf(within) ?: Folders.root, gone)
            if (all && Folders.drives.isNotEmpty()) {
                val ix = Names.Index(got)
                post { names = ix; look() }
                for (dr in Folders.drives) got = got + Names.walk(dr.dir, showHidden, dr.dir, gone)
            }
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
        val recent = snap?.recent?.filter { (kind == null || it.kind == kind) && (all || kind != null || it.path.startsWith(root)) }?.take(24).orEmpty()
        shownFor = ""
        meta.text = if (recent.isEmpty()) "Type a name, or part of one" else "Changed lately"
        show(recent, if (recent.isEmpty()) "Type a name, or part of one, and it's found as you go" else null)
    }

    // ---- Narrowing it ----

    private fun pick(words: String, tap: () -> Unit) = android.widget.TextView(context).apply {
        text = words
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
        setPadding((14 * d).toInt(), (8 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
        isSingleLine = true
        Ui.paintPill(this, false)
        Ui.pressable(this)
        setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); tap() }
    }

    private fun pickKind() {
        val all = listOf(null) + Kind.entries
        pickFrom(kindChip, all.map { it?.many ?: "Any kind" }, all.indexOf(kindIs), all.map { it?.glyph to (it?.color ?: Retro.INK) }) { kindIs = all[it] }
    }

    /** One filter's choices, over its chip; the one in use is lit. */
    private fun pickFrom(chip: View, names: List<String>, now: Int, marks: List<Pair<Glyphs.G?, Int>>? = null, chosen: (Int) -> Unit) {
        if (pop != null) return
        val open = Runnable {
            if (pop != null || !isAttachedToWindow) return@Runnable
            lateinit var m: MenuPop
            m = MenuPop(context, chip, names.mapIndexed { i, n ->
                MenuPop.Row(n, marks?.get(i)?.first ?: if (i == now) Glyphs.G.CHECK else Glyphs.G.MINUS, marks?.get(i)?.second ?: Retro.INK, on = i == now) { chosen(i); narrowed() }
            }, { host.note(it) }, { if (pop === m) { pop = null; Motion.blurBehind(page, false) } })
            pop = m
            Motion.blurBehind(page, true)
            m.open(this)
        }
        // The keyboard makes way first, so there's room for the choices.
        if (rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime()) == true) { host.hideKeyboard(); postDelayed(open, 280) } else open.run()
    }

    private fun narrowed() {
        for ((c, w, on) in listOf(Triple(kindChip, kindIs?.many ?: "Any kind", kindIs != null), Triple(sizeChip, SIZES[sizeAt].first, sizeAt > 0), Triple(timeChip, TIMES[timeAt], timeAt > 0))) {
            c.text = w
            Ui.paintPill(c, on)
        }
        look()
    }

    private fun want(): Names.Want {
        val zone = java.time.ZoneId.systemDefault()
        val today = java.time.LocalDate.now(zone)
        fun at(d: java.time.LocalDate) = d.atStartOfDay(zone).toInstant().toEpochMilli()
        val size = SIZES[sizeAt].second
        val year = at(today.withDayOfYear(1))
        val since = when (timeAt) { 1 -> at(today); 2 -> at(today.minusDays(6)); 3 -> at(today.minusDays(29)); 4 -> year; else -> 0L }
        return Names.Want(kindIs, size.first, size.last, since, if (timeAt == 5) year else Long.MAX_VALUE)
    }

    private fun look() {
        val q = field.text.toString()
        val want = want()
        if (Search.words(q).isEmpty() && want.any) { if (shownFor != "") lately(); return }
        val all = names
        if (all == null) { meta.text = "Looking through ${if (this.all) Folders.everywhere else Folders.nameOf(Folders.rootOf(within) ?: within).let { if (it == "Phone") "the phone" else it }}…"; return }
        val g = ++gen
        pool.execute {
            // Typing on, a search already overtaken by a newer one stops where it is.
            val found = Names.find(all, q, want = want) { g != gen }?.filter { it.file.exists() } ?: return@execute
            post {
                if (g != gen || field.text.toString() != q) return@post
                shownFor = "$q|$want"
                meta.text = when (found.size) { 0 -> "Nothing found"; 1 -> "1 found"; in 300..Int.MAX_VALUE -> "The best 300"; else -> "${found.size} found" } +
                    (if (sizeAt > 0 && found.isNotEmpty()) " · ${Sizes.words(found.sumOf { it.size })}" else "")
                show(found, (if (q.isBlank()) "Nothing like that" else if (want.any) "Nothing called “${q.trim()}”" else "Nothing like that called “${q.trim()}”") + if (kind == null && !prefs.showHidden) "\nHidden files aren't searched" else "")
            }
        }
    }

    private var shownNow: List<Item> = emptyList()

    private fun show(items: List<Item>, none: String?) {
        shownNow = items
        val nothing = items.isEmpty()
        list.set(items, grid = false, cascade = false)
        list.visibility = if (nothing) View.GONE else View.VISIBLE
        // Nothing found: the mark and its words fade up into place (and stay put while typing on finds nothing still).
        val say = nothing && none != null
        if (!say) Motion.put(empty, false)
        else {
            emptyWords.text = none
            if (empty.visibility != View.VISIBLE) { if (isAttachedToWindow) Motion.show(empty, true) else Motion.put(empty, true); emptyMark.breathe() }
        }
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

    override fun onBack(): Boolean {
        pop?.let { if (!it.closing) { it.close(); return true } }
        if (menu.back()) return true
        host.hideKeyboard()
        return false
    }

    // For screenshots (debug builds only).
    fun demoNarrow(k: Kind?, size: Int, menuOpen: Boolean) { quiet = true; kindIs = k; sizeAt = size; host.hideKeyboard(); postDelayed({ narrowed(); if (menuOpen) pickKind() }, 900) }
    fun demoSearch(q: String) { quiet = true; field.setText(q); field.setSelection(q.length); removeCallbacks(later); host.hideKeyboard(); postDelayed({ look() }, 400) }
}
