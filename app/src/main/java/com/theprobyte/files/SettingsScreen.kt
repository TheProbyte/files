package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout

/** The pages of Settings. */
enum class SettingsPage(val title: String) {
    LOOK("Look"),
    FEEL("Feel"),
    UPDATES("Updates"),
    DRIVE("Google Drive"),
    HELP("Help"),
}

/** Every setting, and the words it can be found by. */
object SettingsIndex {
    class Entry(val page: SettingsPage, val key: String, val title: String, val words: String)

    val all = listOf(
        Entry(SettingsPage.LOOK, "wall", "Colours", "colour color wallpaper theme palette photo accent bloom"),
        Entry(SettingsPage.LOOK, "font", "Title font", "font typeface serif retro grotesk mono thin titles"),
        Entry(SettingsPage.LOOK, "black", "Pure black", "black dark amoled oled background"),
        Entry(SettingsPage.LOOK, "dates", "Dates on lines", "date dates time when changed modified day lines rows right"),
        Entry(SettingsPage.LOOK, "frost", "Frosted dock", "frosted glass blur dock bottom bar"),
        Entry(SettingsPage.FEEL, "buzz", "Vibration", "haptics vibration buzz"),
        Entry(SettingsPage.FEEL, "shade", "Long copies in the shade", "notification notifications shade progress copy copies background"),
        Entry(SettingsPage.UPDATES, "update", "Updates", "update new version release download install latest github"),
        Entry(SettingsPage.DRIVE, "drive", "Google Drive", "google drive cloud sign in account backup upload online"),
        Entry(SettingsPage.HELP, "access", "All files access", "permission access files storage allow manage"),
        Entry(SettingsPage.HELP, "crash", "Crash log", "crash log error bug claude"),
        Entry(SettingsPage.HELP, "kept", "Kept from Tidy up", "tidy keep kept wanted suggest screenshots forget again"),
        Entry(SettingsPage.HELP, "smooth", "Show smoothness", "smoothness smooth frames fps jank slow lag meter performance"),
    )

    fun search(q: String): List<Entry> {
        val words = fold(q).split(' ').filter { it.isNotBlank() }
        return all.filter { e ->
            val hay = fold(e.title + " " + e.words + " " + e.page.title)
            words.all { hay.contains(it) }
        }
    }

    private fun fold(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
}

/** Shared bits for Settings pages: rounded groups of rows with hairlines between, glass tiles and cards (as in Vault). */
object SettingsUi {
    fun group(ctx: Context, rows: List<View>): LinearLayout {
        val d = ctx.resources.displayMetrics.density
        val g = Ui.vbox(ctx)
        g.background = Glass(22 * d, d)
        g.setPadding((18 * d).toInt(), (2 * d).toInt(), (14 * d).toInt(), (2 * d).toInt())
        for ((i, r) in rows.withIndex()) {
            if (i > 0) g.addView(View(ctx).apply { setBackgroundColor(Retro.withAlpha(Retro.INK, 0.08f)) }, Ui.lp(h = d.toInt().coerceAtLeast(1)))
            if (r is LinearLayout && r.minimumHeight == 0) r.minimumHeight = (58 * d).toInt()
            g.addView(r, Ui.lp())
        }
        return g
    }

    /** A row that opens something: a "›" on the right. */
    fun link(ctx: Context, title: String, sub: String?, onClick: (View) -> Unit): LinearLayout =
        Ui.row(ctx, title, sub, Ui.text(ctx, "›", 22f, Fonts.body, Retro.DIM), onClick)

    /** A page of Settings as a glass tile, lit from inside in its icon's colour: the icon, the name, and how it's set. */
    fun tile(ctx: Context, glyph: Glyphs.G, color: Int, name: String, blurb: String, onClick: (View) -> Unit): View {
        val d = ctx.resources.displayMetrics.density
        val t = Ui.vbox(ctx)
        t.background = Glass(24 * d, d).apply { glow = color; glowX = 31 * d; glowY = 31 * d }
        t.setPadding((16 * d).toInt(), (16 * d).toInt(), (14 * d).toInt(), (14 * d).toInt())
        t.minimumHeight = (132 * d).toInt()
        t.addView(GlyphView(ctx, glyph, color), LinearLayout.LayoutParams((30 * d).toInt(), (30 * d).toInt()))
        // Space, not a plain View: a plain one measures to all the room offered, and the tiles grew to the screen's height.
        t.addView(android.widget.Space(ctx), LinearLayout.LayoutParams(1, 0, 1f).apply { topMargin = (14 * d).toInt() })
        t.addView(Ui.text(ctx, name, 16f, Fonts.bodyMedium, Retro.INK).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
        t.addView(Ui.text(ctx, blurb, 12.5f, Fonts.body, Retro.DIM).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, Ui.lp(top = (2 * d).toInt()))
        Ui.pressable(t, 0.96f)
        t.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); onClick(it) }
        return t
    }

    /** A status card at the top of Settings: something big to read ([big]), then what it is and how it's going. */
    fun card(ctx: Context, big: View, name: String, blurb: String, glow: Int? = null, onClick: (View) -> Unit): View {
        val d = ctx.resources.displayMetrics.density
        val t = Ui.vbox(ctx)
        t.background = Glass(24 * d, d, null, Glass.Depth.FLOAT).apply { this.glow = glow; glowX = 38 * d; glowY = 36 * d }
        t.setPadding((16 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (14 * d).toInt())
        t.addView(big)
        t.addView(Ui.text(ctx, name, 14f, Fonts.bodyMedium, Retro.INK).apply { isSingleLine = true })
        t.addView(Ui.text(ctx, blurb, 12.5f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }, Ui.lp(top = (1 * d).toInt()))
        Ui.pressable(t, 0.96f)
        t.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); onClick(it) }
        return t
    }

    /** Brings a setting to your eye after a search: it glows mustard, then fades. */
    fun pulse(v: View) {
        val d = v.resources.displayMetrics.density
        val bg = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 14 * d; setColor(Retro.withAlpha(Retro.MUSTARD, 0.28f)) }
        v.background = bg
        val a = android.animation.ValueAnimator.ofInt(255, 0)
        a.duration = 1500
        a.addUpdateListener { bg.alpha = it.animatedValue as Int }
        a.start()
        Buzz.buzz(v, Buzz.Kind.SOFT)
    }

    /** "3 days ago", "today, 3:06 PM": Crate's own date words (Android's relative ones load a moment late, the first time). */
    fun ago(t: Long): String = if (t <= 0L) "never" else Ago.say(t)
}

/** A line drawing from [Glyphs], in one colour, for a Settings tile. */
class GlyphView(ctx: Context, private val g: Glyphs.G, color: Int) : View(ctx) {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeWidth = 1.8f * resources.displayMetrics.density
    }

    override fun onDraw(c: android.graphics.Canvas) {
        Glyphs.draw(c, g, width / 2f, height / 2f, width.toFloat(), paint)
    }
}

/**
 * The colours in use now, as Bloom's stripe (the strongest deepened, then the strongest three), with
 * red after a gap: so they can be checked against Bloom's home screen.
 */
class InUse(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val clip = android.graphics.Path()
    private val rf = android.graphics.RectF()

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((4 * 26 * d + 22 * d).toInt(), (24 * d).toInt())

    override fun onDraw(c: android.graphics.Canvas) {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(Retro.MUSTARD, hsv)
        hsv[2] *= 0.61f
        val stripe = intArrayOf(android.graphics.Color.HSVToColor(hsv), Retro.MUSTARD, Retro.TEAL, Retro.ORANGE)
        val seg = 26 * d
        val cy = height / 2f
        rf.set(d, cy - 4 * d, d + 4 * seg, cy + 4 * d)
        clip.reset()
        clip.addRoundRect(rf, 4 * d, 4 * d, android.graphics.Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        for ((k, col) in stripe.withIndex()) {
            paint.color = col
            c.drawRect(d + k * seg, rf.top, d + (k + 1) * seg, rf.bottom, paint)
        }
        c.restore()
        paint.color = Retro.BRICK
        c.drawCircle(rf.right + 15 * d, cy, 5 * d, paint)
    }
}

/** Settings: two cards that say how things are, then every page as a glass tile, two by two. Search is in the dock. */
@SuppressLint("ViewConstructor")
class SettingsScreen(host: MainActivity) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val page = Page(context, bottomAlign = true)
    private val list = Ui.vbox(context)
    private val search = Ui.input(context, "Search settings")
    private var built = false

    init {
        val head = Ui.vbox(context)
        head.setPadding((4 * d).toInt(), (28 * d).toInt(), 0, (18 * d).toInt())
        head.addView(Ui.title(context, "Settings", 36f))
        head.addView(Ui.text(context, "Crate ${BuildInfo.version(context)} · " + if (Drive.signedIn(context)) "only what you copy to Drive leaves the phone" else "nothing leaves the phone", 13f, Fonts.body, Retro.DIM), Ui.lp(top = (2 * d).toInt()))
        page.content.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), (10 * d).toInt())
        page.content.addView(head, Ui.lp())
        page.content.addView(list, Ui.lp())

        val bar = Ui.hbox(context)
        bar.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        search.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = build(false)
        })
        search.setOnEditorActionListener { _, _, _ -> host.hideKeyboard(); true }
        val lead = GlyphTap(context, Glyphs.G.SEARCH, Retro.DIM) { host.showKeyboard(search) }
        val pill = Ui.pill(context, null, search)
        pill.addView(lead, 0, LinearLayout.LayoutParams((26 * d).toInt(), (40 * d).toInt()).apply { rightMargin = (6 * d).toInt() })
        pill.minimumHeight = (52 * d).toInt()
        bar.addView(pill, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (10 * d).toInt() })
        page.dock.addView(bar, Ui.lp())
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    override fun onShown() {
        build(!built)
        built = true
    }

    override fun onBack(): Boolean {
        if (search.text.isNotEmpty()) { search.setText(""); host.hideKeyboard(); return true }
        return false
    }

    /** Types into search, as you would (for screenshots). */
    fun demoSearch(q: String) = search.setText(q)

    private fun open(p: SettingsPage, focus: String? = null) { host.hideKeyboard(); host.push(SettingsPageScreen(host, p, focus)) }

    private fun build(animate: Boolean) {
        list.removeAllViews()
        val q = search.text.toString().trim()
        if (q.isNotEmpty()) {
            val hits = SettingsIndex.search(q)
            if (hits.isEmpty()) {
                list.addView(Ui.text(context, "Nothing matches “$q”", 15f, Fonts.body, Retro.DIM), Ui.lp(bottom = (12 * d).toInt()))
                return
            }
            val rows = hits.map { e -> SettingsUi.link(context, e.title, e.page.title) { open(e.page, e.key) } }
            list.addView(SettingsUi.group(context, rows), Ui.lp(bottom = (10 * d).toInt()))
            Motion.enter(rows, step = 22L)
            return
        }
        val prefs = CrateApp.prefs(context)
        val parts = ArrayList<View>()

        // How things are: room on the phone, and which version this is.
        val cards = Ui.hbox(context)
        cards.gravity = Gravity.TOP
        val room = Room.now()
        val free = Ui.text(context, Sizes.words(room.free), 30f, Fonts.display, Retro.INK).apply { setPadding(0, (2 * d).toInt(), 0, (2 * d).toInt()) }
        cards.addView(SettingsUi.card(context, free, "Free", "of ${Sizes.words(room.total)} on the phone",
            if (room.usedK > 0.9f) Retro.BRICK else Retro.TEAL) { host.popTo { it is HomeScreen } },
            LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = (10 * d).toInt() })
        val ver = Ui.text(context, BuildInfo.version(context), 22f, Fonts.display, Retro.INK).apply { setPadding(0, (8 * d).toInt(), 0, (6 * d).toInt()) }
        cards.addView(SettingsUi.card(context, ver, "Updates", Updater.found?.let { f -> "0.1.${f.build} is ready" } ?: "Installed " + SettingsUi.ago(Updates.installedAt(context)), null) { open(SettingsPage.UPDATES) },
            LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        list.addView(cards, Ui.lp(bottom = (10 * d).toInt()))
        parts.add(cards)

        val tiles = listOf(
            SettingsUi.tile(context, Glyphs.G.EYE, Retro.ORANGE, "Look", if (prefs.wallColors) "Colours from your wallpaper" else "Colours, font, dock") { open(SettingsPage.LOOK) },
            SettingsUi.tile(context, Glyphs.G.SPARKLE, Retro.AVOCADO, "Feel", when (prefs.haptics) { 0 -> "Vibration off"; 2 -> "Stronger vibration"; else -> "One buzz" }) { open(SettingsPage.FEEL) },
            SettingsUi.tile(context, Glyphs.G.DOWNLOAD, Retro.MUSTARD, "Updates", if (Updater.found != null) "A new version is ready" else "From GitHub") { open(SettingsPage.UPDATES) },
            SettingsUi.tile(context, Glyphs.G.CODE, Retro.TEAL, "Help", "All files access, crash log") { open(SettingsPage.HELP) },
            SettingsUi.tile(context, Glyphs.G.CLOUD, Retro.TEAL, "Google Drive", if (Drive.signedIn(context)) Drive.email(context).ifEmpty { "Signed in" } else "Not signed in") { open(SettingsPage.DRIVE) },
        )
        for (i in tiles.indices step 2) {
            val row = Ui.hbox(context)
            row.gravity = Gravity.TOP
            row.addView(tiles[i], LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = (10 * d).toInt() })
            row.addView(tiles.getOrNull(i + 1) ?: View(context), LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
            list.addView(row, Ui.lp(bottom = (10 * d).toInt()))
            parts.add(row)
        }
        if (animate) Motion.enter(parts)
    }
}

/** One page of Settings. [focus] is a setting to scroll to and pulse (from search). */
@SuppressLint("ViewConstructor")
class SettingsPageScreen(host: MainActivity, private val which: SettingsPage, private val focus: String? = null) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val page = Page(context, bottomAlign = true)
    private val list = Ui.vbox(context)
    private val keyed = HashMap<String, View>()
    private val prefs = CrateApp.prefs(context)
    private val main = Handler(Looper.getMainLooper())
    private var built = false
    // Updates: what it says, the ring while it looks or downloads, and the one button.
    private val updateWords = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM)
    private val updateRing = RingView(context)
    private val updateButton = Ui.button(context, "Check for updates", filled = true, glyph = Glyphs.G.DOWNLOAD) { updateTapped() }

    init {
        val head = Ui.vbox(context)
        head.setPadding((4 * d).toInt(), (28 * d).toInt(), 0, (18 * d).toInt())
        head.addView(Ui.title(context, which.title, 30f))
        page.content.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), (10 * d).toInt())
        page.content.addView(head, Ui.lp())
        page.content.addView(list, Ui.lp())
        val bar = Ui.hbox(context)
        bar.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        bar.addView(Ui.text(context, "Settings", 14f, Fonts.body, Retro.DIM), LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (14 * d).toInt() })
        page.dock.addView(bar, Ui.lp())
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    override fun onShown() {
        build()
        if (!built) {
            built = true
            Motion.enter((0 until list.childCount).map { list.getChildAt(it) })
            focus?.let { k -> keyed[k]?.let { v -> postDelayed({
                var y = 0
                var p: View? = v
                while (p != null && p !== page.scroll) { y += p.top; p = p.parent as? View }
                page.scroll.smoothScrollTo(0, (y - 140 * d).toInt().coerceAtLeast(0))
                SettingsUi.pulse(v)
            }, 360) } }
        }
    }

    private fun keep(key: String, v: View): View { keyed[key] = v; return v }

    private fun note(text: String): View = Ui.text(context, text, 13f, Fonts.body, Retro.DIM).apply {
        setPadding((6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt(), (14 * d).toInt())
    }

    private fun gap() = list.addView(View(context), Ui.lp(h = (12 * d).toInt()))
    private fun group(vararg rows: View) = list.addView(SettingsUi.group(context, rows.toList()), Ui.lp())
    private fun padded(v: View, bottom: Float = 14f) = v.apply { setPadding(0, (14 * d).toInt(), 0, (bottom * d).toInt()) }

    private fun build() {
        list.removeAllViews()
        keyed.clear()
        when (which) {
            SettingsPage.LOOK -> look()
            SettingsPage.FEEL -> feel()
            SettingsPage.UPDATES -> updates()
            SettingsPage.DRIVE -> drive()
            SettingsPage.HELP -> help()
        }
    }

    // ---- Look ----

    private fun look() {
        group(keep("wall", padded(Ui.pillsRow(context, "Colours", listOf("Bloom's", "Wallpaper"), if (prefs.wallColors) 1 else 0) { v ->
            val on = v == 1
            if (on == prefs.wallColors) return@pillsRow
            val photo = prefs.wallPhotoColors
            when {
                !on -> { prefs.wallColors = false; Retro.applyRing(null); host.recreateToSettings(SettingsPage.LOOK) }
                photo != null -> { prefs.wallColors = true; Retro.applyRing(photo); host.recreateToSettings(SettingsPage.LOOK) }
                else -> pickWall()
            }
        }, 8f)),
            Ui.row(context, "In use now", null, InUse(context)),
            *(if (prefs.wallColors) arrayOf(keep("photo", SettingsUi.link(context, "Wallpaper photo", "Pick it again after changing your wallpaper") { pickWall() })) else emptyArray()))
        list.addView(note("Wallpaper asks for the photo on your home screen, then takes its colours the way Bloom does, background included. Only the colours are kept, never the photo. Red still means danger."), Ui.lp())
        group(keep("font", padded(Ui.pillsRow(context, "Title font", Fonts.NAMES, prefs.appFont.coerceIn(0, Fonts.NAMES.size - 1), { Fonts.face(it) }) { v ->
            if (v == prefs.appFont) return@pillsRow
            prefs.appFont = v
            host.recreateToSettings(SettingsPage.LOOK)
        })))
        list.addView(note("For titles and headings, as in Bloom. File names stay in Outfit."), Ui.lp())
        group(
            keep("black", Ui.row(context, "Pure black", "The darkest look, for the deepest blacks",
                Toggle(context, prefs.pureBlack) { v -> prefs.pureBlack = v; Retro.pureBlack(v); host.recreateToSettings(SettingsPage.LOOK) })),
            keep("dates", Ui.row(context, "Dates on lines", "Each file's date, small on the right of its line",
                Toggle(context, prefs.dates) { v -> prefs.dates = v })),
            keep("frost", Ui.row(context, "Frosted dock", "Files scroll under the bottom bar, softly blurred",
                Toggle(context, prefs.frostedDock) { v -> prefs.frostedDock = v; Page.frosted = v; Page.refreshAll(host.window.decorView) })),
        )
    }

    private fun pickWall() {
        host.pickPhoto { uri ->
            if (uri == null || uri == Uri.EMPTY) { build(); return@pickPhoto }
            host.note("Reading its colours…")
            Thread {
                val colors = try { WallPalette.fromPhoto(context, uri) } catch (e: Exception) { null }
                main.post {
                    if (colors == null) {
                        host.note("That photo is mostly greys, so Crate keeps Bloom's colours")
                        build()
                        return@post
                    }
                    prefs.wallPhotoColors = colors
                    prefs.wallColors = true
                    Retro.applyRing(colors)
                    host.recreateToSettings(SettingsPage.LOOK)
                }
            }.start()
        }
    }

    // ---- Feel ----

    private fun feel() {
        group(
            keep("buzz", padded(Ui.pillsRow(context, "Vibration", listOf("Off", "One buzz", "Stronger"), prefs.haptics.coerceIn(0, 2)) { i ->
                prefs.haptics = i
                Buzz.buzz(list, Buzz.Kind.CONFIRM)
            })),
        )
        list.addView(note("A small buzz when you press, hold or let go, as in Bloom."), Ui.lp())
        gap()
        group(keep("shade", SettingsUi.link(context, "Long copies in the shade", if (CopyService.allowed(context)) "On: how far along, and Stop" else "Off: they carry on just the same, unseen") {
            if (CopyService.allowed(context) || prefs.askedNotify) host.launchOutside(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
            else { prefs.askedNotify = true; CopyService.ask(host) }
        }))
    }

    // ---- Updates ----

    private fun updates() {
        Ui.detach(updateWords); Ui.detach(updateButton); Ui.detach(updateRing)
        val box = Ui.vbox(context)
        box.setPadding(0, (14 * d).toInt(), 0, (14 * d).toInt())
        val top = Ui.hbox(context)
        top.gravity = Gravity.CENTER_VERTICAL
        top.addView(Ui.text(context, "Version ${BuildInfo.version(context)}", 16f, Fonts.bodyMedium), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        Motion.put(updateRing, Updater.busy)
        top.addView(updateRing, LinearLayout.LayoutParams((22 * d).toInt(), (22 * d).toInt()))
        box.addView(top)
        box.addView(updateWords, Ui.lp(top = (2 * d).toInt(), bottom = (12 * d).toInt()))
        box.addView(updateButton, Ui.lp(h = (52 * d).toInt()))
        sayUpdate()
        group(keep("update", box),
            Ui.row(context, "Check by itself", "Every few hours, while Crate is open", Toggle(context, prefs.autoCheckUpdates) { prefs.autoCheckUpdates = it }),
            SettingsUi.link(context, "Every version", "On GitHub, with what changed") { host.launchOutside(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.PAGE))) },
        )
        list.addView(note("Updates come only from Crate's own page on GitHub, and Android checks each one is really Crate before it installs. " +
            "Besides Google Drive, if you sign in, this is all Crate uses the internet for. An update leaves your files as they are."), Ui.lp())
    }

    // ---- Google Drive ----

    private val driveChanged: () -> Unit = { if (isAttachedToWindow) build() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (which == SettingsPage.DRIVE) Drive.changed.add(driveChanged) }
    override fun onDetachedFromWindow() { Drive.changed.remove(driveChanged); super.onDetachedFromWindow() }

    private fun drive() {
        val box = Ui.vbox(context)
        box.setPadding(0, (14 * d).toInt(), 0, (14 * d).toInt())
        val on = Drive.signedIn(context)
        val ready = Drive.ready(context)
        box.addView(Ui.text(context, when { on -> Drive.email(context).ifEmpty { "Signed in" }; else -> "Not signed in" }, 16f, Fonts.bodyMedium))
        val said = Ui.text(context, when {
            on -> "Your whole Drive is in Crate: on home, and wherever you copy files to it"
            ready -> "Sign in to see your whole Drive in Crate"
            else -> "This version can't sign in yet: it was made without Google's sign-in client"
        }, 13.5f, Fonts.body, Retro.DIM)
        box.addView(said, Ui.lp(top = (2 * d).toInt(), bottom = (12 * d).toInt()))
        if (on) {
            val room = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
            box.addView(room, Ui.lp(bottom = (12 * d).toInt()))
            Drive.read(context, { Drive.about(context) }) { a, why ->
                room.text = if (a != null && a.limit > 0) "${Sizes.words(a.used)} of ${Sizes.words(a.limit)} used" else why ?: ""
            }
            box.addView(Ui.button(context, "Open Drive", filled = true, glyph = Glyphs.G.CLOUD) { host.push(DriveScreen(host, from = null)) }, Ui.lp(h = (52 * d).toInt()))
        } else if (ready) {
            box.addView(Ui.button(context, "Sign in to Google Drive", filled = true, glyph = Glyphs.G.CLOUD) { Drive.signIn(host) }, Ui.lp(h = (52 * d).toInt()))
        }
        if (on) group(keep("drive", box), Ui.row(context, "Sign out", "Crate forgets the sign-in, and Google is told to stop letting it in",
            Ui.button(context, "Sign out", accent = Retro.BRICK) { Drive.signOut(context); host.undo.note("Signed out of Drive", 2400L) }))
        else group(keep("drive", box))
        list.addView(note("Crate talks to Google only while you're in Drive here or a copy is going, and only to Google's own servers. " +
            "It sends nothing from the phone except files you copy to Drive yourself (Copy to Drive, then Copy here), and their names. " +
            "Signing in happens at Google, in a browser tab: Crate never sees your password, and what keeps it signed in is locked with a key in the phone's Keystore."), Ui.lp())
    }

    private fun sayUpdate() {
        val f = Updater.found
        when {
            Updater.busy -> {}
            f != null -> {
                tell("Version 0.1.${f.build} is ready." + (whatsNew(f.notes)?.let { " $it" } ?: ""))
                updateButton.swap("Update to 0.1.${f.build}", Glyphs.G.DOWNLOAD)
            }
            prefs.lastUpdateCheck == 0L -> tell("Installed " + SettingsUi.ago(Updates.installedAt(context)))
            else -> tell("Last looked " + SettingsUi.ago(prefs.lastUpdateCheck))
        }
    }

    /** The line under the version says [s] now: the old words dip out and these come back, rather than popping. */
    private fun tell(s: String) {
        if (updateWords.text.toString() == s) return
        Motion.retell(listOf(updateWords)) { updateWords.text = s }
    }

    private fun whatsNew(body: String): String? {
        val lines = body.lineSequence().map { it.trim().removePrefix("- ").removePrefix("* ") }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("Tap ") }.take(3).toList()
        return if (lines.isEmpty()) null else "New: " + lines.joinToString("; ")
    }

    private fun busy(on: Boolean) {
        // The little ring beside the version fades in while Crate looks, and out when it's done.
        if (on) { updateRing.spinning = true; updateRing.invalidate() }
        if (on != (updateRing.visibility == View.VISIBLE)) Motion.show(updateRing, on, lift = 0f)
    }

    private fun updateTapped() {
        val f = Updater.found
        if (f == null) {
            busy(true)
            Updater.check(context, force = true, said = { s -> tell(s); if (s != "Checking…") busy(false) }) { busy(false); sayUpdate() }
            return
        }
        busy(true)
        Updater.update(context, f, said = { s -> tell(s) }) { k ->
            updateRing.spinning = false
            updateRing.progress = k
            updateRing.invalidate()
            updateButton.text = if (k >= 1f) "Installing…" else "Downloading ${(k * 100).toInt()}%"
        }
    }

    // ---- Help ----

    private fun help() {
        group(Ui.row(context, "Crate ${BuildInfo.version(context)}", "A file manager made for one phone, in Bloom's, Vault's and Notes' family. It goes online only for its own updates, and Google Drive if you sign in"))
        gap()
        group(keep("access", if (Access.granted()) Ui.row(context, "All files access: allowed", "Crate can see and tidy every file on the phone")
            else SettingsUi.link(context, "All files access: not allowed", "Tap to allow it in Android's settings") { Access.ask(host) }))
        gap()
        val crash = CrashLog.read(context)
        if (crash.isNotBlank()) {
            group(
                keep("crash", SettingsUi.link(context, "Copy the crash log", "What went wrong and where, no file names. Paste it to Claude") {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("Crate crash log", crash))
                    host.note("Copied")
                }),
                SettingsUi.link(context, "Clear it", null) { CrashLog.clear(context); build() },
            )
        } else group(keep("crash", Ui.row(context, "No crashes", "If Crate ever crashes, what went wrong shows here to copy")))
        gap()
        // What you told Tidy up to keep, and a way to let it suggest them again.
        val kept = prefs.wanted.size
        group(keep("kept", if (kept == 0) Ui.row(context, "Kept from Tidy up: none", "Files you keep for good in Tidy up show here, and aren't suggested again")
            else SettingsUi.link(context, "Kept from Tidy up: $kept", "Tidy up doesn't suggest ${if (kept == 1) "it" else "them"}. Tap to let it suggest ${if (kept == 1) "it" else "them"} again") {
                val was = prefs.wanted
                prefs.wanted = emptySet()
                host.undo.show("Tidy up can suggest ${if (was.size == 1) "it" else "them"} again") { prefs.wanted = was; build() }
                build()
            }))
        gap()
        group(keep("smooth", Ui.row(context, "Show smoothness", "A small meter at the top: how many frames were slow in the last 5 seconds",
            Toggle(context, prefs.showSmoothness) { v -> Smoothness.set(host, v) })))
    }
}
