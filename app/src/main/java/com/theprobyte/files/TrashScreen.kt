package com.theprobyte.files

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import java.io.File

/**
 * The trash: what was thrown away in the last 30 days, newest first, each saying where it was and how long
 * it has left. Tap or hold one to put it back (or, held, delete it for good). The dock: back, and Empty
 * trash, held. Grows out of home's Trash tile.
 */
@SuppressLint("ViewConstructor")
class TrashScreen(host: MainActivity, from: RectF?) : GrowScreen(host, KEY, from) {
    private val title = Ui.title(context, "Trash", 34f)
    private val meta = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val list = FileList(context)
    private val empty = Ui.vbox(context)
    private val emptyMark = EmptyMark(context).apply { glyph = Glyphs.G.TRASH }
    private val waiting = Waiting(context, "Looking in the trash…")
    private val emptyButton = HoldPill(context, "Empty trash", Retro.BRICK, 1200L, { host.note(it) }) { emptyAll() }.apply { glyph = Glyphs.G.TRASH }
    private var entries: List<TrashCan.Entry> = emptyList()
    private val byPath = HashMap<String, TrashCan.Entry>()
    private var menu: MenuPop? = null
    private var anchor: View? = null
    private val scene = TrashSky(context, this)

    companion object { const val KEY = "trash" }

    init {
        // Things settling, behind everything; the specks hurry while Empty trash is held.
        addView(scene, 0, LayoutParams(Ui.MATCH, Ui.MATCH))
        page.dock.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> scene.foot = v.height.toFloat() }
        scene.pill = emptyButton
        emptyButton.onMove = { scene.nudge() }
        val col = page.content
        col.setPadding((10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        val head = Ui.vbox(context)
        head.setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (14 * d).toInt())
        head.addView(Ui.text(context, "Kept 30 days, then gone for good", 13f, Fonts.body, Retro.DIM), Ui.lp())
        head.addView(title, Ui.lp(top = (2 * d).toInt()))
        head.addView(meta, Ui.lp(top = (4 * d).toInt()))
        col.addView(head, Ui.lp())
        empty.gravity = Gravity.CENTER_HORIZONTAL
        empty.addView(emptyMark, Ui.lp())
        empty.addView(Ui.text(context, "Nothing in the trash", 15f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER }, Ui.lp(top = (10 * d).toInt()))
        empty.visibility = View.GONE
        col.addView(empty, Ui.lp(top = (40 * d).toInt(), bottom = (40 * d).toInt()))
        col.addView(waiting, Ui.lp())
        col.addView(list, Ui.lp())
        meta.text = "Looking…"

        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (66 * d).toInt()
        row.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        row.addView(emptyButton, android.widget.LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (12 * d).toInt() })
        page.dock.addView(row, Ui.lp())

        list.frame = this
        list.subOf = { it -> byPath[it.path]?.let { e -> "${Folders.nameOf(File(e.from).parentFile ?: File(e.from))} · ${left(e)}" } ?: "" }
        list.onOpen = { it, r -> byPath[it.path]?.let { e -> entryMenu(e, r) } }
        list.onHold = { it, r, _, _ -> Buzz.buzz(list, Buzz.Kind.LONG); byPath[it.path]?.let { e -> entryMenu(e, r) } }
        page.scroll.onScrolled { list.scrolled() }
        load(cascade = true)
    }

    private fun left(e: TrashCan.Entry): String = when (val n = e.daysLeft()) { 0 -> "goes today"; 1 -> "1 day left"; else -> "$n days left" }

    // Folders' whole sizes, once worked out (they take longest), so the list comes first and sizes after.
    private val sizes = HashMap<String, Long>()

    private fun load(cascade: Boolean) {
        // Read away from the main thread: what's in the trash at once, then each folder's whole size.
        Jobs.read({ Trash.list().let { got -> got to got.map { e ->
            val dir = e.file.isDirectory
            Item(e.file, e.name, dir, if (dir) sizes[e.file.path] ?: 0L else e.file.length(), e.at, if (dir) Kind.FOLDER else Kind.of(e.name))
        } } }) { (got, items) ->
            shown(got, items, cascade)
            val dirs = got.filter { it.file.isDirectory && it.file.path !in sizes }
            if (dirs.isNotEmpty()) Jobs.read({ dirs.associate { e -> e.file.path to e.file.walkTopDown().onFail { _, _ -> }.filter { it.isFile }.sumOf { it.length() } } }) { m ->
                sizes.putAll(m)
                if (isAttachedToWindow) shown(entries, entries.map { e ->
                    val dir = e.file.isDirectory
                    Item(e.file, e.name, dir, if (dir) sizes[e.file.path] ?: 0L else e.file.length(), e.at, if (dir) Kind.FOLDER else Kind.of(e.name))
                }, false)
            }
        }
    }

    private fun shown(got: List<TrashCan.Entry>, items: List<Item>, cascade: Boolean) {
        run {
            entries = got
            byPath.clear()
            for (e in got) byPath[e.file.path] = e
            list.set(items, grid = false, cascade = cascade && items.isNotEmpty())
            // (A thing's last day reads "1 day left": it's swept the next time Crate starts after that.)
            scene.set(items.size, got.any { it.daysLeft() <= 1 })
            val bytes = items.sumOf { it.size }
            meta.text = when (items.size) { 0 -> "Empty"; 1 -> "1 item"; else -> "${items.size} items" } + if (bytes > 0) " · ${Sizes.words(bytes)}" else ""
            val none = items.isEmpty()
            // Emptied (or found empty), the mark and its words fade up into place rather than popping in.
            if (!none) Motion.put(empty, false) else if (empty.visibility != View.VISIBLE) { if (isAttachedToWindow) Motion.show(empty, true) else Motion.put(empty, true) }
            list.visibility = if (none) View.GONE else View.VISIBLE
            emptyButton.isEnabled = !none
            emptyButton.alpha = if (none) 0.4f else 1f
            if (none) emptyMark.breathe()
            // The rows shaped like what's coming give way to what came.
            if (waiting.parent === page.content) Motion.fadeAway(page.content, waiting)
        }
    }

    override fun shownAgain() { scene.go(); load(cascade = false) }

    private fun entryMenu(e: TrashCan.Entry, r: RectF): Held? {
        if (menu != null) return null
        val a = View(context)
        addView(a, LayoutParams(r.width().toInt(), r.height().toInt()).apply { leftMargin = r.left.toInt(); topMargin = r.top.toInt() })
        anchor = a
        val tiles = listOf(MenuPop.Row("Put back", Glyphs.G.RESTORE, Retro.TEAL) { putBack(listOf(e)) })
        val rows = listOf(MenuPop.Row("Delete for good", Glyphs.G.TRASH, Retro.BRICK, holdMs = 900L) { forget(e) })
        lateinit var m: MenuPop
        m = MenuPop(context, a, rows, { host.note(it) }, {
            if (menu === m) { menu = null; Motion.blurBehind(page, false) }
            anchor?.let { Ui.detach(it); anchor = null }
        }, tiles, beside = true)
        menu = m
        Motion.blurBehind(page, true)
        m.open(this)
        return m
    }

    private fun putBack(es: List<TrashCan.Entry>) {
        Jobs.inBackground({ es.mapNotNull { Trash.putBack(it) } }) { back ->
            load(cascade = false)
            if (back.isEmpty()) { host.note("Couldn't put it back"); return@inBackground }
            Buzz.buzz(this, Buzz.Kind.CONFIRM)
            val where = back.map { it.parentFile?.let { p -> Folders.nameOf(p) } ?: "" }.distinct().singleOrNull()
            host.undo.show(if (back.size == 1) "Back in ${where ?: "its folder"}" else "${back.size} put back") {
                Jobs.inBackground({ Trash.put(back) }) { load(cascade = false) }
            }
        }
    }

    /** Gone for good: nothing to undo, so it's held first. */
    private fun forget(e: TrashCan.Entry) {
        Jobs.inBackground({ Trash.forget(e) }) { load(cascade = false); host.note("Deleted for good") }
    }

    private fun emptyAll() {
        val all = entries
        if (all.isEmpty()) return
        Jobs.inBackground({ all.forEach { Trash.forget(it) } }) {
            load(cascade = false)
            host.note(if (all.size == 1) "1 item deleted for good" else "${all.size} items deleted for good")
        }
    }

    override fun onBack(): Boolean {
        menu?.let { if (!it.closing) { it.close(); return true } }
        return false
    }

    // For screenshots (debug builds only).
    /** For screenshots: the trash as it looks while it's still being read. */
    fun demoWaiting() {
        list.visibility = View.GONE
        meta.text = "Looking…"
        page.content.addView(Waiting(context, "Looking in the trash…"), page.content.indexOfChild(list), Ui.lp())
    }

    fun demoMenu() { entries.firstOrNull()?.let { e -> list.spotOf(e.file.path)?.let { r -> entryMenu(e, r) } } }
}
