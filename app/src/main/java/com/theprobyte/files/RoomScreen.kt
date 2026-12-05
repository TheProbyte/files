package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

/**
 * What takes room on the phone: a bar of it by kind (growing in as it opens), each kind's size and count
 * (tap one for all of them), and the biggest files, to make room quickly (hold one: Move to trash, held).
 * Grows out of home's ring, or the menu's Room tile.
 */
@SuppressLint("ViewConstructor")
class RoomScreen(host: MainActivity, from: RectF?) : GrowScreen(host, KEY, from), Opener {
    private val title = Ui.title(context, "Room", 34f)
    private val meta = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val bar = RoomBar(context)
    private val kinds = Ui.vbox(context)
    private val bigLabel = Ui.label(context, "Biggest files")
    private val list = FileList(context)
    private val kindRows = HashMap<Kind, View>()
    private var menu: MenuPop? = null
    private var anchor: View? = null
    private var grown = false

    companion object {
        const val KEY = "room"
        /** The kinds in the bar, in this order (the rest of the room is apps and Android's own). */
        val ORDER = listOf(Kind.PHOTO, Kind.VIDEO, Kind.AUDIO, Kind.DOC, Kind.APK, Kind.ARCHIVE, Kind.OTHER)
    }

    init {
        val col = page.content
        col.setPadding((10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        val head = Ui.vbox(context)
        head.setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (16 * d).toInt())
        head.addView(Ui.text(context, "What takes room on the phone", 13f, Fonts.body, Retro.DIM), Ui.lp())
        head.addView(title, Ui.lp(top = (2 * d).toInt()))
        head.addView(meta, Ui.lp(top = (4 * d).toInt()))
        col.addView(head, Ui.lp())
        col.addView(bar, Ui.lp(h = (16 * d).toInt()).apply { leftMargin = (10 * d).toInt(); rightMargin = (10 * d).toInt() })
        col.addView(kinds, Ui.lp(top = (14 * d).toInt()))
        bigLabel.setPadding((10 * d).toInt(), 0, 0, 0)
        col.addView(bigLabel, Ui.lp(top = (18 * d).toInt(), bottom = (6 * d).toInt()))
        col.addView(list, Ui.lp())

        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (66 * d).toInt()
        row.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        page.dock.addView(row, Ui.lp())

        list.frame = this
        list.showWhere = true
        list.onOpen = { it, r -> Preview.open(host, it, r, list.shown) }
        list.onHold = { it, r, _, _ -> Buzz.buzz(list, Buzz.Kind.LONG); holdMenu(it, r) }
        page.scroll.onScrolled { list.scrolled() }
        Library.last?.let { show(it, first = true) }
        Library.refresh(context) { s -> if (isAttachedToWindow || !grown) show(s, first = !grown) }
    }

    override fun shownAgain() { Library.refresh(context) { s -> if (isAttachedToWindow) show(s, first = false) } }

    private fun show(s: Library.Snapshot, first: Boolean) {
        val room = Room.now()
        meta.text = "${Sizes.words(room.used)} used · ${Sizes.words(room.free)} free of ${Sizes.words(room.total)}"
        val total = room.total.coerceAtLeast(1L).toFloat()
        val mine = ORDER.sumOf { s.shelf(it).bytes }
        val rest = (room.used - mine).coerceAtLeast(0L)
        bar.set(ORDER.map { RoomBar.Part(s.shelf(it).bytes / total, it.color) } +
            RoomBar.Part(rest / total, Retro.withAlpha(Retro.INK, 0.3f)), grow = first)
        grown = true

        kinds.removeAllViews()
        kindRows.clear()
        for (k in ORDER.sortedByDescending { s.shelf(it).bytes }) {
            val sh = s.shelf(k)
            if (sh.count == 0) continue
            val v = kindRow(k.color, k.many, "${sh.count}", Sizes.words(sh.bytes)) { v -> openKind(k, v) }
            kindRows[k] = v
            kinds.addView(v, Ui.lp())
        }
        kinds.addView(kindRow(Retro.withAlpha(Retro.INK, 0.3f), "Apps and Android", null, Sizes.words(rest), null), Ui.lp())

        // The biggest files anywhere on the phone, worked out away from the main thread.
        val all = s.shelves.values.flatMap { it.items }
        Thread {
            val big = all.sortedByDescending { it.size }.take(20)
            post {
                list.set(big, grid = false, cascade = first && big.isNotEmpty())
                bigLabel.visibility = if (big.isEmpty()) View.GONE else View.VISIBLE
            }
        }.start()
    }

    /** One kind: its colour, name, how many, and how big (tap: all of them). */
    private fun kindRow(color: Int, name: String, count: String?, size: String, onTap: ((View) -> Unit)?): View {
        val r = Ui.hbox(context)
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
        r.addView(Dot(context, color), LinearLayout.LayoutParams((10 * d).toInt(), (10 * d).toInt()).apply { rightMargin = (12 * d).toInt() })
        r.addView(Ui.text(context, name, 15.5f), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (count != null) r.addView(Ui.text(context, count, 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = (14 * d).toInt() })
        r.addView(Ui.text(context, size, 15f, Fonts.bodyMedium).apply { fontFeatureSettings = "tnum" })
        if (onTap != null) {
            Ui.pressable(r, 0.98f)
            r.setOnClickListener { v -> Buzz.buzz(v, Buzz.Kind.TICK); onTap(v) }
        }
        return r
    }

    private fun openKind(k: Kind, v: View) = host.push(FolderScreen(host, Folders.root, Ui.rectIn(v, this), kind = k))

    // ---- Growing out of (and back into) a line or a kind ----

    override fun spotOf(key: String): RectF? {
        val k = key.removePrefix(HomeScreen.KIND)
        val v = if (key.startsWith(HomeScreen.KIND)) kindRows[Kind.valueOf(k)] else null
        if (v != null) return if (v.isShown) Ui.rectIn(v, this) else null
        return list.spotOf(key)
    }
    override fun drawSpot(key: String, c: Canvas): Boolean {
        val v = if (key.startsWith(HomeScreen.KIND)) kindRows[Kind.valueOf(key.removePrefix(HomeScreen.KIND))] else null
        if (v != null) { v.draw(c); return true }
        return list.drawRowOf(key, c)
    }
    override fun lift(key: String?) {
        for ((k, v) in kindRows) v.alpha = if (key == HomeScreen.KIND + k.name) 0f else 1f
        list.lifted = key
    }

    // ---- Holding a big file ----

    private fun holdMenu(it: Item, r: RectF): Held? {
        if (menu != null) return null
        val a = View(context)
        addView(a, LayoutParams(r.width().toInt(), r.height().toInt()).apply { leftMargin = r.left.toInt(); topMargin = r.top.toInt() })
        anchor = a
        val f = it.file
        val tiles = listOf(
            MenuPop.Row("Open with", Glyphs.G.OPEN, Retro.MUSTARD) { Outside.openWith(host, f) },
            MenuPop.Row("Share", Glyphs.G.SHARE, Retro.TEAL) { Outside.share(host, listOf(f)) },
        )
        val parent = f.parentFile
        val rows = listOfNotNull(
            parent?.let { p -> MenuPop.Row("Show in ${Folders.nameOf(p)}", Glyphs.G.FOLDER) { host.push(FolderScreen(host, p, r)) } },
            MenuPop.Row("Move to trash", Glyphs.G.TRASH, Retro.BRICK, holdMs = 700L) {
                Jobs.trash(host, listOf(f)) { Library.refresh(context) { s -> if (isAttachedToWindow) show(s, first = false) } }
            },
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
        return false
    }
}

/** A small round dot of colour (a kind's, beside its name). */
@SuppressLint("ViewConstructor")
class Dot(ctx: Context, color: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    override fun onDraw(c: Canvas) { c.drawCircle(width / 2f, height / 2f, minOf(width, height) / 2f, p) }
}

/**
 * The phone's room as one bar: a part per kind in its colour, the rest of what's used in grey, what's free
 * left empty. Opening, the parts grow in from the left, one after another.
 */
class RoomBar(ctx: Context) : View(ctx) {
    class Part(val k: Float, val color: Int)

    private val d = resources.displayMetrics.density
    private var parts: List<Part> = emptyList()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Retro.withAlpha(Retro.INK, 0.08f) }
    private val clip = Path()
    private val r = RectF()
    private val grow = Motion.sheet(1f)
    private var run: Motion.Runner? = null

    fun set(p: List<Part>, grow: Boolean) {
        parts = p
        run?.cancel()
        if (grow && Motion.on) {
            this.grow.snap(0f)
            this.grow.to(1f)
            run = Motion.run(this, this.grow, { invalidate() })
        } else { this.grow.snap(1f); invalidate() }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        r.set(0f, 0f, w.toFloat(), h.toFloat())
        clip.reset()
        clip.addRoundRect(r, h / 2f, h / 2f, Path.Direction.CW)
    }

    override fun onDraw(c: Canvas) {
        c.save()
        c.clipPath(clip)
        c.drawRect(r, track)
        val w = width.toFloat()
        val g = grow.value
        var x = 0f
        val gap = 2 * d
        for ((i, p) in parts.withIndex()) {
            if (p.k <= 0f) continue
            // Each part comes a little after the one before it.
            val own = ((g * (1f + parts.size * 0.08f)) - i * 0.08f).coerceIn(0f, 1f)
            val pw = p.k * w * own
            if (pw <= 0.5f) { x += p.k * w * own; continue }
            paint.color = p.color
            c.drawRect(x, 0f, (x + pw - gap).coerceAtLeast(x + 1f), height.toFloat(), paint)
            x += pw
        }
        c.restore()
    }
}
