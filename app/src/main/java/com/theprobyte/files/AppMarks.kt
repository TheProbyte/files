package com.theprobyte.files

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.view.View
import java.lang.ref.WeakReference

/**
 * An app's icon as one plain shape, so it sits on Crate's glass the way Vault draws apps: the app's own
 * themed icon (the one-colour layer Android's themed icons use) when it ships a usable one, else a shape
 * made from the icon the way Bloom makes it (the foreground on its own, the outline of a see-through icon,
 * or whatever stands out from the icon's background). Trimmed to the shape itself, so every mark can be
 * drawn the same size. Made in the background once per app, kept in memory only. Taken from Vault.
 */
object AppMarks {
    /** [shape] is an alpha mask (null when none could be made); [tone] the icon's colour; [light] a mostly light icon. */
    class Mark(val shape: Bitmap?, val tone: Int, val light: Boolean)

    private val made = HashMap<String, Mark>()
    private val pending = HashSet<String>()
    private val waiting = ArrayList<WeakReference<View>>()
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "marks").apply { priority = Thread.MIN_PRIORITY; isDaemon = true }
    }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /** Bumped by [forget], so a mark finished after it isn't kept. */
    private var generation = 0

    /** [pkg]'s mark once it's made, else null. */
    fun ready(pkg: String): Mark? = made[pkg]

    /** Starts making [pkg]'s mark (if it isn't made yet) and redraws [view] once it is. */
    fun want(pkg: String, icon: Drawable, view: View?) {
        if (made.containsKey(pkg)) return
        if (view != null && waiting.none { it.get() === view }) waiting.add(WeakReference(view))
        if (!pending.add(pkg)) return
        // A copy of its own, so the background never fights the screen over the icon's bounds.
        val copy = icon.constantState?.newDrawable()?.mutate()
        if (copy == null) { pending.remove(pkg); made[pkg] = Mark(null, Retro.INK, false); return }
        val gen = generation
        worker.execute {
            val m = try { Mark(shapeOf(copy), toneOf(copy), isLight(copy)) } catch (e: Exception) { Mark(null, Retro.INK, false) }
            main.post {
                if (gen != generation) return@post
                pending.remove(pkg)
                made[pkg] = m
                for (w in waiting) w.get()?.invalidate()
                if (pending.isEmpty()) waiting.clear()
            }
        }
    }

    /** Drop every mark (and any still being made): the apps page is gone. */
    fun forget() {
        generation++
        made.clear()
        pending.clear()
        waiting.clear()
    }

    private const val N = 144

    /** The app's themed layer if it's a real logo, else a shape made from the icon itself. */
    private fun shapeOf(icon: Drawable): Bitmap? {
        // The icon as it shows, for the colours of the details a plain shape would lose.
        val colour = render(icon, layer = false)
        if (icon is AdaptiveIconDrawable) {
            icon.monochrome?.let { mono ->
                val px = render(mono, layer = true)
                // A block that fills nearly the whole icon is a placeholder (some apps ship one), not a logo.
                if (!filledBlock(px)) {
                    val alpha = IntArray(N * N) { px[it] ushr 24 }
                    carve(colour, alpha)
                    trim(IntArray(N * N) { alpha[it] shl 24 })?.let { return it }
                }
            }
        }
        return glyph(icon, colour)
    }

    /** [d]'s alpha at N×N. A layer of an adaptive icon is drawn half as big again, as the icon shows it. */
    private fun render(d: Drawable, layer: Boolean): IntArray {
        val b = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888)
        if (layer) d.setBounds(-N / 4, -N / 4, N + N / 4, N + N / 4) else d.setBounds(0, 0, N, N)
        d.colorFilter = null
        d.alpha = 255
        d.draw(Canvas(b))
        val px = IntArray(N * N)
        b.getPixels(px, 0, N, 0, 0, N, N)
        b.recycle()
        return px
    }

    private fun filledBlock(px: IntArray): Boolean {
        var minX = N; var minY = N; var maxX = -1; var maxY = -1; var solid = 0
        for (y in 0 until N) for (x in 0 until N) if ((px[y * N + x] ushr 24) > 100) {
            solid++
            if (x < minX) minX = x; if (x > maxX) maxX = x; if (y < minY) minY = y; if (y > maxY) maxY = y
        }
        if (maxX < 0) return true
        val w = (maxX - minX + 1).toFloat()
        val h = (maxY - minY + 1).toFloat()
        return solid / (w * h) > 0.8f && maxOf(w, h) / N > 0.78f
    }

    /** Bloom's way of finding a logo in an ordinary icon. */
    private fun glyph(icon: Drawable, colour: IntArray): Bitmap? {
        val alpha = IntArray(N * N)
        var done = false
        // 1) Adaptive icons: the foreground layer is usually just the logo on transparency.
        if (icon is AdaptiveIconDrawable) {
            icon.foreground?.let { fg ->
                val px = render(fg, layer = true)
                var cover = 0
                for (i in px.indices) { val a = px[i] ushr 24; alpha[i] = a; if (a > 128) cover++ }
                // Mostly solid is a picture, not a logo: try the contrast below instead.
                done = cover / (N * N).toFloat() in 0.02f..0.45f
                if (done) carve(colour, alpha)
            }
        }
        // 2) A plain picture with see-through surroundings: its outline is the logo.
        val px = if (!done) colour else null
        if (!done && icon !is AdaptiveIconDrawable && px != null) {
            var edgeClear = 0
            for (k in 0 until 48) {
                val t = k * Math.PI * 2 / 48
                val x = (N / 2 + Math.cos(t) * N * 0.47).toInt().coerceIn(0, N - 1)
                val y = (N / 2 + Math.sin(t) * N * 0.47).toInt().coerceIn(0, N - 1)
                if ((px[y * N + x] ushr 24) < 40) edgeClear++
            }
            if (edgeClear >= 30) {
                var cover = 0
                for (i in px.indices) { val a = px[i] ushr 24; alpha[i] = a; if (a > 128) cover++ }
                done = cover / (N * N).toFloat() in 0.02f..0.7f
                if (done) carve(colour, alpha) else java.util.Arrays.fill(alpha, 0)
            }
        }
        // 3) Otherwise: whatever stands out from the icon's background colour.
        if (!done && px != null) {
            val rs = IntArray(48); val gs = IntArray(48); val bs = IntArray(48)
            for (k in 0 until 48) {
                val t = k * Math.PI * 2 / 48
                val x = (N / 2 + Math.cos(t) * N * 0.41).toInt().coerceIn(0, N - 1)
                val y = (N / 2 + Math.sin(t) * N * 0.41).toInt().coerceIn(0, N - 1)
                val p = px[y * N + x]
                rs[k] = (p shr 16) and 255; gs[k] = (p shr 8) and 255; bs[k] = p and 255
            }
            rs.sort(); gs.sort(); bs.sort()
            val br = rs[24]; val bg = gs[24]; val bb = bs[24]
            val rr = N * 0.45f
            for (y in 0 until N) for (x in 0 until N) {
                val i = y * N + x
                val p = px[i]
                val dx = x - N / 2f; val dy = y - N / 2f
                if ((p ushr 24) < 160 || dx * dx + dy * dy > rr * rr) { alpha[i] = 0; continue }
                val dist = Math.abs(((p shr 16) and 255) - br) + Math.abs(((p shr 8) and 255) - bg) + Math.abs((p and 255) - bb)
                alpha[i] = ((dist - 60) * 2.2f).toInt().coerceIn(0, 255)
            }
        }
        // Only the alpha matters from here: put it where trim reads it.
        for (i in alpha.indices) alpha[i] = alpha[i] shl 24
        return trim(alpha)
    }

    /**
     * Details drawn in a second colour on the shape (a person on a contact card, the lens on a camera)
     * become holes, so the mark keeps them instead of turning into a plain blob.
     */
    private fun carve(colour: IntArray, alpha: IntArray) {
        val solid = { i: Int -> alpha[i] > 200 && (colour[i] ushr 24) > 200 }
        val rs = ArrayList<Int>(); val gs = ArrayList<Int>(); val bs = ArrayList<Int>()
        var minX = N; var minY = N; var maxX = -1; var maxY = -1
        for (y in 0 until N) for (x in 0 until N) {
            val i = y * N + x
            if (!solid(i)) continue
            val p = colour[i]
            rs.add((p shr 16) and 255); gs.add((p shr 8) and 255); bs.add(p and 255)
            if (x < minX) minX = x; if (x > maxX) maxX = x; if (y < minY) minY = y; if (y > maxY) maxY = y
        }
        if (rs.size < 40) return
        // Only a solid shape: a logo that already has its own gaps (a letter, a ring) stays as it is.
        if (rs.size < 0.6f * (maxX - minX + 1) * (maxY - minY + 1)) return
        rs.sort(); gs.sort(); bs.sort()
        // The shape's own colour: the middle of its solid pixels.
        val mr = rs[rs.size / 2]; val mg = gs[gs.size / 2]; val mb = bs[bs.size / 2]
        val far = { p: Int -> Math.abs(((p shr 16) and 255) - mr) + Math.abs(((p shr 8) and 255) - mg) + Math.abs((p and 255) - mb) }
        var other = 0
        for (i in alpha.indices) if (solid(i) && far(colour[i]) > 120) other++
        // Only a real second colour (not shading, and not half the shape).
        val share = other / rs.size.toFloat()
        if (share < 0.03f || share > 0.55f) return
        for (i in alpha.indices) {
            if (alpha[i] == 0 || (colour[i] ushr 24) < 40) continue
            val keep = 1f - ((far(colour[i]) - 60) / 80f).coerceIn(0f, 1f)
            alpha[i] = (alpha[i] * keep).toInt()
        }
    }

    /** The shape cut to its own bounds, as an alpha mask; null if there's nothing there (or only a block). */
    private fun trim(px: IntArray): Bitmap? {
        var minX = N; var minY = N; var maxX = -1; var maxY = -1
        for (y in 0 until N) for (x in 0 until N) if ((px[y * N + x] ushr 24) > 60) {
            if (x < minX) minX = x; if (x > maxX) maxX = x; if (y < minY) minY = y; if (y > maxY) maxY = y
        }
        if (maxX < 0) return null
        val w = maxX - minX + 1
        val h = maxY - minY + 1
        if (w < 6 || h < 6) return null
        var solid = 0
        for (y in minY..maxY) for (x in minX..maxX) if ((px[y * N + x] ushr 24) > 128) solid++
        if (solid > 0.85f * w * h && maxOf(w, h) > N * 0.9f) return null
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val op = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) op[y * w + x] = (px[(y + minY) * N + (x + minX)] and 0xFF000000.toInt()) or 0xFFFFFF
        out.setPixels(op, 0, w, 0, 0, w, h)
        return out.extractAlpha().also { out.recycle() }
    }

    /** True when the icon is mostly light, so a duotone flips to keep its ground dark. */
    fun isLight(icon: Drawable): Boolean {
        val n = 24
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, n, n)
        icon.colorFilter = null
        icon.draw(Canvas(b))
        val px = IntArray(n * n)
        b.getPixels(px, 0, n, 0, 0, n, n)
        b.recycle()
        var sum = 0.0
        var cnt = 0
        for (p in px) {
            if ((p ushr 24) < 128) continue
            sum += 0.299 * ((p shr 16) and 255) + 0.587 * ((p shr 8) and 255) + 0.114 * (p and 255)
            cnt++
        }
        return cnt > 0 && sum / cnt > 150.0
    }

    /** The icon's own colour: colourful pixels count more than grey ones, so a logo's colour wins over its white mark. */
    fun toneOf(dr: Drawable): Int {
        val px = IntArray(12 * 12)
        val bmp = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
        val old = android.graphics.Rect(dr.bounds)
        dr.setBounds(0, 0, 12, 12)
        dr.draw(Canvas(bmp))
        dr.bounds = old
        bmp.getPixels(px, 0, 12, 0, 0, 12, 12)
        bmp.recycle()
        var r = 0f; var g = 0f; var b = 0f; var w = 0f
        for (p in px) {
            val a = (p ushr 24) / 255f
            if (a < 0.1f) continue
            val pr = (p shr 16 and 0xFF) / 255f; val pg = (p shr 8 and 0xFF) / 255f; val pb = (p and 0xFF) / 255f
            val sat = maxOf(pr, pg, pb) - minOf(pr, pg, pb)
            val k = a * (0.15f + sat)
            r += pr * k; g += pg * k; b += pb * k; w += k
        }
        if (w <= 0f) return Retro.INK
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV((r / w * 255).toInt(), (g / w * 255).toInt(), (b / w * 255).toInt(), hsv)
        hsv[2] = maxOf(hsv[2], 0.75f)
        return android.graphics.Color.HSVToColor(hsv)
    }
}

/**
 * An app's tile, as Vault draws apps on its glass: frosted glass with the app's mark on it in its own
 * colour (moved to the nearest of Crate's, lit enough to read), all marks the same size; until a mark is
 * made, or when none can be, the app's initials in a colour that's its own.
 */
object AppTile {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val letter = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val maskDst = RectF()
    private const val WHITE = Color.WHITE
    private val veil = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(0f, 0f, 0f, 1f, Retro.withAlpha(WHITE, 0.13f), Retro.withAlpha(WHITE, 0.035f), Shader.TileMode.CLAMP)
    }
    private val light = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0.26f, 0.08f, 0.95f, Retro.withAlpha(WHITE, 0.16f), Color.TRANSPARENT, Shader.TileMode.CLAMP)
    }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        shader = LinearGradient(0f, 0f, 0f, 1f, Retro.withAlpha(WHITE, 0.30f), Retro.withAlpha(WHITE, 0.05f), Shader.TileMode.CLAMP)
    }
    private val grain = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = Glass.noise(); alpha = 20 }
    private val unit = Matrix()
    private val rim = RectF()
    private val hsv = FloatArray(3)
    private val other = FloatArray(3)

    /** Crate's colour nearest to [c] by hue (cream for greys, whites and blacks). */
    fun nearest(c: Int): Int {
        Color.colorToHSV(c, hsv)
        if (hsv[1] < 0.18f || hsv[2] < 0.16f) return Retro.INK
        var best = c
        var bestD = Float.MAX_VALUE
        for (p in Retro.RING) {
            Color.colorToHSV(p, other)
            var dh = kotlin.math.abs(hsv[0] - other[0])
            if (dh > 180f) dh = 360f - dh
            if (dh < bestD) { bestD = dh; best = p }
        }
        return best
    }

    /** A mark's colour on the glass: light enough to read on it. */
    fun markColor(c: Int): Int {
        Color.colorToHSV(nearest(c), other)
        other[2] = other[2].coerceAtLeast(0.8f)
        return Color.HSVToColor(other)
    }

    /** An app's own colour when it has only letters: one of Crate's, by its name, never brick (that means danger). */
    fun letterColor(name: String): Int {
        val pool = Retro.RING
        val i = Math.floorMod(name.lowercase().hashCode(), pool.size - 1)
        return pool[if (i >= 3) i + 1 else i]
    }

    /** The colour [pkg]'s tile reads as (its mark's, or its letters'). */
    fun colorOf(pkg: String, label: String): Int = AppMarks.ready(pkg)?.takeIf { it.shape != null }?.let { markColor(it.tone) } ?: markColor(letterColor(label))

    fun draw(c: Canvas, r: RectF, pkg: String, label: String, d: Float, alpha: Float = 1f) {
        val radius = r.width() * 0.295f
        glass(c, r, radius, d)
        val mark = AppMarks.ready(pkg)
        val shape = mark?.shape
        if (shape != null) {
            val s = scale(shape.width.toFloat(), shape.height.toFloat(), r.width())
            val w = shape.width * s
            val h = shape.height * s
            maskDst.set(r.centerX() - w / 2f, r.centerY() - h / 2f, r.centerX() + w / 2f, r.centerY() + h / 2f)
            maskPaint.color = Retro.withAlpha(markColor(mark.tone), alpha)
            c.drawBitmap(shape, null, maskDst, maskPaint)
        } else {
            val text = initials(label)
            letter.typeface = Fonts.display
            letter.letterSpacing = if (text.length > 1) -0.03f else 0f
            letter.textSize = r.width() * (if (text.length > 1) 0.38f else 0.44f)
            val wide = letter.measureText(text)
            if (wide > r.width() * 0.66f) letter.textSize *= r.width() * 0.66f / wide
            letter.color = Retro.withAlpha(markColor(letterColor(label)), alpha)
            c.drawText(text, r.centerX(), r.centerY() + letter.textSize * 0.35f, letter)
        }
    }

    /** Every mark the same size, as in Bloom: by its area, never too wide. */
    private fun scale(w: Float, h: Float, tile: Float): Float {
        if (w <= 0f || h <= 0f) return 1f
        return minOf(tile * 0.5f / kotlin.math.sqrt(w * h), tile * 0.68f / maxOf(w, h))
    }

    private val skip = setOf("com", "org", "net", "www", "app", "apps", "android", "io", "co", "the", "of", "and", "for", "my", "a", "an", "by")

    /** The first letters of its first two words ("Google Flow" → GF), or of its one word ("Dexcom" → D). */
    fun initials(name: String): String {
        val parts = name.replace("'", "").replace("’", "").split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        val words = parts.filter { it.lowercase() !in skip }.ifEmpty { parts }
        if (words.isEmpty()) return "•"
        val first = words[0].first().uppercaseChar()
        return if (words.size == 1) first.toString() else "$first${words[1].first().uppercaseChar()}"
    }

    /** Frosted glass: a pale veil (brighter at the top), a soft light in the top corner, grain, a bright rim. */
    private fun glass(c: Canvas, r: RectF, radius: Float, d: Float) {
        fill.color = Retro.CHIP
        c.drawRoundRect(r, radius, radius, fill)
        unit.setScale(r.width(), r.height())
        unit.postTranslate(r.left, r.top)
        veil.shader.setLocalMatrix(unit)
        light.shader.setLocalMatrix(unit)
        edge.shader.setLocalMatrix(unit)
        c.drawRoundRect(r, radius, radius, veil)
        c.drawRoundRect(r, radius, radius, light)
        c.drawRoundRect(r, radius, radius, grain)
        edge.strokeWidth = d
        rim.set(r); rim.inset(d / 2f, d / 2f)
        c.drawRoundRect(rim, radius - d / 2f, radius - d / 2f, edge)
    }
}
