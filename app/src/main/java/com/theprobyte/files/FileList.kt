package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.ScrollView
import kotlin.math.hypot

/**
 * A folder's files, drawn on one canvas: as lines (a tile, the name, its size and age) or as a grid of
 * 3 across (big tiles, the name under). Only the rows near the screen are drawn, into kept blocks of 8
 * that are drawn again only when something on them changes (a picture arriving, a press), as in Vault's
 * list, so a folder of 20 files scrolls the same as one of 5,000.
 */
@SuppressLint("ViewConstructor")
class FileList(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private var items: List<Item> = emptyList()
    /** What it shows, in order. */
    val shown: List<Item> get() = items
    private val index = HashMap<String, Int>()

    /** The files picked (while selecting): each one's tile shows a check, its row a faint light. */
    var picked: Set<String> = emptySet()
        set(v) {
            val was = field
            field = v
            // Each one picked (or let go) pops: its check springs in, a grid tile draws in a little.
            val now = clock.nowMs
            val few = Motion.on && (v.size - was.size).let { kotlin.math.abs(it) } <= 24
            for (p in was) if (p !in v) { if (few) pickAnim[p] = now; redrawItem(p) }
            for (p in v) if (p !in was) { if (few) pickAnim[p] = now; redrawItem(p) }
            if (pickAnim.isNotEmpty()) redrawNextFrame()
        }
    private val pickAnim = HashMap<String, Long>()
    private val PICK_MS = 260f

    /** How far [path] is into being picked: 0 not, 1 picked; [pop] overshoots a little on the way in. */
    private fun pickK(path: String, on: Boolean, pop: Boolean = false): Float {
        val at = pickAnim[path] ?: return if (on) 1f else 0f
        val t = ((clock.nowMs - at) / PICK_MS).coerceIn(0f, 1f)
        val e = if (pop && on) {
            // Ease out with a little overshoot ("back").
            val c1 = 1.9f; val c3 = c1 + 1f; val u = t - 1f
            1f + c3 * u * u * u + c1 * u * u
        } else 1f - (1f - t) * (1f - t) * (1f - t)
        return if (on) e else 1f - e
    }

    /** A second line of the screen's own (the trash: where it was, days left); null for the usual one. */
    var subOf: ((Item) -> String)? = null

    /** Files from all over the phone (a kind, from home): each line says which folder it's in. */
    var showWhere = false

    /** Each line's date on its right, small (Settings › Look › Dates on lines); the second line then leaves it out. */
    var dates = false
        set(v) { if (field == v) return; field = v; names.fill(null); subs.fill(null); dateWords.fill(null); redrawAll() }

    /** 3 across, or lines. */
    var grid = false
        private set
    private val cols get() = if (grid) 3 else 1
    private val rowH = (68 * d).toInt()
    private val cellW get() = if (width > 0) width / 3 else 1
    private val lineH get() = if (grid) cellW + (46 * d).toInt() else rowH
    private val lines get() = (items.size + cols - 1) / cols
    private val tileLine = (48 * d)
    private val thumbPx get() = if (grid) (cellW - 12 * d).toInt().coerceIn(64, 512) else (tileLine * 1.5f).toInt()

    private val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; color = Retro.INK }
    private val subPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; color = Retro.DIM; fontFeatureSettings = "tnum" }
    private val wellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d }
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val picPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pressPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val rf = RectF()
    private val src = Rect()
    private val clip = Rect()

    // The shortened name and second line of each file, worked out once (not on every frame while scrolling).
    private var names = arrayOfNulls<CharSequence>(0)
    private var subs = arrayOfNulls<CharSequence>(0)
    private var dateWords = arrayOfNulls<String>(0)
    // Each file's ending as the grid writes it under a glyph ("PDF"), worked out once too.
    private var endings = arrayOfNulls<String>(0)
    private var cachedWidth = -1

    /** Tapped: the file, and where its row is on the screen (for a folder to grow out of). */
    var onOpen: (Item, RectF) -> Unit = { _, _ -> }
    /** Held: the file, where its row is on the screen, and where the finger is. What opens follows the finger. */
    var onHold: (Item, RectF, Float, Float) -> Held? = { _, _, _, _ -> null }

    // A file shown in its folder ("Show in …") is lit for a moment, so the eye lands on it.
    private var glowPath: String? = null
    private var glowAt = 0L
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Lights [path]'s row: a soft glow that comes up quickly and fades over a second and a half. */
    fun glow(path: String) {
        if (path !in index) return
        glowPath = path
        glowAt = clock.nowMs
        invalidate()
    }

    /** Where [path]'s row starts, down from the list's top (null if it isn't here). */
    fun rowTop(path: String): Int? = index[path]?.let { (it / cols) * lineH }

    /** Picks still popping, and pictures still fading in, are drawn again next frame; done ones are let go. */
    private fun stepPicks() {
        if (pickAnim.isEmpty() && thumbAt.isEmpty()) return
        val now = clock.nowMs
        stepOld(pickAnim, PICK_MS, now)
        stepOld(thumbAt, 220f, now)
        redrawNextFrame()
    }

    /** Each row in [m] is drawn again, and forgotten once its [ms] are up. */
    private fun stepOld(m: HashMap<String, Long>, ms: Float, now: Long) {
        val it = m.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            redrawItemQuiet(e.key)
            if (now - e.value > ms) it.remove()
        }
    }
    private val thumbAt = HashMap<String, Long>()
    /** Drawing rows ahead of the screen in an idle moment: their pictures are asked for after the screen's. */
    private var drawingAhead = false

    // Next frame, only the blocks already marked to change are drawn again. (View's own postInvalidateOnAnimation
    // ends in invalidate(), which here means "everything changed": each picture fading in had every row near the
    // screen drawn again, every frame of its fade, so a folder of photos opening stuttered as they arrived.)
    private var redrawPosted = false
    private val keptRedraw = Runnable {
        redrawPosted = false
        keepBlocks = true
        invalidate()
        keepBlocks = false
    }
    private fun redrawNextFrame() {
        if (redrawPosted) return
        redrawPosted = true
        postOnAnimation(keptRedraw)
    }

    private fun redrawItemQuiet(path: String) {
        val i = index[path] ?: return
        val b = (i / cols) / BLOCK
        if (b in blockOk.indices) blockOk[b] = false
    }

    /** The row under a finger at [rawX], [rawY] on the screen, or -1. */
    fun indexAtRaw(rawX: Float, rawY: Float): Int {
        val at = IntArray(2)
        getLocationOnScreen(at)
        return indexAt(rawX - at[0], rawY - at[1])
    }

    /** The item at [i] (for a finger sliding over the list). */
    fun itemAt(i: Int): Item? = items.getOrNull(i)

    private fun drawGlow(c: Canvas) {
        val gp = glowPath ?: return
        val i = index[gp]
        val t = clock.nowMs - glowAt
        if (i == null || t > 1600) { glowPath = null; return }
        // With animations off it's simply lit, then not.
        val a = if (!Motion.on) 1f else if (t < 220) t / 220f else 1f - (t - 220) / 1380f
        cellRect(i, rf)
        rf.inset(2 * d, 2 * d)
        glowPaint.color = Retro.withAlpha(Retro.MUSTARD, 0.2f * a * (2f - a))
        c.drawRoundRect(rf, 16 * d, 16 * d, glowPaint)
        if (Motion.on) redrawNextFrame() else postInvalidateDelayed(1610 - t)
    }

    /** The file whose folder is open over its row: not drawn here while it is (the glass has it). */
    var lifted: String? = null
        set(v) { if (field != v) { val was = field; field = v; was?.let { redrawItem(it) }; v?.let { redrawItem(it) } } }

    /** A new list ([cascade]: the rows rise in from the top down, the way it reads). */
    /** The folder files are held over just now (it lights). */
    var dropOn: String? = null
        set(v) { if (field != v) { val was = field; field = v; was?.let { redrawItem(it) }; v?.let { redrawItem(it) } } }

    fun set(list: List<Item>, grid: Boolean, cascade: Boolean = false) = Perf.time({ "list set" }) { setList(list, grid, cascade) }

    private fun setList(list: List<Item>, grid: Boolean, cascade: Boolean) {
        // A press on the old list is let go: its row may be another file now, or gone.
        removeCallbacks(holdFire)
        pressed = -1
        // The same list changed (something went, or came): rows that stay glide to where they are now,
        // new ones fade in. Only for a list of a few hundred, and the same layout.
        morphFrom = null
        // Still rising in (a folder opened as it looked last time, and now as it is): it keeps rising.
        val rising = cascadeAt > 0 && clock.nowMs - cascadeAt < 900
        if (!cascade && !rising && Motion.on && grid == this.grid && items.isNotEmpty() && list.isNotEmpty() && list.size <= 400 && items.size <= 400 && isShown) {
            val old = HashMap<String, Int>(items.size)
            for ((i, it) in items.withIndex()) old[it.path] = i
            val from = IntArray(list.size) { old[list[it].path] ?: -1 }
            if (from.withIndex().any { (i, f) -> f != i }) { morphFrom = from; morphAt = clock.nowMs }
        }
        items = list
        this.grid = grid
        index.clear()
        for ((i, it) in list.withIndex()) index[it.path] = i
        names = arrayOfNulls(list.size)
        subs = arrayOfNulls(list.size)
        dateWords = arrayOfNulls(list.size)
        endings = arrayOfNulls(list.size)
        for (n in blocks) n?.discardDisplayList()
        blocks = arrayOfNulls((lines + BLOCK - 1) / BLOCK)
        blockOk = BooleanArray(blocks.size)
        cascadeAt = if (cascade && Motion.on) clock.nowMs else if (rising) cascadeAt else 0L
        clock.rest()
        requestLayout()
        redrawAll()
    }

    val size get() = items.size

    // ---- Where things are ----

    private fun cellRect(i: Int, out: RectF): RectF {
        if (grid) {
            val line = i / 3
            val col = i % 3
            out.set((col * cellW).toFloat(), (line * lineH).toFloat(), ((col + 1) * cellW).toFloat(), ((line + 1) * lineH).toFloat())
        } else out.set(0f, (i * rowH).toFloat(), width.toFloat(), ((i + 1) * rowH).toFloat())
        return out
    }

    /** Where [i]'s tile sits, in this view. */
    private fun tileRect(i: Int, out: RectF): RectF {
        cellRect(i, out)
        if (grid) {
            val p = 6 * d
            out.set(out.left + p, out.top + p, out.right - p, out.top + p + (cellW - 2 * p))
        } else {
            val l = 6 * d
            val t = out.top + (rowH - tileLine) / 2f
            out.set(l, t, l + tileLine, t + tileLine)
        }
        return out
    }

    /** The screen the list is on: where rows are is said in its coordinates (as if it weren't scaled or moved). */
    var frame: View? = null

    /** Where row [i] is, in [frame]'s coordinates. */
    private fun frameRect(i: Int): RectF {
        val r = cellRect(i, RectF())
        val f = frame ?: rootView
        val at = Ui.rectIn(this, f)
        val s = if (width > 0) at.width() / width else 1f
        return RectF(at.left + r.left * s, at.top + r.top * s, at.left + r.right * s, at.top + r.bottom * s)
    }

    /** Where [path]'s row is on its screen, if it's in view; null if not. */
    fun spotOf(path: String): RectF? {
        val i = index[path] ?: return null
        if (!isAttachedToWindow || !isShown) return null
        val r = cellRect(i, RectF())
        if (seen(vis) && (r.bottom < vis[0] || r.top > vis[1])) return null
        return frameRect(i)
    }

    /** [path]'s row as it looks, drawn at 0,0 (a folder's glass carries it as it grows). */
    fun drawRowOf(path: String, c: Canvas): Boolean {
        val i = index[path] ?: return false
        val r = cellRect(i, RectF())
        c.save()
        c.translate(-r.left, -r.top)
        drawItem(c, i, 1f, pressed = false, force = true)
        c.restore()
        return true
    }

    fun rowSize(path: String): Pair<Int, Int>? {
        val i = index[path] ?: return null
        val r = cellRect(i, RectF())
        return r.width().toInt() to r.height().toInt()
    }

    private fun indexAt(x: Float, y: Float): Int {
        if (y < 0 || items.isEmpty()) return -1
        val line = (y / lineH).toInt()
        val i = if (grid) line * 3 + (x / cellW).toInt().coerceIn(0, 2) else line
        return if (i in items.indices) i else -1
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        val lh = if (grid) width / 3 + (46 * d).toInt() else rowH
        setMeasuredDimension(width, lines * lh)
    }

    // ---- The part of the list the screen shows ----

    private val vis = IntArray(2)
    private val atWin = IntArray(2)
    private val portWin = IntArray(2)
    private var bandTop = 0
    private var bandBottom = 0
    private var port: View? = null

    private fun seen(out: IntArray): Boolean {
        val sv = port ?: (generateSequence(parent) { it.parent }.firstOrNull { it is ScrollView } as? View)?.also { port = it }
            ?: return false
        if (sv.height == 0 || !isAttachedToWindow) return false
        // Where the list sits in what scrolls, by layout alone: a screen growing open (scaled small at first) or
        // sliding in would otherwise make the part showing look tiny, or somewhere else.
        var y = 0
        var v: View = this
        while (v.parent !== sv) { y += v.top; v = v.parent as? View ?: return false }
        out[0] = sv.scrollY - y
        out[1] = out[0] + sv.height
        return true
    }

    /** The list moved: once the screen nears the edge of what's drawn, the rows around it are drawn. */
    fun scrolled() {
        if (!seen(vis)) return
        val margin = (vis[1] - vis[0]) / 4
        if ((vis[0] < bandTop + margin && bandTop > 0) || (vis[1] > bandBottom - margin && bandBottom < height)) {
            keepBlocks = true
            invalidate()
            keepBlocks = false
        }
    }

    // ---- Rows kept drawn, 8 lines at a time ----

    private var blocks = arrayOfNulls<android.graphics.RenderNode>(0)
    private var blockOk = BooleanArray(0)
    private var keepBlocks = false
    private var still = false
    private val clock = Motion.Clock()
    private var cascadeAt = 0L
    // Where each row was before the list last changed (-1: new), and when it changed.
    private var morphFrom: IntArray? = null
    private var morphAt = 0L
    private val morphNow = RectF()
    private val morphWas = RectF()

    private fun redrawAll() {
        blockOk.fill(false)
        keepBlocks = true
        invalidate()
        keepBlocks = false
    }

    private fun redrawIndex(i: Int) {
        val b = (i / cols) / BLOCK
        if (b in blockOk.indices) blockOk[b] = false
        keepBlocks = true
        invalidate()
        keepBlocks = false
    }

    private fun redrawItem(path: String) { index[path]?.let { redrawIndex(it) } }

    override fun invalidate() {
        if (!keepBlocks) blockOk.fill(false)
        super.invalidate()
    }

    private fun block(b: Int): android.graphics.RenderNode {
        val node = blocks[b] ?: android.graphics.RenderNode("files").also { it.setClipToBounds(false); blocks[b] = it }
        if (blockOk[b] && node.hasDisplayList()) return node
        val fromLine = b * BLOCK
        val toLine = minOf(lines, fromLine + BLOCK)
        val top = fromLine * lineH
        node.setPosition(0, top, width, toLine * lineH)
        val rc = node.beginRecording()
        try {
            rc.translate(0f, -top.toFloat())
            for (i in fromLine * cols until minOf(items.size, toLine * cols)) drawItem(rc, i, 1f, pressed = i == pressed)
        } finally {
            node.endRecording()
        }
        blockOk[b] = true
        return node
    }

    /** Draws the blocks just beyond what's showing, one per idle moment, nearest first. */
    private val ahead = android.os.MessageQueue.IdleHandler {
        if (!still || width == 0 || !isAttachedToWindow || !isShown || items.isEmpty()) return@IdleHandler false
        if (!seen(vis)) return@IdleHandler false
        val h = vis[1] - vis[0]
        val lo = ((vis[0] - 2 * h).coerceAtLeast(0) / lineH) / BLOCK
        val hi = ((vis[1] + 2 * h).coerceAtMost(height - 1).coerceAtLeast(0) / lineH) / BLOCK
        val mid = (((vis[0] + vis[1]) / 2).coerceAtLeast(0) / lineH) / BLOCK
        for (k in 0..(hi - lo + 1)) {
            for (b in intArrayOf(mid + k, mid - k)) {
                if (b < lo || b > hi || b >= blocks.size || b < 0) continue
                if (!blockOk[b]) { drawingAhead = true; try { block(b) } finally { drawingAhead = false }; return@IdleHandler true }
            }
        }
        false
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        android.os.Looper.myQueue().removeIdleHandler(ahead)
        removeCallbacks(keptRedraw); redrawPosted = false
        for (n in blocks) n?.discardDisplayList()
        blockOk.fill(false)
        removeCallbacks(holdFire)
    }

    override fun onDraw(c: Canvas) = Perf.time({ "list draw" }) { drawList(c) }

    private fun drawList(c: Canvas) {
        if (!c.getClipBounds(clip) || items.isEmpty()) return
        if (pinchOn && c.isHardwareAccelerated) { drawPinch(c); return }
        // Only the rows near the screen are drawn (half a screen either side; idle moments draw further ahead).
        if (seen(vis)) {
            val h = (vis[1] - vis[0]) / 2
            bandTop = (vis[0] - h).coerceAtLeast(0)
            bandBottom = (vis[1] + h).coerceAtMost(height)
            if (clip.top < bandTop) clip.top = bandTop
            if (clip.bottom > bandBottom) clip.bottom = bandBottom
        } else { bandTop = 0; bandBottom = height }
        if (cachedWidth != width) { cachedWidth = width; names.fill(null); subs.fill(null); dateWords.fill(null); blockOk.fill(false) }
        val firstLine = (clip.top / lineH).coerceAtLeast(0)
        val since = clock.nowMs - cascadeAt
        if (cascadeAt > 0 && since < 900) {
            // Coming in: lines rise into place from the top down, one a moment after the other.
            val showFirst = (maxOf(clip.top, vis[0]) / lineH).coerceAtLeast(firstLine)
            var line = firstLine
            while (line < lines && line * lineH < clip.bottom) {
                val k = ((since - (line - showFirst).coerceAtLeast(0).coerceAtMost(12) * 26L) / 260f).coerceIn(0f, 1f)
                val a = 1f - (1f - k) * (1f - k) * (1f - k)
                c.save()
                c.translate(0f, 18 * d * (1f - a))
                for (i in line * cols until minOf(items.size, (line + 1) * cols)) drawItem(c, i, a, pressed = i == pressed)
                c.restore()
                line++
            }
            drawGlow(c)
            still = false
            redrawNextFrame()
            return
        }
        cascadeAt = 0L
        val mf = morphFrom
        if (mf != null) {
            val t = ((clock.nowMs - morphAt) / 320f).coerceIn(0f, 1f)
            if (t < 1f && mf.size == items.size) {
                val k = 1f - (1f - t) * (1f - t) * (1f - t)
                val now = morphNow
                val was = morphWas
                for (i in items.indices) {
                    cellRect(i, now)
                    val f = mf[i]
                    if (f >= 0) cellRect(f, was) else was.set(now)
                    val y = was.top + (now.top - was.top) * k
                    if (y > clip.bottom || y + lineH < clip.top) continue
                    c.save()
                    c.translate(was.left + (now.left - was.left) * k - now.left, y - now.top)
                    drawItem(c, i, if (f >= 0) 1f else k, pressed = false)
                    c.restore()
                }
                drawGlow(c)
                redrawNextFrame()
                return
            }
            morphFrom = null
        }
        if (c.isHardwareAccelerated && blocks.isNotEmpty()) {
            var b = firstLine / BLOCK
            while (b < blocks.size && b * BLOCK * lineH < clip.bottom) { c.drawRenderNode(block(b)); b++ }
        } else {
            var i = firstLine * cols
            while (i < items.size && (i / cols) * lineH < clip.bottom) { drawItem(c, i, 1f, pressed = i == pressed); i++ }
        }
        drawGlow(c)
        stepPicks()
        still = true
        android.os.Looper.myQueue().removeIdleHandler(ahead)
        android.os.Looper.myQueue().addIdleHandler(ahead)
    }

    // ---- Drawing one file ----

    private fun sub(it: Item): String = it.note ?: subOf?.invoke(it) ?: if (it.dir) {
        val n = it.count
        val many = when { n < 0 -> ""; n == 0 -> "Empty"; n == 1 -> "1 item"; else -> "$n items" }
        if (grid || dates) many else listOf(many, Ago.say(it.modified)).filter { s -> s.isNotEmpty() }.joinToString(" · ")
    } else if (grid) Sizes.words(it.size)
    else if (showWhere) "${Sizes.words(it.size)} · ${Folders.nameOf(it.file.parentFile ?: it.file)}"
    else if (dates) Sizes.words(it.size)
    else "${Sizes.words(it.size)} · ${Ago.say(it.modified)}"

    private val datePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; color = Retro.DIM; fontFeatureSettings = "tnum"; textAlign = Paint.Align.RIGHT }

    // Where one row and its picture go (made once, filled in for each row as it's drawn).
    private val cellR = RectF()
    private val tileR = RectF()

    private fun drawItem(c: Canvas, i: Int, alpha: Float, pressed: Boolean, force: Boolean = false) {
        val it = items[i]
        if (!force && it.path == lifted) return
        val a = (255 * alpha).toInt()
        val cell = cellRect(i, cellR)
        val on = it.path in picked
        val pk = pickK(it.path, on)
        if (pk > 0.01f) {
            pressPaint.color = Retro.withAlpha(Retro.MUSTARD, 0.1f * alpha * pk)
            if (grid) { tileRect(i, rf); rf.inset(-4 * d, -4 * d); c.drawRoundRect(rf, 22 * d, 22 * d, pressPaint) }
            else { rf.set(cell.left + 2 * d, cell.top + 2 * d, cell.right - 2 * d, cell.bottom - 2 * d); c.drawRoundRect(rf, 20 * d, 20 * d, pressPaint) }
        }
        if (it.path == dropOn) {
            // Files held over it: it lights in teal, ready to take them.
            val r = if (grid) 22 * d else 20 * d
            if (grid) { tileRect(i, rf); rf.inset(-4 * d, -4 * d) } else rf.set(cell.left + 2 * d, cell.top + 2 * d, cell.right - 2 * d, cell.bottom - 2 * d)
            pressPaint.color = Retro.withAlpha(Retro.TEAL, 0.2f * alpha)
            c.drawRoundRect(rf, r, r, pressPaint)
            rimPaint.color = Retro.withAlpha(Retro.TEAL, 0.85f * alpha)
            rimPaint.strokeWidth = 1.6f * d
            c.drawRoundRect(rf, r, r, rimPaint)
            rimPaint.strokeWidth = d
        }
        if (pressed) {
            // A soft light under the thumb.
            pressPaint.color = Retro.withAlpha(Retro.INK, 0.06f * alpha)
            if (grid) { tileRect(i, rf); rf.inset(-3 * d, -3 * d); c.drawRoundRect(rf, 22 * d, 22 * d, pressPaint) }
            else { rf.set(cell.left + 2 * d, cell.top + 2 * d, cell.right - 2 * d, cell.bottom - 2 * d); c.drawRoundRect(rf, 20 * d, 20 * d, pressPaint) }
        }
        val tile = tileRect(i, tileR)
        // Picked in the grid, a tile draws in a little, like a photo set aside.
        if (grid && pk > 0f) tile.inset(7 * d * pk, 7 * d * pk)
        drawTile(c, it, tile, if (grid) 18 * d else 14 * d, alpha)
        if (pk > 0.01f) drawCheck(c, tile, if (grid) 18 * d else 14 * d, alpha * pk.coerceAtMost(1f), pickK(it.path, on, pop = true))
        namePaint.textSize = (if (grid) 13.5f else 16f) * d * resources.configuration.fontScale.coerceAtMost(1.3f)
        subPaint.textSize = (if (grid) 11.5f else 13f) * d * resources.configuration.fontScale.coerceAtMost(1.3f)
        namePaint.alpha = a
        subPaint.alpha = (a * 0.92f).toInt()
        if (grid) {
            val w = cell.width() - 12 * d
            val name = names[i] ?: TextUtils.ellipsize(it.name, namePaint, w, TextUtils.TruncateAt.MIDDLE).also { s -> names[i] = s }
            val s = subs[i] ?: TextUtils.ellipsize(sub(it), subPaint, w, TextUtils.TruncateAt.END).also { s -> subs[i] = s }
            namePaint.textAlign = Paint.Align.CENTER
            subPaint.textAlign = Paint.Align.CENTER
            val cx = cell.centerX()
            c.drawText(name, 0, name.length, cx, tile.bottom + 20 * d, namePaint)
            c.drawText(s, 0, s.length, cx, tile.bottom + 37 * d, subPaint)
        } else {
            val x = tile.right + 14 * d
            var w = cell.right - x - 12 * d
            if (dates && subOf == null) {
                // The date, quiet on the right of the name's line; the name makes room for it.
                val day = dateWords[i] ?: Ago.short(it.modified).also { s -> dateWords[i] = s }
                datePaint.textSize = 12f * d * resources.configuration.fontScale.coerceAtMost(1.3f)
                datePaint.alpha = (a * 0.85f).toInt()
                c.drawText(day, cell.right - 14 * d, cell.centerY() - 3 * d, datePaint)
                w -= datePaint.measureText(day) + 12 * d
            }
            val name = names[i] ?: TextUtils.ellipsize(it.name, namePaint, w, TextUtils.TruncateAt.MIDDLE).also { s -> names[i] = s }
            val s = subs[i] ?: TextUtils.ellipsize(sub(it), subPaint, w, TextUtils.TruncateAt.END).also { s -> subs[i] = s }
            namePaint.textAlign = Paint.Align.LEFT
            subPaint.textAlign = Paint.Align.LEFT
            val mid = cell.centerY()
            c.drawText(name, 0, name.length, x, mid - 3 * d, namePaint)
            c.drawText(s, 0, s.length, x, mid + 16 * d, subPaint)
        }
    }

    /** A file's tile: its picture when it has one, else its kind's glyph in a well of its colour. */
    private fun drawTile(c: Canvas, it: Item, r: RectF, rad: Float, alpha: Float) {
        var bmp: Bitmap? = if (Thumbs.can(it)) Thumbs.get(it, thumbPx, this, later = drawingAhead) { b -> if (b != null) { altOk = false; if (Motion.on) { thumbAt[it.path] = clock.nowMs; redrawNextFrame() }; redrawItem(it.path) } } else null
        // A picture that's just arrived fades in over the kind's glyph (or over the same picture at another
        // size, which stands in while this one is made: lines to the grid, say), rather than popping in.
        val fade = thumbAt[it.path]?.let { at -> ((clock.nowMs - at) / 220f).coerceIn(0f, 1f) } ?: 1f
        val stand = if (bmp == null || fade < 1f) Thumbs.any(it)?.takeIf { b -> b !== bmp } else null
        if (bmp == null && stand != null) { bmp = stand }
        else if (bmp != null && fade < 1f) {
            if (stand != null) drawPic(c, it, stand, r, rad, alpha) else drawWell(c, it, r, rad, alpha * (1f - fade))
        }
        if (bmp != null) {
            val fade = if (bmp === stand) 1f else fade
            val alpha = alpha * fade
            drawPic(c, it, bmp, r, rad, alpha, rim = false)
            // A thin light at its edge, so a dark photo still reads as a tile.
            rimPaint.color = Retro.withAlpha(Retro.INK, 0.1f * alpha)
            c.drawRoundRect(r.left + d / 2, r.top + d / 2, r.right - d / 2, r.bottom - d / 2, rad, rad, rimPaint)
            if (it.kind == Kind.VIDEO) {
                // A small play mark over a video's frame.
                val s = r.width() * 0.3f
                wellPaint.color = Retro.withAlpha(0xFF000000.toInt(), 0.45f * alpha)
                c.drawCircle(r.centerX(), r.centerY(), s / 2, wellPaint)
                inkPaint.color = Retro.withAlpha(0xFFFFFFFF.toInt(), alpha)
                inkPaint.strokeWidth = 1.6f * d
                Glyphs.draw(c, Glyphs.G.PLAY, r.centerX() + s * 0.04f, r.centerY(), s * 0.6f, inkPaint)
            }
            return
        }
        drawWell(c, it, r, rad, alpha)
    }

    /** [bmp] filling [r], rounded ([rim]: with the thin light at its edge). */
    private fun drawPic(c: Canvas, it: Item, bmp: Bitmap, r: RectF, rad: Float, alpha: Float, rim: Boolean = true) {
        c.save()
        clipPath.reset()
        clipPath.addRoundRect(r, rad, rad, Path.Direction.CW)
        c.clipPath(clipPath)
        src.set(0, 0, bmp.width, bmp.height)
        picPaint.alpha = (255 * alpha).toInt()
        c.drawBitmap(bmp, src, r, picPaint)
        c.restore()
        if (rim) {
            rimPaint.color = Retro.withAlpha(Retro.INK, 0.1f * alpha)
            c.drawRoundRect(r.left + d / 2, r.top + d / 2, r.right - d / 2, r.bottom - d / 2, rad, rad, rimPaint)
        }
    }

    /** No picture (yet): the kind's glyph in a well of its colour. */
    private fun drawWell(c: Canvas, it: Item, r: RectF, rad: Float, alpha: Float) {
        val col = if (it.tone != 0) it.tone else it.kind.color
        wellPaint.color = Retro.withAlpha(col, 0.15f * alpha)
        c.drawRoundRect(r, rad, rad, wellPaint)
        rimPaint.color = Retro.withAlpha(col, 0.22f * alpha)
        c.drawRoundRect(r.left + d / 2, r.top + d / 2, r.right - d / 2, r.bottom - d / 2, rad, rad, rimPaint)
        inkPaint.color = Retro.withAlpha(col, alpha)
        inkPaint.strokeWidth = (if (grid) 2.2f else 1.9f) * d
        Glyphs.draw(c, it.mark ?: it.kind.glyph, r.centerX(), r.centerY(), r.width() * (if (grid) 0.36f else 0.5f), inkPaint)
        if (grid && !it.dir) {
            // In the grid, a file with no picture says what it is: its ending, small, under the glyph.
            val i = index[it.path] ?: -1
            val ext = endings.getOrNull(i) ?: Kind.ext(it.name).uppercase().take(5).also { e -> if (i in endings.indices) endings[i] = e }
            if (ext.isNotEmpty()) {
                subPaint.textAlign = Paint.Align.CENTER
                subPaint.textSize = 10.5f * d
                val was = subPaint.color
                subPaint.color = Retro.withAlpha(col, 0.85f * alpha)
                subPaint.letterSpacing = 0.12f
                c.drawText(ext, r.centerX(), r.bottom - 12 * d, subPaint)
                subPaint.letterSpacing = 0f
                subPaint.color = was
            }
        }
    }

    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    /** Picked: a mustard ring round the tile and a round check at its corner. */
    private fun drawCheck(c: Canvas, r: RectF, rad: Float, alpha: Float, grow: Float = 1f) {
        rimPaint.color = Retro.withAlpha(Retro.MUSTARD, alpha)
        rimPaint.strokeWidth = 2.2f * d
        c.drawRoundRect(r.left + d, r.top + d, r.right - d, r.bottom - d, rad, rad, rimPaint)
        rimPaint.strokeWidth = d
        val cr = (if (grid) 13f else 10f) * d * grow.coerceAtLeast(0f)
        val cx = r.right - (if (grid) 13f else 10f) * d * 0.55f
        val cy = r.top + (if (grid) 13f else 10f) * d * 0.55f
        checkPaint.style = Paint.Style.FILL
        checkPaint.color = Retro.withAlpha(Retro.MUSTARD, alpha)
        c.drawCircle(cx, cy, cr, checkPaint)
        checkPaint.style = Paint.Style.STROKE
        checkPaint.strokeWidth = 2f * d
        checkPaint.color = Retro.withAlpha(Retro.BG, alpha)
        Glyphs.draw(c, Glyphs.G.CHECK, cx, cy, cr * 1.3f, checkPaint)
    }

    // ---- Touch: tap to open, hold for the menu (and slide onto a choice) ----

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var pressed = -1
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var held: Held? = null
    private var fired = false

    private val holdFire = Runnable {
        val i = pressed
        if (i !in items.indices) return@Runnable
        fired = true
        parent?.requestDisallowInterceptTouchEvent(true)
        pressed = -1
        redrawIndex(i)
        held = onHold(items[i], frameRect(i), lastX, lastY)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (pinchTouch(e)) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val i = indexAt(e.x, e.y)
                if (i < 0) return false
                held = null; fired = false
                downX = e.rawX; downY = e.rawY; lastX = e.rawX; lastY = e.rawY
                pressed = i
                redrawIndex(i)
                postDelayed(holdFire, Motion.HOLD_MS)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                lastX = e.rawX; lastY = e.rawY
                val h = held
                if (h != null) h.track(e.rawX, e.rawY, false)
                else if (!fired && pressed >= 0 && hypot(e.rawX - downX, e.rawY - downY) > slop) unpress()
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(holdFire)
                val h = held
                if (h != null) h.track(e.rawX, e.rawY, true)
                else if (!fired && pressed in items.indices) {
                    val i = pressed
                    unpress()
                    Buzz.buzz(this, Buzz.Kind.TICK)
                    onOpen(items[i], frameRect(i))
                }
                held = null
            }
            MotionEvent.ACTION_CANCEL -> { unpress(); held?.cancel(); held = null }
        }
        return true
    }

    private fun unpress() {
        removeCallbacks(holdFire)
        val i = pressed
        pressed = -1
        if (i >= 0) redrawIndex(i)
    }

    // ---- Pinching between lines and the grid ----
    //
    // As in a photo gallery: the fingers draw the list as it is smaller (or bigger) about the point between
    // them as it fades, while the other layout comes in from bigger (or smaller) and settles, the file under
    // the fingers staying under them. Both are kept drawn once (RenderNodes); each frame only moves them.

    /** Pinched all the way and let go: true for the grid, false for lines. The screen keeps it and calls [set]. */
    var onPinch: ((Boolean) -> Unit)? = null
    private var pinchOn = false
    private var fingers = false
    /** This touch became a pinch (so lifting it opens nothing). */
    private var pinched = false
    private var clippedBefore = true
    private var pinchK = 0f
    private var span0 = 0f
    private var fx = 0f
    private var fy = 0f
    private var anchor = 0
    /** How far down the other layout is drawn from where it would be at the top of this view. */
    private var altShift = 0f
    /** Where the page should be scrolled once the other layout is the list. */
    private var altScroll = 0
    private var curNode: android.graphics.RenderNode? = null
    private var altNode: android.graphics.RenderNode? = null
    private var altOk = false
    private var altNames = arrayOfNulls<CharSequence>(0)
    private var altSubs = arrayOfNulls<CharSequence>(0)
    private var altDates = arrayOfNulls<String>(0)
    private var pinchRun: Motion.Runner? = null
    private val pinchR = RectF()
    private val childWin = IntArray(2)

    /** Lines to the grid shows more at once: the fingers come together. */
    private val zoomOut get() = !grid

    /** Draws [block] as the other layout would (the grid for lines, or lines for the grid). */
    private fun <T> asOther(block: () -> T): T {
        val g = grid; val n = names; val su = subs; val dw = dateWords
        grid = !g; names = altNames; subs = altSubs; dateWords = altDates
        try { return block() } finally {
            altNames = names; altSubs = subs; altDates = dateWords
            grid = g; names = n; subs = su; dateWords = dw
        }
    }

    private fun pinchTouch(e: MotionEvent): Boolean {
        if (onPinch == null) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pinched = false; return false }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (e.pointerCount != 2 || items.isEmpty() || width == 0) return pinchOn
                // A hold or tap that was starting is let go; the page doesn't scroll under the fingers.
                removeCallbacks(holdFire); unpress()
                held?.cancel(); held = null; fired = true; pinched = true
                parent?.requestDisallowInterceptTouchEvent(true)
                span0 = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)).coerceAtLeast(1f)
                if (!pinchOn) {
                    fx = (e.getX(0) + e.getX(1)) / 2f
                    fy = (e.getY(0) + e.getY(1)) / 2f
                    beginPinch()
                } else span0 /= pinchSpanFor(pinchK)
                pinchRun?.cancel(); pinchRun = null
                fingers = true
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!fingers || e.pointerCount < 2) return pinched
                val span = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
                val k = kFor(span / span0)
                if (k != pinchK) {
                    // A tick as it passes the point where letting go would keep it.
                    pinchK = k
                    moveAbove(k)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (fingers) { fingers = false; settlePinch(if (pinchK >= KEEP) 1f else 0f) }
                return pinched
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (fingers) { fingers = false; settlePinch(if (pinchK >= KEEP && e.actionMasked == MotionEvent.ACTION_UP) 1f else 0f) }
                if (pinched) { pressed = -1; held = null; return true }
                return false
            }
        }
        return pinched
    }

    /** How far along (0 as it is, 1 the other layout) a pinch of [scale] is. */
    private fun kFor(scale: Float): Float =
        if (zoomOut) ((1f - scale) / 0.45f).coerceIn(0f, 1f) else ((scale - 1f) / 0.8f).coerceIn(0f, 1f)
    /** The other way round: the pinch that gives [k] (to carry on when a finger comes back). */
    private fun pinchSpanFor(k: Float): Float = if (zoomOut) 1f - 0.45f * k else 1f + 0.8f * k

    private fun beginPinch() {
        pinchOn = true
        pinchK = 0f
        // The file under the fingers stays under them.
        anchor = indexAt(fx.coerceIn(0f, width - 1f), fy.coerceIn(0f, height - 1f)).let { if (it < 0) items.size - 1 else it }
        val now = cellRect(anchor, pinchR).centerY()
        val then = asOther { cellRect(anchor, pinchR).centerY() }
        var shift = now - then
        // Where the page will be scrolled to then (not past either end), so the last frame is the list as it'll be.
        val sv = port as? ScrollView
        val child = sv?.getChildAt(0) as? android.view.ViewGroup
        val inner = child?.getChildAt(0)
        if (sv != null && child != null && inner != null) {
            val grow = asOther { lines * lineH } - height
            val room = sv.height - sv.paddingTop - sv.paddingBottom
            val was = inner.height + child.paddingTop + child.paddingBottom
            val most = (was + grow - room).coerceAtLeast(0)
            val want = (sv.scrollY - shift).toInt().coerceIn(0, most)
            // A short page sits low (its words just above the list): it settles lower or higher as the list changes height.
            val low = if (bottomHeld(child)) (room - was - grow).coerceAtLeast(0) - (room - was).coerceAtLeast(0) else 0
            shift = (sv.scrollY - want + low).toFloat()
            altScroll = want
        } else altScroll = -1
        altShift = shift
        // The other layout's words afresh: the last pinch's were for the other way round (and would pop on letting go).
        altNames = arrayOfNulls(items.size); altSubs = arrayOfNulls(items.size); altDates = arrayOfNulls(items.size)
        altOk = false
        // What's drawn past the list's own bottom (the other layout can be taller) isn't cut off.
        (parent as? android.view.ViewGroup)?.let { clippedBefore = it.clipChildren; it.clipChildren = false }
        invalidate()
    }

    private fun bottomHeld(v: android.view.ViewGroup) = v is android.widget.LinearLayout && (v.gravity and android.view.Gravity.VERTICAL_GRAVITY_MASK) == android.view.Gravity.BOTTOM

    /** What sits above the list (its folder's name) goes where it will be, as the pinch goes, so it never jumps. */
    private fun moveAbove(k: Float) {
        val p = parent as? android.view.ViewGroup ?: return
        val e = k * k * (3f - 2f * k)
        val y = if (pinchOn) altShift * e else 0f
        for (i in 0 until p.indexOfChild(this)) p.getChildAt(i).translationY = y
    }

    private fun drawPinch(c: Canvas) {
        seen(vis)
        val h = (vis[1] - vis[0]).toFloat()
        // Everything that can come into view while the layouts are drawn smaller (down to 3/4).
        val lo = fy + (vis[0] - fy) / 0.75f - 0.1f * h
        val hi = fy + (vis[1] - fy) / 0.75f + 0.1f * h
        val cur = curNode ?: android.graphics.RenderNode("now").also { it.setClipToBounds(false); curNode = it }
        run {
            cur.setPosition(0, 0, width, height)
            val rc = cur.beginRecording()
            try {
                if (cachedWidth != width) { cachedWidth = width; names.fill(null); subs.fill(null); dateWords.fill(null); blockOk.fill(false) }
                var b = ((lo.coerceAtLeast(0f)) / lineH).toInt() / BLOCK
                while (b < blocks.size && b * BLOCK * lineH < hi) { rc.drawRenderNode(block(b)); b++ }
            } finally { cur.endRecording() }
        }
        val alt = altNode ?: android.graphics.RenderNode("then").also { it.setClipToBounds(false); altNode = it }
        if (!altOk || !alt.hasDisplayList()) {
            alt.setPosition(0, 0, width, height)
            val rc = alt.beginRecording()
            try {
                rc.translate(0f, altShift)
                asOther {
                    val first = (((lo - altShift).coerceAtLeast(0f)) / lineH).toInt()
                    var i = first * cols
                    while (i < items.size && (i / cols) * lineH < hi - altShift) { drawItem(rc, i, 1f, pressed = false); i++ }
                }
            } finally { alt.endRecording() }
            altOk = true
        }
        // The one going fades as it shrinks (or grows) away; the one coming settles to its own size.
        val k = pinchK
        val e = k * k * (3f - 2f * k)
        val sCur = if (zoomOut) 1f - 0.25f * k else 1f + 0.33f * k
        val sAlt = if (zoomOut) 1.33f - 0.33f * k else 0.75f + 0.25f * k
        pinchLayer(c, cur, sCur, 1f - e)
        pinchLayer(c, alt, sAlt, e)
        stepPicks()
    }

    /** One of the two layouts, sized about the fingers and as faint as it is just now. */
    private fun pinchLayer(c: Canvas, n: android.graphics.RenderNode, scale: Float, alpha: Float) {
        n.setPivotX(fx); n.setPivotY(fy)
        n.setScaleX(scale); n.setScaleY(scale)
        n.setAlpha(alpha)
        if (alpha > 0.003f) c.drawRenderNode(n)
    }

    /** Let go: on to the other layout ([to] 1) or back to this one (0), gliding. */
    private fun settlePinch(to: Float) {
        pinchRun?.cancel()
        val s = Motion.settle(pinchK)
        s.to(to)
        pinchRun = Motion.run(this, s, { v -> pinchK = v.coerceIn(0f, 1f); moveAbove(pinchK); invalidate() }) {
            pinchRun = null
            if (to >= 1f) commitPinch() else endPinch()
        }
    }

    private fun endPinch() {
        pinchOn = false
        pinchK = 0f
        moveAbove(0f)
        curNode?.discardDisplayList(); altNode?.discardDisplayList()
        (parent as? android.view.ViewGroup)?.clipChildren = clippedBefore
        redrawAll()
    }

    /** The other layout becomes the list, scrolled so nothing moves; if the page couldn't, it glides the rest. */
    private fun commitPinch() {
        val a = anchor
        getLocationInWindow(atWin)
        val drawn = atWin[1] + asOther { cellRect(a, pinchR).centerY() } + altShift
        val sv = port as? ScrollView
        val scroll = altScroll
        endPinch()
        onPinch?.invoke(!grid)
        viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                viewTreeObserver.removeOnPreDrawListener(this)
                if (sv != null && scroll >= 0) sv.scrollTo(0, scroll)
                val i = a.coerceAtMost(items.size - 1)
                if (i < 0) return true
                getLocationInWindow(atWin)
                val off = drawn - (atWin[1] + cellRect(i, pinchR).centerY())
                if (Motion.on && kotlin.math.abs(off) > 1f) {
                    translationY = off
                    val sp = Motion.settle(off)
                    sp.to(0f)
                    Motion.run(this@FileList, sp, { v -> translationY = v })
                }
                scrolled()
                return true
            }
        })
    }

    /**
     * For screenshots (debug builds only): two pretend fingers pinch the list [to] of the way to the other
     * layout over [overMs], and let go if [letGo].
     */
    fun demoPinch(to: Float, overMs: Long, letGo: Boolean) {
        if (!seen(vis) || items.isEmpty()) return
        val cx = width / 2f
        val cy = ((vis[0] + vis[1]) / 2f).coerceIn(0f, height - 1f)
        val far = 260f
        val near = far * pinchSpanFor(to)
        val t0 = android.os.SystemClock.uptimeMillis()
        fun ev(action: Int, n: Int, gap: Float, at: Long): MotionEvent {
            val props = Array(n) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val coords = Array(n) { i -> MotionEvent.PointerCoords().apply { x = cx; y = cy + (if (i == 0) -gap / 2 else gap / 2); pressure = 1f; size = 1f } }
            return MotionEvent.obtain(t0, at, action, n, props, coords, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        }
        fun send(m: MotionEvent) { onTouchEvent(m); m.recycle() }
        send(ev(MotionEvent.ACTION_DOWN, 1, far, t0))
        send(ev(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, far, t0 + 16))
        val step = object : Runnable {
            override fun run() {
                val now = android.os.SystemClock.uptimeMillis()
                val k = if (overMs <= 0) 1f else ((now - t0) / overMs.toFloat()).coerceIn(0f, 1f)
                send(ev(MotionEvent.ACTION_MOVE, 2, far + (near - far) * k, now))
                if (k < 1f) { postOnAnimation(this); return }
                if (letGo) {
                    send(ev(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, near, now + 16))
                    send(ev(MotionEvent.ACTION_UP, 1, near, now + 32))
                }
            }
        }
        postOnAnimation(step)
    }

    companion object {
        const val BLOCK = 8
        /** How far a pinch must go to keep the other layout when let go. */
        const val KEEP = 0.35f
    }
}
