package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

/**
 * What a living background is drawn with, after Chime's skies: washes of light, soft glows, stars, specks
 * drifting up or down, and bands of colour with slowly moving edges. Everything is worked out from the
 * time, so nothing is kept per speck and nothing is made as it draws; colours are the house palette's
 * (or the wallpaper's), given by whoever draws. Nothing in here knows about files: the siblings can share it.
 */
class Sky(private val d: Float) {
    var w = 0f
        private set
    var h = 0f
        private set

    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val path = Path()

    fun size(w: Int, h: Int) { this.w = w.toFloat(); this.h = h.toFloat() }

    /** A steady 0..1 for speck [i]'s [salt]th property: the same every frame, so nothing is stored. */
    fun hash(i: Int, salt: Int): Float {
        var x = i * 374761393 + salt * 668265263
        x = (x xor (x ushr 13)) * 1274126177
        x = x xor (x ushr 16)
        return (x and 0xFFFFFF) / 16777216f
    }

    /**
     * One colour fading up or down the screen, kept: its gradient is made again only when the colour
     * changes, and moved to where it's wanted with a matrix. [alphas] at [stops] say how it fades.
     */
    class Tone(private val alphas: FloatArray, private val stops: FloatArray) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val m = Matrix()
        private var shader: Shader? = null
        private var made = 0
        private var once = false
        private val colors = IntArray(alphas.size)

        /** The paint for [color] running from [top] to [bottom] (either way up), [a] strong. */
        fun at(color: Int, top: Float, bottom: Float, a: Float): Paint {
            val solid = color or 0xFF000000.toInt()
            if (!once || made != solid) {
                once = true
                made = solid
                for (i in colors.indices) colors[i] = Retro.withAlpha(solid, alphas[i])
                shader = LinearGradient(0f, 0f, 0f, 1f, colors, stops, Shader.TileMode.CLAMP)
            }
            m.setScale(1f, bottom - top)
            m.postTranslate(0f, top)
            shader?.setLocalMatrix(m)
            paint.shader = shader
            paint.alpha = (255 * a).toInt().coerceIn(0, 255)
            return paint
        }

        companion object {
            /** Strongest at the start, gone by the end. */
            fun fading() = Tone(floatArrayOf(1f, 0.45f, 0f), floatArrayOf(0f, 0.5f, 1f))
            /** Bright along its top edge, thinner under it (a stripe of a 70s sunset). */
            fun stripe() = Tone(floatArrayOf(1f, 0.62f, 0.42f), floatArrayOf(0f, 0.4f, 1f))
            /** Nothing at either edge, most in the middle (a current, a glow along a line). */
            fun middle() = Tone(floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, 0.5f, 1f))
        }
    }

    /** A wash of [color] across the screen, full at [from] and gone by [to] (above or below it). */
    fun wash(c: Canvas, tone: Tone, color: Int, a: Float, from: Float, to: Float) {
        if (a <= 0.003f) return
        c.drawRect(0f, minOf(from, to), w, maxOf(from, to), tone.at(color, from, to, a))
    }

    private val softGlow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val softShaders = HashMap<Int, RadialGradient>()
    private val softAt = Matrix()

    /** A glow fading smoothly out from [x], [y] to nothing at [r] (a gradient per colour, made once and placed). */
    fun soft(c: Canvas, x: Float, y: Float, r: Float, color: Int, a: Float) {
        if (a <= 0.003f || r <= 0f) return
        val solid = color or 0xFF000000.toInt()
        var sh = softShaders[solid]
        if (sh == null) {
            if (softShaders.size > 12) softShaders.clear()
            sh = RadialGradient(0f, 0f, 1f, intArrayOf(solid, Retro.withAlpha(solid, 0.45f), Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            softShaders[solid] = sh
        }
        softAt.setScale(r, r)
        softAt.postTranslate(x, y)
        sh.setLocalMatrix(softAt)
        softGlow.shader = sh
        softGlow.alpha = (255 * (a * 1.3f).coerceIn(0f, 1f)).toInt()
        c.drawCircle(x, y, r, softGlow)
    }

    /** [n] stars between [top] and [bottom], twinkling, fainter the lower they are. */
    fun stars(c: Canvas, t: Float, a: Float, n: Int, top: Float, bottom: Float) {
        val span = bottom - top
        if (a <= 0.003f || span <= 4 * d) return
        for (i in 0 until n) {
            val x = hash(i, 1) * w
            val q = hash(i, 2)
            val tw = 0.5f + 0.5f * sin(t * (0.6f + 1.8f * hash(i, 3)) + hash(i, 4) * 6.28f)
            dot.color = Retro.withAlpha(Retro.INK, a * (1f - q * 0.6f) * (0.18f + 0.62f * tw))
            c.drawCircle(x, top + q * span, (0.7f + 1.1f * hash(i, 5)) * d, dot)
        }
    }

    /**
     * [n] specks drifting from [from] to [to] (down the screen, or up it: embers), each swaying a little,
     * coming out of nothing and slowing as it settles. [phase] is how far along they all are, carried on by
     * whoever draws at the speed of the moment. Their colour runs between [toneA] and [toneB]; the first
     * [bright] of them glow more.
     */
    fun specks(c: Canvas, phase: Float, t: Float, a: Float, n: Int, from: Float, to: Float, toneA: Int, toneB: Int, bright: Int = 0) {
        if (a <= 0.003f) return
        val fall = to - from
        for (i in 0 until n) {
            val sp = 0.05f + 0.06f * hash(i, 41)
            val q = (phase * sp + hash(i, 42)) % 1f
            // Quick at first, slowing as it settles.
            val y = from + fall * q * (2f - q)
            val x = hash(i, 43) * w + 18 * d * sin(t * (0.3f + 0.5f * hash(i, 44)) + i * 1.3f)
            val life = (q / 0.12f).coerceAtMost(1f) * (1f - q * q)
            val lit = i < bright
            val tone = if (lit) Retro.blend(toneA, Color.WHITE, 0.3f) else Retro.blend(toneA, toneB, hash(i, 46))
            val r = (if (lit) 2.4f else 1f + 1.4f * hash(i, 47)) * d
            dot.color = Retro.withAlpha(tone, a * (if (lit) 0.2f else 0.07f) * life)
            c.drawCircle(x, y, r * 3.4f, dot)
            dot.color = Retro.withAlpha(tone, a * (if (lit) 0.9f else 0.42f) * life)
            c.drawCircle(x, y, r, dot)
        }
    }

    /** How far edge [i] is above or below its line at [x], -1.4 to 1.4: two slow waves, each edge a little behind the last. */
    fun wave(x: Float, t: Float, i: Float): Float {
        val f = 1.7f * PI.toFloat() / w.coerceAtLeast(1f)
        return sin(x * f + t * 0.42f + i * 0.5f) + 0.4f * sin(x * f * 2.3f - t * 0.3f + i * 1.3f)
    }

    /**
     * A band right across the screen between two moving edges: the upper at [y0] (edge [i0], swaying [amp0]),
     * the lower at [y1]. [lean] tips the upper edge (liquid sloshing: + lifts the left). Drawn with [paint].
     */
    fun band(c: Canvas, t: Float, y0: Float, i0: Float, amp0: Float, y1: Float, i1: Float, amp1: Float, paint: Paint, lean: Float = 0f) {
        path.rewind()
        for (s in 0..STEPS) {
            val x = w * s / STEPS
            val y = y0 + amp0 * wave(x, t, i0) + lean * (x / w - 0.5f) * 2f
            if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        for (s in STEPS downTo 0) {
            val x = w * s / STEPS
            path.lineTo(x, y1 + (if (amp1 == 0f) 0f else amp1 * wave(x, t, i1)))
        }
        path.close()
        c.drawPath(path, paint)
    }

    /** The line along a moving edge (a liquid's surface), [width] thick. */
    fun edge(c: Canvas, t: Float, y0: Float, i0: Float, amp0: Float, lean: Float, color: Int, width: Float) {
        path.rewind()
        for (s in 0..STEPS) {
            val x = w * s / STEPS
            val y = y0 + amp0 * wave(x, t, i0) + lean * (x / w - 0.5f) * 2f
            if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        line.color = color
        line.strokeWidth = width
        c.drawPath(path, line)
    }

    private companion object { const val STEPS = 24 }
}

/**
 * A living background behind a screen's words: the first thing in the screen, under its page. It fades in,
 * moves for a few seconds when the screen arrives (or something in it changes: [nudge]), then eases to
 * still, so a page that's looked at for a long time costs nothing. It moves only while its screen is on
 * top and showing and the phone allows animation; under a glass page it stops at once and that frame is
 * what's frosted. Drawn into one node; with [frosts], glass panels on the screen show it through them,
 * small and blurred ([Frost]). What it draws is [paint]'s, from [sky].
 */
@SuppressLint("ViewConstructor")
abstract class Scene(ctx: Context, private val screen: Screen, frosts: Boolean = false) : View(ctx) {
    protected val d = resources.displayMetrics.density
    protected val sky = Sky(d)
    private val clock = Motion.Clock()
    /** The whole sky, fading in the first time. */
    private val shown = Motion.gentle(0f)
    /** How lively it is: 1 just after arriving, easing to 0 (still). */
    private val live = Motion.gentle(0f)
    private var awakeUntil = 0L
    /** How long it moves after arriving or a nudge. */
    protected open val awakeMs get() = 5000L
    /** The sky's own time, in seconds: it runs only while the sky is lively, so going still never jumps. */
    private var t = 0f
    private var began = false
    /** A next frame is already on its way. */
    private var running = false
    private val node = android.graphics.RenderNode("sky")
    private val frost: Frost? = if (frosts) Frost(this) else null
    /** How much of the bottom is under the dock (nothing worth seeing is drawn there). */
    var foot = 0f
        set(v) { if (v != field) { field = v; invalidate() } }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    /** The screen is on top (again): the sky moves for a while. */
    fun go() = nudge()

    /** Something changed: it moves a while longer. */
    fun nudge() {
        awakeUntil = SystemClock.uptimeMillis() + awakeMs
        if (running) return
        clock.rest()
        postInvalidateOnAnimation()
    }

    /** How lively it is right now, 0 (still) to 1. */
    protected val lively: Float get() = live.value.coerceIn(0f, 1f)

    /** Draws the sky at its time [t], [a] strong. Nothing may be made in here. */
    protected abstract fun paint(c: Canvas, t: Float, a: Float)
    /** Moves the sky's own springs on by [dt] seconds; true while any is still moving. */
    protected open fun step(dt: Float, nowMs: Long): Boolean = false
    /** The phone allows no animation: everything is where it ends up. */
    protected open fun land() {}

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = sky.size(w, h)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        frost?.let { Frost.add(it) }
    }

    override fun onDetachedFromWindow() {
        frost?.let { Frost.remove(it) }
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        if (width == 0 || height == 0) return
        val ms = SystemClock.uptimeMillis()
        val may = Motion.on && isShown && screen.host.top() === screen
        var moving = false
        if (!Motion.on) {
            shown.snap(1f); live.snap(0f)
            land()
        } else if (may) {
            if (!began) { began = true; shown.to(1f); if (awakeUntil == 0L) awakeUntil = ms + awakeMs }
            val dt = clock.dt()
            val now = clock.nowMs
            live.to(if (ms < awakeUntil) 1f else 0f)
            moving = shown.step(dt, now)
            moving = live.step(dt, now) || moving
            moving = step(dt, now) || moving
            t += dt.coerceAtMost(0.1f) * lively
        }
        val a = shown.value.coerceIn(0f, 1f)
        if (c.isHardwareAccelerated) {
            // Drawn once into a node: shown here, and again small and blurred for the glass over it.
            node.setPosition(0, 0, width, height)
            val rc = node.beginRecording()
            try { Perf.time({ "sky" }) { paint(rc, t, a) } } finally { node.endRecording() }
            c.drawRenderNode(node)
            frost?.update(node)
        } else paint(c, t, a)
        running = may && (moving || ms < awakeUntil)
        if (running) postInvalidateOnAnimation() else clock.rest()
    }
}
