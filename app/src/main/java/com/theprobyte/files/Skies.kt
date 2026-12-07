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
                sky.band(c, t, y, edge, amp, y + h * 0.16f, 0f, 0f, ground.at(color, y, y + h * 0.16f, a * BAND * 0.42f))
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
