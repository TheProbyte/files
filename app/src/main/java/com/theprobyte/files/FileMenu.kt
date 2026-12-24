package com.theprobyte.files

import android.graphics.RectF
import android.view.View
import android.widget.FrameLayout

/**
 * The short menu for a file shown away from its folder (home's downloads, Room's biggest, search):
 * Open with (or Open, for a folder), Share, Show in its folder, Copy to and Move to (the sheet that asks where),
 * and Move to trash, held. It opens beside
 * the row the thumb is on, with the screen behind it softened.
 */
class FileMenu(private val host: MainActivity, private val over: FrameLayout, private val behind: View) {
    private var menu: MenuPop? = null
    private var anchor: View? = null

    /** [open] opens a folder in place; [trashed] hears once it's gone to the trash (no trash row without it). */
    fun open(it: Item, r: RectF, open: ((Item, RectF) -> Unit)?, trashed: (() -> Unit)?): Held? {
        if (menu != null) return null
        host.hideKeyboard()
        val a = View(over.context)
        over.addView(a, FrameLayout.LayoutParams(r.width().toInt(), r.height().toInt()).apply { leftMargin = r.left.toInt(); topMargin = r.top.toInt() })
        anchor = a
        val f = it.file
        val tiles = listOf(
            if (it.dir && open != null) MenuPop.Row("Open", Glyphs.G.OPEN, Retro.MUSTARD) { open(it, r) }
            else MenuPop.Row("Open with", Glyphs.G.OPEN, Retro.MUSTARD) { Outside.openWith(host, f) },
            MenuPop.Row("Share", Glyphs.G.SHARE, Retro.TEAL) { Outside.share(host, listOf(f)) },
        )
        val parent = f.parentFile
        val rows = listOfNotNull(
            parent?.let { p -> MenuPop.Row("Show in ${Folders.nameOf(p)}", Glyphs.G.FOLDER) { host.push(FolderScreen(host, p, r).apply { focus = f.path }) } },
            Pins.row(host, f),
            // Copied or moved from right here (Move only where the list can catch up with it being gone).
            MenuPop.Row("Copy to…", Glyphs.G.COPY) { PlaceSheet.ask(host, listOf(f), move = false) {} },
            trashed?.let { done -> MenuPop.Row("Move to…", Glyphs.G.CUT) { PlaceSheet.ask(host, listOf(f), move = true) { done() } } },
            trashed?.let { done -> MenuPop.Row("Move to trash", Glyphs.G.TRASH, Retro.BRICK, holdMs = 700L) { Jobs.trash(host, listOf(f)) { done() } } },
        )
        lateinit var m: MenuPop
        m = MenuPop(over.context, a, rows, { host.note(it) }, {
            if (menu === m) { menu = null; Motion.blurBehind(behind, false); anchor?.let { v -> Ui.detach(v); anchor = null } }
        }, tiles, beside = true)
        menu = m
        Motion.blurBehind(behind, true)
        m.open(over)
        return m
    }

    /** Back closes it first. */
    fun back(): Boolean {
        menu?.let { if (!it.closing) { it.close(); return true } }
        return false
    }
}
