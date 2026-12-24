package com.theprobyte.files

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import java.io.File

/**
 * A folder: where it is (quietly, at the top, for reading), its name, and what's in it, as lines or a
 * grid. Opened from a row it grows out of that row as glass, the folder behind frosting; back shrinks it
 * into the row again. The dock: back (hold it for the folders above, to jump up), the menu (lines or
 * grid, sort, hidden files, pin) and a new folder. Holding a file picks it (slide on to pick more): the
 * dock then has everything to do with them, and for one, opening, renaming and its details too.
 * With [kind], every file of that kind on the phone; with [recent], everything new in the last 30 days.
 */
@SuppressLint("ViewConstructor")
class FolderScreen(host: MainActivity, val dir: File, from: RectF? = null, val kind: Kind? = null, val recent: Boolean = false) :
    GrowScreen(host, when { recent -> HomeScreen.RECENT; kind != null -> HomeScreen.KIND + kind.name; else -> dir.path }, from), Opener {
    /** Files from all over the phone (a kind, or what's recent), not one folder's. */
    val everywhere = kind != null || recent
    /** This folder's own order (each remembers its own; the rest use the usual one). */
    private val sortKey = if (kind != null) HomeScreen.KIND + kind.name else dir.path
    private val sort get() = prefs.sortOf(sortKey)
    private val prefs = CrateApp.prefs(context)
    private val trail = Ui.text(context, "", 13f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.START }
    private val title = Ui.title(context, if (recent) "Recent" else kind?.all ?: Folders.nameOf(dir), 34f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
    private val meta = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val list = FileList(context)
    private val empty = Ui.vbox(context)
    private val emptyMark = EmptyMark(context)
    private val emptyWords = Ui.text(context, "", 15f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER }
    private val backButton = RoundButton(context, Glyphs.G.BACK) { host.pop() }
    private val menuButton = RoundButton(context, Glyphs.G.MENU) { openMenu() }
    private val searchButton = RoundButton(context, Glyphs.G.SEARCH) { openSearch() }
    private val newButton = RoundButton(context, Glyphs.G.PLUS, filled = true) { newFolder() }.apply { size = 60 }
    private var menu: MenuPop? = null
    private var sheet: Sheet? = null
    private val normalRow = FrameLayout(context)
    /** The dock's rows sit on top of each other, so one fades into the next without the dock growing. */
    private val dockStack = FrameLayout(context)
    // Picking many: how many and how big, All, and what to do with them.
    private val pickRow = Ui.vbox(context)
    private val pickWords = Ui.text(context, "", 14f, Fonts.bodyMedium, Retro.INK).apply { fontFeatureSettings = "tnum" }
    private val picks = LinkedHashSet<String>()
    private var picking = false
    // Carrying files picked elsewhere: put them here, or stop; getting about, a new folder and search stay.
    private val carryRow = Ui.hbox(context)
    private val carryButton = Ui.button(context, "", filled = true) { putHere() }.apply { setPadding((8 * d).toInt(), 0, (8 * d).toInt(), 0) }
    private val carryBack = RoundButton(context, Glyphs.G.BACK) { host.pop() }.apply { size = 48 }
    private val carrySearch = RoundButton(context, Glyphs.G.SEARCH) { openSearch() }.apply { size = 48 }
    // Dragging picked files: the folders in the list take them, and this one, up to the folder above.
    private val dropRow = FrameLayout(context)
    private val dropUp = Ui.button(context, "", glyph = Glyphs.G.UP) {}.apply { isClickable = false }
    private var dragging: Drag? = null
    private var items: List<Item> = emptyList()
    private var loaded = false
    /** The look at the folder on screen now. */
    private var showing: Folders.Listing? = null
    // Picking: one quiet row, the same height as the usual dock. Done, how many, then what's done most
    // (Copy, Move, Delete held) and More for the rest. (Above init: built there.)
    private val pickSub = Ui.text(context, "", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum"; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val moreButton = RoundButton(context, Glyphs.G.MORE) { pickMore() }.apply { contentDescription = "More" }
    /** Photos and videos (all of them, from home) open as a grid until you say otherwise here. */
    private var gridHere = if (kind == Kind.PHOTO || kind == Kind.VIDEO) true else prefs.grid

    private val driveCard = if (kind == null && !recent) Folders.driveAt(dir)?.let { DriveCard(host, it) } else null

    init {
        val col = page.content
        col.setPadding((10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        val head = Ui.vbox(context)
        head.setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (14 * d).toInt())
        head.addView(trail, Ui.lp())
        head.addView(title, Ui.lp(top = (2 * d).toInt()))
        head.addView(meta, Ui.lp(top = (4 * d).toInt()))
        col.addView(head, Ui.lp())
        // A drive's own page: how full it is, backing up to it, and taking it out.
        driveCard?.let { col.addView(it, Ui.lp(bottom = (14 * d).toInt()).apply { leftMargin = (4 * d).toInt(); rightMargin = (4 * d).toInt() }) }
        empty.gravity = Gravity.CENTER_HORIZONTAL
        empty.addView(emptyMark, Ui.lp())
        emptyMark.setOnClickListener { if (emptyMark.asks && !picking) { Buzz.buzz(it, Buzz.Kind.TICK); newFolder() } }
        emptyMark.isClickable = false
        empty.addView(emptyWords, Ui.lp(top = (10 * d).toInt()))
        empty.visibility = View.GONE
        col.addView(empty, Ui.lp(top = (40 * d).toInt(), bottom = (40 * d).toInt()))
        col.addView(list, Ui.lp())
        val parents = Folders.trail(dir).dropLast(1)
        trail.text = if (recent) "The last 30 days, everywhere on ${Folders.everywhere}" else if (kind != null) "Everywhere on ${Folders.everywhere}" else parents.joinToString("  ›  ") { Folders.nameOf(it) }
        trail.visibility = if (parents.isEmpty() && !everywhere) View.GONE else View.VISIBLE

        val row = normalRow
        row.minimumHeight = (66 * d).toInt()
        val left = Ui.hbox(context)
        left.addView(backButton)
        left.addView(menuButton, android.widget.LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (10 * d).toInt() })
        row.addView(left, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.START or Gravity.CENTER_VERTICAL))
        if (!everywhere) row.addView(newButton, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        row.addView(searchButton, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.END or Gravity.CENTER_VERTICAL))
        page.dock.addView(dockStack, Ui.lp())
        dockStack.addView(row, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM))
        buildPickRow()
        buildCarryRow()
        buildDropRow()
        Hold.attach(backButton) { _, _ -> Buzz.buzz(backButton, Buzz.Kind.LONG); openTrail() }
        Hold.attach(menuButton) { _, _ -> Buzz.buzz(menuButton, Buzz.Kind.LONG); openMenu() }

        list.frame = this
        list.showWhere = everywhere
        // In Recent, when each file came is always said.
        list.dates = prefs.dates || recent
        // Two fingers: together for the grid, apart for lines.
        list.onPinch = { on -> pinched(on) }
        list.onOpen = { it, r -> if (picking) toggle(it) else open(it, r) }
        // Holding picks it (or lets it go, while picking); sliding on picks every row the finger passes.
        list.onHold = onHold@{ it, _, _, _ ->
            Buzz.buzz(list, Buzz.Kind.LONG)
            // Held again once picked, everything picked lifts off to be dragged onto a folder.
            if (picking && it.path in picks && !everywhere) return@onHold Drag(it)
            if (picking) toggle(it, quiet = true) else startPick(it)
            Sweep(list.shown.indexOfFirst { i -> i.path == it.path }, it.path in picks)
        }
        page.scroll.onScrolled { list.scrolled() }
        load(cascade = true)
        dock(animate = false)
    }

    // ---- What's in it ----

    /** Each look at the folder is numbered: one that lands after a newer one is dropped (it'd show the folder as it was). */
    private var looks = 0

    /** Reads the folder again (after something changed in it from elsewhere). */
    fun reload() { driveCard?.refresh(); load(cascade = false) }

    /** Whether this is [f]'s own page (a kind's page or Recent isn't the folder it looks from). */
    fun isFolder(f: File) = !everywhere && dir.path == f.path

    /** Reads it again and lands on [path] in it. */
    fun land(path: String) { focus = path; load(cascade = false) }

    private fun load(cascade: Boolean) {
        val g = ++looks
        if (recent) {
            // What home knew a moment ago at once, then as it is now (newest first, always).
            Library.last?.let { if (!loaded) shown(Folders.Listing(it.recent, true, 0), cascade) }
            Library.refresh(context) { s ->
                val l = Folders.Listing(s.recent, true, 0)
                val now = showing
                if (g == looks && (isAttachedToWindow || !loaded) && (now == null || !Folders.same(now, l))) shown(l, cascade && !loaded)
            }
            return
        }
        val k = kind
        if (k != null) {
            // A kind: every one on the phone, from Android's index (as it was a moment ago at once, then fresh).
            // Sorted away from the main thread: only lists already in order are shown, and a fresh one that's
            // the same as what's showing changes nothing (it often lands while the screen is still growing).
            val by = sort
            Library.last?.sortedNow(k, by)?.let { if (!loaded) shown(Folders.Listing(it, true, 0), cascade) }
            Library.refresh(context) { s ->
                val show = { items: List<Item> ->
                    val l = Folders.Listing(items, true, 0)
                    val now = showing
                    if (g == looks && (isAttachedToWindow || !loaded) && (now == null || !Folders.same(now, l))) shown(l, cascade && !loaded)
                }
                s.sortedNow(k, by)?.let(show) ?: Jobs.read({ s.sorted(k, by) }, show)
            }
            return
        }
        // As it looked last time at once (so it grows open already filled in), then as it is now.
        val before = Folders.cached(dir, prefs.showHidden, sort)
        if (before != null && !loaded) shown(before, cascade)
        Folders.list(dir, prefs.showHidden, sort) { l ->
            if (g != looks) return@list
            val now = showing
            if (!loaded || now == null || !Folders.same(now, l)) shown(l, cascade && before == null) else pending()
            Folders.readAhead(l.items.filter { it.dir }.map { it.file }, prefs.showHidden) { prefs.sortOf(it.path) }
        }
    }

    private fun shown(l: Folders.Listing, cascade: Boolean) {
        run {
            if (!isAttachedToWindow && loaded) return
            loaded = true
            showing = l
            items = l.items
            list.set(l.items, gridHere, cascade = cascade && l.items.isNotEmpty())
            pending()
            val n = l.items.size
            val files = l.items.count { !it.dir }
            val size = l.items.filter { !it.dir }.sumOf { it.size }
            meta.text = listOfNotNull(
                when (n) { 0 -> "Empty"; 1 -> "1 item"; else -> "$n items" },
                if (files > 0) Sizes.words(size) else null,
                if (l.hidden > 0) "${l.hidden} hidden" else null,
            ).joinToString(" · ")
            val nothing = n == 0
            empty.visibility = if (nothing) View.VISIBLE else View.GONE
            list.visibility = if (nothing) View.GONE else View.VISIBLE
            if (nothing) {
                emptyWords.text = when {
                    !l.ok && !dir.exists() -> "It's not here any more: was the drive taken out?"
                    !l.ok -> "Android keeps this folder to itself"
                    l.hidden > 0 -> "Only hidden files in here"
                    recent -> "Nothing new in the last 30 days"
                    kind != null -> "None on ${Folders.everywhere}"
                    else -> "Nothing in here yet"
                }
                emptyMark.glyph = if (recent) Glyphs.G.CLOCK else kind?.glyph ?: Glyphs.G.FOLDER
                // A folder with nothing in it can have one made: the mark is lit, and a tap on it is New folder.
                emptyMark.asks = l.ok && l.hidden == 0 && !everywhere
                emptyMark.contentDescription = if (emptyMark.asks) "New folder" else null
                emptyMark.breathe()
            }
        }
    }

    override fun shownAgain() { driveCard?.refresh(); list.dates = prefs.dates || recent; load(cascade = false); dock() }

    /** What was asked for once the folder's open: a file to pick (held on home), one to land on. */
    private fun pending() {
        pickFirst?.let { p -> items.firstOrNull { it.path == p }?.let { pickFirst = null; focus = p; startPick(it) } }
        if (focus != null) list.post { landOnFocus() }
    }

    /** A file to pick as soon as the folder is open (held on home). */
    var pickFirst: String? = null

    /** A file to land on ("Show in …"): scrolled to and lit once the folder is open. */
    var focus: String? = null
    private var hasLanded = false

    override fun landed() { hasLanded = true; landOnFocus() }

    private fun landOnFocus() {
        val p = focus ?: return
        if (!hasLanded || !loaded) return
        val top = list.rowTop(p) ?: return
        focus = null
        // Where its row is in the page, put a little above the middle of the screen.
        var y = top
        var v: View = list
        while (v !== page.content) { y += v.top; v = v.parent as? View ?: break }
        val s = page.scroll
        s.smoothScrollTo(0, (y - s.height * 0.4f).toInt().coerceAtLeast(0))
        postDelayed({ list.glow(p) }, 180)
    }

    private fun open(it: Item, r: RectF) {
        if (it.dir) host.push(FolderScreen(host, it.file, r))
        // A zip opens to show what's in it, with Unzip in its dock.
        else if (Zips.canOpen(it.name)) host.push(ZipScreen(host, it.file, r) { load(cascade = false) })
        else Preview.open(host, it, r, items)
    }

    // ---- Growing out of (and back into) a row ----

    // Search grows out of its circle; everything else out of its line.
    private val searchKey = SearchScreen.keyFor(dir, kind)
    private val searchNow get() = if (carryRow.visibility == View.VISIBLE) carrySearch else searchButton
    override fun spotOf(key: String): RectF? =
        if (key == searchKey) searchNow.let { if (it.isShown) Ui.rectIn(it, this) else null } else list.spotOf(key)
    override fun drawSpot(key: String, c: Canvas): Boolean =
        if (key == searchKey) { searchNow.draw(c); true } else list.drawRowOf(key, c)
    override fun lift(key: String?) {
        for (b in listOf(searchButton, carrySearch)) b.alpha = if (key == searchKey) 0f else 1f
        list.lifted = key
    }

    /** Search in this folder and the folders in it (or among this kind; from Recent, the whole phone). */
    private fun openSearch() { host.push(SearchScreen(host, dir, kind, Ui.rectIn(searchNow, this))) }

    // ---- The menu ----

    private fun openMenu(): MenuPop? {
        if (menu != null) return null
        val pinned = dir.path in prefs.pinned
        val tiles = listOfNotNull(
            if (gridHere) MenuPop.Row("Lines", Glyphs.G.ROWS, Retro.TEAL) { setGrid(false) }
            else MenuPop.Row("Grid", Glyphs.G.GRID, Retro.TEAL) { setGrid(true) },
            if (everywhere) null
            else MenuPop.Row(if (prefs.showHidden) "Hide hidden" else "Show hidden", if (prefs.showHidden) Glyphs.G.HIDDEN else Glyphs.G.EYE, Retro.AVOCADO) { setHidden(!prefs.showHidden) },
            if (everywhere) null
            else MenuPop.Row(if (pinned) "Unpin" else "Pin", if (pinned) Glyphs.G.PIN_FILLED else Glyphs.G.PIN, Retro.MUSTARD) { pin(dir, !pinned) },
            MenuPop.Row("Settings", Glyphs.G.GEAR, Retro.ORANGE) { host.push(SettingsScreen(host)) },
        )
        val rows = (if (items.isEmpty()) emptyList() else listOf(MenuPop.Row("Pick", Glyphs.G.CHECK) { startPickNone() })) + (if (recent) emptyList() else Order.NAMES).mapIndexed { i, n ->
            // The sort in use says which way it runs; tapping it again turns it round.
            val on = i == Order.base(sort)
            if (on) MenuPop.Row(Order.label(sort), Glyphs.G.SORT, on = true, gap = i == 0 && items.isNotEmpty(),
                detail = "tap: " + Order.label(sort xor Order.FLIP)) { setSort(sort xor Order.FLIP) }
            else MenuPop.Row(n, Glyphs.G.SORT, gap = i == 0 && items.isNotEmpty()) { setSort(i) }
        } + (if (!recent && prefs.hasOwnSort(sortKey)) listOf(MenuPop.Row("Use for every folder", Glyphs.G.LAYERS, detail = Order.label(sort).lowercase()) { sortAll() }) else emptyList())
        return showMenu(MenuPop(context, menuButton, rows, { host.note(it) }, { closed() }, tiles))
    }

    private fun showMenu(m: MenuPop): MenuPop {
        menu = m
        Motion.blurBehind(page, true)
        m.open(this)
        return m
    }

    private fun closed() {
        menu = null
        Motion.blurBehind(page, false)
    }

    private fun setGrid(on: Boolean) {
        // Folders remember it for every folder; all the photos (or videos) only while they're open.
        if (kind != Kind.PHOTO && kind != Kind.VIDEO) prefs.grid = on
        gridHere = on
        list.set(items, on, cascade = true)
    }

    /** Pinched to the grid or to lines: the list is already drawn that way, so it changes without moving. */
    private fun pinched(on: Boolean) {
        if (kind != Kind.PHOTO && kind != Kind.VIDEO) prefs.grid = on
        gridHere = on
        list.set(items, on, cascade = false)
    }

    private fun setSort(by: Int) {
        if (by == sort) return
        prefs.setSort(sortKey, by)
        // Said the first time, since it used to be every folder's.
        if (prefs.hasOwnSort(sortKey) && !prefs.saidSort) { prefs.saidSort = true; host.undo.show("Just ${if (kind != null) "here" else "this folder"}, in this order", "Every folder", forMs = 7000L) { sortAll() } }
        sorted(by)
    }

    /** This folder's order for every folder, those with one of their own too. */
    private fun sortAll() {
        val back = prefs.sortAll(sort)
        host.undo.show("Every folder: ${Order.label(prefs.sort).lowercase()}") { back(); sorted(sort) }
    }

    private fun sorted(by: Int) {
        // The rows glide to their new places, so you can see what went where.
        items = Order.sort(items, by)
        list.set(items, gridHere, cascade = false)
    }

    private fun setHidden(on: Boolean) {
        prefs.showHidden = on
        host.note(if (on) "Showing hidden files" else "Hidden files tucked away")
        load(cascade = true)
    }

    private fun pin(f: File, on: Boolean) = Pins.set(host, f, on)

    // ---- Back, held: the folders above, to jump up to one ----

    private fun openTrail(): MenuPop? {
        if (menu != null) return null
        val up = if (everywhere) emptyList() else Folders.trail(dir).dropLast(1).asReversed()
        if (up.isEmpty()) { host.pop(); return null }
        val rows = up.map { f ->
            MenuPop.Row(Folders.nameOf(f), when { f.path == Folders.root.path -> Glyphs.G.PHONE; Folders.driveAt(f)?.usb == true -> Glyphs.G.USB; Folders.driveAt(f) != null -> Glyphs.G.SD; else -> Glyphs.G.FOLDER }, Retro.MUSTARD) { jumpTo(f) }
        } + MenuPop.Row("Home", Glyphs.G.CRATE, Retro.ORANGE, gap = true) { host.popTo { it is HomeScreen } }
        return showMenu(MenuPop(context, backButton, rows, { host.note(it) }, { closed() }))
    }

    /** Back up to [f]: the screens over it go, or it opens if it wasn't open (this folder was opened from home). */
    private fun jumpTo(f: File) {
        // (A kind's page or Recent isn't the folder it looks from.)
        val there = { s: Screen -> s is FolderScreen && s.isFolder(f) }
        if (host.has(there)) host.popTo(there)
        else {
            host.popTo { it !is FolderScreen }
            host.push(FolderScreen(host, f))
        }
    }

    // ---- A new folder, and renaming ----

    private fun sheetOpen() = sheet?.let { it.parent != null && !it.closing } == true

    private fun newFolder() {
        if (sheetOpen()) return
        showSheet(NameSheet(host, "New folder", "", "Make it") { name ->
            val f = File(dir, name)
            when {
                f.exists() -> "There's already something called that here"
                !f.mkdir() -> "Android didn't let Crate make it here"
                else -> {
                    load(cascade = false)
                    host.undo.show("$name made") { if (f.isDirectory && (f.list()?.isEmpty() != false)) f.delete(); load(cascade = false) }
                    null
                }
            }
        })
    }

    /** Everything about it, in a sheet. */
    private fun details(it: Item) {
        if (sheetOpen()) return
        showSheet(DetailsSheet(host, it) { load(cascade = false) })
    }
    fun demoDetails(name: String) { items.firstOrNull { i -> i.name == name }?.let { details(it) } }

    private fun rename(it: Item) {
        if (sheetOpen()) return
        showSheet(NameSheet(host, "Rename", it.name, "Rename") { name -> Rename.one(host, it.file, name) { load(cascade = false) } })
    }

    /**
     * Many picked things given one name, numbered in the order they're shown: "Beach 0.jpg", "Beach 1.jpg"…
     * (a name ending in a number counts on from it). Each keeps its ending; Undo gives back every old name.
     */
    private fun renameMany(chosen: List<Item>) {
        if (sheetOpen()) return
        val files = chosen.map { it.file }
        fun said(names: List<String>) = if (names.size <= 3) names.joinToString(", ") else "${names[0]}, ${names[1]} … ${names.last()}"
        // Starts empty: a new name, not the first one's (which would only count on from its own number).
        showSheet(NameSheet(host, "Rename ${chosen.size}", "", "Rename all", preview = { t ->
            if (t.isEmpty()) "One name for all, numbered in the order they're shown: " + said(Moves.numbered("Beach", files))
            else said(Moves.numbered(t, files))
        }) { name ->
            val names = Moves.numbered(name, files)
            if (names.any { it.toByteArray().size > 255 }) return@NameSheet "That's too long for a name"
            endPick()
            Jobs.inBackground({ Moves.renameAll(files, names) }) { wrong ->
                if (wrong != null) { host.note(wrong); return@inBackground }
                val now = files.zip(names) { f, n -> File(f.parentFile, n) }
                files.zip(now) { a, b -> movedPin(a, b) }
                load(cascade = false)
                host.undo.show("Renamed ${chosen.size}: ${said(names)}") {
                    Jobs.inBackground({ Moves.renameAll(now, files.map { it.name }) }) { back ->
                        if (back != null) host.note(back) else now.zip(files) { a, b -> movedPin(a, b) }
                        load(cascade = false)
                    }
                }
            }
            null
        })
    }

    private fun movedPin(from: File, to: File) = Pins.moved(host, from, to)

    private fun showSheet(s: Sheet) {
        sheet = s
        addView(s, LayoutParams(Ui.MATCH, Ui.MATCH))
        s.open()
    }

    // ---- Picking many ----

    private fun buildPickRow() {
        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (66 * d).toInt()
        row.addView(RoundButton(context, Glyphs.G.CLOSE) { endPick() }.apply { contentDescription = "Done" })
        val words = Ui.vbox(context)
        words.addView(pickWords, Ui.lp())
        words.addView(pickSub, Ui.lp(top = (1 * d).toInt()))
        pickWords.isSingleLine = true
        row.addView(words, android.widget.LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (10 * d).toInt(); rightMargin = (2 * d).toInt() })
        fun gap() = android.widget.LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (5 * d).toInt() }
        row.addView(RoundButton(context, Glyphs.G.COPY) { place(pickedFiles(), move = false) }.apply { tint = Retro.TEAL; contentDescription = "Copy" }, gap())
        row.addView(RoundButton(context, Glyphs.G.CUT) { place(pickedFiles(), move = true) }.apply { tint = Retro.MUSTARD; contentDescription = "Move" }, gap())
        // Held, not tapped: a ring fills round it.
        row.addView(HoldRound(context, Glyphs.G.TRASH, Retro.BRICK, 700L, { host.note(Guard.hint(pickedFiles())) }) {
            val f = pickedFiles(); endPick(); throwAway(f)
        }.apply { contentDescription = "Delete" }, android.widget.LinearLayout.LayoutParams((52 * d).toInt(), (52 * d).toInt()).apply { leftMargin = (5 * d).toInt() })
        row.addView(moreButton, gap())
        Hold.attach(moreButton) { _, _ -> Buzz.buzz(moreButton, Buzz.Kind.LONG); pickMore() }
        pickRow.addView(row, Ui.lp())
        pickRow.visibility = View.GONE
        dockStack.addView(pickRow, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM))
    }

    /** More, for what's picked: Share and Zip, and for one thing its own (open, rename, details…); picking all. */
    private fun pickMore(): MenuPop? {
        if (menu != null || picks.isEmpty()) return null
        val chosen = items.filter { it.path in picks }
        val files = chosen.map { it.file }
        val one = chosen.singleOrNull()
        val tiles = ArrayList<MenuPop.Row>()
        if (one != null) {
            val f = one.file
            when {
                one.dir -> tiles.add(MenuPop.Row("Open", Glyphs.G.OPEN, Retro.MUSTARD) { val r = list.spotOf(one.path); endPick(); open(one, r ?: RectF()) })
                Zips.canOpen(one.name) -> tiles.add(MenuPop.Row("Unzip", Glyphs.G.ZIP, Retro.MUSTARD) { endPick(); Jobs.unzip(host, f) { load(cascade = false) } })
                else -> tiles.add(MenuPop.Row("Open with", Glyphs.G.OPEN, Retro.MUSTARD) { endPick(); Outside.openWith(host, f) })
            }
        }
        if (chosen.none { it.dir }) tiles.add(MenuPop.Row("Share", Glyphs.G.SHARE, Retro.AVOCADO) { Outside.share(host, files) })
        tiles.add(MenuPop.Row("Zip", Glyphs.G.ZIP, Retro.ORANGE) { endPick(); zipUp(files) })
        val rows = ArrayList<MenuPop.Row>()
        if (one != null) {
            val f = one.file
            rows.add(MenuPop.Row("Rename", Glyphs.G.RENAME) { endPick(); rename(one) })
            rows.add(MenuPop.Row("Details", Glyphs.G.FILE) { endPick(); details(one) })
            rows.add(Pins.row(host, f) { endPick() })
            when {
                one.dir -> {}
                everywhere -> f.parentFile?.let { p -> rows.add(MenuPop.Row("Show in ${Folders.nameOf(p)}", Glyphs.G.FOLDER) { val r = list.spotOf(one.path); endPick(); host.push(FolderScreen(host, p, r).apply { focus = f.path }) }) }
                else -> rows.add(MenuPop.Row("Duplicate", Glyphs.G.COPY) { endPick(); Jobs.transfer(host, listOf(f), dir, move = false) { load(cascade = false) } })
            }
        } else rows.add(MenuPop.Row("Rename all ${chosen.size}", Glyphs.G.RENAME, detail = "in order") { renameMany(chosen) })
        if (Drive.signedIn(context)) rows.add(MenuPop.Row("Copy to Drive", Glyphs.G.CLOUD, detail = Jobs.count(files)) { toDrive(files) })
        val all = picks.size == items.size
        rows.add(MenuPop.Row(if (all) "Pick none" else "Pick all ${items.size}", Glyphs.G.CHECK, gap = rows.isNotEmpty()) { pickAll() })
        return showMenu(MenuPop(context, moreButton, rows, { host.note(it) }, { closed() }, tiles))
    }

    /** A held finger near the top or the dock scrolls the list along; [moved] hears where it is as the list goes by. */
    private inner class Edge(private val moved: (Float, Float) -> Unit) {
        private var rx = 0f
        private var ry = 0f
        private var speed = 0f
        private var running = false
        private val loc = IntArray(2)
        private val step = object : Runnable {
            override fun run() {
                if (speed == 0f || !isAttachedToWindow) { running = false; return }
                page.scroll.scrollBy(0, speed.toInt())
                list.scrolled()
                moved(rx, ry)
                postOnAnimation(this)
            }
        }

        fun at(rawX: Float, rawY: Float) {
            rx = rawX; ry = rawY
            page.scroll.getLocationOnScreen(loc)
            val top = loc[1].toFloat()
            page.dock.getLocationOnScreen(loc)
            val bottom = loc[1].toFloat()
            val edge = 96 * d
            speed = when {
                rawY < top + edge -> -18 * d * ((top + edge - rawY) / edge).coerceIn(0f, 1.4f)
                // Over the dock itself it holds still: something there may be what the finger's after.
                rawY > bottom + 26 * d -> 0f
                rawY > bottom - edge -> 18 * d * ((rawY - (bottom - edge)) / edge).coerceIn(0f, 1.4f)
                else -> 0f
            }
            if (speed != 0f && !running) { running = true; postOnAnimation(step) }
        }
        fun stop() { speed = 0f }
    }

    /**
     * A finger held on a row and sliding: every row between where it was held and where it is now is
     * picked (or let go, if the held one was let go). Near the top or the dock, the list scrolls along.
     */
    private inner class Sweep(private val from: Int, private val adding: Boolean) : Held {
        private val base = HashSet(picks)
        private var last = from
        private val edge = Edge { x, y -> at(x, y) }

        override fun track(rawX: Float, rawY: Float, up: Boolean) {
            if (up) { edge.stop(); if (picks.isEmpty()) endPick(); return }
            at(rawX, rawY)
            edge.at(rawX, rawY)
        }

        override fun cancel() { edge.stop() }

        private fun at(rawX: Float, rawY: Float) {
            val i = list.indexAtRaw(rawX, rawY)
            if (i < 0 || i == last || from < 0) return
            last = i
            val now = HashSet(base)
            for (j in minOf(from, i)..maxOf(from, i)) {
                val p = list.itemAt(j)?.path ?: continue
                if (adding) now.add(p) else now.remove(p)
            }
            if (now == picks) return
            picks.clear()
            // Kept in the list's order.
            for (x in items) if (x.path in now) picks.add(x.path)
            Buzz.buzz(list, Buzz.Kind.TICK)
            picked()
        }
    }

    /**
     * What's picked, lifted under the finger as a small stack: a folder it's held over lights in teal, and so does
     * the dock's way up to the folder above. Let go there and they move in (Undo puts them back); let go anywhere
     * else and they settle back, still picked.
     */
    private inner class Drag(first: Item) : Held {
        private val files = pickedFiles()
        private val stack = DragStack(context, first, files.size)
        private val edge = Edge { x, y -> over(x, y) }
        private val loc = IntArray(2)
        private var onto: File? = null
        private var over = false

        init {
            dragging = this
            val r = list.spotOf(first.path)
            this@FolderScreen.addView(stack, LayoutParams(Ui.WRAP, Ui.WRAP))
            if (r != null) { stack.translationX = r.left; stack.translationY = r.top }
            dock()
        }

        override fun track(rawX: Float, rawY: Float, up: Boolean) {
            if (over) return
            this@FolderScreen.getLocationOnScreen(loc)
            // Above the thumb, where it can be seen.
            stack.to(rawX - loc[0], rawY - loc[1])
            over(rawX, rawY)
            if (!up) { edge.at(rawX, rawY); return }
            val into = onto
            end(into != null)
            if (into != null) {
                Buzz.buzz(list, Buzz.Kind.CONFIRM)
                endPick()
                Jobs.send(host, files, into, move = true) { load(cascade = false) }
            }
        }

        override fun cancel() { if (!over) end(false) }

        private fun end(took: Boolean) {
            over = true
            edge.stop()
            stack.leave(took) { Ui.detach(stack) }
            list.dropOn = null
            lightUp(false)
            dragging = null
            dock()
        }

        private fun over(rawX: Float, rawY: Float) {
            var f: File? = null
            var row: String? = null
            dropUp.getLocationOnScreen(loc)
            val up = dropUp.isShown && upFrom != null && rawY > loc[1] - 12 * d && rawY < loc[1] + dropUp.height + 24 * d
            page.dock.getLocationOnScreen(loc)
            if (up) f = upFrom
            else if (rawY < loc[1] + 26 * d) list.itemAt(list.indexAtRaw(rawX, rawY))?.let { if (it.dir && it.path !in picks) { f = it.file; row = it.path } }
            if (f?.path == onto?.path) return
            onto = f
            list.dropOn = row
            lightUp(up)
            stack.ready(f != null)
            if (f != null) Buzz.buzz(list, Buzz.Kind.RISE)
        }
    }

    /** The folder above, if this isn't the top of the phone or a drive. */
    private val upFrom: File? get() = Folders.trail(dir).let { if (it.size > 1) it[it.size - 2] else null }

    private fun lightUp(on: Boolean) {
        (dropUp.background as? Lens)?.accent = if (on) Retro.TEAL else null
        dropUp.invalidate()
    }

    private fun buildDropRow() {
        dropRow.minimumHeight = (66 * d).toInt()
        dropRow.addView(dropUp, FrameLayout.LayoutParams(Ui.MATCH, (56 * d).toInt(), Gravity.CENTER_VERTICAL))
        dropRow.visibility = View.GONE
        dockStack.addView(dropRow, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM))
    }

    private fun pickedFiles(): List<File> = items.filter { it.path in picks }.map { it.file }

    private fun startPick(first: Item) {
        picking = true
        picks.clear()
        picks.add(first.path)
        Buzz.buzz(list, Buzz.Kind.CONFIRM)
        picked()
    }

    /** Picking with nothing picked yet: tap rows, or hold one and slide. */
    private fun startPickNone() {
        picking = true
        picks.clear()
        picked()
    }

    private fun toggle(it: Item, quiet: Boolean = false) {
        if (!picks.remove(it.path)) picks.add(it.path)
        if (!quiet) Buzz.buzz(list, Buzz.Kind.TICK)
        // Held off: a finger still sliding may pick more (it ends once the finger lifts).
        if (picks.isEmpty() && !quiet) endPick() else picked()
    }

    private fun pickAll() {
        if (picks.size == items.size) picks.clear() else { picks.clear(); items.forEach { picks.add(it.path) } }
        if (picks.isEmpty()) endPick() else picked()
    }

    private fun endPick() {
        picking = false
        picks.clear()
        picked()
    }

    private fun picked() {
        list.picked = picks.toSet()
        val chosen = items.filter { it.path in picks }
        val bytes = chosen.filter { !it.dir }.sumOf { it.size }
        val folders = chosen.count { it.dir }
        // Picking over, the row fades out still saying what it said.
        if (!picking) { dock(); return }
        // "3 picked", and under it how big, how many folders, and a word if one is Android's own.
        pickWords.text = if (picks.isEmpty()) "Pick some" else "${picks.size} picked"
        // Under it, short: a word if one of Android's own folders is picked, else how big.
        val own = if (folders > 0) Guard.note(chosen.filter { it.dir }.map { it.file }) else null
        pickSub.text = when {
            picks.isEmpty() -> "Tap rows"
            own != null -> own
            bytes > 0 -> Sizes.words(bytes)
            else -> if (folders == 1) "1 folder" else "$folders folders"
        }
        dock()
    }

    /** Zipped beside them (in a kind's list or Recent, beside the first: there's no one folder). */
    private fun zipUp(files: List<File>) {
        if (files.isEmpty()) return
        val into = if (!everywhere) dir else files[0].parentFile ?: return
        Jobs.zip(host, files, into) { load(cascade = false) }
    }

    private fun throwAway(all: List<File>) {
        // The Android folder stays (apps' own files); the rest go to the trash, with Undo.
        val files = all.filterNot { Guard.kept(it) }
        if (files.size < all.size) host.note("The Android folder stays: apps keep their files in it")
        if (files.isEmpty()) return
        Jobs.trash(host, files) { load(cascade = false) }
    }

    // ---- Carrying: copy or move, then put them where they belong ----

    private fun buildCarryRow() {
        carryRow.gravity = Gravity.CENTER_VERTICAL
        carryRow.minimumHeight = (66 * d).toInt()
        fun gap(l: Float) = android.widget.LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (l * d).toInt() }
        carryRow.addView(carryBack)
        carryRow.addView(RoundButton(context, Glyphs.G.PLUS) { newFolder() }.apply { size = 48 }, gap(6f))
        carryRow.addView(carryButton, android.widget.LinearLayout.LayoutParams(0, (54 * d).toInt(), 1f).apply { leftMargin = (8 * d).toInt(); rightMargin = (2 * d).toInt() })
        carryRow.addView(carrySearch, gap(6f))
        carryRow.addView(RoundButton(context, Glyphs.G.CLOSE) { putDown(host) { dock() } }.apply { size = 48; contentDescription = "Stop carrying" }, gap(6f))
        Hold.attach(carryBack) { _, _ -> Buzz.buzz(carryBack, Buzz.Kind.LONG); openTrail() }
        carryRow.visibility = View.GONE
        dockStack.addView(carryRow, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM))
    }

    /** Move or Copy: the sheet that asks where, over this folder; from it, they can be carried by hand instead. */
    private fun place(files: List<File>, move: Boolean) =
        PlaceSheet.ask(host, files, move, carry = { carry(files, move) }, chosen = { endPick() }) { load(cascade = false) }

    private fun carry(files: List<File>, move: Boolean) {
        if (files.isEmpty()) return
        Carry.start(files, move)
        endPick()
        host.undo.note(if (move) "Go to where they belong, then Move here" else "Go to where the copies go, then Copy here", 3200L)
    }

    /** Copy to Drive: carried into Drive, which opens to choose where ("Copy 3 here"). Nothing goes up until then. */
    private fun toDrive(files: List<File>) {
        if (files.isEmpty()) return
        Carry.start(files, move = false)
        endPick()
        host.push(DriveScreen(host, from = null))
        // Said once Drive is up, so the pill sits above its dock.
        host.undo.postDelayed({ host.undo.note("Open the Drive folder they go in, then Copy here", 3200L) }, 420L)
    }

    private fun putHere() {
        if (!Carry.on) return
        Jobs.send(host, Carry.files, dir, Carry.move, begun = { Carry.stop(); dock() }) { load(cascade = false) }
    }

    /** Which dock shows: picking, carrying (not over a kind or Recent: there's no one place to put them), or the usual one. */
    private fun dock(animate: Boolean = true) {
        val carrying = Carry.on && !everywhere && !picking
        if (carrying) carryButton.text = Carry.words()
        val drag = dragging != null
        if (drag) {
            dropUp.text = upFrom?.let { "Up to ${Folders.nameOf(it)}" } ?: "Let go on a folder"
            dropUp.glyph = if (upFrom != null) Glyphs.G.UP else null
        }
        // One row fades through to the next: the old one goes quickly, the new one rises in a beat later,
        // so the two are never both half there (the gold + muddled over Copy).
        val show: (View, Boolean) -> Unit = if (animate) { v, on -> if (on) Motion.show(v, true, lift = 8f, after = 90L, grow = 0.04f) else Motion.show(v, false, quick = true) }
            else { v, on -> Motion.put(v, on) }
        show(dropRow, drag)
        show(pickRow, picking && !drag)
        show(carryRow, carrying)
        show(normalRow, !picking && !carrying)
    }

    override fun onBack(): Boolean {
        if (picking) { endPick(); return true }
        menu?.let { if (!it.closing) { it.close(); return true } }
        sheet?.let { s -> sheet = null; if (!s.closing) { s.close(); return true } }
        return false
    }

    override fun onLeaving() { Thumbs.drop(list) }
    override fun busyWithBack() = picking

    // For screenshots (debug builds only).
    fun demoPick(vararg names: String) {
        for ((i, n) in names.withIndex()) items.firstOrNull { it.name == n }?.let { if (i == 0) startPick(it) else toggle(it) }
    }
    fun demoPut() = putHere()
    /** Files picked and held over a folder, still dragging; or the sheet that asks where. */
    fun demoDrag(over: String, vararg names: String) {
        demoPick(*names)
        postDelayed({
            val first = items.firstOrNull { it.name == names[0] } ?: return@postDelayed
            val drag = Drag(first)
            val at = IntArray(2); getLocationOnScreen(at)
            val r = list.spotOf(File(dir, over).path) ?: return@postDelayed
            drag.track(at[0] + r.centerX(), at[1] + r.centerY(), false)
        }, 500)
    }
    fun demoPlace(move: Boolean, into: File?, vararg names: String) {
        demoPick(*names)
        postDelayed({
            place(pickedFiles(), move)
            if (into != null) postDelayed({ for (i in 0 until childCount) (getChildAt(i) as? PlaceSheet)?.demoInto(into) }, 900)
        }, 400)
    }
    fun demoPickMore(name: String) { items.firstOrNull { it.name == name }?.let { startPick(it); postDelayed({ pickMore() }, 400) } }
    fun demoMenu() { openMenu() }
    fun demoPinch(to: Float, overMs: Long, letGo: Boolean) = list.demoPinch(to, overMs, letGo)
    /** Smallest first, with the menu open on it; the sort is put back after the picture. */
    fun demoSortFlip() { setSort(Order.BIGGEST or Order.FLIP); postDelayed({ openMenu() }, 500);  }
    fun demoRenameMany(n: Int) {
        val c = items.filter { !it.dir }.take(n)
        if (c.isEmpty()) return
        startPick(c[0]); c.drop(1).forEach { toggle(it) }
        postDelayed({ renameMany(c) }, 400)
    }
    fun demoTrail() { openTrail() }
    fun demoNewFolder() { newFolder() }
    fun demoOpen(name: String) {
        val it = items.firstOrNull { i -> i.name == name } ?: return
        val r = list.spotOf(it.path)
        if (r != null) open(it, r) else if (!it.dir) Preview.open(host, it, null, items)
    }
    fun demoTap(name: String) {
        val it = items.firstOrNull { i -> i.name == name } ?: return
        val r = list.spotOf(it.path)
        if (r != null) open(it, r) else if (!it.dir) Preview.open(host, it, null, items)
    }
    fun demoToDrive(vararg names: String) { toDrive(items.filter { it.name in names }.map { it.file }) }
    fun demoUnzip(name: String) { Jobs.unzip(host, File(dir, name)) { load(cascade = false) } }
    fun demoSearch(q: String) {
        openSearch()
        (host.top() as? SearchScreen)?.let { s -> s.postDelayed({ s.demoSearch(q) }, 700) }
    }
    fun demoHold(name: String) {
        val it = items.firstOrNull { i -> i.name == name } ?: return
        startPick(it)
    }

    /** For screenshots: scrolled to the middle with the scroll bar held, as a thumb dragging it. */
    fun demoScrollBar() {
        val sv = page.scroll
        sv.scrollTo(0, ((sv.getChildAt(0).height - sv.height) * 0.45f).toInt().coerceAtLeast(0))
        sv.demoBar()
    }
}

/** Stops carrying: the files stay where they were (and Undo picks them up again). */
fun putDown(host: MainActivity, after: () -> Unit) {
    val files = Carry.files
    val move = Carry.move
    Carry.stop()
    after()
    host.undo.show("Left where they were", "Carry on") { Carry.start(files, move); host.top()?.onShown() }
}

/**
 * What's being dragged: the first file's picture (or its kind's drawing) on glass, one or two cards peeking out
 * behind it when there are more, and how many. It follows just above the thumb, and grows a little over a folder.
 */
@SuppressLint("ViewConstructor")
class DragStack(ctx: android.content.Context, private val item: Item, private val count: Int) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val num = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Fonts.bodyMedium; textSize = 13f * d; textAlign = android.graphics.Paint.Align.CENTER; color = Retro.BG; fontFeatureSettings = "tnum"
    }
    private val r = RectF()
    private val src = android.graphics.Rect()
    private val clip = android.graphics.Path()
    private val s = 72 * d
    // Where it is is a spring from the row to the thumb, then the thumb's own.
    private val near = Motion.follow(0f)
    private var x0 = 0f
    private var y0 = 0f
    private var tx = 0f
    private var ty = 0f
    private var run: Motion.Runner? = null
    private var started = false

    init { elevation = 14 * d }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((s + 24 * d).toInt(), (s + 24 * d).toInt())

    fun to(x: Float, y: Float) {
        tx = x - width.let { if (it > 0) it else (s + 24 * d).toInt() } / 2f
        ty = y - s - 34 * d
        if (!started) {
            started = true
            x0 = translationX; y0 = translationY
            near.to(1f)
            run = Motion.run(this, near, { place() })
        } else place()
    }

    private fun place() {
        val k = near.value
        translationX = x0 + (tx - x0) * k
        translationY = y0 + (ty - y0) * k
    }

    fun ready(on: Boolean) = Motion.squeeze(this, if (on) 0.86f else 1f)

    /** Into the folder it was let go on ([took]), or fading back. */
    fun leave(took: Boolean, done: () -> Unit) {
        run?.cancel()
        val sp = Motion.leave(0f)
        sp.to(1f)
        val sx = scaleX
        Motion.run(this, sp, { k ->
            alpha = 1f - k
            val z = sx * (1f - k * (if (took) 0.6f else 0.15f))
            scaleX = z; scaleY = z
            if (took) translationY = ty + (s * 0.7f) * k
        }, done)
    }

    /** A thin light edge, so the cards read as a stack. */
    private fun rim(c: Canvas) {
        p.style = android.graphics.Paint.Style.STROKE
        p.strokeWidth = 1.2f * d
        p.color = Retro.withAlpha(Retro.INK, 0.28f)
        c.drawRoundRect(r, 18 * d, 18 * d, p)
        p.style = android.graphics.Paint.Style.FILL
    }

    override fun onDraw(c: Canvas) {
        val left = 12 * d
        for (i in minOf(count - 1, 2) downTo 1) {
            c.save()
            c.rotate((if (i == 1) 7f else -6f), left + s / 2, left + s / 2)
            r.set(left, left, left + s, left + s)
            p.color = Retro.SHEET
            c.drawRoundRect(r, 18 * d, 18 * d, p)
            p.color = Retro.withAlpha(Retro.INK, 0.12f)
            c.drawRoundRect(r, 18 * d, 18 * d, p)
            rim(c)
            c.restore()
        }
        r.set(left, left, left + s, left + s)
        p.color = Retro.SHEET
        c.drawRoundRect(r, 18 * d, 18 * d, p)
        val b = if (Thumbs.can(item)) Thumbs.any(item) ?: Thumbs.get(item, s.toInt()) { if (it != null) invalidate() } else null
        if (b != null) {
            clip.reset(); clip.addRoundRect(r, 18 * d, 18 * d, android.graphics.Path.Direction.CW)
            c.save(); c.clipPath(clip)
            src.set(0, 0, b.width, b.height)
            p.color = -0x1
            c.drawBitmap(b, src, r, p)
            c.restore()
        } else {
            p.color = Retro.withAlpha(item.kind.color, 0.18f)
            c.drawRoundRect(r, 18 * d, 18 * d, p)
            p.color = item.kind.color
            p.strokeWidth = 2f * d
            Glyphs.draw(c, item.kind.glyph, r.centerX(), r.centerY(), s * 0.46f, p)
            p.style = android.graphics.Paint.Style.FILL
        }
        rim(c)
        if (count > 1) {
            p.color = Retro.MUSTARD
            val rad = maxOf(13 * d, num.measureText(count.toString()) / 2 + 7 * d)
            c.drawCircle(r.right - 2 * d, r.top + 2 * d, rad.coerceAtMost(17 * d), p)
            c.drawText(count.toString(), r.right - 2 * d, r.top + 2 * d + num.textSize * 0.36f, num)
        }
    }
}

/**
 * A name to type (a new folder's, or a new name for a file): the field, and the button that does it.
 * [done] says what's wrong (the sheet stays, the field shakes) or null when it's done (the sheet goes).
 */
@SuppressLint("ViewConstructor")
class NameSheet(private val host: MainActivity, heading: String, start: String, button: String,
                private val preview: ((String) -> String)? = null, private val done: (String) -> String?) : Sheet(host) {
    private val field = Ui.input(context, "Name")
    private val why = Ui.text(context, "", 13.5f, Fonts.body, Retro.BRICK)
    /** What the name will make, said quietly as it's typed (renaming many: "Beach 0.jpg, Beach 1.jpg … Beach 11.jpg"). */
    private val shows = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM)

    init {
        body.addView(Ui.text(context, heading, 22f, Fonts.display), Ui.lp(bottom = (14 * d).toInt()))
        field.setText(start)
        field.imeOptions = field.imeOptions or EditorInfo.IME_ACTION_DONE
        body.addView(Ui.pill(context, null, field), Ui.lp())
        if (preview != null) {
            shows.text = preview.invoke(start)
            body.addView(shows, Ui.lp(top = (10 * d).toInt()))
        }
        why.visibility = View.GONE
        body.addView(why, Ui.lp(top = (8 * d).toInt()))
        val go = Ui.button(context, button, filled = true, glyph = Glyphs.G.CHECK) { tryDone() }
        body.addView(go, Ui.lp(top = (16 * d).toInt()).apply { height = (52 * d).toInt() })
        field.setOnEditorActionListener { _, _, _ -> tryDone(); true }
        if (preview != null) field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                shows.text = preview.invoke(e.toString().trim())
                why.visibility = View.GONE
            }
        })
        post {
            field.requestFocus()
            // A file's name is picked up to its ending, so typing replaces the name and keeps ".pdf".
            val dot = start.lastIndexOf('.')
            if (dot > 0) field.setSelection(0, dot) else field.selectAll()
            host.showKeyboard(field)
        }
    }

    private fun tryDone() {
        val name = field.text.toString().trim()
        val wrong = Rename.check(name) ?: done(name)
        if (wrong == null) { host.hideKeyboard(); close(); return }
        why.text = wrong
        why.visibility = View.VISIBLE
        Buzz.buzz(field, Buzz.Kind.REJECT)
        Ui.shake(field)
    }
}
