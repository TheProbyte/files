package com.theprobyte.files

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import java.io.File

/**
 * A folder in Google Drive (My Drive at the top, with Shared with me as its first folder), grown out of home's chip
 * or the row it was in, laid out as a phone folder is: lines or the grid, pinch between them. Tap a folder to go in;
 * tap a photo, video, PDF, text file or Google Doc to look at it (just that one is downloaded, into Crate's cache,
 * cleared when Drive is closed); hold for Save to phone, Rename and Drive's trash. The dock: back, a new folder,
 * and while files from the phone are carried (Copy to Drive), "Copy 3 here". Nothing goes up unless it's carried here.
 */
@SuppressLint("ViewConstructor")
class DriveScreen(host: MainActivity, private val id: String = "root", private val name: String = "Google Drive",
                  from: RectF?, private val trail: List<String> = emptyList()) : GrowScreen(host, keyOf(id), from), Opener {
    private val prefs = CrateApp.prefs(context)
    private val title = Ui.title(context, if (id == "root") "My Drive" else name, 30f)
    private val meta = Ui.text(context, "Asking Drive…", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val list = FileList(context)
    private val empty = Ui.vbox(context)
    private val emptyMark = EmptyMark(context).apply { glyph = Glyphs.G.CLOUD }
    private val emptyWords = Ui.text(context, "", 15f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER }
    private val waiting = Waiting(context, "Asking Drive…")
    private val backButton = RoundButton(context, Glyphs.G.BACK) { host.pop() }
    private val plusButton = RoundButton(context, Glyphs.G.PLUS) { newFolder() }
    private val carryButton = Ui.button(context, "", filled = true, glyph = Glyphs.G.UP) { copyHere() }
    private val stopButton = RoundButton(context, Glyphs.G.CLOSE) { Carry.stop(); dock() }
    private var files: Map<String, Drive.F> = emptyMap()
    private var items: List<Item> = emptyList()
    private var grid = prefs.grid
    private var menu: MenuPop? = null
    private var anchor: View? = null
    private var sheet: Sheet? = null
    // A file being looked at: where its copy is, and the row it grew out of.
    private var looking: Pair<String, String>? = null

    companion object {
        fun keyOf(id: String) = "drive:$id"
        fun pathOf(id: String) = "/drive/$id"
        /** Where files looked at from Drive are downloaded, in Crate's cache. */
        fun looked(ctx: android.content.Context) = File(ctx.cacheDir, "from-drive")
    }

    init {
        val col = page.content
        col.setPadding((10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        val head = Ui.vbox(context)
        head.setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (14 * d).toInt())
        val where = (listOf("Google Drive") + trail).joinToString("  ›  ")
        head.addView(Ui.text(context, where, 13f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.START }, Ui.lp())
        head.addView(title, Ui.lp(top = (2 * d).toInt()))
        head.addView(meta, Ui.lp(top = (4 * d).toInt()))
        col.addView(head, Ui.lp())
        empty.gravity = Gravity.CENTER_HORIZONTAL
        empty.addView(emptyMark, Ui.lp())
        empty.addView(emptyWords, Ui.lp(top = (10 * d).toInt()))
        empty.visibility = View.GONE
        col.addView(empty, Ui.lp(top = (40 * d).toInt(), bottom = (40 * d).toInt()))
        col.addView(waiting, Ui.lp())
        col.addView(list, Ui.lp())

        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (66 * d).toInt()
        row.addView(backButton)
        row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        row.addView(stopButton, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = (10 * d).toInt() })
        row.addView(carryButton, LinearLayout.LayoutParams(0, Ui.WRAP, 2.4f).apply { rightMargin = (10 * d).toInt() })
        row.addView(plusButton)
        page.dock.addView(row, Ui.lp())
        dock()

        list.frame = this
        list.subOf = { sub(it) }
        list.onOpen = { it, r -> open(it, r) }
        list.onHold = { it, r, _, _ -> holdMenu(it, r) }
        list.onPinch = { on -> grid = on; prefs.grid = on; list.set(items, on, cascade = false) }
        page.scroll.onScrolled { list.scrolled() }

        if (id == "root") Drive.read(context, { Drive.about(context) }) { a, _ ->
            if (a != null && a.limit > 0) Motion.retell(listOf(meta)) { meta.text = "${Sizes.words(a.used)} of ${Sizes.words(a.limit)} used · ${a.email}" }
        }
        load(cascade = true)
    }

    /** The dock: back and a new folder; carrying files from the phone, Copy here (and a cross to stop carrying). */
    private fun dock() {
        // Only copies go up: moving would take them off the phone, so a move being carried waits for a phone folder.
        val on = Carry.on && !Carry.move
        carryButton.visibility = if (on) View.VISIBLE else View.GONE
        stopButton.visibility = if (on) View.VISIBLE else View.GONE
        if (on) carryButton.text = "Copy ${Jobs.count(Carry.files)} here"
        plusButton.visibility = if (on || id == Drive.SHARED) View.GONE else View.VISIBLE
    }

    private fun load(cascade: Boolean) {
        Drive.read(context, { Drive.list(context, id) }) { got, why ->
            if (!isAttachedToWindow && got == null) return@read
            if (waiting.parent === page.content) Motion.fadeAway(page.content, waiting)
            if (got == null) {
                if (items.isEmpty()) {
                    emptyWords.text = why ?: "Drive didn't answer"
                    if (empty.visibility != View.VISIBLE) { empty.visibility = View.VISIBLE; emptyMark.breathe() }
                    if (id != "root") meta.text = "Couldn't look"
                } else host.note(why ?: "Drive didn't answer")
                return@read
            }
            val shown = (if (id == "root") listOf(Drive.F(Drive.SHARED, "Shared with me", Drive.FOLDER, 0, 0)) else emptyList()) + got
            files = shown.associateBy { pathOf(it.id) }
            items = shown.map { f ->
                Item(File(pathOf(f.id)), f.name, f.dir, f.size, f.modified,
                    when { f.dir -> Kind.FOLDER; f.google -> if (f.mime.endsWith("drawing")) Kind.PHOTO else Kind.DOC; else -> Kind.of(f.name) })
            }
            if (id != "root") {
                val n = got.size
                meta.text = when (n) { 0 -> "Empty"; 1 -> "1 thing"; else -> "$n things" } +
                    got.filter { !it.dir }.sumOf { it.size }.let { if (it > 0) " · ${Sizes.words(it)}" else "" }
            }
            val none = items.isEmpty()
            if (none) { emptyWords.text = if (id == Drive.SHARED) "Nothing's been shared with you" else "Nothing in here yet"; empty.visibility = View.VISIBLE; emptyMark.breathe() }
            else empty.visibility = View.GONE
            list.visibility = if (none) View.GONE else View.VISIBLE
            list.set(items, grid, cascade = cascade && !none)
        }
    }

    private fun sub(it: Item): String {
        val f = files[it.path] ?: return ""
        return when {
            f.id == Drive.SHARED -> "Others' files"
            f.dir -> if (grid) "" else Ago.say(f.modified)
            f.google -> when (f.mime.substringAfterLast('.')) {
                "document" -> "Google Doc"; "spreadsheet" -> "Google Sheet"; "presentation" -> "Google Slides"
                "drawing" -> "Google Drawing"; "form" -> "Google Form"; else -> "Google's own"
            } + if (grid) "" else " · ${Ago.say(f.modified)}"
            grid -> Sizes.words(f.size)
            else -> "${Sizes.words(f.size)} · ${Ago.say(f.modified)}"
        }
    }

    // ---- Opening ----

    private fun open(it: Item, r: RectF) {
        val f = files[it.path] ?: return
        when {
            f.dir -> host.push(DriveScreen(host, f.id, f.name, r, if (id == "root") listOf("My Drive") else trail + name))
            !f.gettable -> host.note("That one opens only in Google's own apps")
            Preview.can(Item(File(f.fileName), f.fileName, false, f.size, f.modified, Kind.of(f.fileName))) -> look(f, it, r)
            else -> holdMenu(it, r)
        }
    }

    /** Just this one, downloaded into the cache, then shown as any file is. */
    private fun look(f: Drive.F, it: Item, r: RectF) {
        // Its folder is named for where it is in Drive, so it says where it's from.
        val dest = File(looked(context), f.id + "/" + (if (id == "root") "My Drive" else name).replace('/', ' ') + "/" + f.fileName)
        if (dest.exists()) { show(dest, it, r); return }
        dest.parentFile?.mkdirs()
        val total = f.size
        if (total > 4_000_000L || f.google) host.undo.progress("Getting ${f.fileName}", 0f)
        var got = 0L
        Drive.read(context, {
            Drive.download(context, f, dest) { b -> got += b; if (total > 0) post { host.undo.progress("Getting ${f.fileName}", (got.toFloat() / total).coerceAtMost(0.99f)) }; true }
            true
        }) { ok, why ->
            host.undo.dismiss()
            if (ok == null) { host.note(why ?: "Couldn't get that one"); return@read }
            if (isAttachedToWindow) show(dest, it, r)
        }
    }

    private fun show(dest: File, it: Item, r: RectF) {
        val copy = Item.of(dest)
        looking = dest.path to it.path
        Preview.open(host, copy, r, listOf(copy))
    }

    // ---- Holding: its menu, beside it ----

    private fun holdMenu(it: Item, r: RectF): Held? {
        if (menu != null) return null
        val f = files[it.path] ?: return null
        if (f.id == Drive.SHARED) return null
        val a = View(context)
        addView(a, LayoutParams(r.width().toInt(), r.height().toInt()).apply { leftMargin = r.left.toInt(); topMargin = r.top.toInt() })
        anchor = a
        val tiles = ArrayList<MenuPop.Row>()
        if (f.dir) tiles.add(MenuPop.Row("Open", Glyphs.G.OPEN, Retro.MUSTARD) { open(it, r) })
        else if (f.gettable) tiles.add(MenuPop.Row("Save to phone", Glyphs.G.DOWNLOAD, Retro.TEAL) { save(f) })
        val rows = listOfNotNull(
            if (id == Drive.SHARED) null else MenuPop.Row("Rename", Glyphs.G.RENAME) { rename(f) },
            if (id == Drive.SHARED) null else MenuPop.Row("Move to Drive's trash", Glyphs.G.TRASH, Retro.BRICK, holdMs = 700L) { trash(f) },
        )
        if (tiles.isEmpty() && rows.isEmpty()) { Ui.detach(a); anchor = null; host.note("That one opens only in Google's own apps"); return null }
        val m = MenuPop(context, a, rows, { host.note(it) }, { closed() }, tiles, beside = true)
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

    /** Downloaded into the phone's Download folder, with Undo. */
    private fun save(f: Drive.F) {
        val into = File(Folders.root, android.os.Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
        val dest = File(into, Moves.freeName(into, f.fileName))
        val total = f.size
        host.undo.progress("Saving ${f.fileName}", 0f)
        var got = 0L
        Drive.read(context, {
            Drive.download(context, f, dest) { b -> got += b; if (total > 0) post { host.undo.progress("Saving ${f.fileName}", (got.toFloat() / total).coerceAtMost(0.99f)) }; true }
            true
        }) { ok, why ->
            if (ok == null) { host.undo.note(why ?: "Couldn't save it", 4000L); Buzz.buzz(this, Buzz.Kind.REJECT); return@read }
            Buzz.buzz(this, Buzz.Kind.CONFIRM)
            host.undo.show("${dest.name} saved to Download") { Jobs.trash(host, listOf(dest)) {} }
        }
    }

    private fun trash(f: Drive.F) {
        Drive.read(context, { Drive.trash(context, f.id, true); true }) { ok, why ->
            if (ok == null) { host.note(why ?: "Drive didn't take it"); return@read }
            load(cascade = false)
            host.undo.show("${f.name} is in Drive's trash") {
                Drive.read(context, { Drive.trash(context, f.id, false); true }) { _, w -> if (w != null) host.note(w); load(cascade = false) }
            }
        }
    }

    private fun sheetOpen() = sheet?.let { it.parent != null && !it.closing } == true
    private fun showSheet(s: Sheet) { sheet = s; addView(s, LayoutParams(Ui.MATCH, Ui.MATCH)); s.open() }

    private fun rename(f: Drive.F) {
        if (sheetOpen()) return
        showSheet(NameSheet(host, "Rename", f.name, "Rename") { n ->
            when {
                n == f.name -> null
                files.values.any { it.name == n && it.id != f.id } -> "There's already something called that here"
                else -> {
                    Drive.read(context, { Drive.rename(context, f.id, n); true }) { ok, why ->
                        if (ok == null) { host.note(why ?: "Drive didn't rename it"); return@read }
                        load(cascade = false)
                        host.undo.show("Renamed to $n") { Drive.read(context, { Drive.rename(context, f.id, f.name); true }) { _, _ -> load(cascade = false) } }
                    }
                    null
                }
            }
        })
    }

    private fun newFolder() {
        if (sheetOpen()) return
        showSheet(NameSheet(host, "New folder in Drive", "", "Make it") { n ->
            if (files.values.any { it.name == n }) "There's already something called that here" else {
                Drive.read(context, { Drive.makeFolder(context, id, n) }) { made, why ->
                    if (made == null) { host.note(why ?: "Drive didn't make it"); return@read }
                    load(cascade = false)
                    host.undo.show("$n made in Drive") { Drive.read(context, { Drive.trash(context, made, true); true }) { _, _ -> load(cascade = false) } }
                }
                null
            }
        })
    }

    // ---- Copying files from the phone up into here ----

    private fun copyHere() {
        if (!Carry.on || Carry.move) return
        val sending = Carry.files
        Carry.stop()
        dock()
        DriveJobs.upload(host, sending, id, if (id == "root") "My Drive" else name) { load(cascade = false) }
    }

    override fun shownAgain() { dock(); load(cascade = false) }

    // ---- Growing out of (and back into) a row ----

    // A folder in here opens keyed "drive:<id>"; its row is "/drive/<id>". A file looked at is keyed by its downloaded copy.
    private fun row(key: String) = looking?.takeIf { it.first == key }?.second
        ?: if (key.startsWith("drive:")) pathOf(key.removePrefix("drive:")) else key
    override fun spotOf(key: String): RectF? = list.spotOf(row(key))
    override fun drawSpot(key: String, c: Canvas): Boolean = list.drawRowOf(row(key), c)
    override fun lift(key: String?) { list.lifted = key?.let { row(it) } }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // Drive closing (its top folder): what was downloaded to look at goes.
        if (id == "root" && !host.has { it is DriveScreen }) { val f = looked(context); Thread { f.deleteRecursively() }.start() }
    }

    /** For screenshots. */
    fun demoTap(name: String) { items.firstOrNull { it.name == name }?.let { i -> list.spotOf(i.path)?.let { r -> open(i, r) } } }
    fun demoHold(name: String) { items.firstOrNull { it.name == name }?.let { i -> list.spotOf(i.path)?.let { r -> holdMenu(i, r) } } }
    fun whenLoaded(then: () -> Unit, tries: Int = 30) { if (items.isNotEmpty() || tries == 0) then() else postDelayed({ whenLoaded(then, tries - 1) }, 200) }
}

/** Copies from the phone up to Drive: one after another, with progress on the pill, and Undo (into Drive's trash). */
object DriveJobs {
    private val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun upload(a: MainActivity, files: List<File>, parent: String, where: String, after: () -> Unit) {
        val app = a.applicationContext
        val words = "Copying ${Jobs.count(files)} to Drive"
        a.undo.progress(words, 0f)
        pool.execute {
            val total = Drive.bytesOf(files).coerceAtLeast(1L)
            var sent = 0L
            var shownAt = 0L
            val made = ArrayList<String>()
            var wrong: String? = null
            for (f in files) {
                try {
                    made.add(Drive.upload(app, f, parent) { b ->
                        sent += b
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - shownAt > 120) { shownAt = now; val k = sent.toFloat() / total; main.post { a.undo.progress("$words · ${(k * 100).toInt().coerceIn(0, 99)}%", k) } }
                        true
                    })
                } catch (e: Drive.SignedOut) { wrong = "Drive signed you out. Sign in again in Settings"; break
                } catch (e: java.io.IOException) { wrong = "Can't reach Google: the phone may be offline"; break
                } catch (e: Exception) { wrong = "Drive didn't take ${f.name}"; break }
            }
            main.post {
                Buzz.buzz(a.window.decorView, if (wrong != null) Buzz.Kind.REJECT else Buzz.Kind.CONFIRM)
                val did = if (made.size == 1) files[0].name.let { if (it.length > 22) "1 thing" else it } else "${made.size}"
                when {
                    wrong != null && made.isEmpty() -> a.undo.note(wrong!!, 4000L)
                    else -> a.undo.show((if (wrong != null) "$wrong (${made.size} of ${files.size} copied)" else "$did copied to $where"), forMs = 6000L) {
                        // Undo: what went up goes into Drive's trash.
                        Drive.read(app, { for (id in made) Drive.trash(app, id, true); true }) { _, w -> if (w != null) a.note(w); after() }
                    }
                }
                after()
            }
        }
    }
}
