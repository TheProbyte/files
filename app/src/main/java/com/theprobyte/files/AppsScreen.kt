package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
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
 * The apps you installed, grown out of Room's "Apps and Android": each with its icon, how much room it
 * takes and (with Usage access) when you last opened it, biggest first, or least used, or A to Z. Tap one:
 * Open, App info, and Uninstall (held; Android's own uninstaller asks before anything goes). Android itself,
 * and the apps it comes with, can't be removed, and it says so.
 */
@SuppressLint("ViewConstructor")
class AppsScreen(host: MainActivity, from: RectF?, private val rest: Long) : GrowScreen(host, KEY, from) {
    private val title = Ui.title(context, "Apps", 34f)
    private val meta = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val askBox = Ui.vbox(context)
    private val sortBox = FrameLayout(context)
    private val rows = Ui.vbox(context)
    private val android = Ui.vbox(context)
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newSingleThreadExecutor()
    private val icons = HashMap<String, Bitmap>()
    private var apps: List<AppInfo> = emptyList()
    private var allowed = Apps.usageAllowed(host)
    private var sort = 0
    private var first = true
    private var menu: MenuPop? = null
    private var anchor: View? = null
    // An app sent to Android's uninstaller: when Crate is back, it's looked for again.
    private var leaving: AppInfo? = null

    companion object { const val KEY = "apps" }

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
        col.addView(sortBox, Ui.lp(bottom = (8 * d).toInt()))
        col.addView(rows, Ui.lp())
        col.addView(android, Ui.lp(top = (14 * d).toInt()))
        meta.text = "Looking…"

        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (66 * d).toInt()
        row.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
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
            main.post { if (isAttachedToWindow || first) { apps = list; show(fade = first); first = false } }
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

    /** How many, how much, and how many lie unopened. */
    private fun said() {
        val idle = apps.count { Apps.idle(it) }
        meta.text = listOfNotNull("${apps.size} apps · ${Sizes.words(apps.sumOf { it.total })}", if (idle > 0) "$idle not opened in 3 months" else null).joinToString(" · ")
    }

    private fun show(fade: Boolean) {
        val total = apps.sumOf { it.total }
        said()
        rows.removeAllViews()
        val px = (42 * d).toInt()
        for (a in ordered()) {
            val r = AppRow(context, a, icons[a.pkg])
            r.setOnClickListener { v -> Buzz.buzz(v, Buzz.Kind.TICK); menuFor(a, v) }
            Ui.pressable(r, 0.98f)
            rows.addView(r, Ui.lp())
            if (icons[a.pkg] == null && !pool.isShutdown) pool.execute {
                val b = Apps.icon(context, a.pkg, px)
                main.post { if (b != null) { icons[a.pkg] = b; r.icon(b) } }
            }
        }
        if (apps.isEmpty()) rows.addView(Ui.text(context, "No apps of your own on the phone, only Android's", 15f, Fonts.body, Retro.DIM).apply {
            setPadding((12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
        }, Ui.lp())
        if (fade) Motion.enter((0 until minOf(rows.childCount, 12)).map { rows.getChildAt(it) }, step = 30L)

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

    /** Tapped app: Open and App info across the top, Uninstall under them, held. */
    private fun menuFor(a: AppInfo, v: View) {
        if (menu != null) return
        val r = Ui.rectIn(v, this)
        val anc = View(context)
        addView(anc, LayoutParams(r.width().toInt(), r.height().toInt()).apply { leftMargin = r.left.toInt(); topMargin = r.top.toInt() })
        anchor = anc
        val tiles = listOf(
            MenuPop.Row("Open", Glyphs.G.OPEN, Retro.MUSTARD) { Apps.open(host, a.pkg) },
            MenuPop.Row("App info", Glyphs.G.GEAR, Retro.TEAL) { Apps.info(host, a.pkg) },
        )
        val rowsM = listOf(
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
        // Back from Android's uninstaller, or its Usage access page.
        val gone = leaving
        leaving = null
        if (gone != null && !Apps.there(context, gone.pkg)) {
            apps = apps.filter { it.pkg != gone.pkg }
            icons.remove(gone.pkg)
            for (i in 0 until rows.childCount) {
                val r = rows.getChildAt(i) as? AppRow ?: continue
                if (r.app.pkg == gone.pkg) { Motion.fadeAway(rows, r); break }
            }
            said()
            host.note("${gone.label} is gone: ${Sizes.words(gone.total)} back")
        }
        val now = Apps.usageAllowed(context)
        if (now != allowed) { allowed = now; ask(); sorts(); load() }
    }

    override fun onBack(): Boolean {
        menu?.let { if (!it.closing) { it.close(); return true } }
        return false
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        pool.shutdownNow()
        icons.clear()
    }

    // For screenshots (debug builds only).
    fun demoMenu() { (rows.getChildAt(0) as? AppRow)?.let { menuFor(it.app, it) } }
    /** Made-up apps (the emulator has none of its own), as if read, with Usage access as [usage]. */
    fun demo(list: List<AppInfo>, usage: Boolean) {
        pool.shutdownNow()
        allowed = usage
        apps = list.sortedByDescending { it.total }
        ask(); sorts(); show(fade = true)
    }

    /** One app: its icon, name, when it was last opened (or what it is), and its size on the right. */
    private class AppRow(ctx: Context, val app: AppInfo, private var bmp: Bitmap?) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; textSize = 15.5f * d * resources.configuration.fontScale; color = Retro.INK }
        private val sub = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; textSize = 12.5f * d * resources.configuration.fontScale; color = Retro.DIM; fontFeatureSettings = "tnum" }
        private val size = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 15f * d * resources.configuration.fontScale; color = Retro.INK; fontFeatureSettings = "tnum" }
        private val pic = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        private val well = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Retro.withAlpha(Retro.INK, 0.08f) }
        private val clip = Path()
        private val r = RectF()
        private val subText: String
        private val idle = Apps.idle(app)
        private var iconA = 1f
        private val sizeText = Sizes.words(app.total)

        init {
            val used = Apps.said(app)
            val parts = if (app.data >= 0L) "app ${Sizes.words(app.app)}, data ${Sizes.words(app.data)}" else null
            subText = listOfNotNull(used, parts).joinToString(" · ").ifEmpty { "Installed " + Ago.say(app.installed) }
            if (idle) sub.color = Retro.MUSTARD
            contentDescription = "${app.label}, $sizeText. $subText"
        }

        fun icon(b: Bitmap) {
            bmp = b
            iconA = 0f
            animate().cancel()
            val a = android.animation.ValueAnimator.ofFloat(0f, 1f)
            a.duration = 160L
            a.addUpdateListener { iconA = it.animatedValue as Float; invalidate() }
            a.start()
        }

        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (64 * d).toInt())

        override fun onDraw(c: Canvas) {
            val pad = 12 * d
            val s = 42 * d
            val top = (height - s) / 2
            r.set(pad, top, pad + s, top + s)
            clip.reset(); clip.addRoundRect(r, 12 * d, 12 * d, Path.Direction.CW)
            c.drawPath(clip, well)
            val b = bmp
            if (b != null) {
                pic.alpha = (255 * iconA).toInt()
                c.save(); c.clipPath(clip); c.drawBitmap(b, null, r, pic); c.restore()
            } else {
                // No icon (yet): its first letter in the well.
                val l = app.label.take(1).uppercase()
                c.drawText(l, r.centerX() - size.measureText(l) / 2, r.centerY() + size.textSize * 0.35f, size)
            }
            val sw = size.measureText(sizeText)
            val x = r.right + 14 * d
            val right = width - pad
            c.drawText(sizeText, right - sw, height / 2f + size.textSize * 0.35f, size)
            val room = right - sw - 14 * d - x
            c.drawText(TextUtils.ellipsize(app.label, name, room, TextUtils.TruncateAt.END).toString(), x, height / 2f - 4 * d, name)
            c.drawText(TextUtils.ellipsize(subText, sub, room, TextUtils.TruncateAt.END).toString(), x, height / 2f + sub.textSize + 2 * d, sub)
        }
    }
}
