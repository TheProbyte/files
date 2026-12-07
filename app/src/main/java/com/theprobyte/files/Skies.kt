package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas

/**
 * Home's sky: what fills the phone, as soft bands of colour stacked up from a horizon, one per kind of
 * file in its own colour (apps and Android's own in grey at the bottom), each as thick as its share of
 * the phone, so the sky says what the ring says. What's free is dark sky above, with a few faint stars;
 * a nearly full phone is banded almost to the top, and warms to brick there. The bands' edges drift for
 * a few seconds when home arrives or what's on the phone changes, then lie still.
 */
@SuppressLint("ViewConstructor")
class HomeSky(ctx: Context, screen: Screen) : Scene(ctx, screen, frosts = true) {
    private val n = Fill.SIZE
    private val from = FloatArray(n)
    private val to = FloatArray(n)
    /** 0 → 1 as the bands go from how they were to how they are now (rising from nothing the first time). */
    private val k = Motion.gentle(1f)
    private var has = false
    private val stripes = Array(n) { Sky.Tone.stripe() }
    private val ground = Sky.Tone.fading()
    private val warm = Sky.Tone.fading()

    private fun part(i: Int): Float = from[i] + (to[i] - from[i]) * k.value.coerceIn(0f, 1f)

    /** What's on the phone now: the bands ease to their new thicknesses. */
    fun set(f: Fill) {
        var same = has
        for (i in 0 until n) if (kotlin.math.abs(f.parts[i] - to[i]) > 0.002f) same = false
        if (same) return
        for (i in 0 until n) { from[i] = part(i); to[i] = f.parts[i] }
        has = true
        k.snap(0f); k.to(1f)
        nudge()
    }

    override fun step(dt: Float, nowMs: Long): Boolean = k.step(dt, nowMs)
    override fun land() { k.snap(1f) }

    override fun paint(c: Canvas, t: Float, a: Float) {
        if (a <= 0.004f) return
        val h = sky.h
        // The horizon sits a little over half way down; a full phone reaches from there to the top.
        val horizon = h * 0.6f
        val span = horizon - h * 0.04f
        val amp = 6 * d
        var y = horizon
        var edge = 0f
        var used = 0f
        var first = true
        // From the bottom up: apps and Android's own, then the kinds, photos on top.
        for (j in 0 until n) {
            val i = n - 1 - j
            val p = part(i)
            if (p <= 0.0005f) continue
            used += p
            val color = if (i == n - 1) Retro.DIM else Fill.KINDS[i].color
            if (first) {
                // Under the horizon the lowest band thins away to nothing, so there's no line across the page.
                first = false
                sky.band(c, t, y, edge, amp, y + h * 0.12f, 0f, 0f, ground.at(color, y, y + h * 0.12f, a * BAND * 0.42f))
            }
            val top = y - maxOf(p * span, 3 * d)
            sky.band(c, t, top, edge + 1f, amp, y, edge, amp, stripes[i].at(color, top - amp, y + amp, a * BAND))
            y = top
            edge += 1f
        }
        // Nearly full: the top of what's there warms to brick.
        val over = ((used - 0.9f) / 0.1f).coerceIn(0f, 1f)
        if (over > 0f && !first) sky.band(c, t, y - 52 * d, 0f, 0f, y, edge, amp, warm.at(Retro.BRICK, y, y - 52 * d, a * 0.3f * over))
        // What's free: night, a few stars.
        sky.stars(c, t, a * 0.75f, 26, 0f, y - 14 * d)
    }

    private companion object { const val BAND = 0.24f }
}

/**
 * Room's sky: the page is a tank seen from the side. Its liquid stands as high up the page as the phone is
 * full, the kinds' colours running through it as soft currents; above it, clear dark. Past 90% the surface
 * glows brick. Opening, it rises with the bar and sloshes once as it lands; coming back after making room,
 * it drops to the new level. Still after a few seconds.
 */
@SuppressLint("ViewConstructor")
class TankSky(ctx: Context, screen: Screen) : Scene(ctx, screen) {
    private val n = Fill.SIZE
    private val parts = FloatArray(n)
    private var levelFrom = 0f
    private var levelTo = 0f
    private var has = false
    /** The level's way from where it was to where it is: the bar's own easy rise. */
    private val glide = Motion.Glide(900f)
    /** The surface tipping one way and back, twice and less each time, as the liquid lands. */
    private val slosh = Motion.Glide(2400f)
    private var tip = 1f
    private val body = Sky.Tone.stripe()
    private val glow = Sky.Tone.middle()
    private val currents = Array(n) { Sky.Tone.middle() }

    private val level: Float get() = levelFrom + (levelTo - levelFrom) * glide.value

    /** How full the phone is now, and with what. [rise]: from empty (the page opening). */
    fun set(f: Fill, rise: Boolean) {
        for (i in 0 until n) parts[i] = f.parts[i]
        val now = f.used.coerceIn(0f, 1f)
        if (has && !rise && kotlin.math.abs(now - levelTo) < 0.002f) return
        levelFrom = if (rise || !has) 0f else level
        levelTo = now
        has = true
        if (Motion.on) glide.start() else glide.end()
        nudge()
    }

    override fun step(dt: Float, nowMs: Long): Boolean {
        val was = glide.running
        val g = glide.step(dt)
        // Landed: it tips the way it was going and rocks back.
        if (was && !glide.running) { tip = if (levelTo < levelFrom) -1f else 1f; slosh.start() }
        return slosh.step(dt) || g
    }

    override fun land() { glide.end(); slosh.end() }

    override fun paint(c: Canvas, t: Float, a: Float) {
        if (a <= 0.004f || !has) return
        val h = sky.h
        val floor = h - foot
        val lv = level
        val surf = floor - lv * (floor - h * 0.05f)
        val rock = slosh.value
        val lean = tip * 12 * d * (1f - rock) * (1f - rock) * kotlin.math.sin(rock * 12.566f)
        val amp = 3.5f * d
        sky.band(c, t, surf, 0f, amp, h, 0f, 0f, body.at(Retro.TEAL, surf, h, a * 0.075f), lean)
        // The kinds, each a current as deep as its share of what's there.
        val deep = floor - surf
        if (deep > 40 * d && lv > 0f) {
            var y = surf + deep * 0.05f
            val sway = 8 * d
            for (i in 0 until n) {
                val p = parts[i] / lv
                if (p < 0.012f) continue
                val th = maxOf(p * deep * 0.92f, 14 * d)
                val color = if (i == n - 1) Retro.DIM else Fill.KINDS[i].color
                sky.band(c, t * 1.3f, y, i * 1.7f + 3f, sway, y + th, i * 1.7f + 4.1f, sway, currents[i].at(color, y - sway, y + th + sway, a * 0.13f))
                y += th
            }
        }
        // The surface: a thin line of light, glowing brick when the phone's nearly full.
        val over = ((lv - 0.9f) / 0.1f).coerceIn(0f, 1f)
        if (over > 0f) sky.band(c, t, surf - 22 * d, 0f, amp, surf + 22 * d, 0f, amp, glow.at(Retro.BRICK, surf - 22 * d, surf + 22 * d, a * 0.4f * over))
        sky.edge(c, t, surf, 0f, amp, lean, Retro.withAlpha(Retro.blend(Retro.INK, Retro.BRICK, over), a * (0.2f + 0.25f * over)), d)
    }
}

/**
 * The trash's sky: things settling. A low, cool, brick-tinged light from the bottom of the page, and
 * specks drifting down into it, more of them the more there is in the trash; one glows a little brighter
 * when something goes today. They fall faster while Empty trash is held. An empty trash is a clear night
 * with a few stars. Still after a few seconds.
 */
@SuppressLint("ViewConstructor")
class TrashSky(ctx: Context, screen: Screen) : Scene(ctx, screen) {
    private var count = 0
    private var soon = false
    /** The Empty trash button: how far it's held hurries the specks along. */
    var pill: HoldPill? = null
    /** 1 with something in the trash, 0 with nothing: the light and specks give way to stars. */
    private val full = Motion.gentle(0f)
    private var phase = 0f
    private val wash = Sky.Tone.fading()

    /** What's in the trash now: how many things, and whether any goes today. */
    fun set(count: Int, soon: Boolean) {
        if (count == this.count && soon == this.soon) return
        this.count = count
        this.soon = soon
        full.to(if (count > 0) 1f else 0f)
        nudge()
    }

    override fun step(dt: Float, nowMs: Long): Boolean {
        val hold = pill?.held ?: 0f
        phase = (phase + dt.coerceAtMost(0.1f) * (lively + 4f * hold)) % 10000f
        return full.step(dt, nowMs)
    }

    override fun land() { full.snap(if (count > 0) 1f else 0f) }

    override fun paint(c: Canvas, t: Float, a: Float) {
        if (a <= 0.004f) return
        val h = sky.h
        val floor = h - foot
        val f = full.value.coerceIn(0f, 1f)
        sky.stars(c, t, a * (1f - f) * 0.85f, 24, h * 0.04f, h * 0.55f)
        if (f <= 0.004f) return
        val hold = pill?.held ?: 0f
        val cool = Retro.blend(Retro.BRICK, Retro.blend(Retro.TEAL, Retro.BG, 0.45f), 0.5f)
        sky.wash(c, wash, cool, a * f * (0.3f + 0.12f * hold), h, floor - h * 0.46f)
        sky.specks(c, phase, t, a * f, (10 + count).coerceAtMost(25), h * 0.1f, floor - 4 * d,
            Retro.blend(Retro.BRICK, Retro.INK, 0.3f), Retro.DIM, if (soon) 1 else 0)
    }
}
