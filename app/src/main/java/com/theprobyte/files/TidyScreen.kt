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
        /** For screenshots: every chore finds nothing (the page as it is on a tidy phone). */
        var demoNothing = false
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
        Library.refresh(context) { s -> Perf.time({ "tidy look" }) { lookIn(s) } }
    }

    private fun lookIn(s: Library.Snapshot) {
        if (pool.isShutdown) return
        val files = Kind.entries.flatMap { s.phone(it).items }
        val apps = PhoneApps(context)
        val prefs = CrateApp.prefs(context)
        val wanted = prefs.wanted
        pool.execute {
            // Kept files that are gone (moved, deleted elsewhere) are forgotten.
            val here = wanted.filter { File(it).exists() }.toSet()
            if (here.size != wanted.size) prefs.wanted = here
        }
        for (ch in ORDER) pool.execute {
            val f = if (demoNothing) Tidy.Found(ch, emptyList())
                else try { Tidy.find(ch, files, Folders.root, apps, hash = { hash(it) }, wanted = wanted) } catch (e: Exception) { Tidy.Found(ch, emptyList()) }
            last[ch] = f
            main.post { Perf.time({ "tidy card found" }) { if (isAttachedToWindow || !pool.isShutdown) { cards[ch]?.found(f, again = false); said() } } }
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
    fun demoEnd() { val sv = page.scroll; sv.scrollTo(0, sv.getChildAt(0).height) }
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
        // An all-tidy card stays quiet whatever else sets its alpha (rising in, growing out and back):
        // what they ask for is kept, and shown times this.
        private var asked = 1f
        private var quiet = 1f
            set(v) { field = v; super.setAlpha(asked * v) }

        override fun setAlpha(a: Float) {
            asked = a
            super.setAlpha(a * (if (quiet > 0f) quiet else 1f))
        }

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
                f.empty -> { big.visibility = View.GONE; small.text = if (again) "Looking…" else "All tidy"; quiet = if (again) 1f else 0.55f }
                f.goBytes == 0L && f.goCount > 0 -> { big.visibility = View.VISIBLE; big.text = "${f.goCount}"; small.text = "nothing in them"; quiet = 1f }
                f.goCount == 0 -> { big.visibility = View.VISIBLE; big.text = Sizes.words(f.keepBytes); small.text = "$n to look at"; quiet = 1f }
                else -> { big.visibility = View.VISIBLE; big.text = Sizes.words(f.goBytes); small.text = if (f.goCount == n) "$n ${if (n == 1) "thing" else "things"}" else "${f.goCount} of $n"; quiet = 1f }
            }
            contentDescription = "${chore.title}: ${big.text} ${small.text}"
        }
    }
}

/**
 * One chore's review: what it means, then everything it found, each saying plainly whether it stays or goes
 * to the trash (tap to change; hold to look at it full size and swipe through the rest), with what stays and
 * what goes counted at the top. Pictures come big, two across (the dock's button turns them into lines and
 * back). The dock's held button moves only what's marked to go to Crate's trash, tossed into the bin, with Undo.
 */
@SuppressLint("ViewConstructor")
class TidyReview(host: MainActivity, private val found: Tidy.Found, from: RectF?, private val done: () -> Unit) :
    GrowScreen(host, TidyScreen.keyOf(found.chore), from), Opener {
    private val stays = Ui.text(context, "", 20f, Fonts.bodyMedium, Retro.TEAL).apply { fontFeatureSettings = "tnum" }
    private val staysSize = Ui.text(context, "", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val goes = Ui.text(context, "", 20f, Fonts.bodyMedium, Retro.BRICK).apply { fontFeatureSettings = "tnum" }
    private val goesSize = Ui.text(context, "", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val list = TidyList(context, found)
    private val button = HoldPill(context, "", Retro.BRICK, 1000L, { host.note(it) }) { go() }.apply { glyph = Glyphs.G.TRASH }
    private val sizeButton = RoundButton(context, Glyphs.G.ROWS) { openView() }
    // With nothing marked to go, the held button gives way to keeping what's here for good.
    private val keepButton = Ui.button(context, "", accent = Retro.TEAL, glyph = Glyphs.G.CHECK) { keepForGood() }.apply { glyphColor = Retro.TEAL; visibility = View.GONE }
    private var menu: MenuPop? = null
    private val hint = Ui.text(context, "", 12.5f, Fonts.body, Retro.DIM)
    private var tossing = false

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
        hint.setPadding((10 * d).toInt(), (4 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
        col.addView(hint, Ui.lp())
        col.addView(list, Ui.lp())

        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = (66 * d).toInt()
        row.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        row.addView(sizeButton, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (10 * d).toInt() })
        row.addView(button, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (12 * d).toInt() })
        row.addView(keepButton, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (12 * d).toInt() })
        page.dock.addView(row, Ui.lp())

        // Pictures (copies of photos, bursts, screenshots) come big; files and folders as lines.
        val pics = found.picks.count { Thumbs.can(it.asItem()) }
        list.big = pics > 0 && pics * 2 >= found.picks.size
        Hold.attach(sizeButton) { _, _ -> Buzz.buzz(sizeButton, Buzz.Kind.LONG); openView() }
        sized()

        list.changed = { said() }
        list.note = { host.note(it) }
        list.look = { p, r -> look(p, r) }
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

    /** The dock's view button shows how the list looks now; the words say how to use it. */
    private fun sized() {
        sizeButton.glyph = if (list.big) Glyphs.G.GRID else Glyphs.G.ROWS
        sizeButton.contentDescription = "How they're shown"
        sizeButton.invalidate()
        hint.text = "Tap one to change it. Hold one to see it full size and swipe through the rest. What you keep isn't suggested again."
    }

    private fun setBig(on: Boolean) {
        if (list.big == on) return
        Motion.retell(listOf(list)) { list.big = on; sized() }
    }

    /** Big pictures, lines, or one by one (swiping, a card at a time). */
    private fun openView(): MenuPop? {
        if (menu != null) return null
        val tiles = listOf(
            MenuPop.Row("Big", Glyphs.G.GRID, Retro.TEAL) { setBig(true) },
            MenuPop.Row("Lines", Glyphs.G.ROWS, Retro.MUSTARD) { setBig(false) },
            MenuPop.Row("One by one", Glyphs.G.CARD, Retro.ORANGE) { oneByOne() },
        )
        val n = keepers().size
        val rows = if (n == 0) emptyList() else listOf(
            MenuPop.Row("Keep what stays for good", Glyphs.G.CHECK, Retro.TEAL, detail = "$n won't be suggested again") { keepForGood() })
        val m = MenuPop(context, sizeButton, rows, { host.note(it) }, { menu = null; Motion.blurBehind(page, false) }, tiles)
        menu = m
        Motion.blurBehind(page, true)
        m.open(this)
        return m
    }

    /** A card at a time: right keeps, left sends it to the trash. */
    private fun oneByOne() {
        host.push(TidySwipe(host, found, Ui.rectIn(sizeButton, this)))
    }

    /** Held: shown full size, grown out of its tile, and the rest of the review a swipe away. */
    private fun look(p: Tidy.Pick, r: RectF) {
        val all = found.picks.map { it.asItem() }
        val it = all.first { i -> i.path == p.file.path }
        if (it.dir) { host.push(FolderScreen(host, it.file, r)); return }
        Preview.open(host, it, r, all)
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
        val n = keepers().size
        val swap = g == 0 && n > 0
        if (swap != (keepButton.visibility == View.VISIBLE)) {
            if (Motion.on && isLaidOut) Motion.retell(listOf(button, keepButton)) { button.visibility = if (swap) View.GONE else View.VISIBLE; keepButton.visibility = if (swap) View.VISIBLE else View.GONE }
            else { button.visibility = if (swap) View.GONE else View.VISIBLE; keepButton.visibility = if (swap) View.VISIBLE else View.GONE }
        }
        keepButton.text = if (n == 1) "Keep it for good" else "Keep these $n for good"
    }

    /** What stays here and could be kept for good (not the one of copies that always stays). */
    private fun keepers(): List<Tidy.Pick> = found.bunches.flatMap { b -> b.picks.filter { !it.go && b.keepable(it) } }

    /** Every one marked Stays is remembered as wanted: Tidy up doesn't suggest them again (Undo forgets). */
    private fun keepForGood() {
        val paths = keepers().map { it.file.path }.toSet()
        if (paths.isEmpty()) return
        remember(paths)
        Buzz.buzz(this, Buzz.Kind.CONFIRM)
        val n = paths.size
        host.undo.show("$n kept: Tidy up won't suggest ${if (n == 1) "it" else "them"} again") { forget(paths) }
        done()
        if (found.goCount == 0) host.pop()
    }

    private fun remember(paths: Set<String>) { val p = CrateApp.prefs(context); p.wanted = p.wanted + paths }
    private fun forget(paths: Set<String>) { val p = CrateApp.prefs(context); p.wanted = p.wanted - paths; done() }

    /** Held: what's going flies into the bin, one after another, the bin bobs as each lands, then off to the trash. */
    private fun go() {
        if (tossing) return
        val files = found.picks.filter { it.go }.map { it.file }
        if (files.isEmpty()) return
        tossing = true
        // What you changed to Stays here is kept for good: it isn't suggested again.
        val kept = found.picks.filter { it.suggested && !it.go }.map { it.file.path }.toSet()
        if (kept.isNotEmpty()) remember(kept)
        val at = Ui.rectIn(list, this)
        val flying = list.going().map { (pick, r, bmp) ->
            r.offset(at.left, at.top)
            Toss.Sprite(bmp, pick.asItem().kind, r)
        }.filter { it.from.bottom > 0 && it.from.top < height }.take(14)
        val finish = {
            Jobs.trash(host, files) { done() }
            host.pop()
        }
        if (!Motion.on || flying.isEmpty()) { finish(); return }
        // The pill lets go of its words: a bin in the middle of it takes everything in.
        val b = Ui.rectIn(button, this)
        button.text = ""
        button.glyph = null
        button.contentDescription = "Moving ${files.size} to the trash"
        list.hide(found.picks.filter { it.go }.toSet())
        val toss = Toss(context, flying, b.centerX(), b.centerY(), Lens.on(Retro.BRICK)) { postDelayed({ finish() }, 160L) }
        addView(toss, LayoutParams(Ui.MATCH, Ui.MATCH))
        toss.start()
    }

    // ---- Growing a look out of a tile (and back into the one swiped to) ----

    override fun spotOf(key: String): RectF? = if (key == TidySwipe.KEY) Ui.rectIn(sizeButton, this) else list.spotOf(key)?.let { r -> val at = Ui.rectIn(list, this); r.offset(at.left, at.top); if (r.bottom < 0 || r.top > height) null else r }
    override fun drawSpot(key: String, c: Canvas): Boolean = if (key == TidySwipe.KEY) { sizeButton.draw(c); true } else list.drawSpot(key, c)
    override fun lift(key: String?) { list.lifted = key; sizeButton.alpha = if (key == TidySwipe.KEY) 0f else 1f }
    // Back from one by one (or a look): every choice made there shows here.
    override fun shownAgain() { list.invalidate(); said() }

    // For screenshots (debug builds only).
    fun demoToggle(i: Int) = list.demoToggle(i)
    fun demoLines() { list.big = false; sized() }
    fun demoOneByOne() = oneByOne()
    fun demoView() = openView()
    fun demoToss() { go() }
    fun demoTrashAll() = list.demoTrashAll()
    fun demoKeepAll() { found.picks.forEach { it.go = false }; list.invalidate(); said() }
    fun demoLook(i: Int) = list.demoLook(i)
}

internal fun Tidy.Pick.asItem() = Item(file, file.name, dir, size, modified, if (dir) Kind.FOLDER else Kind.of(file.name))

/**
 * A review's list, drawn on one canvas (a chore can find thousands): each bunch's name with Keep all and
 * Trash all on the right, then its files, each with its picture, name, where it is or why, its size, and a
 * pill saying Stays (teal) or Trash (brick); [big]: pictures two across, as large as the width allows, the
 * pill on the picture. Only rows near the screen are drawn.
 */
@SuppressLint("ViewConstructor")
class TidyList(ctx: Context, private val found: Tidy.Found) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val fs = resources.configuration.fontScale
    var changed: () -> Unit = {}
    var note: (String) -> Unit = {}
    var look: (Tidy.Pick, RectF) -> Unit = { _, _ -> }
    /** Pictures two across, big; or lines. */
    var big = false
        set(v) { if (field != v) { field = v; laid = -1; requestLayout(); invalidate() } }
    /** Opened from (and not drawn while it's over it). */
    var lifted: String? = null
        set(v) { field = v; invalidate() }
    private var hidden: Set<Tidy.Pick> = emptySet()

    private class Row(val bunch: Tidy.Bunch, val picks: List<Tidy.Pick>, val y: Float, val h: Float)
    private val rows = ArrayList<Row>()
    private val panels = ArrayList<RectF>()
    private val panel = Glass(22 * resources.displayMetrics.density, resources.displayMetrics.density, null, Glass.Depth.WELL)
    private val headH = 50 * d
    private val lineH = 66 * d
    private val pad = 12 * d
    private val gap = 10 * d
    private var cellW = 0f
    private var laid = -1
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
    private val cell = RectF()
    private val dst = RectF()
    private val clip = Path()
    private val seen = Rect()
    private var bandTop = 0f
    private var bandBottom = -1f
    private var pressed: Tidy.Pick? = null
    private val items = HashMap<Tidy.Pick, Item>()
    // Each tile's tint follows its choice on a spring (0 stays, 1 goes).
    private val mix = HashMap<Tidy.Pick, Spring>()
    private val clock = Motion.Clock()

    init { isClickable = true }

    private fun lay(w: Int) {
        if (laid == w) return
        laid = w
        rows.clear()
        cellW = (w - 2 * pad - gap) / 2f
        val tileH = cellW + 50 * d
        var y = 0f
        panels.clear()
        for (b in found.bunches) {
            val top = y
            rows.add(Row(b, emptyList(), y, headH)); y += headH
            if (big) { for (two in b.picks.chunked(2)) { rows.add(Row(b, two, y, tileH)); y += tileH + gap }; y += 2 * d }
            else { for (p in b.picks) { rows.add(Row(b, listOf(p), y, lineH)); y += lineH }; y += 8 * d }
            // Each bunch on its own glass, a clear gap before the next.
            panels.add(RectF(0f, top, w.toFloat(), y))
            y += 16 * d
        }
        total = y
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        lay(width)
        setMeasuredDimension(width, total.toInt())
    }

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

    /** Where pick [i] of [rw] sits. */
    private fun cellOf(rw: Row, i: Int, out: RectF) {
        if (big) { val x = pad + i * (cellW + gap); out.set(x, rw.y, x + cellW, rw.y + rw.h) }
        else out.set(6 * d, rw.y + 3 * d, width - 6 * d, rw.y + rw.h - 3 * d)
    }

    private fun pickAt(x: Float, y: Float): Pair<Row, Tidy.Pick>? {
        val rw = rows.getOrNull(rowAt(y)) ?: return null
        if (rw.picks.isEmpty()) return null
        val i = if (big) (if (x < pad + cellW + gap / 2) 0 else 1) else 0
        return rw.picks.getOrNull(i)?.let { rw to it }
    }

    override fun onDraw(c: Canvas) {
        if (!getLocalVisibleRect(seen)) seen.set(0, 0, width, resources.displayMetrics.heightPixels)
        val screen = resources.displayMetrics.heightPixels
        bandTop = (seen.top - screen).toFloat().coerceAtLeast(0f)
        bandBottom = (seen.bottom + screen).toFloat()
        for (pr in panels) {
            if (pr.bottom < bandTop || pr.top > bandBottom) continue
            panel.setBounds(pr.left.toInt(), pr.top.toInt(), pr.right.toInt(), pr.bottom.toInt())
            panel.draw(c)
        }
        val first = rowAt(bandTop).let { if (it < 0) 0 else it }
        for (i in first until rows.size) {
            val rw = rows[i]
            if (rw.y > bandBottom) break
            if (rw.picks.isEmpty()) { drawHead(c, rw); continue }
            for ((j, p) in rw.picks.withIndex()) {
                if (p in hidden || p.file.path == lifted) continue
                cellOf(rw, j, cell)
                if (big) drawTile(c, p, cell) else drawLine(c, p, cell)
            }
        }
    }

    // ---- A bunch's name, and its two choices ----

    private val keepWord = "Keep all"
    private val trashWord = "Trash all"

    private fun drawHead(c: Canvas, rw: Row) {
        val b = rw.bunch
        val base = rw.y + rw.h - 14 * d
        val tw = action.measureText(trashWord)
        val kw = action.measureText(keepWord)
        val xT = width - 16 * d - tw
        val xK = xT - 18 * d - kw
        val none = b.oneStays && b.picks.none { !it.go }
        val label = "${b.title} · ${Sizes.words(b.picks.sumOf { it.size })}" + if (none) " · none kept" else ""
        head.color = if (none) Retro.BRICK else Retro.INK
        c.drawText(TextUtils.ellipsize(label, head, xK - 30 * d, TextUtils.TruncateAt.END).toString(), 16 * d, base, head)
        action.color = Retro.withAlpha(Retro.TEAL, if (b.picks.any { it.go }) 1f else 0.4f)
        c.drawText(keepWord, xK, base, action)
        action.color = Retro.withAlpha(Retro.BRICK, if (b.picks.any { !it.go }) 1f else 0.4f)
        c.drawText(trashWord, xT, base, action)
    }

    /** Keep all, or Trash all (said plainly when that leaves none of one kept). */
    private fun bunchAction(b: Tidy.Bunch, x: Float) {
        val trashAll = x > width - 16 * d - action.measureText(trashWord) - 9 * d
        val was = b.picks.map { it.go }
        b.picks.forEach { it.go = trashAll }
        val moved = b.picks.filterIndexed { i, p -> p.go != was[i] }
        if (moved.isEmpty()) return
        Buzz.buzz(this, Buzz.Kind.SOFT)
        if (trashAll && b.oneStays) note("All ${b.picks.size} go to the trash: none of them is kept")
        glide(moved)
        changed()
    }

    // ---- A file, as a line or a big tile ----

    private fun bitmapOf(p: Tidy.Pick, px: Int): Bitmap? {
        val it = items.getOrPut(p) { p.asItem() }
        return if (Thumbs.can(it)) Thumbs.get(it, px, this) { b -> if (b != null) invalidate() } ?: Thumbs.any(it) else null
    }

    /** [bmp] filling [box] (cropped to it), or its kind's drawing in a well; faded by [fade]. */
    private fun drawPicture(c: Canvas, p: Tidy.Pick, box: RectF, radius: Float, fade: Float, px: Int) {
        clip.reset(); clip.addRoundRect(box, radius, radius, Path.Direction.CW)
        val bmp = bitmapOf(p, px)
        val it = items[p]!!
        if (bmp != null) {
            pic.alpha = (255 * fade).toInt()
            c.save(); c.clipPath(clip)
            val sc = maxOf(box.width() / bmp.width, box.height() / bmp.height)
            val bw = bmp.width * sc; val bh = bmp.height * sc
            dst.set(box.centerX() - bw / 2, box.centerY() - bh / 2, box.centerX() + bw / 2, box.centerY() + bh / 2)
            c.drawBitmap(bmp, null, dst, pic)
            c.restore()
        } else {
            fill.color = Retro.withAlpha(it.kind.color, 0.16f * fade)
            c.drawPath(clip, fill)
            glyphPaint.color = Retro.withAlpha(it.kind.color, fade)
            Glyphs.draw(c, it.kind.glyph, box.centerX(), box.centerY(), minOf(box.width(), box.height()) * 0.5f, glyphPaint)
        }
    }

    private fun pill(c: Canvas, p: Tidy.Pick, m: Float, right: Float, cy: Float, solid: Boolean) {
        val word = if (p.go) "Trash" else "Stays"
        val pw = maxOf(pillText.measureText("Stays"), pillText.measureText("Trash")) + 26 * d
        val ph = 30 * d
        r.set(right - pw, cy - ph / 2, right, cy + ph / 2)
        val col = Retro.blend(Retro.TEAL, Retro.BRICK, m)
        // On a picture it sits on dark glass, so it reads over anything.
        if (solid) { fill.color = Retro.withAlpha(Retro.BG, 0.78f); c.drawRoundRect(r, ph / 2, ph / 2, fill) }
        fill.color = Retro.withAlpha(col, 0.18f + 0.1f * m)
        c.drawRoundRect(r, ph / 2, ph / 2, fill)
        pillText.color = col
        c.drawText(word, r.centerX() - pillText.measureText(word) / 2, r.centerY() + pillText.textSize * 0.35f, pillText)
    }

    private fun whereOf(p: Tidy.Pick): String {
        val folder = Folders.nameOf(p.file.parentFile ?: p.file)
        val where = when { p.why == null -> folder; p.why == "This one stays" -> "Stays · $folder"; else -> p.why }
        return if (p.dir && p.size == 0L) where else "${Sizes.words(p.size)} · $where"
    }

    private fun drawLine(c: Canvas, p: Tidy.Pick, box: RectF) {
        val m = mix[p]?.value ?: if (p.go) 1f else 0f
        // Going: a breath of brick behind the row. Pressed: a touch of light.
        if (m > 0.01f) { fill.color = Retro.withAlpha(Retro.BRICK, 0.12f * m); c.drawRoundRect(box, 16 * d, 16 * d, fill) }
        if (p === pressed) { fill.color = Retro.withAlpha(Retro.INK, 0.06f); c.drawRoundRect(box, 16 * d, 16 * d, fill) }
        val s = 44 * d
        val ty = box.centerY() - s / 2
        dst.set(16 * d, ty, 16 * d + s, ty + s)
        val pb = RectF(dst)
        drawPicture(c, p, pb, 12 * d, 1f - 0.45f * m, s.toInt())
        val pw = maxOf(pillText.measureText("Stays"), pillText.measureText("Trash")) + 26 * d
        pill(c, p, m, width - 16 * d, box.centerY(), solid = false)
        val x = pb.right + 12 * d
        val room = width - 16 * d - pw - 10 * d - x
        name.alpha = (255 * (1f - 0.35f * m)).toInt()
        c.drawText(TextUtils.ellipsize(p.file.name, name, room, TextUtils.TruncateAt.MIDDLE).toString(), x, box.centerY() - 3 * d, name)
        sub.color = if (p.why == "This one stays") Retro.TEAL else Retro.DIM
        c.drawText(TextUtils.ellipsize(whereOf(p), sub, room, TextUtils.TruncateAt.END).toString(), x, box.centerY() + sub.textSize + 1 * d, sub)
    }

    private fun drawTile(c: Canvas, p: Tidy.Pick, box: RectF) {
        val m = mix[p]?.value ?: if (p.go) 1f else 0f
        val pb = RectF(box.left, box.top, box.right, box.top + box.width())
        val sq = if (p === pressed) 0.97f else 1f
        if (sq != 1f) { val dx = pb.width() * (1 - sq) / 2; pb.inset(dx, dx) }
        drawPicture(c, p, pb, 18 * d, 1f - 0.4f * m, box.width().toInt())
        // Going: the picture takes a brick veil and a brick edge.
        if (m > 0.01f) {
            fill.color = Retro.withAlpha(Retro.BRICK, 0.16f * m); c.drawRoundRect(pb, 18 * d, 18 * d, fill)
            fill.style = Paint.Style.STROKE; fill.strokeWidth = 2 * d
            fill.color = Retro.withAlpha(Retro.BRICK, 0.8f * m); c.drawRoundRect(pb.left + d, pb.top + d, pb.right - d, pb.bottom - d, 17 * d, 17 * d, fill)
            fill.style = Paint.Style.FILL
        }
        pill(c, p, m, pb.right - 8 * d, pb.bottom - 8 * d - 15 * d, solid = true)
        val x = box.left + 4 * d
        val room = box.width() - 8 * d
        name.alpha = (255 * (1f - 0.35f * m)).toInt()
        c.drawText(TextUtils.ellipsize(p.file.name, name, room, TextUtils.TruncateAt.MIDDLE).toString(), x, pb.bottom + 20 * d, name)
        sub.color = if (p.why == "This one stays") Retro.TEAL else Retro.DIM
        c.drawText(TextUtils.ellipsize(whereOf(p), sub, room, TextUtils.TruncateAt.END).toString(), x, pb.bottom + 38 * d, sub)
    }

    private fun toggle(rw: Row, p: Tidy.Pick) {
        p.go = !p.go
        // The last of copies or a burst can go too, but it's said: none of them is kept.
        if (p.go && rw.bunch.oneStays && rw.bunch.picks.none { !it.go }) {
            note("None of these ${rw.bunch.picks.size} is kept now: all go to the trash")
            Buzz.buzz(this, Buzz.Kind.LONG)
        } else Buzz.buzz(this, if (p.go) Buzz.Kind.TICK else Buzz.Kind.SOFT)
        glide(listOf(p))
        changed()
    }

    /** Each tile's tint springs to its choice. */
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

    // ---- For the review: where a file is, how it looks, and what's going ----

    private fun find(path: String): Pair<Row, Int>? {
        for (rw in rows) { val i = rw.picks.indexOfFirst { it.file.path == path }; if (i >= 0) return rw to i }
        return null
    }

    /** Where [path] is, in the list. */
    fun spotOf(path: String): RectF? {
        val (rw, i) = find(path) ?: return null
        val out = RectF()
        cellOf(rw, i, out)
        if (big) out.bottom = out.top + out.width()
        return out
    }

    /** [path]'s picture (or line) drawn at 0,0. */
    fun drawSpot(path: String, c: Canvas): Boolean {
        val (rw, i) = find(path) ?: return false
        val p = rw.picks[i]
        val box = RectF()
        cellOf(rw, i, box)
        if (big) { box.offsetTo(0f, 0f); box.bottom = box.width(); drawPicture(c, p, box, 18 * d, 1f, box.width().toInt()); return true }
        c.save(); c.translate(-box.left, -box.top); drawLine(c, p, box); c.restore()
        return true
    }

    /** What's marked to go and near the screen: each with where its picture is and the picture. */
    fun going(): List<Triple<Tidy.Pick, RectF, Bitmap?>> {
        if (!getLocalVisibleRect(seen)) return emptyList()
        val out = ArrayList<Triple<Tidy.Pick, RectF, Bitmap?>>()
        for (rw in rows) {
            if (rw.y + rw.h < seen.top || rw.y > seen.bottom) continue
            for ((i, p) in rw.picks.withIndex()) {
                if (!p.go) continue
                val box = RectF()
                cellOf(rw, i, box)
                if (big) box.bottom = box.top + box.width() else { val s = 44 * d; box.set(16 * d, box.centerY() - s / 2, 16 * d + s, box.centerY() + s / 2) }
                out.add(Triple(p, box, bitmapOf(p, box.width().toInt())))
            }
        }
        return out
    }

    /** Not drawn any more (they're flying to the bin). */
    fun hide(picks: Set<Tidy.Pick>) { hidden = picks; invalidate() }

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { pressed = pickAt(e.x, e.y)?.second; invalidate(); return true }
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val rw = rows.getOrNull(rowAt(e.y)) ?: return true
            if (rw.picks.isEmpty()) {
                // A bunch's name: its two choices on the right.
                if (e.x > width - 16 * d - action.measureText(trashWord) - 18 * d - action.measureText(keepWord) - 9 * d) bunchAction(rw.bunch, e.x)
                return true
            }
            pickAt(e.x, e.y)?.let { (r, p) -> toggle(r, p) }
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            val (rw, p) = pickAt(e.x, e.y) ?: return
            pressed = null
            Buzz.buzz(this@TidyList, Buzz.Kind.LONG)
            val box = RectF()
            cellOf(rw, rw.picks.indexOf(p), box)
            if (big) box.bottom = box.top + box.width()
            val at = IntArray(2)
            getLocationInWindow(at)
            box.offset(at[0].toFloat(), at[1].toFloat())
            look(p, box)
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        gestures.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) { if (pressed != null) { pressed = null; invalidate() } }
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        Thumbs.drop(this)
    }

    // For screenshots (debug builds only).
    fun demoToggle(i: Int) {
        val all = rows.flatMap { rw -> rw.picks.map { rw to it } }
        all.getOrNull(i)?.let { (rw, p) -> toggle(rw, p) }
    }
    fun demoTrashAll() { rows.firstOrNull()?.let { bunchAction(it.bunch, width.toFloat()) } }
    fun demoLook(i: Int) {
        val all = rows.flatMap { rw -> rw.picks.map { rw to it } }
        val (rw, p) = all.getOrNull(i) ?: return
        val box = RectF()
        cellOf(rw, rw.picks.indexOf(p), box)
        if (big) box.bottom = box.top + box.width()
        val at = IntArray(2)
        getLocationInWindow(at)
        box.offset(at[0].toFloat(), at[1].toFloat())
        look(p, box)
    }
}

/**
 * Things thrown away, flying into the bin: a bin drawn at [bx], [by] (on the held pill) opens its lid, each
 * picture lifts, arcs over, turns a little and shrinks into it, one after another, the bin giving a little
 * as each lands; the lid shuts on the last. [done] once it has.
 */
@SuppressLint("ViewConstructor")
class Toss(ctx: Context, private val sprites: List<Sprite>, private val bx: Float, private val by: Float,
           private val ink: Int, private val done: () -> Unit) : View(ctx) {
    class Sprite(val bmp: Bitmap?, val kind: Kind, val from: RectF) {
        val s = Motion.sheet(0f)
        var arrived = false
        /** In the bin: not drawn again, even if its spring swings back. */
        var gone = false
    }

    private val d = resources.displayMetrics.density
    private val pic = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.6f * d }
    private val binLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; color = ink }
    private val binFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Retro.BRICK }
    private val body = Path()
    private val clip = Path()
    private val box = RectF()
    private val dst = RectF()
    private val clock = Motion.Clock()
    private var finished = false
    private val bs = 30 * d
    // The lid: 0 shut, 1 open. The bin's give as each lands.
    private val lid = Motion.pop(0f)
    private val give = Motion.pop(0f)
    // Where things drop in: just over the bin's mouth.
    private val tx get() = bx
    private val ty get() = by - 0.22f * bs

    init {
        val w = bs
        body.moveTo(-0.34f * w, -0.16f * w)
        body.lineTo(0.34f * w, -0.16f * w)
        body.lineTo(0.27f * w, 0.48f * w)
        body.quadTo(0.26f * w, 0.54f * w, 0.2f * w, 0.54f * w)
        body.lineTo(-0.2f * w, 0.54f * w)
        body.quadTo(-0.26f * w, 0.54f * w, -0.27f * w, 0.48f * w)
        body.close()
    }

    fun start() {
        val now = android.os.SystemClock.uptimeMillis()
        lid.to(1f)
        // The nearest the bin goes first, a beat after the lid lifts.
        for ((i, sp) in sprites.sortedByDescending { it.from.bottom }.withIndex()) sp.s.to(1f, 90L + i * 55L, now)
        clock.dt()
        postOnAnimation(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            val dt = clock.dt()
            val now = android.os.SystemClock.uptimeMillis()
            for (sp in sprites) {
                sp.s.step(dt, now)
                if (!sp.arrived && sp.s.value >= 0.92f) {
                    sp.arrived = true
                    give.snap(give.value, give.speed + 3.5f); give.to(0f)
                    Buzz.buzz(this@Toss, Buzz.Kind.TICK)
                    // The last one in: the lid comes down.
                    if (sprites.all { it.arrived }) lid.to(0f)
                }
                if (!sp.gone && sp.s.value >= 0.99f) sp.gone = true
            }
            val lidMoving = lid.step(dt, now)
            give.step(dt, now)
            invalidate()
            // Done once the last is in and the lid is shut, without waiting for springs to come to rest.
            val shut = sprites.all { it.gone } && lid.value < 0.08f
            if (!shut && isAttachedToWindow && (lidMoving || sprites.any { !it.gone })) postOnAnimation(this)
            else if (!finished) { finished = true; if (shut) Buzz.buzz(this@Toss, Buzz.Kind.CONFIRM); done() }
        }
    }

    override fun onDraw(c: Canvas) {
        // Behind the bin: its lid, lifted at the back.
        c.save()
        c.translate(bx, by + give.value * 2.5f * d)
        val sq = 1f + give.value * 0.06f
        c.scale(sq, 1f / sq, 0f, 0.54f * bs)
        drawLid(c)
        c.restore()
        for ((i, sp) in sprites.withIndex()) {
            if (sp.gone) continue
            val k = sp.s.value.coerceIn(0f, 1.1f)
            if (k <= 0f) { drawAt(c, sp, sp.from.centerX(), sp.from.centerY(), 1f, 0f, 1f); continue }
            // Up and over: a curve through a point above both ends, then down into the bin.
            val f = sp.from
            val cx = (f.centerX() + tx) / 2
            val cy = minOf(f.centerY(), ty) - 140 * d
            val u = 1f - k
            val x = u * u * f.centerX() + 2 * u * k * cx + k * k * tx
            val y = u * u * f.centerY() + 2 * u * k * cy + k * k * ty
            val scale = 1f - 0.9f * k.coerceAtMost(1f)
            val turn = (if (i % 2 == 0) 1 else -1) * 32f * k
            val alpha = if (k < 0.85f) 1f else ((1f - k) / 0.15f).coerceIn(0f, 1f)
            drawAt(c, sp, x, y, scale, turn, alpha)
        }
        // In front: the bin itself, so what falls in goes behind its face.
        c.save()
        c.translate(bx, by + give.value * 2.5f * d)
        val sq2 = 1f + give.value * 0.06f
        c.scale(sq2, 1f / sq2, 0f, 0.54f * bs)
        c.drawPath(body, binFill)
        c.drawPath(body, binLine)
        for (x in floatArrayOf(-0.1f, 0.1f)) c.drawLine(x * bs, 0.02f * bs, x * 0.85f * bs, 0.38f * bs, binLine)
        c.restore()
    }

    /** The lid, turning open about its right end. */
    private fun drawLid(c: Canvas) {
        val w = bs
        val hingeX = 0.42f * w
        val hingeY = -0.26f * w
        c.save()
        c.rotate(-lid.value * 38f, hingeX, hingeY)
        c.drawLine(-0.42f * w, hingeY, hingeX, hingeY, binLine)
        c.drawLine(-0.1f * w, hingeY, -0.08f * w, hingeY - 0.1f * w, binLine)
        c.drawLine(-0.08f * w, hingeY - 0.1f * w, 0.08f * w, hingeY - 0.1f * w, binLine)
        c.drawLine(0.08f * w, hingeY - 0.1f * w, 0.1f * w, hingeY, binLine)
        c.restore()
    }

    private fun drawAt(c: Canvas, sp: Sprite, x: Float, y: Float, scale: Float, turn: Float, alpha: Float) {
        val w = sp.from.width()
        val h = sp.from.height()
        c.save()
        c.translate(x, y)
        c.rotate(turn)
        c.scale(scale, scale)
        box.set(-w / 2, -h / 2, w / 2, h / 2)
        val rad = minOf(w, h) * 0.12f
        clip.reset(); clip.addRoundRect(box, rad, rad, Path.Direction.CW)
        val b = sp.bmp
        if (b != null) {
            c.clipPath(clip)
            val sc = maxOf(w / b.width, h / b.height)
            dst.set(-b.width * sc / 2, -b.height * sc / 2, b.width * sc / 2, b.height * sc / 2)
            pic.alpha = (255 * alpha).toInt()
            c.drawBitmap(b, null, dst, pic)
        } else {
            fill.color = Retro.withAlpha(sp.kind.color, 0.3f * alpha)
            c.drawPath(clip, fill)
            line.color = Retro.withAlpha(sp.kind.color, alpha)
            Glyphs.draw(c, sp.kind.glyph, 0f, 0f, minOf(w, h) * 0.5f, line)
        }
        c.restore()
    }
}
