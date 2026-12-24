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
 * (tap one for all of them; apps and Android: the apps, to keep or remove), and the biggest files, to make room quickly (hold one: Move to trash, held).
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
    private var appsRow: View? = null
    private var tidy: View? = null
    private val menu = FileMenu(host, this, page)
    private var grown = false
    private val scene = TankSky(context, this)

    companion object {
        const val KEY = "room"
        /** The kinds in the bar, in this order (the rest of the room is apps and Android's own). */
        val ORDER = listOf(Kind.PHOTO, Kind.VIDEO, Kind.AUDIO, Kind.DOC, Kind.APK, Kind.ARCHIVE, Kind.OTHER)
    }

    init {
        // The tank, behind everything: its floor is the dock's top.
        addView(scene, 0, LayoutParams(Ui.MATCH, Ui.MATCH))
        page.dock.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> scene.foot = v.height.toFloat() }
        val col = page.content
        col.setPadding((10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        val head = Ui.vbox(context)
        head.setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (16 * d).toInt())
        head.addView(Ui.text(context, "What takes room on the phone", 13f, Fonts.body, Retro.DIM), Ui.lp())
        head.addView(title, Ui.lp(top = (2 * d).toInt()))
        head.addView(meta, Ui.lp(top = (4 * d).toInt()))
        col.addView(head, Ui.lp())
        col.addView(bar, Ui.lp(h = (16 * d).toInt()).apply { leftMargin = (10 * d).toInt(); rightMargin = (10 * d).toInt() })
        col.addView(tidyCard(), Ui.lp(top = (16 * d).toInt()).apply { leftMargin = (4 * d).toInt(); rightMargin = (4 * d).toInt() })
        col.addView(kinds, Ui.lp(top = (10 * d).toInt()))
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
        list.dates = CrateApp.prefs(context).dates
        list.onOpen = { it, r -> Preview.open(host, it, r, list.shown) }
        list.onHold = { it, r, _, _ -> Buzz.buzz(list, Buzz.Kind.LONG); menu.open(it, r, null) { Library.refresh(context) { s -> if (isAttachedToWindow) show(s, first = false) } } }
        page.scroll.onScrolled { list.scrolled() }
        Library.last?.let { show(it, first = true) }
        Library.refresh(context) { s -> if (isAttachedToWindow || !grown) show(s, first = !grown) }
    }

    override fun shownAgain() { scene.go(); list.dates = CrateApp.prefs(context).dates; Library.refresh(context) { s -> if (isAttachedToWindow) show(s, first = false) } }

    private fun show(s: Library.Snapshot, first: Boolean) = Perf.time({ "room show" }) { showRoom(s, first) }

    private fun showRoom(s: Library.Snapshot, first: Boolean) {
        val room = Room.now()
        meta.text = "${Sizes.words(room.used)} used · ${Sizes.words(room.free)} free of ${Sizes.words(room.total)}"
        val mine = ORDER.sumOf { s.phone(it).bytes }
        val rest = (room.used - mine).coerceAtLeast(0L)
        val fill = Fill.of(s, room)
        bar.set(ORDER.mapIndexed { i, k -> RoomBar.Part(fill.parts[i], k.color) } +
            RoomBar.Part(fill.parts[Fill.SIZE - 1], Retro.withAlpha(Retro.INK, 0.3f)), grow = first)
        scene.set(fill, rise = first)
        grown = true

        kinds.removeAllViews()
        kindRows.clear()
        appsRow = null
        for (k in ORDER.sortedByDescending { s.phone(it).bytes }) {
            val sh = s.phone(k)
            if (sh.count == 0) continue
            val v = kindRow(k.color, k.many, "${sh.count}", Sizes.words(sh.bytes)) { v -> openKind(k, v) }
            kindRows[k] = v
            kinds.addView(v, Ui.lp())
        }
        if (rest > 0) {
            val v = kindRow(Retro.withAlpha(Retro.INK, 0.3f), "Apps and Android", null, Sizes.words(rest)) { v -> host.push(AppsScreen(host, Ui.rectIn(v, this), rest)) }
            appsRow = v
            kinds.addView(v, Ui.lp())
        }
        // Opening, the kinds rise in one after another as the bar fills.
        if (first) Motion.enter((0 until kinds.childCount).map { kinds.getChildAt(it) }, step = 40L)

        // The biggest files anywhere on the phone, worked out away from the main thread.
        val all = Kind.entries.flatMap { s.phone(it).items }
        Thread {
            val big = all.sortedByDescending { it.size }.take(20)
            post {
                list.set(big, grid = false, cascade = first && big.isNotEmpty())
                bigLabel.visibility = if (big.isEmpty()) View.GONE else View.VISIBLE
            }
        }.start()
    }

    /** Tidy up, near the top: where room could be made, each place shown before anything goes. */
    private fun tidyCard(): View {
        val t = Ui.hbox(context)
        t.gravity = Gravity.CENTER_VERTICAL
        t.background = Glass(22 * d, d, null, Glass.Depth.FLOAT).apply { glow = Retro.MUSTARD; glowX = 34 * d; glowY = 34 * d }
        t.setPadding((14 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
        t.addView(GlyphView(context, Glyphs.G.SPARKLE, Retro.MUSTARD), LinearLayout.LayoutParams((36 * d).toInt(), (36 * d).toInt()).apply { rightMargin = (14 * d).toInt() })
        val words = Ui.vbox(context)
        words.addView(Ui.text(context, "Tidy up", 15.5f, Fonts.bodyMedium))
        words.addView(Ui.text(context, "Copies, old screenshots, leftovers and more. You see what goes first.", 12.5f, Fonts.body, Retro.DIM), Ui.lp(top = (2 * d).toInt()))
        t.addView(words, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        Ui.pressable(t, 0.98f)
        t.setOnClickListener { v -> Buzz.buzz(v, Buzz.Kind.TICK); host.push(TidyScreen(host, Ui.rectIn(v, this))) }
        tidy = t
        return t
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
        if (key == AppsScreen.KEY) return appsRow?.let { v -> if (v.isShown) Ui.rectIn(v, this) else null }
        if (key == TidyScreen.KEY) return tidy?.let { v -> if (v.isShown) Ui.rectIn(v, this) else null }
        val k = key.removePrefix(HomeScreen.KIND)
        val v = if (key.startsWith(HomeScreen.KIND)) kindRows[Kind.valueOf(k)] else null
        if (v != null) return if (v.isShown) Ui.rectIn(v, this) else null
        return list.spotOf(key)
    }
    override fun drawSpot(key: String, c: Canvas): Boolean {
        if (key == AppsScreen.KEY) return appsRow?.let { v -> v.draw(c); true } ?: false
        if (key == TidyScreen.KEY) return tidy?.let { v -> v.draw(c); true } ?: false
        val v = if (key.startsWith(HomeScreen.KIND)) kindRows[Kind.valueOf(key.removePrefix(HomeScreen.KIND))] else null
        if (v != null) { v.draw(c); return true }
        return list.drawRowOf(key, c)
    }
    override fun lift(key: String?) {
        for ((k, v) in kindRows) v.alpha = if (key == HomeScreen.KIND + k.name) 0f else 1f
        appsRow?.alpha = if (key == AppsScreen.KEY) 0f else 1f
        tidy?.alpha = if (key == TidyScreen.KEY) 0f else 1f
        list.lifted = key
    }

    override fun onBack(): Boolean = menu.back()

    // For screenshots (debug builds only).
    fun demoApps() { host.push(AppsScreen(host, appsRow?.let { Ui.rectIn(it, this) }, Room.now().used / 2)) }
}

/**
 * What fills the phone, as parts of the whole of it: each kind of file in [KINDS]' order, then the rest of
 * what's used (apps and Android's own). The bar, home's sky and Room's tank all read the same numbers.
 */
class Fill(val parts: FloatArray) {
    /** How full the phone is, 0 to 1: every part together. */
    val used: Float get() { var u = 0f; for (p in parts) u += p; return u }

    companion object {
        val KINDS = RoomScreen.ORDER
        val SIZE = KINDS.size + 1
        /** For screenshots (debug builds only): as if the phone were nearly full. */
        var demoFull = false

        fun of(s: Library.Snapshot, room: Room): Fill {
            val total = room.total.coerceAtLeast(1L).toFloat()
            val parts = FloatArray(SIZE)
            var mine = 0L
            for ((i, k) in KINDS.withIndex()) { val b = s.phone(k).bytes; mine += b; parts[i] = b / total }
            parts[SIZE - 1] = (room.used - mine).coerceAtLeast(0L) / total
            if (demoFull) parts[SIZE - 1] += (0.95f - Fill(parts).used).coerceAtLeast(0f)
            return Fill(parts)
        }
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
 * left empty. Opening, the parts grow in from the left, one after another, easing in and out.
 */
class RoomBar(ctx: Context) : View(ctx) {
    class Part(val k: Float, val color: Int)

    private val d = resources.displayMetrics.density
    private var parts: List<Part> = emptyList()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Retro.withAlpha(Retro.INK, 0.08f) }
    private val clip = Path()
    private val r = RectF()
    // Drawing itself in: an easy start and an easy end, as Chime's rings draw in.
    private val grow = Motion.Glide(900f)
    private val clock = Motion.Clock()

    fun set(p: List<Part>, grow: Boolean) {
        parts = p
        if (grow && Motion.on) { clock.rest(); this.grow.start() } else this.grow.end()
        invalidate()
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
        if (grow.step(clock.dt())) postInvalidateOnAnimation()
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
