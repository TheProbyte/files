package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.LinearLayout
import kotlin.math.abs

/**
 * Tidy up one by one: what a chore found, as a stack of cards, the picture as big as the screen allows.
 * Swipe right to keep it, left to send it to the trash (or the dock's Keep and Trash); Undo brings the
 * last one back. Tap a card to see it whole. Back at the list, every choice is there, and its held button
 * still does the moving.
 */
@SuppressLint("ViewConstructor")
class TidySwipe(host: MainActivity, found: Tidy.Found, from: RectF?) : GrowScreen(host, KEY, from), Opener {
    companion object { const val KEY = "one by one" }

    private val count = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val deck = Deck(context, found)
    private val undo = RoundButton(context, Glyphs.G.UNDO) { deck.undo() }.apply { contentDescription = "Bring the last one back" }
    private val choose = Ui.hbox(context)
    private val finish = Ui.button(context, "Back to the list", filled = true, accent = Retro.MUSTARD) { host.pop() }

    init {
        val col = page.content
        // The cards run the whole width, so one pulled aside goes off the screen's edge, not a margin's.
        col.setPadding(0, (22 * d).toInt(), 0, (8 * d).toInt())
        val head = Ui.vbox(context)
        head.setPadding((20 * d).toInt(), 0, (20 * d).toInt(), (10 * d).toInt())
        head.addView(Ui.text(context, "Tidy up · ${found.chore.title}", 13f, Fonts.body, Retro.DIM), Ui.lp())
        head.addView(Ui.title(context, "One by one", 28f), Ui.lp(top = (2 * d).toInt()))
        head.addView(count, Ui.lp(top = (4 * d).toInt()))
        col.addView(head, Ui.lp())
        col.addView(deck, Ui.lp())

        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (66 * d).toInt()
        row.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        row.addView(undo, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (10 * d).toInt() })
        val trash = Ui.button(context, "Trash", glyph = Glyphs.G.TRASH) { deck.fling(-1) }.apply { glyphColor = Retro.BRICK }
        val keep = Ui.button(context, "Keep", glyph = Glyphs.G.CHECK) { deck.fling(1) }.apply { glyphColor = Retro.TEAL }
        val bh = (52 * d).toInt()
        choose.addView(trash, LinearLayout.LayoutParams(0, bh, 1f).apply { rightMargin = (5 * d).toInt() })
        choose.addView(keep, LinearLayout.LayoutParams(0, bh, 1f).apply { leftMargin = (5 * d).toInt() })
        val ends = android.widget.FrameLayout(context)
        ends.addView(choose, android.widget.FrameLayout.LayoutParams(Ui.MATCH, bh, Gravity.CENTER_VERTICAL))
        ends.addView(finish, android.widget.FrameLayout.LayoutParams(Ui.MATCH, bh, Gravity.CENTER_VERTICAL))
        finish.visibility = View.GONE
        row.addView(ends, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (12 * d).toInt() })
        page.dock.addView(row, Ui.lp())

        deck.moved = { said() }
        deck.note = { host.note(it) }
        deck.look = { p, r -> look(p, r) }
        said()
    }

    /** Where it's got to, and the dock's choices (or, at the end, the way back). */
    private fun said() {
        val n = deck.size
        val at = deck.at
        count.text = if (at >= n) "All $n looked at" else "${at + 1} of $n · right keeps, left goes to the trash"
        undo.alpha = if (deck.canUndo) 1f else 0.4f
        val end = at >= n
        if (end != (finish.visibility == View.VISIBLE)) {
            Motion.show(choose, !end, quick = true)
            Motion.show(finish, end, after = 90L)
        }
    }

    /** Tapped: shown whole, grown out of the card, among everything else here. */
    private fun look(p: Tidy.Pick, r: RectF) {
        val all = deck.all.map { it.asItem() }
        val it = all.first { i -> i.path == p.file.path }
        if (it.dir) { host.push(FolderScreen(host, it.file, r)); return }
        Preview.open(host, it, r, all)
    }

    override fun spotOf(key: String): RectF? = deck.spotOf(key)?.let { r -> val at = Ui.rectIn(deck, this); r.offset(at.left, at.top); r }
    override fun drawSpot(key: String, c: Canvas): Boolean = deck.drawSpot(key, c)
    override fun lift(key: String?) { deck.lifted = key }

    // For screenshots (debug builds only).
    fun demoDrag(k: Float) = deck.demoDrag(k)
    fun demoAll() { repeat(deck.size) { deck.decide(it % 3 != 0) }; said() }
}

/**
 * The stack: the card on top follows the finger, turning as it goes, saying Keep or Trash more plainly
 * the further it's pulled; the next card rises up from under it. Let go past a third of the way (or
 * flicked) and it flies off that side.
 */
@SuppressLint("ViewConstructor")
class Deck(ctx: Context, found: Tidy.Found) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val fs = resources.configuration.fontScale
    val all: List<Tidy.Pick> = found.bunches.flatMap { it.picks }
    private val bunchOf = HashMap<Tidy.Pick, Tidy.Bunch>().apply { for (b in found.bunches) for (p in b.picks) put(p, b) }
    val size get() = all.size
    var at = 0
        private set
    var moved: () -> Unit = {}
    var note: (String) -> Unit = {}
    var look: (Tidy.Pick, RectF) -> Unit = { _, _ -> }
    var lifted: String? = null
        set(v) { field = v; invalidate() }

    /** What was decided, last first: the card, what it was before, and the side it went. */
    private class Done(val pick: Tidy.Pick, val was: Boolean, val side: Int)
    private val history = ArrayList<Done>()
    val canUndo get() = history.isNotEmpty()

    private var dx = 0f
    private var dy = 0f
    private var run: Motion.Runner? = null
    private val items = HashMap<Tidy.Pick, Item>()

    private val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 16f * d * fs; color = Retro.INK }
    private val sub = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; textSize = 13f * d * fs; color = Retro.DIM; fontFeatureSettings = "tnum" }
    private val stamp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 22f * d * fs }
    private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.display; textSize = 30f * d * fs; color = Retro.INK; textAlign = Paint.Align.CENTER }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; textSize = 14.5f * d * fs; color = Retro.DIM; textAlign = Paint.Align.CENTER; fontFeatureSettings = "tnum" }
    private val pillText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 12.5f * d * fs }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pic = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val glass = Glass(30 * d, d, Retro.withAlpha(Retro.SHEET, 0.96f), Glass.Depth.FLOAT)
    private val card = RectF()
    private val pb = RectF()
    private val dst = RectF()
    private val r = RectF()
    private val clip = Path()

    init { isClickable = true }

    override fun onMeasure(w: Int, h: Int) {
        // As tall as the screen leaves under the words and over the dock.
        val screen = resources.displayMetrics.heightPixels
        setMeasuredDimension(MeasureSpec.getSize(w), maxOf((320 * d).toInt(), screen - (300 * d).toInt()))
    }

    private fun itemOf(p: Tidy.Pick) = items.getOrPut(p) { p.asItem() }

    // The pictures whole, at the card's size, for the card on top and the two under it (and the last one, for
    // Undo), made in the background; a soft blur of each fills the card around it.
    private val wholes = HashMap<String, Bitmap>()
    private val softs = HashMap<String, Bitmap>()
    private val asking = HashSet<String>()
    private val loader = java.util.concurrent.Executors.newSingleThreadExecutor()

    private fun near() = (at - 1..at + 2).filter { it in all.indices }.map { all[it].file.path }.toSet()

    private fun want() {
        if (width == 0) return
        val keep = near()
        wholes.keys.retainAll(keep); softs.keys.retainAll(keep)
        place(card); pictureIn(card, pb)
        val w = pb.width().toInt(); val h = pb.height().toInt()
        for (i in listOf(at, at + 1, at + 2, at - 1)) {
            if (i !in all.indices) continue
            val p = all[i]
            val path = p.file.path
            val it = itemOf(p)
            if (path in wholes || path in asking || !Thumbs.can(it) || loader.isShutdown) continue
            asking.add(path)
            loader.execute {
                val b = Thumbs.whole(it, w, h)
                val soft = b?.let { x ->
                    val sw = 16
                    Bitmap.createScaledBitmap(x, sw, (sw * x.height / x.width.toFloat()).toInt().coerceIn(1, 64), true)
                }
                post {
                    asking.remove(path)
                    if (b != null && path in near()) { wholes[path] = b; if (soft != null) softs[path] = soft; invalidate() }
                }
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); faces.clear(); want() }

    /** Its picture: whole if made, else its square one (cached) for now. */
    private fun bitmapOf(p: Tidy.Pick, px: Int): Bitmap? {
        wholes[p.file.path]?.let { return it }
        val it = itemOf(p)
        return if (Thumbs.can(it)) Thumbs.get(it, px, this) { b -> if (b != null) invalidate() } ?: Thumbs.any(it) else null
    }

    // Each card drawn once (picture, words, its pill) and only moved after, so a swipe is just moving pictures.
    private class Face(val node: android.graphics.RenderNode, var bmp: Bitmap?, var go: Boolean)
    private val faces = HashMap<String, Face>()

    private fun drawFace(c: Canvas, p: Tidy.Pick, box: RectF, fade: Float) {
        if (!c.isHardwareAccelerated) { drawCard(c, p, box, fade); return }
        val bmp = bitmapOf(p, pbWidth())
        val f = faces[p.file.path]
        val face = if (f != null && f.bmp === bmp && f.go == p.go && f.node.hasDisplayList()) f else {
            val n = f?.node ?: android.graphics.RenderNode("card").also { it.setClipToBounds(false) }
            n.setPosition(0, 0, box.width().toInt(), box.height().toInt())
            val rc = n.beginRecording()
            try { drawCard(rc, p, RectF(0f, 0f, box.width(), box.height()), 1f) } finally { n.endRecording() }
            Face(n, bmp, p.go).also { faces[p.file.path] = it }
        }
        if (faces.size > 8) faces.keys.retainAll(near() + p.file.path)
        face.node.alpha = fade
        c.save()
        c.translate(box.left, box.top)
        c.drawRenderNode(face.node)
        c.restore()
    }

    private fun pbWidth(): Int { place(card); return (card.width() - 20 * d).toInt() }

    private fun place(out: RectF) { out.set(16 * d, 6 * d, width - 16 * d, height - 10 * d) }
    private fun pictureIn(c: RectF, out: RectF) { out.set(c.left + 10 * d, c.top + 10 * d, c.right - 10 * d, c.bottom - 92 * d) }
    private val pull get() = (abs(dx) / (width * 0.3f)).coerceIn(0f, 1f)

    override fun onDraw(c: Canvas) {
        if (at >= size) { drawEnd(c); return }
        // Two under the top one, smaller and lower, rising as the top one goes.
        for (k in 2 downTo 1) {
            val i = at + k
            if (i >= size) continue
            val lift = (k - pull).coerceAtLeast(0f)
            val s = 1f - 0.06f * lift
            place(card)
            c.save()
            c.translate(0f, 16 * d * lift)
            c.scale(s, s, card.centerX(), card.bottom)
            drawFace(c, all[i], card, fade = 1f - 0.35f * lift)
            c.restore()
        }
        val p = all[at]
        if (p.file.path == lifted) return
        place(card)
        c.save()
        c.translate(dx, dy)
        c.rotate(dx / width * 14f, card.centerX(), card.bottom + height * 0.4f)
        drawFace(c, p, card, fade = 1f)
        pictureIn(card, pb)
        drawStamp(c)
        c.restore()
    }

    private fun drawCard(c: Canvas, p: Tidy.Pick, box: RectF, fade: Float) {
        glass.setBounds(box.left.toInt(), box.top.toInt(), box.right.toInt(), box.bottom.toInt())
        glass.alpha = (255 * fade).toInt()
        glass.draw(c)
        pictureIn(box, pb)
        drawPicture(c, p, pb, 22 * d, fade)
        // What Tidy up suggested for it, on the picture.
        pill(c, p, pb.right - 10 * d, pb.bottom - 25 * d, fade)
        val x = pb.left + 6 * d
        val room = pb.width() - 12 * d
        name.alpha = (255 * fade).toInt()
        c.drawText(TextUtils.ellipsize(p.file.name, name, room, TextUtils.TruncateAt.MIDDLE).toString(), x, pb.bottom + 30 * d, name)
        sub.alpha = (255 * fade).toInt()
        c.drawText(TextUtils.ellipsize(whereOf(p), sub, room, TextUtils.TruncateAt.END).toString(), x, pb.bottom + 52 * d, sub)
        val b = bunchOf[p]
        if (b != null) {
            val line = if (b.picks.size > 1) "${b.title} · ${b.picks.indexOf(p) + 1} of ${b.picks.size}" else b.title
            sub.alpha = (150 * fade).toInt()
            c.drawText(TextUtils.ellipsize(line, sub, room, TextUtils.TruncateAt.END).toString(), x, pb.bottom + 72 * d, sub)
        }
    }

    /** The picture whole in [box] (nothing cut off), a soft blur of it filling the rest; or its kind's drawing in a well. */
    private fun drawPicture(c: Canvas, p: Tidy.Pick, box: RectF, radius: Float, fade: Float) {
        clip.reset(); clip.addRoundRect(box, radius, radius, Path.Direction.CW)
        val it = itemOf(p)
        val bmp = bitmapOf(p, box.width().toInt())
        if (bmp != null) {
            c.save(); c.clipPath(clip)
            fill.color = Retro.withAlpha(Retro.BG, fade); c.drawRect(box, fill)
            pic.alpha = (255 * fade).toInt()
            val soft = softs[p.file.path] ?: bmp
            // The blur, covering the card, darkened so the picture stands out on it.
            val cs = maxOf(box.width() / soft.width, box.height() / soft.height)
            dst.set(box.centerX() - soft.width * cs / 2, box.centerY() - soft.height * cs / 2, box.centerX() + soft.width * cs / 2, box.centerY() + soft.height * cs / 2)
            c.drawBitmap(soft, null, dst, pic)
            fill.color = Retro.withAlpha(Retro.BG, 0.62f * fade); c.drawRect(box, fill)
            val sc = minOf(box.width() / bmp.width, box.height() / bmp.height)
            val bw = bmp.width * sc; val bh = bmp.height * sc
            dst.set(box.centerX() - bw / 2, box.centerY() - bh / 2, box.centerX() + bw / 2, box.centerY() + bh / 2)
            c.drawBitmap(bmp, null, dst, pic)
            c.restore()
        } else {
            fill.color = Retro.withAlpha(it.kind.color, 0.14f * fade)
            c.drawPath(clip, fill)
            line.color = Retro.withAlpha(it.kind.color, fade)
            line.strokeWidth = 2.4f * d
            Glyphs.draw(c, it.kind.glyph, box.centerX(), box.centerY(), minOf(box.width(), box.height()) * 0.32f, line)
        }
    }

    private fun pill(c: Canvas, p: Tidy.Pick, right: Float, cy: Float, fade: Float) {
        val word = if (p.go) "Trash" else "Stays"
        val pw = maxOf(pillText.measureText("Stays"), pillText.measureText("Trash")) + 26 * d
        val ph = 30 * d
        r.set(right - pw, cy - ph / 2, right, cy + ph / 2)
        val col = if (p.go) Retro.BRICK else Retro.TEAL
        fill.color = Retro.withAlpha(Retro.BG, 0.78f * fade); c.drawRoundRect(r, ph / 2, ph / 2, fill)
        fill.color = Retro.withAlpha(col, 0.24f * fade); c.drawRoundRect(r, ph / 2, ph / 2, fill)
        pillText.color = Retro.withAlpha(col, fade)
        c.drawText(word, r.centerX() - pillText.measureText(word) / 2, r.centerY() + pillText.textSize * 0.35f, pillText)
    }

    /** Keep (teal, top left) or Trash (brick, top right), plainer the further it's pulled; the picture takes its colour. */
    private fun drawStamp(c: Canvas) {
        val k = (abs(dx) / (width * 0.22f)).coerceIn(0f, 1f)
        if (k <= 0.01f) return
        val keep = dx > 0
        val col = if (keep) Retro.TEAL else Retro.BRICK
        clip.reset(); clip.addRoundRect(pb, 22 * d, 22 * d, Path.Direction.CW)
        fill.color = Retro.withAlpha(col, 0.22f * k); c.drawPath(clip, fill)
        val word = if (keep) "Keep" else "Trash"
        val tw = stamp.measureText(word)
        val w = tw + 32 * d
        val h = 46 * d
        val cx = if (keep) pb.left + 22 * d + w / 2 else pb.right - 22 * d - w / 2
        val cy = pb.top + 26 * d + h / 2
        c.save()
        c.rotate(if (keep) -12f else 12f, cx, cy)
        val s = 1.25f - 0.25f * k
        c.scale(s, s, cx, cy)
        r.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        fill.color = Retro.withAlpha(Retro.BG, 0.7f * k); c.drawRoundRect(r, 14 * d, 14 * d, fill)
        line.color = Retro.withAlpha(col, k); line.strokeWidth = 3 * d
        c.drawRoundRect(r, 14 * d, 14 * d, line)
        stamp.color = Retro.withAlpha(col, k)
        c.drawText(word, cx - tw / 2, cy + stamp.textSize * 0.36f, stamp)
        c.restore()
    }

    /** Every one looked at: what stays and what goes, counted. */
    private fun drawEnd(c: Canvas) {
        val keep = all.count { !it.go }
        val go = all.size - keep
        val cy = height * 0.42f
        c.drawText("All looked at", width / 2f, cy, big)
        c.drawText("$keep stay · $go go to the trash", width / 2f, cy + 34 * d, small)
        c.drawText("The list's held button moves them.", width / 2f, cy + 58 * d, small)
    }

    private fun whereOf(p: Tidy.Pick): String {
        val folder = Folders.nameOf(p.file.parentFile ?: p.file)
        val where = when { p.why == null -> folder; p.why == "This one stays" -> "Stays · $folder"; else -> p.why }
        return if (p.dir && p.size == 0L) where else "${Sizes.words(p.size)} · $where"
    }

    // ---- Deciding ----

    /** The card on top is decided: kept ([keep]) or set to go. */
    fun decide(keep: Boolean) {
        if (at >= size) return
        val p = all[at]
        history.add(Done(p, p.go, if (keep) 1 else -1))
        p.go = !keep
        at++
        val b = bunchOf[p]
        // The last of copies or a burst can go too, but it's said: none of them is kept.
        if (!keep && b != null && b.oneStays && b.picks.size > 1 && b.picks.none { !it.go }) {
            note("None of these ${b.picks.size} is kept now: all go to the trash")
            Buzz.buzz(this, Buzz.Kind.LONG)
        } else Buzz.buzz(this, if (keep) Buzz.Kind.SOFT else Buzz.Kind.CONFIRM)
        want()
        invalidate()
        moved()
    }

    /** Sent off to [side] (1: right, keep; -1: left, trash), from wherever it is, at [vx] if flicked. */
    fun fling(side: Int, vx: Float = 0f) {
        if (at >= size || run != null) return
        val fromX = dx
        val fromY = dy
        val to = side * width * 1.35f
        if (!Motion.on) { dx = 0f; dy = 0f; decide(side > 0); invalidate(); return }
        val s = Motion.leave(0f)
        // A flick carries on at its own speed.
        if (vx != 0f && to != fromX) s.snap(0f, (vx / (to - fromX)).coerceIn(0f, 12f))
        s.to(1f)
        run = Motion.run(this, s, { k ->
            dx = fromX + (to - fromX) * k
            dy = fromY - 20 * d * k
            invalidate()
        }, {
            run = null
            dx = 0f; dy = 0f
            decide(side > 0)
            invalidate()
        })
    }

    /** Back where it was, if not let go far enough. */
    private fun settle() {
        val fromX = dx
        val fromY = dy
        val s = Motion.pop(0f)
        s.to(1f)
        run?.cancel()
        run = Motion.run(this, s, { k -> dx = fromX * (1 - k); dy = fromY * (1 - k); invalidate() }, { run = null })
    }

    /** The last one decided comes back from the side it went, as it was. */
    fun undo() {
        if (history.isEmpty() || run != null) return
        val h = history.removeAt(history.size - 1)
        h.pick.go = h.was
        at--
        Buzz.buzz(this, Buzz.Kind.SOFT)
        want()
        moved()
        val from = h.side * width * 1.35f
        if (!Motion.on) { dx = 0f; invalidate(); return }
        val s = Motion.sheet(0f)
        s.to(1f)
        run = Motion.run(this, s, { k -> dx = from * (1 - k); dy = -20 * d * (1 - k); invalidate() }, { run = null; dx = 0f; dy = 0f; invalidate() })
    }

    // ---- The finger ----

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var past = 0
    private var vt: VelocityTracker? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (at >= size) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (run != null) return false
                downX = e.x; downY = e.y; dragging = false; past = 0
                vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(e)
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                val mx = e.x - downX
                val my = e.y - downY
                if (!dragging && abs(mx) > slop && abs(mx) > abs(my) * 1.2f) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) {
                    dx = mx; dy = my * 0.25f
                    // Past the point where letting go decides it: a rising tick (a soft one coming back).
                    val now = if (abs(dx) > width * 0.3f) (if (dx > 0) 1 else -1) else 0
                    if (now != past) { past = now; Buzz.buzz(this, if (now != 0) Buzz.Kind.RISE else Buzz.Kind.SOFT) }
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f
                if (dragging) {
                    dragging = false
                    if (abs(dx) > width * 0.3f || (abs(vx) > 1200 * d && vx * dx > 0)) fling(if (dx > 0) 1 else -1, vx) else settle()
                } else if (abs(e.x - downX) < slop && abs(e.y - downY) < slop) {
                    // Tapped: shown whole.
                    place(card); pictureIn(card, pb)
                    if (pb.contains(e.x, e.y)) {
                        Buzz.buzz(this, Buzz.Kind.TICK)
                        val loc = IntArray(2); getLocationInWindow(loc)
                        look(all[at], RectF(pb).apply { offset(loc[0].toFloat(), loc[1].toFloat()) })
                    }
                }
            }
            MotionEvent.ACTION_CANCEL -> { if (dragging) { dragging = false; settle() } }
        }
        return true
    }

    // ---- For growing a look out of the card ----

    fun spotOf(path: String): RectF? {
        if (at >= size || all[at].file.path != path) return null
        place(card); pictureIn(card, pb)
        return RectF(pb)
    }

    fun drawSpot(path: String, c: Canvas): Boolean {
        if (at >= size || all[at].file.path != path) return false
        place(card); pictureIn(card, pb)
        val box = RectF(0f, 0f, pb.width(), pb.height())
        drawPicture(c, all[at], box, 22 * d, 1f)
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        Thumbs.drop(this)
        loader.shutdownNow()
        for (f in faces.values) f.node.discardDisplayList()
        faces.clear()
    }

    // For screenshots (debug builds only): the top card pulled [k] of the width (minus: towards the trash).
    fun demoDrag(k: Float) { dx = width * k; dy = 6 * d; invalidate() }
}
