package com.theprobyte.files

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.RectF
import android.view.View
import android.view.ViewOutlineProvider

/**
 * A screen that has things to open (a folder's rows, home's buttons): where each one is on the screen,
 * and how it looks, so what opens can grow out of it and shrink back into it.
 */
interface Opener {
    /** Where [key] is on the screen now (in the window), or null if it isn't showing. */
    fun spotOf(key: String): RectF?
    /** Draws [key] as it looks now, at 0,0, the size of its spot; false if it can't. */
    fun drawSpot(key: String, c: Canvas): Boolean
    /** While something opened from [key] is over it, [key] isn't drawn where it was (null: all drawn). */
    fun lift(key: String?)
}

/**
 * Glass that grows out of what was tapped (a folder's row, home's Phone button), as a note grows out of
 * its card in Notes: the row is carried on the glass and fades into the page as it opens to the screen,
 * the screen behind frosting and stepping back. Back shrinks it into the row again, wherever that is now;
 * a back gesture pulls it aside, rounded, as the screen behind clears.
 */
@SuppressLint("ViewConstructor")
abstract class GrowScreen(host: MainActivity, key: String, private val from: RectF?, bottomAlign: Boolean = true) : Screen(host) {
    /** What it grew out of (and shrinks back into): a row's path, or a button's key. */
    var key = key
        private set
    protected val d = resources.displayMetrics.density
    /** Bottom-aligned by default: a short folder sits low, in thumb reach, its name above it (Notes' board). */
    protected val page = Page(context, bottomAlign)

    override val glass: Boolean get() = from != null

    private val grow = Motion.sheet(0f)
    private var growing: Motion.Runner? = null
    private val clip = RectF()
    private var clipR = 0f
    private val full = RectF()

    // The row, as it looked, carried on the glass while it grows and fading into the page.
    private val ghost = android.graphics.RenderNode("row")
    private var ghostW = 0f
    private var ghostA = 0f
    private var rimA = 0f
    /** How strong the glass's shadow is: none while it's clear, or it would show through as a dark smudge. */
    private var shade = 1f
    private val rim = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        shader = android.graphics.LinearGradient(0f, 0f, 0f, 1f, intArrayOf(0x66FFFFFF, 0x14FFFFFF, 0x0AFFFFFF), floatArrayOf(0f, 0.35f, 1f), android.graphics.Shader.TileMode.CLAMP)
    }
    private val rimM = android.graphics.Matrix()
    private val tint = android.graphics.Paint()
    private val seen = RectF()
    private val underM = android.graphics.Matrix()
    private var opened = false

    init {
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, o: Outline) {
                if (clip.isEmpty) o.setRect(0, 0, view.width, view.height)
                else o.setRoundRect(clip.left.toInt(), clip.top.toInt(), clip.right.toInt(), clip.bottom.toInt(), clipR)
                o.alpha = shade
            }
        }
    }

    /** It's in place (grown, or shown at once). */
    protected open fun landed() {}

    /** Now about something else (a photo swiped to): back shrinks it into that row instead, if it's showing. */
    protected fun rekey(k: String) {
        if (k == key) return
        key = k
        if (opened && from != null) (under as? Opener)?.lift(k)
    }

    /** Remembers how the row looks ([r]: where it is), to grow out of (or shrink back into). */
    private fun keep(r: RectF): Boolean {
        val o = under as? Opener
        val w = r.width().toInt()
        val h = r.height().toInt()
        if (o == null || w <= 0 || h <= 0) { ghostW = 0f; return false }
        ghost.setPosition(0, 0, w, h)
        val rc = ghost.beginRecording()
        val ok = try { o.drawSpot(key, rc) } finally { ghost.endRecording() }
        ghostW = if (ok) w.toFloat() else 0f
        return ok
    }

    /**
     * [k] 0 is the row, 1 the whole screen. [rb] is where the row sits; as the screen behind steps back and
     * forward again the row goes with it, so the glass follows it there every frame and lands exactly on it.
     */
    private fun frame(k: Float, rb: RectF) {
        val kk = k.coerceIn(-0.05f, 1.05f)
        val q = kk.coerceIn(0f, 1f)
        val b = under
        if (b != null) {
            underAt(q)
            underM.set(b.matrix)
            underM.mapRect(seen, rb)
            seen.offset((b.left - left).toFloat(), (b.top - top).toFloat())
        } else seen.set(rb)
        val r = seen
        full.set(0f, 0f, width.toFloat(), height.toFloat())
        clip.set(r.left + (full.left - r.left) * kk, r.top + (full.top - r.top) * kk, r.right + (full.right - r.right) * kk, r.bottom + (full.bottom - r.bottom) * kk)
        clipR = 22 * d * (1f - q) + 2 * d
        clipToOutline = kk < 1f
        // The page is the row grown up: it starts the row's width, where the row was, and opens out to the screen.
        if (width > 0) {
            val s = (clip.width() / width).coerceAtLeast(0.05f)
            page.pivotX = 0f; page.pivotY = 0f
            page.scaleX = s; page.scaleY = s
            page.translationX = clip.left
            page.translationY = clip.top
        }
        ghostA = if (ghostW > 0f) (1f - kk / 0.45f).coerceIn(0f, 1f) else 0f
        // With no row to become, the glass itself fades in near where it was tapped.
        alpha = if (ghostW > 0f) 1f else ((kk - 0.04f) / 0.36f).coerceIn(0f, 1f)
        // Near the row the glass clears, so what it lands as is the row itself over whatever is behind it (home's
        // sky, say), never a dark box round a heading's words.
        val t = (q / 0.3f).coerceAtMost(1f)
        val clear = if (ghostW > 0f) t * t * (3f - 2f * t) else 1f
        solid(clear)
        shade = if (ghostW > 0f) ((q - 0.3f) / 0.2f).coerceIn(0f, 1f) else 1f
        invalidateOutline()
        // Its words go with it, so they're never read over what's behind.
        page.alpha = ((kk - 0.06f) / 0.5f).coerceIn(0f, 1f) * clear
        // The glass's light comes in as it lifts off, so the first frame is the row exactly as it was.
        rimA = clear * (1f - q)
        // A pane of glass lifting off: a shadow while it travels, gone once it fills the screen.
        translationZ = 16 * d * 4f * q * (1f - q)
        invalidate()
    }

    /** How solid the glass is behind its page. */
    private fun solid(k: Float) { (background as? Backdrop)?.solid = k }

    /** The screen behind, [q] of the way back: frosted and stepped back as this one comes forward. */
    private fun underAt(q: Float) {
        val b = under ?: return
        Motion.frost(b, q)
        val sb = 1f - 0.07f * q.coerceIn(0f, 1f)
        b.scaleX = sb; b.scaleY = sb
    }

    /** Puts the page back to plain once it's in place (or the gesture takes over). */
    private fun settled() {
        page.scaleX = 1f; page.scaleY = 1f
        page.translationX = 0f; page.translationY = 0f
        page.alpha = 1f
        ghostA = 0f; rimA = 0f; shade = 1f
        solid(1f)
        translationZ = 0f
        alpha = 1f
        ghost.discardDisplayList()
        invalidate()
    }

    override fun dispatchDraw(c: Canvas) {
        if (rimA > 0f && !clip.isEmpty) {
            // A little light caught in the glass while it moves, so it reads apart from the screen behind.
            tint.color = Retro.withAlpha(Retro.INK, 0.05f * rimA)
            c.drawRoundRect(clip, clipR, clipR, tint)
        }
        super.dispatchDraw(c)
        if (ghostA > 0f && ghostW > 0f && !clip.isEmpty && c.isHardwareAccelerated) {
            ghost.alpha = ghostA
            val g = clip.width() / ghostW
            c.save()
            c.translate(clip.left, clip.top)
            c.scale(g, g)
            c.drawRenderNode(ghost)
            c.restore()
        }
        if (rimA > 0f && !clip.isEmpty) {
            rim.strokeWidth = 1.2f * d
            rimM.setScale(1f, clip.height().coerceAtLeast(1f))
            rimM.postTranslate(0f, clip.top)
            rim.shader.setLocalMatrix(rimM)
            rim.alpha = (255 * rimA).toInt()
            val h = rim.strokeWidth / 2
            c.drawRoundRect(clip.left + h, clip.top + h, clip.right - h, clip.bottom - h, clipR, clipR, rim)
        }
    }

    override fun onShown() {
        if (opened) { shownAgain(); return }
        opened = true
        val r = from
        if (r == null || under == null) { post { landed() }; return }
        keep(r)
        (under as? Opener)?.lift(key)
        page.alpha = 0f
        whenLaidOut {
            frame(0f, r)
            grow.snap(0f)
            grow.to(1f)
            // Drawn once into a layer while it grows, so each frame only moves pictures around; the
            // growing starts on the frame after the first, so it can't jump ahead.
            page.setLayerType(LAYER_TYPE_HARDWARE, null)
            postOnAnimation {
                growing = Motion.run(this, grow, { k -> frame(k, r) }, {
                    page.setLayerType(LAYER_TYPE_NONE, null); clip.setEmpty(); clipToOutline = false; settled(); landed()
                })
            }
        }
    }

    /** On top again (back from a screen opened over it). */
    protected open fun shownAgain() {}

    override fun leave(done: () -> Unit) {
        val o = under as? Opener
        val fin = { o?.lift(null); done() }
        val b = under ?: return fin()
        b.whenLaidOut {
            val r = o?.spotOf(key)
            if (r == null || !keep(r)) {
                // Nothing to go back into (it's scrolled away, or gone): it sinks away instead.
                ghostW = 0f
                solid(1f)
                val s = Motion.leave(0f)
                s.to(1f)
                growing?.cancel()
                val y0 = translationY
                setLayerType(LAYER_TYPE_HARDWARE, null)
                Motion.run(this, s, { k ->
                    alpha = 1f - k
                    translationY = y0 + k * 80 * d
                    underAt(1f - k)
                }, fin)
                return@whenLaidOut
            }
            growing?.cancel()
            val back = Motion.sheet(1f)
            back.to(0f)
            host.hideKeyboard()
            page.setLayerType(LAYER_TYPE_HARDWARE, null)
            // After a back swipe it's still pulled aside a little: it straightens up on the way down.
            val s0 = scaleX
            val x0 = translationX
            growing = Motion.run(this, back, { k ->
                val t = 1f - k.coerceIn(0f, 1f)
                val sc = s0 + (1f - s0) * t
                scaleX = sc; scaleY = sc
                translationX = x0 * (1f - t)
                frame(k, r)
            }, fin)
        }
    }

    /** For screenshots (debug builds only): held still [k] of the way open, as it is while going back. */
    fun demoPart(k: Float) {
        val r = (under as? Opener)?.spotOf(key) ?: return
        if (keep(r)) frame(k, r)
    }

    override fun backPull(p: Float, fromLeft: Boolean) {
        growing?.cancel()
        page.setLayerType(LAYER_TYPE_NONE, null)
        if (rimA > 0f || page.scaleX != 1f) settled()
        val s = 1f - 0.09f * p
        pivotX = width / 2f
        pivotY = height * 0.6f
        scaleX = s; scaleY = s
        translationX = (if (fromLeft) 1f else -1f) * p * 18 * d
        clip.set(0f, 0f, width.toFloat(), height.toFloat())
        clipR = 30 * d * p
        clipToOutline = p > 0f
        invalidateOutline()
        underAt(1f - 0.4f * p)
    }

    override fun backSettle() {
        val s = Motion.settle(0f)
        s.to(1f)
        val s0 = scaleX
        val x0 = translationX
        val r0 = clipR
        growing = Motion.run(this, s, { k ->
            val sc = s0 + (1f - s0) * k
            scaleX = sc; scaleY = sc
            translationX = x0 * (1f - k)
            clipR = r0 * (1f - k)
            invalidateOutline()
            underAt(0.6f + 0.4f * k)
        }, { clip.setEmpty(); clipToOutline = false })
    }
}

/** Runs [f] once this view has been laid out (at once if it already has). */
fun View.whenLaidOut(f: () -> Unit) {
    if (isLaidOut && width > 0) { f(); return }
    addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
            v.removeOnLayoutChangeListener(this)
            f()
        }
    })
    requestLayout()
}
