package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.view.MotionEvent
import android.view.View
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.hypot

/** Cropping and turning a photo: always into a new file beside it, the photo itself never touched. */
object Crops {
    private val CAN = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "bmp", "avif")
    fun can(it: Item) = it.kind == Kind.PHOTO && Kind.ext(it.name) in CAN

    /**
     * Where a crop drawn on a photo turned [turns] quarter turns clockwise sits on the photo as it was:
     * left, top, right, bottom, as parts of it. Tested in CropsTest.
     */
    fun back(turns: Int, l: Float, t: Float, r: Float, b: Float): FloatArray {
        var a = floatArrayOf(l, t, r, b)
        repeat(((turns % 4) + 4) % 4) { a = floatArrayOf(a[1], 1f - a[2], a[3], 1f - a[0]) }
        return a
    }

    /** Its name once cropped: "IMG_1 cropped.jpg" (a kind Android can't write becomes a JPEG). */
    fun nameFor(name: String): String {
        val e = Kind.ext(name)
        val ext = if (e in setOf("jpg", "jpeg", "png", "webp")) name.substringAfterLast('.') else "jpg"
        return name.substringBeforeLast('.').removeSuffix(" cropped") + " cropped." + ext
    }

    /** Makes it, at the photo's full size, with when and where it was taken kept. Throws if it can't. */
    fun make(f: File, turns: Int, crop: RectF): File {
        val dir = f.parentFile ?: throw IOException("Nowhere to put it")
        val out = try { cut(f, turns, crop, 1) } catch (e: OutOfMemoryError) {
            // A very big photo: at half its size rather than not at all.
            cut(f, turns, crop, 2)
        }
        val name = Moves.freeName(dir, nameFor(f.name))
        val part = File(dir, Moves.PART + System.nanoTime().toString(36) + "-" + name.takeLast(80))
        try {
            val how = when (Kind.ext(name)) { "png" -> Bitmap.CompressFormat.PNG; "webp" -> Bitmap.CompressFormat.WEBP_LOSSY; else -> Bitmap.CompressFormat.JPEG }
            part.outputStream().use { o -> if (!out.compress(how, 95, o)) throw IOException("Couldn't write it"); o.fd.sync() }
            keepTags(f, part)
            part.setLastModified(f.lastModified())
            val dest = File(dir, Moves.freeName(dir, name))
            if (!part.renameTo(dest)) throw IOException("Couldn't put it in place")
            return dest
        } catch (e: IOException) { part.delete(); throw e }
    }

    private fun cut(f: File, turns: Int, crop: RectF, smaller: Int): Bitmap {
        val c = back(turns, crop.left, crop.top, crop.right, crop.bottom)
        val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { dec, info, _ ->
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = (info.size.width / smaller).coerceAtLeast(1)
            val h = (info.size.height / smaller).coerceAtLeast(1)
            if (smaller > 1) dec.setTargetSize(w, h)
            val x = (c[0] * w).toInt().coerceIn(0, w - 1)
            val y = (c[1] * h).toInt().coerceIn(0, h - 1)
            dec.crop = Rect(x, y, Math.round(c[2] * w).coerceIn(x + 1, w), Math.round(c[3] * h).coerceIn(y + 1, h))
        }
        if (turns % 4 == 0) return b
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(turns * 90f) }, true)
    }

    private val TAGS = arrayOf(
        ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED,
        ExifInterface.TAG_OFFSET_TIME, ExifInterface.TAG_OFFSET_TIME_ORIGINAL, ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
        ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_EXPOSURE_TIME,
        ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_ISO_SPEED_RATINGS,
        ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF)

    /** When, where and with what it was taken, as the first photo says it (not which way up: it's the right way up now). */
    private fun keepTags(from: File, to: File) {
        try {
            val a = ExifInterface(from.path)
            val b = ExifInterface(to.path)
            var any = false
            for (t in TAGS) a.getAttribute(t)?.let { b.setAttribute(t, it); any = true }
            if (any) b.saveAttributes()
        } catch (e: Exception) {}
    }
}

/** The photo while it's cropped, as in Notes: corners to drag, the middle to move the frame, a quarter turn at a time. */
class Cropper(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private var bmp: Bitmap? = null
    var turns = 0
        private set
    /** The crop, as parts of the turned photo (0 to 1 across and down). */
    val crop = RectF(0f, 0f, 1f, 1f)
    private val angle = Motion.follow(0f)
    private var turning: Motion.Runner? = null
    private val p = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val dim = Paint()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val img = RectF()
    private val box = RectF()
    /** What the words above and the dock below cover. */
    var top0 = 0f
    var bottom0 = 0f

    /** Whether anything would change. */
    val changed get() = turns % 4 != 0 || crop.left > 0.001f || crop.top > 0.001f || crop.right < 0.999f || crop.bottom < 0.999f

    fun start(b: Bitmap?) {
        turning?.cancel(); turning = null
        bmp = b
        turns = 0
        crop.set(0f, 0f, 1f, 1f)
        angle.snap(0f)
        invalidate()
    }

    fun demo() { crop.set(0.08f, 0.1f, 0.86f, 0.78f); invalidate() }

    /** A quarter turn clockwise; the crop turns with the photo. */
    fun turn() {
        if (bmp == null) return
        turns = (turns + 1) % 4
        crop.set(1f - crop.bottom, crop.left, 1f - crop.top, crop.right)
        Buzz.buzz(this, Buzz.Kind.TICK)
        angle.to(angle.target + 90f)
        turning?.cancel()
        turning = Motion.run(this, angle, { invalidate() }, { turning = null; invalidate() })
    }

    /** Where the turned photo sits on screen at [deg] degrees: fitted into the room between the words and the dock. */
    private fun fitFor(deg: Float, out: RectF): Float {
        val b = bmp ?: return 1f
        val side = Math.round(deg / 90f) % 2 != 0
        val w = if (side) b.height else b.width
        val h = if (side) b.width else b.height
        // Clear of the screen's edges, where a drag would be Android's Back.
        val padX = 32 * d
        val top = top0 + 16 * d
        val room = (height - bottom0 - 16 * d - top).coerceAtLeast(1f)
        val k = minOf((width - 2 * padX) / w, room / h)
        val cx = width / 2f
        val cy = top + room / 2f
        out.set(cx - w * k / 2f, cy - h * k / 2f, cx + w * k / 2f, cy + h * k / 2f)
        return k
    }

    override fun onDraw(c: Canvas) {
        val b = bmp ?: return
        val deg = angle.value
        // Between quarter turns the size eases from one fit to the next.
        val lo = (Math.floor(deg / 90.0) * 90).toFloat()
        val f = (deg - lo) / 90f
        val k0 = fitFor(lo, img)
        val k1 = fitFor(lo + 90f, box)
        val k = if (f < 0.001f) k0 else k0 + (k1 - k0) * f
        fitFor(Math.round(deg / 90f) * 90f, img)
        c.save()
        c.translate(img.centerX(), img.centerY())
        c.rotate(deg)
        c.scale(k, k)
        c.drawBitmap(b, -b.width / 2f, -b.height / 2f, p)
        c.restore()
        if (turning != null && abs(angle.value - angle.target) > 0.5f) return
        // The frame, over the settled photo.
        box.set(img.left + crop.left * img.width(), img.top + crop.top * img.height(), img.left + crop.right * img.width(), img.top + crop.bottom * img.height())
        dim.color = Retro.withAlpha(Color.BLACK, 0.62f)
        c.drawRect(0f, 0f, width.toFloat(), box.top, dim)
        c.drawRect(0f, box.bottom, width.toFloat(), height.toFloat(), dim)
        c.drawRect(0f, box.top, box.left, box.bottom, dim)
        c.drawRect(box.right, box.top, width.toFloat(), box.bottom, dim)
        line.color = Retro.withAlpha(Retro.INK, 0.28f)
        line.strokeWidth = 1 * d
        for (i in 1..2) {
            val x = box.left + box.width() * i / 3f
            val y = box.top + box.height() * i / 3f
            c.drawLine(x, box.top, x, box.bottom, line)
            c.drawLine(box.left, y, box.right, y, line)
        }
        line.color = Retro.withAlpha(Retro.INK, 0.85f)
        line.strokeWidth = 1.4f * d
        c.drawRect(box, line)
        // Corners to hold: thick, in the accent.
        line.color = Retro.MUSTARD
        line.strokeWidth = 4 * d
        line.strokeCap = Paint.Cap.ROUND
        corner(c, box.left, box.top, 1f, 1f)
        corner(c, box.right, box.top, -1f, 1f)
        corner(c, box.left, box.bottom, 1f, -1f)
        corner(c, box.right, box.bottom, -1f, -1f)
    }

    private fun corner(c: Canvas, x: Float, y: Float, sx: Float, sy: Float) {
        c.drawLine(x, y, x + sx * 18 * d, y, line)
        c.drawLine(x, y, x, y + sy * 18 * d, line)
    }

    // Which corner (0 to 3: top left, top right, bottom left, bottom right), or 4 for the middle, or -1.
    private var grab = -1
    private var lastX = 0f
    private var lastY = 0f

    private fun nearest(x: Float, y: Float): Int {
        var best = -1
        var far = 34 * d
        for (i in 0..3) {
            val h = hypot((if (i % 2 == 0) box.left else box.right) - x, (if (i < 2) box.top else box.bottom) - y)
            if (h < far) { far = h; best = i }
        }
        return if (best >= 0) best else if (box.contains(x, y)) 4 else -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (img.width() <= 0f) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                grab = nearest(e.x, e.y)
                lastX = e.x; lastY = e.y
                if (grab >= 0) { parent?.requestDisallowInterceptTouchEvent(true); Buzz.buzz(this, Buzz.Kind.SOFT) }
            }
            MotionEvent.ACTION_MOVE -> {
                if (grab < 0) return true
                val dx = (e.x - lastX) / img.width()
                val dy = (e.y - lastY) / img.height()
                lastX = e.x; lastY = e.y
                val min = 0.08f
                if (grab == 4) crop.offset(dx.coerceIn(-crop.left, 1f - crop.right), dy.coerceIn(-crop.top, 1f - crop.bottom))
                else {
                    if (grab % 2 == 0) crop.left = (crop.left + dx).coerceIn(0f, crop.right - min) else crop.right = (crop.right + dx).coerceIn(crop.left + min, 1f)
                    if (grab < 2) crop.top = (crop.top + dy).coerceIn(0f, crop.bottom - min) else crop.bottom = (crop.bottom + dy).coerceIn(crop.top + min, 1f)
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> grab = -1
        }
        return true
    }
}
