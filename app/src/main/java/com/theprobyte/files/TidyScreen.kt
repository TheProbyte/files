package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** What a chore looks like: its line drawing and colour. */
private fun Tidy.Chore.glyph(): Glyphs.G = when (this) {
    Tidy.Chore.DUPLICATES -> Glyphs.G.COPY
    Tidy.Chore.APKS -> Glyphs.G.APK
    Tidy.Chore.SCREENSHOTS -> Glyphs.G.IMAGE
    Tidy.Chore.BIG_VIDEOS -> Glyphs.G.VIDEO
    Tidy.Chore.UNZIPPED -> Glyphs.G.ZIP
    Tidy.Chore.EMPTY -> Glyphs.G.FOLDER
    Tidy.Chore.CHAT -> Glyphs.G.SHARE
    Tidy.Chore.LEFTOVERS -> Glyphs.G.LAYERS
    Tidy.Chore.BURSTS -> Glyphs.G.CAMERA
}

private fun Tidy.Chore.color(): Int = when (this) {
    Tidy.Chore.DUPLICATES -> Retro.TEAL
    Tidy.Chore.APKS -> Kind.APK.color
    Tidy.Chore.SCREENSHOTS -> Retro.ORANGE
    Tidy.Chore.BIG_VIDEOS -> Kind.VIDEO.color
    Tidy.Chore.UNZIPPED -> Kind.ARCHIVE.color
    Tidy.Chore.EMPTY -> Retro.MUSTARD
    Tidy.Chore.CHAT -> Retro.AVOCADO
    Tidy.Chore.LEFTOVERS -> Retro.DIM
    Tidy.Chore.BURSTS -> Retro.ORANGE
}

/** What the phone says about apps, for Tidy (installed app files, removed apps' folders). */
class PhoneApps(private val ctx: Context) : Tidy.Apps {
    private val pm = ctx.packageManager
    override fun installed(pkg: String) = Apps.there(ctx, pkg)
    override fun apkOf(f: File): Pair<String, Long>? = try {
        pm.getPackageArchiveInfo(f.path, PackageManager.PackageInfoFlags.of(0))?.let { it.packageName to it.longVersionCode }
    } catch (e: Exception) { null }
    override fun versionOf(pkg: String): Long? = try {
        pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0)).longVersionCode
    } catch (e: Exception) { null }
}

/**
 * Tidy up: a card for each place room could be made, each looked for in the background (what it found and
 * how much room, or that all's tidy). Tap a card to see, in its review, exactly what stays and what goes;
 * nothing goes until you hold the button there. Grows out of home's menu tile or Room's card.
 */
@SuppressLint("ViewConstructor")
class TidyScreen(host: MainActivity, from: RectF?) : GrowScreen(host, KEY, from), Opener {
    private val title = Ui.title(context, "Tidy up", 34f)
    private val meta = Ui.text(context, "Looking around the phone…", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val col = Ui.vbox(context)
    private val cards = HashMap<Tidy.Chore, Card>()
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newSingleThreadExecutor()
    private var lifted: String? = null

    companion object {
        const val KEY = "tidy"
        fun keyOf(c: Tidy.Chore) = "tidy:${c.name}"
        /** What each chore found last (shown at once next time, while it looks again). */
        private val last = ConcurrentHashMap<Tidy.Chore, Tidy.Found>()
        /** Copies are found by reading every file of a size seen twice: what's been read once isn't read again. */
        private val hashes = ConcurrentHashMap<String, String>()
        fun hash(f: File): String? {
            val k = "${f.path}|${f.length()}|${f.lastModified()}"
            hashes[k]?.let { return it }
            return Tidy.sha256(f)?.also { hashes[k] = it }
        }
        /** Quick ones first, copies (which read files) last. */
        private val ORDER = listOf(Tidy.Chore.SCREENSHOTS, Tidy.Chore.APKS, Tidy.Chore.EMPTY, Tidy.Chore.LEFTOVERS, Tidy.Chore.BIG_VIDEOS,
            Tidy.Chore.UNZIPPED, Tidy.Chore.BURSTS, Tidy.Chore.CHAT, Tidy.Chore.DUPLICATES)
    }

    init {
        val c = page.content
        c.setPadding((10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        val head = Ui.vbox(context)
        head.setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (16 * d).toInt())
        head.addView(Ui.text(context, "Make room", 13f, Fonts.body, Retro.DIM), Ui.lp())
        head.addView(title, Ui.lp(top = (2 * d).toInt()))
        head.addView(meta, Ui.lp(top = (4 * d).toInt()))
        c.addView(head, Ui.lp())
        c.addView(col, Ui.lp())
        c.addView(Ui.text(context, "Nothing goes without you: each card shows what stays and what goes, and you hold to say yes. " +
            "Even then it goes to Crate's trash for 30 days.", 13f, Fonts.body, Retro.DIM).apply {
            setPadding((10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt(), 0)
        }, Ui.lp())

        for (ch in Tidy.Chore.values()) {
            val card = Card(context, ch)
            card.setOnClickListener { v -> open(ch, v) }
            cards[ch] = card
            col.addView(card, Ui.lp(bottom = (10 * d).toInt()))
            last[ch]?.let { card.found(it, again = true) }
        }
        Motion.enter((0 until col.childCount).map { col.getChildAt(it) }, step = 30L)

        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (66 * d).toInt()
        row.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        page.dock.addView(row, Ui.lp())
        look()
    }

    /** Every chore looked for again, one after another, each card told as it's done. */
    private fun look() {
        if (pool.isShutdown) return
        Library.refresh(context) { s ->
            if (pool.isShutdown) return@refresh
            val files = s.shelves.values.flatMap { it.items }
            val apps = PhoneApps(context)
            for (ch in ORDER) pool.execute {
                val f = try { Tidy.find(ch, files, Folders.root, apps, hash = { hash(it) }) } catch (e: Exception) { Tidy.Found(ch, emptyList()) }
                last[ch] = f
                main.post { if (isAttachedToWindow || !pool.isShutdown) { cards[ch]?.found(f, again = false); said() } }
            }
        }
    }

    private fun said() {
        val done = Tidy.Chore.values().count { cards[it]?.looking == false }
        val bytes = cards.values.sumOf { it.result?.goBytes ?: 0L }
        val all = done == Tidy.Chore.values().size
        meta.text = when {
            bytes > 0 -> "${if (all) "" else "So far, "}up to ${Sizes.words(bytes)} to free · you choose"
            all -> "All tidy: nothing to suggest"
            else -> "Looking around the phone…"
        }
    }

    private fun open(ch: Tidy.Chore, v: View) {
        val f = cards[ch]?.result ?: return
        if (f.empty) { host.note("Nothing here to tidy"); return }
        host.push(TidyReview(host, f, Ui.rectIn(v, this)) { look() })
    }

    override fun shownAgain() { look() }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        pool.shutdownNow()
    }

    // ---- Growing out of (and back into) a card ----

    private fun cardFor(key: String) = Tidy.Chore.values().firstOrNull { keyOf(it) == key }?.let { cards[it] }
    override fun spotOf(key: String): RectF? = cardFor(key)?.let { if (it.isShown) Ui.rectIn(it, this) else null }
    override fun drawSpot(key: String, c: Canvas): Boolean { val v = cardFor(key) ?: return false; v.draw(c); return true }
    override fun lift(key: String?) {
        lifted?.let { cardFor(it)?.alpha = 1f }
        lifted = key
        key?.let { cardFor(it)?.alpha = 0f }
    }

    // For screenshots (debug builds only).
    fun demoOpen(ch: Tidy.Chore, tries: Int = 40) {
        val card = cards[ch] ?: return
        if (card.result == null && tries > 0) { postDelayed({ demoOpen(ch, tries - 1) }, 250); return }
        open(ch, card)
    }

    /** One chore: its drawing in its colour, what it is, and what it found (or that it's still looking). */
    private class Card(ctx: Context, val chore: Tidy.Chore) : LinearLayout(ctx) {
        private val d = resources.displayMetrics.density
        private val big = Ui.text(ctx, "", 16f, Fonts.bodyMedium).apply { fontFeatureSettings = "tnum"; gravity = Gravity.END }
        private val small = Ui.text(ctx, "Looking…", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum"; gravity = Gravity.END }
        var result: Tidy.Found? = null
        var looking = true

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Glass(22 * d, d, null, Glass.Depth.PANEL).apply { glow = chore.color(); glowX = 36 * d; glowY = 36 * d }
            setPadding((14 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
            addView(GlyphView(ctx, chore.glyph(), chore.color()), LayoutParams((40 * d).toInt(), (40 * d).toInt()).apply { rightMargin = (14 * d).toInt() })
            val words = Ui.vbox(ctx)
            words.addView(Ui.text(ctx, chore.title, 15.5f, Fonts.bodyMedium).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END })
            words.addView(Ui.text(ctx, chore.blurb, 12.5f, Fonts.body, Retro.DIM).apply { maxLines = 2 }, Ui.lp(top = (2 * d).toInt()))
            addView(words, LayoutParams(0, Ui.WRAP, 1f))
            val right = Ui.vbox(ctx)
            right.gravity = Gravity.END
            right.addView(big, LayoutParams(Ui.WRAP, Ui.WRAP).apply { gravity = Gravity.END })
            right.addView(small, LayoutParams(Ui.WRAP, Ui.WRAP).apply { gravity = Gravity.END })
            addView(right, LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (12 * d).toInt() })
            Ui.pressable(this, 0.98f)
            big.visibility = View.GONE
        }

        /** What it found: room it could make, how many; or all tidy (quiet). [again]: last time's, while it looks again. */
        fun found(f: Tidy.Found, again: Boolean) {
            result = f
            looking = again
            val n = f.picks.size
            when {
                f.empty -> { big.visibility = View.GONE; small.text = if (again) "Looking…" else "All tidy"; alpha = if (again) 1f else 0.55f }
                f.goBytes == 0L && f.goCount > 0 -> { big.visibility = View.VISIBLE; big.text = "${f.goCount}"; small.text = "nothing in them"; alpha = 1f }
                f.goCount == 0 -> { big.visibility = View.VISIBLE; big.text = Sizes.words(f.keepBytes); small.text = "$n to look at"; alpha = 1f }
                else -> { big.visibility = View.VISIBLE; big.text = Sizes.words(f.goBytes); small.text = if (f.goCount == n) "$n ${if (n == 1) "thing" else "things"}" else "${f.goCount} of $n"; alpha = 1f }
            }
            contentDescription = "${chore.title}: ${big.text} ${small.text}"
        }
    }
}

/**
 * One chore's review: what it means, then everything it found, each saying plainly whether it stays or goes
 * to the trash (tap to change; hold to look at it), with what stays and what goes counted at the top. The
 * dock's held button moves only what's marked to go, to Crate's trash, with Undo.
 */
@SuppressLint("ViewConstructor")
class TidyReview(host: MainActivity, private val found: Tidy.Found, from: RectF?, private val done: () -> Unit) :
    GrowScreen(host, TidyScreen.keyOf(found.chore), from) {
    private val stays = Ui.text(context, "", 20f, Fonts.bodyMedium, Retro.TEAL).apply { fontFeatureSettings = "tnum" }
    private val staysSize = Ui.text(context, "", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val goes = Ui.text(context, "", 20f, Fonts.bodyMedium, Retro.BRICK).apply { fontFeatureSettings = "tnum" }
    private val goesSize = Ui.text(context, "", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val list = TidyList(context, found)
    private val button = HoldPill(context, "", Retro.BRICK, 1000L, { host.note(it) }) { go() }.apply { glyph = Glyphs.G.TRASH }

    init {
        val col = page.content
        col.setPadding((10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        val head = Ui.vbox(context)
        head.setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (14 * d).toInt())
        head.addView(Ui.text(context, "Tidy up", 13f, Fonts.body, Retro.DIM), Ui.lp())
        head.addView(Ui.title(context, found.chore.title, 30f), Ui.lp(top = (2 * d).toInt()))
        head.addView(Ui.text(context, found.chore.explain, 14f, Fonts.body, Retro.DIM), Ui.lp(top = (6 * d).toInt()))
        col.addView(head, Ui.lp())

        // What stays and what goes, side by side, counted as you change them.
        val tiles = Ui.hbox(context)
        tiles.addView(tile("Stays", stays, staysSize, Glyphs.G.CHECK, Retro.TEAL), LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = (5 * d).toInt() })
        tiles.addView(tile("Goes to the trash", goes, goesSize, Glyphs.G.TRASH, Retro.BRICK), LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (5 * d).toInt() })
        col.addView(tiles, Ui.lp(bottom = (6 * d).toInt()).apply { leftMargin = (4 * d).toInt(); rightMargin = (4 * d).toInt() })
        col.addView(Ui.text(context, "Tap one to change it. Hold one to look at it.", 12.5f, Fonts.body, Retro.DIM).apply {
            setPadding((10 * d).toInt(), (4 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
        }, Ui.lp())
        col.addView(list, Ui.lp())

        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (66 * d).toInt()
        row.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        row.addView(button, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (12 * d).toInt() })
        page.dock.addView(row, Ui.lp())

        list.changed = { said() }
        list.note = { host.note(it) }
        list.look = { p -> Preview.open(host, Item(p.file, p.file.name, p.dir, p.size, p.modified, if (p.dir) Kind.FOLDER else Kind.of(p.file.name)), null, emptyList()) }
        page.scroll.onScrolled { list.scrolled() }
        said()
    }

    private fun tile(name: String, big: View, small: View, g: Glyphs.G, color: Int): View {
        val t = Ui.vbox(context)
        t.background = Glass(18 * d, d, null, Glass.Depth.WELL)
        t.setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
        val top = Ui.hbox(context)
        top.gravity = Gravity.CENTER_VERTICAL
        top.addView(GlyphView(context, g, color), LinearLayout.LayoutParams((16 * d).toInt(), (16 * d).toInt()).apply { rightMargin = (6 * d).toInt() })
        top.addView(Ui.label(context, name))
        t.addView(top, Ui.lp())
        t.addView(big, Ui.lp(top = (6 * d).toInt()))
        t.addView(small, Ui.lp())
        return t
    }

    /** The counts, and the button saying exactly what holding it does. */
    private fun said() {
        val k = found.keepCount
        val g = found.goCount
        stays.text = "$k"
        staysSize.text = Sizes.words(found.keepBytes)
        goes.text = "$g"
        goesSize.text = Sizes.words(found.goBytes)
        button.text = if (g == 0) "Nothing picked to go" else "Hold to move ${if (g == 1) "1" else "$g"} to the trash"
        button.isEnabled = g > 0
        button.alpha = if (g > 0) 1f else 0.4f
    }

    private fun go() {
        val files = found.picks.filter { it.go }.map { it.file }
        if (files.isEmpty()) return
        Jobs.trash(host, files) { done() }
        host.pop()
    }

    // For screenshots (debug builds only).
    fun demoToggle(i: Int) = list.demoToggle(i)
}

/**
 * A review's list, drawn on one canvas (a chore can find thousands): each bunch's name with Keep all or
 * its other choice on the right, then its files, each with its picture, name, where it is or why, its size,
 * and a pill saying Stays (teal) or Trash (brick). Only rows near the screen are drawn.
 */
@SuppressLint("ViewConstructor")
class TidyList(ctx: Context, private val found: Tidy.Found) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val fs = resources.configuration.fontScale
    var changed: () -> Unit = {}
    var note: (String) -> Unit = {}
    var look: (Tidy.Pick) -> Unit = {}

    private class Row(val bunch: Tidy.Bunch, val pick: Tidy.Pick?, val y: Float, val h: Float)
    private val rows = ArrayList<Row>()
    private val headH = 50 * d
    private val pickH = 66 * d
    private var total = 0f

    private val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; textSize = 15f * d * fs; color = Retro.INK }
    private val sub = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; textSize = 12.5f * d * fs; color = Retro.DIM; fontFeatureSettings = "tnum" }
    private val head = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 13.5f * d * fs; color = Retro.INK }
    private val action = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 13f * d * fs; color = Retro.MUSTARD }
    private val pillText = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 12.5f * d * fs }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pic = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.6f * d }
    private val r = RectF()
    private val dst = RectF()
    private val clip = Path()
    private val seen = Rect()
    private var bandTop = 0f
    private var bandBottom = -1f
    private var pressed = -1
    private val items = HashMap<Tidy.Pick, Item>()
    // Each row's tint follows its choice on a spring (0 stays, 1 goes).
    private val mix = HashMap<Tidy.Pick, Spring>()
    private val clock = Motion.Clock()

    init {
        var y = 0f
        for (b in found.bunches) {
            rows.add(Row(b, null, y, headH)); y += headH
            for (p in b.picks) { rows.add(Row(b, p, y, pickH)); y += pickH }
            y += 8 * d
        }
        total = y
        isClickable = true
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), total.toInt())

    /** The page scrolled: rows coming near the screen are drawn. */
    fun scrolled() {
        if (!getLocalVisibleRect(seen)) return
        if (seen.top < bandTop || seen.bottom > bandBottom) invalidate()
    }

    private fun rowAt(y: Float): Int {
        var lo = 0; var hi = rows.size - 1
        while (lo <= hi) {
            val m = (lo + hi) / 2
            val rw = rows[m]
            if (y < rw.y) hi = m - 1 else if (y >= rw.y + rw.h) lo = m + 1 else return m
        }
        return -1
    }

    override fun onDraw(c: Canvas) {
        if (!getLocalVisibleRect(seen)) seen.set(0, 0, width, resources.displayMetrics.heightPixels)
        val screen = resources.displayMetrics.heightPixels
        bandTop = (seen.top - screen).toFloat().coerceAtLeast(0f)
        bandBottom = (seen.bottom + screen).toFloat()
        val first = rowAt(bandTop).let { if (it < 0) 0 else it }
        for (i in first until rows.size) {
            val rw = rows[i]
            if (rw.y > bandBottom) break
            if (rw.pick == null) drawHead(c, rw) else drawPick(c, rw, i == pressed)
        }
    }

    private fun drawHead(c: Canvas, rw: Row) {
        val b = rw.bunch
        val base = rw.y + rw.h - 14 * d
        val act = actionOf(b)
        val aw = action.measureText(act)
        val size = Sizes.words(b.picks.sumOf { it.size })
        val label = "${b.title} · $size"
        c.drawText(TextUtils.ellipsize(label, head, width - aw - 40 * d, TextUtils.TruncateAt.END).toString(), 12 * d, base, head)
        c.drawText(act, width - 12 * d - aw, base, action)
    }

    /** A bunch's one choice: Keep all, or back to what was suggested, or (nothing suggested) Trash all. */
    private fun actionOf(b: Tidy.Bunch): String = when {
        b.picks.any { it.go } -> "Keep all"
        b.oneStays -> "Keep one"
        else -> "Trash all"
    }

    private fun bunchAction(b: Tidy.Bunch) {
        val was = b.picks.map { it.go }
        when (actionOf(b)) {
            "Keep all" -> b.picks.forEach { it.go = false }
            "Keep one" -> {
                val keep = b.picks.firstOrNull { it.why == "This one stays" } ?: b.picks.first()
                b.picks.forEach { it.go = it !== keep }
            }
            else -> b.picks.forEach { it.go = true }
        }
        Buzz.buzz(this, Buzz.Kind.SOFT)
        glide(b.picks.filterIndexed { i, p -> p.go != was[i] })
        changed()
    }

    private fun drawPick(c: Canvas, rw: Row, isPressed: Boolean) {
        val p = rw.pick!!
        val m = mix[p]?.value ?: if (p.go) 1f else 0f
        val top = rw.y + 3 * d
        val bottom = rw.y + rw.h - 3 * d
        // Going: a breath of brick behind the row. Pressed: a touch of light.
        r.set(4 * d, top, width - 4 * d, bottom)
        if (m > 0.01f) { fill.color = Retro.withAlpha(Retro.BRICK, 0.12f * m); c.drawRoundRect(r, 16 * d, 16 * d, fill) }
        if (isPressed) { fill.color = Retro.withAlpha(Retro.INK, 0.06f); c.drawRoundRect(r, 16 * d, 16 * d, fill) }

        // Its picture, or its kind's drawing in a well; faded a little when it's going.
        val s = 44 * d
        val ty = rw.y + (rw.h - s) / 2
        r.set(14 * d, ty, 14 * d + s, ty + s)
        clip.reset(); clip.addRoundRect(r, 12 * d, 12 * d, Path.Direction.CW)
        val it = items.getOrPut(p) { Item(p.file, p.file.name, p.dir, p.size, p.modified, if (p.dir) Kind.FOLDER else Kind.of(p.file.name)) }
        val bmp: Bitmap? = if (Thumbs.can(it)) Thumbs.get(it, (s).toInt(), this) { b -> if (b != null) invalidate() } ?: Thumbs.any(it) else null
        val fade = 1f - 0.45f * m
        if (bmp != null) {
            pic.alpha = (255 * fade).toInt()
            c.save(); c.clipPath(clip)
            val sc = maxOf(s / bmp.width, s / bmp.height)
            val bw = bmp.width * sc; val bh = bmp.height * sc
            dst.set(r.centerX() - bw / 2, r.centerY() - bh / 2, r.centerX() + bw / 2, r.centerY() + bh / 2)
            c.drawBitmap(bmp, null, dst, pic)
            c.restore()
        } else {
            fill.color = Retro.withAlpha(it.kind.color, 0.16f * fade)
            c.drawPath(clip, fill)
            glyphPaint.color = Retro.withAlpha(it.kind.color, fade)
            Glyphs.draw(c, it.kind.glyph, r.centerX(), r.centerY(), s * 0.55f, glyphPaint)
        }

        // The pill on the right: Stays or Trash, its colour following the choice.
        val word = if (p.go) "Trash" else "Stays"
        val pw = maxOf(pillText.measureText("Stays"), pillText.measureText("Trash")) + 26 * d
        val ph = 30 * d
        val px = width - 12 * d - pw
        val py = rw.y + (rw.h - ph) / 2
        r.set(px, py, px + pw, py + ph)
        val col = Retro.blend(Retro.TEAL, Retro.BRICK, m)
        fill.color = Retro.withAlpha(col, 0.18f + 0.1f * m)
        c.drawRoundRect(r, ph / 2, ph / 2, fill)
        pillText.color = col
        c.drawText(word, r.centerX() - pillText.measureText(word) / 2, r.centerY() + pillText.textSize * 0.35f, pillText)

        // Its name, and why or where it is, with its size.
        val x = 14 * d + s + 12 * d
        val room = px - 10 * d - x
        name.alpha = (255 * (1f - 0.35f * m)).toInt()
        c.drawText(TextUtils.ellipsize(p.file.name, name, room, TextUtils.TruncateAt.MIDDLE).toString(), x, rw.y + rw.h / 2 - 3 * d, name)
        val folder = Folders.nameOf(p.file.parentFile ?: p.file)
        val where = when { p.why == null -> folder; p.why == "This one stays" -> "Stays · $folder"; else -> p.why }
        val line = if (p.dir && p.size == 0L) where else "${Sizes.words(p.size)} · $where"
        sub.color = if (p.why == "This one stays") Retro.TEAL else Retro.DIM
        c.drawText(TextUtils.ellipsize(line, sub, room, TextUtils.TruncateAt.END).toString(), x, rw.y + rw.h / 2 + sub.textSize + 1 * d, sub)
    }

    private fun toggle(i: Int) {
        val rw = rows.getOrNull(i) ?: return
        val p = rw.pick ?: return bunchAction(rw.bunch)
        if (!p.go && rw.bunch.oneStays && rw.bunch.picks.count { !it.go } <= 1) {
            note("One always stays: tap another to keep it first")
            Buzz.buzz(this, Buzz.Kind.REJECT)
            return
        }
        p.go = !p.go
        Buzz.buzz(this, if (p.go) Buzz.Kind.TICK else Buzz.Kind.SOFT)
        glide(listOf(p))
        changed()
    }

    /** Each row's tint springs to its choice. */
    private fun glide(changed: List<Tidy.Pick>) {
        for (p in changed) {
            val t = if (p.go) 1f else 0f
            val s = mix.getOrPut(p) { Motion.settle(1f - t) }
            if (!Motion.on) s.snap(t) else s.to(t)
        }
        invalidate()
        if (!moving && Motion.on) { moving = true; clock.dt(); postOnAnimation(tick) }
    }

    private var moving = false
    private val tick = object : Runnable {
        override fun run() {
            val dt = clock.dt()
            val now = android.os.SystemClock.uptimeMillis()
            var any = false
            val it = mix.entries.iterator()
            while (it.hasNext()) {
                val (_, s) = it.next()
                if (s.step(dt, now)) any = true else it.remove()
            }
            invalidate()
            if (any && isAttachedToWindow) postOnAnimation(this) else moving = false
        }
    }

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { pressed = rowAt(e.y).takeIf { rows.getOrNull(it)?.pick != null } ?: -1; invalidate(); return true }
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val i = rowAt(e.y)
            val rw = rows.getOrNull(i)
            if (rw != null && rw.pick == null && e.x < width - 120 * d) return true
            toggle(i)
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            val p = rows.getOrNull(rowAt(e.y))?.pick ?: return
            Buzz.buzz(this@TidyList, Buzz.Kind.LONG)
            look(p)
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        gestures.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) { if (pressed >= 0) { pressed = -1; invalidate() } }
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        Thumbs.drop(this)
    }

    // For screenshots (debug builds only).
    fun demoToggle(i: Int) { toggle(rows.indexOfFirst { it.pick != null } + i) }
}
