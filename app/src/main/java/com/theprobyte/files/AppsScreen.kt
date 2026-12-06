package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.util.concurrent.Executors

/**
 * The apps you installed, grown out of Room's "Apps and Android". At the top, what all of them take, in
 * three parts: the apps themselves, what they keep (sign-ins, downloads, settings) and their cache (what
 * they can make again), with the dock's button to clear every app's cache through Android (it asks first).
 * Then each app, as Vault draws apps (its mark on glass, in its own colour), with its size, a bar in those
 * three parts and when you last opened it; biggest first, or least used, or A to Z. Tap one: Open, App info
 * (where its own cache or storage is cleared), and Uninstall (held; Android's own uninstaller asks before
 * anything goes). Android itself, and the apps it comes with, can't be removed, and it says so.
 */
@SuppressLint("ViewConstructor")
class AppsScreen(host: MainActivity, from: RectF?, private val rest: Long) : GrowScreen(host, KEY, from) {
    private val title = Ui.title(context, "Apps", 34f)
    private val meta = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val askBox = Ui.vbox(context)
    private val partsBox = Ui.vbox(context)
    private val sortBox = FrameLayout(context)
    private val rows = Ui.vbox(context)
    private val android = Ui.vbox(context)
    private val clearButton = Ui.button(context, "Clear caches", glyph = Glyphs.G.SPARKLE) { clearCaches() }.apply { glyphColor = Retro.TEAL }
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newSingleThreadExecutor()
    private var apps: List<AppInfo> = emptyList()
    private var allowed = Apps.usageAllowed(host)
    private var sort = 0
    private var first = true
    private var menu: MenuPop? = null
    private var anchor: View? = null
    // An app sent to Android's uninstaller: when Crate is back, it's looked for again.
    private var leaving: AppInfo? = null
    // Sent to Android's "clear every app's cache": how much cache there was, to say what came back.
    private var cacheBefore = -1L
    private var demoing = false
    // Sent to an app's App info (to clear its cache or storage, say): back here, what came back is said.
    private var visiting: AppInfo? = null

    companion object {
        const val KEY = "apps"
        /** The three parts, the same colours everywhere on the page. */
        val APP get() = Retro.withAlpha(Retro.INK, 0.5f)
        val KEPT get() = Retro.MUSTARD
        val CACHE get() = Retro.TEAL
    }

    init {
        val col = page.content
        col.setPadding((10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        val head = Ui.vbox(context)
        head.setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (14 * d).toInt())
        head.addView(Ui.text(context, "What takes room", 13f, Fonts.body, Retro.DIM), Ui.lp())
        head.addView(title, Ui.lp(top = (2 * d).toInt()))
        head.addView(meta, Ui.lp(top = (4 * d).toInt()))
        col.addView(head, Ui.lp())
        col.addView(askBox, Ui.lp(bottom = (12 * d).toInt()))
        col.addView(partsBox, Ui.lp(bottom = (14 * d).toInt()))
        col.addView(sortBox, Ui.lp(bottom = (8 * d).toInt()))
        col.addView(rows, Ui.lp())
        col.addView(android, Ui.lp(top = (14 * d).toInt()))
        meta.text = "Looking…"
        rows.addView(Waiting(context, "Reading your apps…"), Ui.lp())

        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (66 * d).toInt()
        row.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        row.addView(clearButton, LinearLayout.LayoutParams(0, (52 * d).toInt(), 1f).apply { leftMargin = (12 * d).toInt() })
        clearButton.visibility = View.GONE
        page.dock.addView(row, Ui.lp())

        ask()
        sorts()
        load()
    }

    /** Without Usage access, a kind word about what it would show, and the way to Android's switch. */
    private fun ask() {
        askBox.removeAllViews()
        if (allowed) { askBox.visibility = View.GONE; return }
        askBox.visibility = View.VISIBLE
        val card = Ui.vbox(context)
        card.background = Glass(22 * d, d, null, Glass.Depth.PANEL)
        card.setPadding((18 * d).toInt(), (16 * d).toInt(), (18 * d).toInt(), (16 * d).toInt())
        card.addView(Ui.text(context, "See what each app keeps, and when you last opened it", 15.5f, Fonts.bodyMedium), Ui.lp())
        card.addView(Ui.text(context, "Android keeps these behind Usage access. Crate only reads sizes and dates, here on the phone. " +
            "Until then, the sizes are the apps themselves.", 13.5f, Fonts.body, Retro.DIM), Ui.lp(top = (6 * d).toInt()))
        val b = Ui.button(context, "Allow usage access", filled = true) { Apps.askUsage(host) }
        b.setPadding((18 * d).toInt(), 0, (18 * d).toInt(), 0)
        card.addView(b, LinearLayout.LayoutParams(Ui.WRAP, (46 * d).toInt()).apply { topMargin = (14 * d).toInt() })
        askBox.addView(card, Ui.lp())
    }

    /** What all the apps take, in three parts, and what each part means. */
    private fun parts() {
        partsBox.removeAllViews()
        if (!allowed || apps.isEmpty()) { partsBox.visibility = View.GONE; return }
        partsBox.visibility = View.VISIBLE
        val tiles = Ui.hbox(context)
        val app = apps.sumOf { it.app }
        val kept = apps.sumOf { it.kept }
        val cache = apps.sumOf { it.cache }
        for ((i, p) in listOf(Triple("The apps", app, APP), Triple("What they keep", kept, KEPT), Triple("Cache", cache, CACHE)).withIndex()) {
            val t = Ui.vbox(context)
            t.background = Glass(18 * d, d, null, Glass.Depth.WELL)
            t.setPadding((12 * d).toInt(), (11 * d).toInt(), (10 * d).toInt(), (11 * d).toInt())
            val top = Ui.hbox(context)
            top.gravity = Gravity.CENTER_VERTICAL
            top.addView(Dot(context, p.third), LinearLayout.LayoutParams((8 * d).toInt(), (8 * d).toInt()).apply { rightMargin = (6 * d).toInt() })
            top.addView(Ui.text(context, p.first, 12f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END })
            t.addView(top, Ui.lp())
            t.addView(Ui.text(context, Sizes.words(p.second), 17f, Fonts.bodyMedium).apply { fontFeatureSettings = "tnum"; isSingleLine = true }, Ui.lp(top = (5 * d).toInt()))
            tiles.addView(t, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply {
                if (i > 0) leftMargin = (4 * d).toInt(); if (i < 2) rightMargin = (4 * d).toInt()
            })
        }
        partsBox.addView(tiles, Ui.lp().apply { leftMargin = (4 * d).toInt(); rightMargin = (4 * d).toInt() })
        partsBox.addView(Ui.text(context, "What an app keeps is its own: sign-ins, downloads, settings. Clearing it (in its App info) " +
            "starts the app over. Cache is what it can make again, so clearing it is safe.", 13f, Fonts.body, Retro.DIM).apply {
            setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), 0)
        }, Ui.lp())
    }

    private fun sorts() {
        sortBox.removeAllViews()
        val names = if (allowed) listOf("Biggest", "Least used", "A to Z") else listOf("Biggest", "A to Z")
        if (sort >= names.size) sort = 0
        sortBox.addView(Ui.pills(context, names, sort) { i -> sort = i; show(fade = false) }, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
    }

    private fun load() {
        if (pool.isShutdown) return
        pool.execute {
            val list = Apps.read(context)
            main.post { if ((isAttachedToWindow || first) && !demoing) { apps = list; show(fade = first); first = false; afterClear(); afterVisit() } }
        }
    }

    private fun ordered(): List<AppInfo> {
        val name = if (allowed) listOf("Biggest", "Least used", "A to Z") else listOf("Biggest", "A to Z")
        return when (name.getOrNull(sort)) {
            "Least used" -> apps.sortedWith(compareBy<AppInfo> { it.lastUsed.coerceAtLeast(0L) }.thenByDescending { it.total })
            "A to Z" -> apps.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
            else -> apps
        }
    }

    /** How many, how much, and how many lie unopened; the dock's button says how much cache there is. */
    private fun said() {
        val idle = apps.count { Apps.idle(it) }
        meta.text = listOfNotNull("${apps.size} apps · ${Sizes.words(apps.sumOf { it.total })}", if (idle > 0) "$idle not opened in 3 months" else null).joinToString(" · ")
        val cache = apps.sumOf { it.cache }
        val can = allowed && cache > 0L
        clearButton.text = "Clear every app's cache · ${Sizes.words(cache)}"
        if (can != clearButton.isShown) Motion.show(clearButton, can)
    }

    private fun show(fade: Boolean) {
        val total = apps.sumOf { it.total }
        said()
        parts()
        rows.removeAllViews()
        val biggest = apps.maxOfOrNull { it.total } ?: 1L
        for (a in ordered()) {
            val r = AppRow(context, a, biggest)
            r.setOnClickListener { v -> Buzz.buzz(v, Buzz.Kind.TICK); menuFor(a, v) }
            Ui.pressable(r, 0.98f)
            rows.addView(r, Ui.lp())
            if (AppMarks.ready(a.pkg) == null && !pool.isShutdown) pool.execute {
                val icon = Apps.icon(context, a.pkg)
                main.post { if (isAttachedToWindow && icon != null) AppMarks.want(a.pkg, icon, r) }
            }
        }
        if (apps.isEmpty()) rows.addView(Ui.text(context, "No apps of your own on the phone, only Android's", 15f, Fonts.body, Retro.DIM).apply {
            setPadding((12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
        }, Ui.lp())
        // The three parts at the top rise in first, then the apps under them, rather than the parts popping in.
        if (fade) Motion.enter(listOf<View>(partsBox) + (0 until minOf(rows.childCount, 12)).map { rows.getChildAt(it) }, step = 30L)

        // Android and the apps it comes with: the rest of the room, which can't be removed.
        android.removeAllViews()
        val sys = (rest - total).coerceAtLeast(0L)
        val box = Ui.vbox(context)
        box.background = Glass(20 * d, d, null, Glass.Depth.WELL)
        box.setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
        val top = Ui.hbox(context)
        top.gravity = Gravity.CENTER_VERTICAL
        top.addView(Ui.text(context, "Android and its own apps", 15.5f), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (allowed && sys > 0) top.addView(Ui.text(context, Sizes.words(sys), 15f, Fonts.bodyMedium).apply { fontFeatureSettings = "tnum" })
        box.addView(top, Ui.lp())
        box.addView(Ui.text(context, "The phone's own system can't be removed. Apps it came with can be turned off from their App info, " +
            "but they keep their room.", 13.5f, Fonts.body, Retro.DIM), Ui.lp(top = (6 * d).toInt()))
        android.addView(box, Ui.lp())
    }

    /** Android's "clear every app's cache": it asks first; back here, the list is read again and says what came back. */
    private fun clearCaches() {
        cacheBefore = apps.sumOf { it.cache }
        if (!Apps.clearCaches(host)) { cacheBefore = -1L; host.note("Android didn't offer that here: each app's App info can clear its own") }
    }

    private fun afterClear() {
        if (cacheBefore < 0L) return
        val back = cacheBefore - apps.sumOf { it.cache }
        cacheBefore = -1L
        if (back > 0L) host.note("Caches cleared: ${Sizes.words(back)} back")
    }

    /** Tapped app: Open and App info across the top; under them its cache or storage, then Uninstall, held. */
    private fun menuFor(a: AppInfo, v: View) {
        if (menu != null) return
        val r = Ui.rectIn(v, this)
        val anc = View(context)
        addView(anc, LayoutParams(r.width().toInt(), r.height().toInt()).apply { leftMargin = r.left.toInt(); topMargin = r.top.toInt() })
        anchor = anc
        val tiles = listOf(
            MenuPop.Row("Open", Glyphs.G.OPEN, Retro.MUSTARD) { Apps.open(host, a.pkg) },
            MenuPop.Row("App info", Glyphs.G.GEAR, Retro.TEAL) { visiting = a; Apps.info(host, a.pkg) },
        )
        val rowsM = listOfNotNull(
            // Only Android may clear another app's things: its App info page, at Storage and cache.
            if (a.data > 0L) MenuPop.Row("Clear cache or storage", Glyphs.G.SPARKLE, Retro.TEAL, detail = Sizes.words(a.data)) {
                visiting = a
                Apps.info(host, a.pkg)
                host.note("On its page: Storage and cache. Clear cache is safe; Clear storage starts the app over")
            } else null,
            MenuPop.Row("Uninstall", Glyphs.G.TRASH, Retro.BRICK, holdMs = 700L, detail = Sizes.words(a.total)) { leaving = a; Apps.uninstall(host, a.pkg) },
        )
        lateinit var m: MenuPop
        m = MenuPop(context, anc, rowsM, { host.note(it) }, {
            if (menu === m) { menu = null; Motion.blurBehind(page, false); anchor?.let { x -> Ui.detach(x); anchor = null } }
        }, tiles, beside = true)
        menu = m
        Motion.blurBehind(page, true)
        m.open(this)
    }

    override fun shownAgain() {
        // Back from Android's uninstaller, its Usage access page, or clearing caches.
        val gone = leaving
        leaving = null
        if (gone != null && !Apps.there(context, gone.pkg)) {
            apps = apps.filter { it.pkg != gone.pkg }
            for (i in 0 until rows.childCount) {
                val r = rows.getChildAt(i) as? AppRow ?: continue
                if (r.app.pkg == gone.pkg) { Motion.fadeAway(rows, r); break }
            }
            said()
            parts()
            host.note("${gone.label} is gone: ${Sizes.words(gone.total)} back")
        }
        // Whatever happened away (a cache cleared, an app updated), the page reads everything again quietly.
        val now = Apps.usageAllowed(context)
        if (now != allowed) { allowed = now; ask(); sorts() }
        if (!demoing) load()
    }

    /** Back from an app's App info: if it gave room back, the pill says how much. */
    private fun afterVisit() {
        val was = visiting ?: return
        visiting = null
        val now = apps.firstOrNull { it.pkg == was.pkg } ?: return
        val back = was.total - now.total
        if (back > 1_000_000L) host.note("${was.label}: ${Sizes.words(back)} back")
    }

    override fun onBack(): Boolean {
        menu?.let { if (!it.closing) { it.close(); return true } }
        return false
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        pool.shutdownNow()
        AppMarks.forget()
    }

    // For screenshots (debug builds only).
    fun demoMenu() { (rows.getChildAt(0) as? AppRow)?.let { menuFor(it.app, it) } }
    /** Made-up apps (the emulator has none of its own), as if read, with Usage access as [usage]. */
    fun demo(list: List<AppInfo>, usage: Boolean) {
        demoing = true
        allowed = usage
        apps = list.sortedByDescending { it.total }
        ask(); sorts(); show(fade = true)
    }

    /** A dot in one of the three parts' colours. */
    private class Dot(ctx: Context, private val color: Int) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) { p.color = color; c.drawCircle(width / 2f, height / 2f, minOf(width, height) / 2f, p) }
    }

    /**
     * One app: its tile, name, what it keeps or when it was last opened, its size on the right, and under
     * the words a bar as long as its share of the biggest, in the three parts.
     */
    private class AppRow(ctx: Context, val app: AppInfo, private val biggest: Long) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val fs = resources.configuration.fontScale
        private val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; textSize = 15.5f * d * fs; color = Retro.INK }
        private val sub = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; textSize = 12.5f * d * fs; color = Retro.DIM; fontFeatureSettings = "tnum" }
        private val size = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 15f * d * fs; color = Retro.INK; fontFeatureSettings = "tnum" }
        private val bar = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        private val seg = RectF()
        private val clip = android.graphics.Path()
        private val lenR = RectF()
        // The name and second line as they fit, worked out once for this width (not on every draw).
        private var nameFit: String? = null
        private var subFit: String? = null
        private var fitWidth = -1
        private val subText: String
        private val idle = Apps.idle(app)
        private val sizeText = Sizes.words(app.total)

        init {
            val used = Apps.said(app)
            val keeps = if (app.data >= 0L) {
                if (app.cache > 0L) "keeps ${Sizes.words(app.kept)}, cache ${Sizes.words(app.cache)}" else "keeps ${Sizes.words(app.kept)}"
            } else null
            subText = listOfNotNull(keeps, used).joinToString(" · ").replaceFirstChar { it.uppercase() }.ifEmpty { "Installed " + Ago.say(app.installed) }
            if (idle) sub.color = Retro.MUSTARD
            contentDescription = "${app.label}, $sizeText. $subText"
        }

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (74 * d).toInt())

        override fun onDraw(c: Canvas) {
            val pad = 12 * d
            val s = 48 * d
            val top = (height - s) / 2
            r.set(pad, top, pad + s, top + s)
            AppTile.draw(c, r, app.pkg, app.label, d)
            val sw = size.measureText(sizeText)
            val x = r.right + 14 * d
            val right = width - pad
            val mid = height / 2f
            c.drawText(sizeText, right - sw, mid - 7 * d, size)
            val room = right - sw - 12 * d - x
            if (fitWidth != width) { fitWidth = width; nameFit = null; subFit = null }
            val nameNow = nameFit ?: TextUtils.ellipsize(app.label, name, room, TextUtils.TruncateAt.END).toString().also { nameFit = it }
            val subNow = subFit ?: TextUtils.ellipsize(subText, sub, right - x, TextUtils.TruncateAt.END).toString().also { subFit = it }
            c.drawText(nameNow, x, mid - 7 * d, name)
            c.drawText(subNow, x, mid + 11 * d, sub)
            // Its share of the biggest app, in three parts: the app, what it keeps, its cache.
            val by = mid + 20 * d
            val full = right - x
            val len = (full * app.total.toFloat() / biggest.coerceAtLeast(1L)).coerceAtLeast(4 * d)
            seg.set(x, by, x + full, by + 4 * d)
            bar.color = Retro.withAlpha(Retro.INK, 0.06f)
            c.drawRoundRect(seg, 2 * d, 2 * d, bar)
            lenR.set(x, by, x + len, by + 4 * d)
            clip.reset(); clip.addRoundRect(lenR, 2 * d, 2 * d, android.graphics.Path.Direction.CW)
            c.save(); c.clipPath(clip)
            val t = app.total.coerceAtLeast(1L).toFloat()
            var at = part(c, app.app, APP, x, by, len / t)
            at = part(c, app.kept, KEPT, at, by, len / t)
            part(c, app.cache, CACHE, at, by, len / t)
            c.restore()
        }

        /** One part of the bar, from [at]; says where the next one starts. */
        private fun part(c: Canvas, bytes: Long, color: Int, at: Float, by: Float, perByte: Float): Float {
            if (bytes <= 0L) return at
            val w = bytes * perByte
            bar.color = color
            c.drawRect(at, by, at + w, by + 4 * d, bar)
            return at + w
        }
    }
}
