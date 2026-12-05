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
 * grid, sort, hidden files, pin) and a new folder.
 */
@SuppressLint("ViewConstructor")
class FolderScreen(host: MainActivity, val dir: File, from: RectF? = null, val kind: Kind? = null) :
    GrowScreen(host, if (kind != null) HomeScreen.KIND + kind.name else dir.path, from), Opener {
    private val prefs = CrateApp.prefs(context)
    private val trail = Ui.text(context, "", 13f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.START }
    private val title = Ui.title(context, kind?.many ?: Folders.nameOf(dir), 34f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
    private val meta = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val list = FileList(context)
    private val empty = Ui.vbox(context)
    private val emptyMark = EmptyMark(context)
    private val emptyWords = Ui.text(context, "", 15f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER }
    private val backButton = RoundButton(context, Glyphs.G.BACK) { host.pop() }
    private val menuButton = RoundButton(context, Glyphs.G.MENU) { openMenu() }
    private val newButton = RoundButton(context, Glyphs.G.PLUS, filled = true) { newFolder() }.apply { size = 60 }
    private var menu: MenuPop? = null
    private var sheet: Sheet? = null
    private var items: List<Item> = emptyList()
    private var loaded = false
    /** Photos and videos (all of them, from home) open as a grid until you say otherwise here. */
    private var gridHere = if (kind == Kind.PHOTO || kind == Kind.VIDEO) true else prefs.grid

    init {
        val col = page.content
        col.setPadding((10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        val head = Ui.vbox(context)
        head.setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (14 * d).toInt())
        head.addView(trail, Ui.lp())
        head.addView(title, Ui.lp(top = (2 * d).toInt()))
        head.addView(meta, Ui.lp(top = (4 * d).toInt()))
        col.addView(head, Ui.lp())
        empty.gravity = Gravity.CENTER_HORIZONTAL
        empty.addView(emptyMark, Ui.lp())
        empty.addView(emptyWords, Ui.lp(top = (10 * d).toInt()))
        empty.visibility = View.GONE
        col.addView(empty, Ui.lp(top = (40 * d).toInt(), bottom = (40 * d).toInt()))
        col.addView(list, Ui.lp())
        val parents = Folders.trail(dir).dropLast(1)
        trail.text = if (kind != null) "Everywhere on the phone" else parents.joinToString("  ›  ") { Folders.nameOf(it) }
        trail.visibility = if (parents.isEmpty() && kind == null) View.GONE else View.VISIBLE

        val row = FrameLayout(context)
        row.minimumHeight = (66 * d).toInt()
        val left = Ui.hbox(context)
        left.addView(backButton)
        left.addView(menuButton, android.widget.LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (10 * d).toInt() })
        row.addView(left, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.START or Gravity.CENTER_VERTICAL))
        if (kind == null) row.addView(newButton, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        page.dock.addView(row, Ui.lp())
        Hold.attach(backButton) { _, _ -> Buzz.buzz(backButton, Buzz.Kind.LONG); openTrail() }
        Hold.attach(menuButton) { _, _ -> Buzz.buzz(menuButton, Buzz.Kind.LONG); openMenu() }

        list.frame = this
        list.showWhere = kind != null
        list.onOpen = { it, r -> open(it, r) }
        list.onHold = { it, r, _, _ -> Buzz.buzz(list, Buzz.Kind.LONG); holdMenu(it, r) }
        page.scroll.viewTreeObserver.addOnScrollChangedListener { list.scrolled() }
        load(cascade = true)
    }

    // ---- What's in it ----

    private fun load(cascade: Boolean) {
        val k = kind
        if (k != null) {
            // A kind: every one on the phone, from Android's index (as it was a moment ago at once, then fresh).
            Library.last?.let { if (!loaded) shown(Folders.Listing(Order.sort(it.shelf(k).items, prefs.sort), true, 0), cascade) }
            Library.refresh(context) { s -> if (isAttachedToWindow || !loaded) shown(Folders.Listing(Order.sort(s.shelf(k).items, prefs.sort), true, 0), cascade && !loaded) }
            return
        }
        Folders.list(dir, prefs.showHidden, prefs.sort) { l -> shown(l, cascade) }
    }

    private fun shown(l: Folders.Listing, cascade: Boolean) {
        run {
            if (!isAttachedToWindow && loaded) return
            loaded = true
            items = l.items
            list.set(l.items, gridHere, cascade = cascade && l.items.isNotEmpty())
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
                    !l.ok -> "Android keeps this folder to itself"
                    l.hidden > 0 -> "Only hidden files in here"
                    kind != null -> "None on the phone"
                    else -> "Nothing in here yet"
                }
                emptyMark.glyph = kind?.glyph ?: Glyphs.G.FOLDER
                emptyMark.breathe()
            }
        }
    }

    override fun shownAgain() = load(cascade = false)

    override fun landed() {
        // Back from Android's page for an app (installed it, say): the list catches up.
    }

    private fun open(it: Item, r: RectF) {
        if (it.dir) host.push(FolderScreen(host, it.file, r))
        else Outside.open(host, it.file)
    }

    // ---- Growing out of (and back into) a row ----

    override fun spotOf(key: String): RectF? = list.spotOf(key)
    override fun drawSpot(key: String, c: Canvas): Boolean = list.drawRowOf(key, c)
    override fun lift(key: String?) { list.lifted = key }

    // ---- The menu ----

    private fun openMenu(): MenuPop? {
        if (menu != null) return null
        val pinned = dir.path in prefs.pinned
        val tiles = listOfNotNull(
            if (gridHere) MenuPop.Row("Lines", Glyphs.G.ROWS, Retro.TEAL) { setGrid(false) }
            else MenuPop.Row("Grid", Glyphs.G.GRID, Retro.TEAL) { setGrid(true) },
            if (kind != null) null
            else MenuPop.Row(if (prefs.showHidden) "Hide hidden" else "Hidden", if (prefs.showHidden) Glyphs.G.HIDDEN else Glyphs.G.EYE, Retro.AVOCADO) { setHidden(!prefs.showHidden) },
            if (kind != null) null
            else MenuPop.Row(if (pinned) "Unpin" else "Pin", if (pinned) Glyphs.G.PIN_FILLED else Glyphs.G.PIN, Retro.MUSTARD) { pin(dir, !pinned) },
            MenuPop.Row("Settings", Glyphs.G.GEAR, Retro.ORANGE) { host.push(SettingsScreen(host)) },
        )
        val rows = Order.NAMES.mapIndexed { i, n ->
            MenuPop.Row(n, Glyphs.G.SORT, on = i == prefs.sort) { setSort(i) }
        }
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
        anchor?.let { Ui.detach(it); anchor = null }
    }

    private fun setGrid(on: Boolean) {
        // Folders remember it for every folder; all the photos (or videos) only while they're open.
        if (kind != Kind.PHOTO && kind != Kind.VIDEO) prefs.grid = on
        gridHere = on
        list.set(items, on, cascade = true)
    }

    private fun setSort(by: Int) {
        if (by == prefs.sort) return
        prefs.sort = by
        list.set(Order.sort(items, by), gridHere, cascade = true)
        items = Order.sort(items, by)
    }

    private fun setHidden(on: Boolean) {
        prefs.showHidden = on
        host.note(if (on) "Showing hidden files" else "Hidden files tucked away")
        load(cascade = true)
    }

    private fun pin(f: File, on: Boolean) {
        val now = prefs.pinned.filter { it != f.path }
        prefs.pinned = if (on) now + f.path else now
        host.undo.show(if (on) "${Folders.nameOf(f)} pinned to home" else "${Folders.nameOf(f)} unpinned") { pin(f, !on) }
    }

    // ---- Holding a file: its menu, beside it ----

    /** An invisible stand-in over the held row, for the menu to open beside. */
    private var anchor: View? = null

    private fun holdMenu(it: Item, r: RectF): Held? {
        if (menu != null) return null
        val a = View(context)
        addView(a, LayoutParams(r.width().toInt(), r.height().toInt()).apply { leftMargin = r.left.toInt(); topMargin = r.top.toInt() })
        anchor = a
        val f = it.file
        val pinned = f.path in prefs.pinned
        val tiles = ArrayList<MenuPop.Row>()
        if (it.dir) tiles.add(MenuPop.Row("Open", Glyphs.G.OPEN, Retro.MUSTARD) { open(it, r) })
        else tiles.add(MenuPop.Row("Open with", Glyphs.G.OPEN, Retro.MUSTARD) { Outside.openWith(host, f) })
        tiles.add(MenuPop.Row("Share", Glyphs.G.SHARE, Retro.TEAL) { Outside.share(host, listOf(f)) })
        if (it.dir) tiles.add(MenuPop.Row(if (pinned) "Unpin" else "Pin", if (pinned) Glyphs.G.PIN_FILLED else Glyphs.G.PIN, Retro.AVOCADO) { pin(f, !pinned) })
        val rows = listOf(MenuPop.Row("Rename", Glyphs.G.RENAME) { rename(it) })
        return showMenu(MenuPop(context, a, rows, { host.note(it) }, { closed() }, tiles, beside = true))
    }

    // ---- Back, held: the folders above, to jump up to one ----

    private fun openTrail(): MenuPop? {
        if (menu != null) return null
        val up = if (kind != null) emptyList() else Folders.trail(dir).dropLast(1).asReversed()
        if (up.isEmpty()) { host.pop(); return null }
        val rows = up.map { f ->
            MenuPop.Row(Folders.nameOf(f), if (f.path == Folders.root.path) Glyphs.G.PHONE else Glyphs.G.FOLDER, Retro.MUSTARD) { jumpTo(f) }
        } + MenuPop.Row("Home", Glyphs.G.CRATE, Retro.ORANGE, gap = true) { host.popTo { it is HomeScreen } }
        return showMenu(MenuPop(context, backButton, rows, { host.note(it) }, { closed() }))
    }

    /** Back up to [f]: the screens over it go, or it opens if it wasn't open (this folder was opened from home). */
    private fun jumpTo(f: File) {
        if (host.has { (it as? FolderScreen)?.dir?.path == f.path }) host.popTo { (it as? FolderScreen)?.dir?.path == f.path }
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

    private fun rename(it: Item) {
        if (sheetOpen()) return
        val was = it.file
        showSheet(NameSheet(host, "Rename", it.name, "Rename") { name ->
            val to = File(dir, name)
            when {
                name == it.name -> null
                to.exists() && !to.path.equals(was.path, ignoreCase = true) -> "There's already something called that here"
                !was.renameTo(to) -> "Android didn't let Crate rename it"
                else -> {
                    movedPin(was, to)
                    load(cascade = false)
                    host.undo.show("Renamed to $name") { if (to.renameTo(was)) movedPin(to, was); load(cascade = false) }
                    null
                }
            }
        })
    }

    /** A pinned folder that's renamed stays pinned. */
    private fun movedPin(from: File, to: File) {
        val p = prefs.pinned
        if (from.path in p) prefs.pinned = p.map { if (it == from.path) to.path else it }
    }

    private fun showSheet(s: Sheet) {
        sheet = s
        addView(s, LayoutParams(Ui.MATCH, Ui.MATCH))
        s.open()
    }

    override fun onBack(): Boolean {
        menu?.let { if (!it.closing) { it.close(); return true } }
        sheet?.let { s -> sheet = null; if (!s.closing) { s.close(); return true } }
        return false
    }

    override fun onLeaving() { Thumbs.drop() }

    // For screenshots (debug builds only).
    fun demoMenu() { openMenu() }
    fun demoTrail() { openTrail() }
    fun demoNewFolder() { newFolder() }
    fun demoOpen(name: String) {
        val it = items.firstOrNull { i -> i.name == name } ?: return
        list.spotOf(it.path)?.let { r -> open(it, r) }
    }
    fun demoHold(name: String) {
        val it = items.firstOrNull { i -> i.name == name } ?: return
        list.spotOf(it.path)?.let { r -> holdMenu(it, r) }
    }
}

/**
 * A name to type (a new folder's, or a new name for a file): the field, and the button that does it.
 * [done] says what's wrong (the sheet stays, the field shakes) or null when it's done (the sheet goes).
 */
@SuppressLint("ViewConstructor")
class NameSheet(private val host: MainActivity, heading: String, start: String, button: String,
                private val done: (String) -> String?) : Sheet(host) {
    private val field = Ui.input(context, "Name")
    private val why = Ui.text(context, "", 13.5f, Fonts.body, Retro.BRICK)

    init {
        body.addView(Ui.text(context, heading, 22f, Fonts.display), Ui.lp(bottom = (14 * d).toInt()))
        field.setText(start)
        field.imeOptions = field.imeOptions or EditorInfo.IME_ACTION_DONE
        body.addView(Ui.pill(context, null, field), Ui.lp())
        why.visibility = View.GONE
        body.addView(why, Ui.lp(top = (8 * d).toInt()))
        val go = Ui.button(context, button, filled = true, glyph = Glyphs.G.CHECK) { tryDone() }
        body.addView(go, Ui.lp(top = (16 * d).toInt()).apply { height = (52 * d).toInt() })
        field.setOnEditorActionListener { _, _, _ -> tryDone(); true }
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
        val wrong = when {
            name.isEmpty() -> "It needs a name"
            name == "." || name == ".." -> "That name is kept for Android"
            name.contains('/') || name.contains('\u0000') -> "A name can't have a / in it"
            name.toByteArray().size > 255 -> "That's too long for a name"
            else -> done(name)
        }
        if (wrong == null) { host.hideKeyboard(); close(); return }
        why.text = wrong
        why.visibility = View.VISIBLE
        Buzz.buzz(field, Buzz.Kind.REJECT)
        Ui.shake(field)
    }
}
