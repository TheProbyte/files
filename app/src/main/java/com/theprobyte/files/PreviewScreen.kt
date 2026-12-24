package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.VelocityTracker
import android.view.View
import android.widget.LinearLayout
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Which files Crate shows itself (photos, videos, PDFs, words), rather than handing them to another app. */
object Preview {
    private val NOT_PHOTOS = setOf("svg", "tif", "tiff", "raw")

    fun can(it: Item): Boolean = !it.dir && when {
        it.kind == Kind.VIDEO -> true
        it.kind == Kind.AUDIO -> Kind.ext(it.name) != "wma"
        it.kind == Kind.PHOTO -> Kind.ext(it.name) !in NOT_PHOTOS
        Kind.ext(it.name) == "pdf" -> true
        else -> Kind.isText(it.name)
    }

    /** Opens [it]: shown here, grown out of [r], if Crate can; otherwise in another app. Photos among [all] can be swiped to. */
    fun open(host: MainActivity, it: Item, r: RectF?, all: List<Item>) {
        if (!can(it)) { Outside.open(host, it.file); return }
        if (it.kind == Kind.VIDEO) {
            val videos = all.filter { v -> v.kind == Kind.VIDEO && !v.dir }.ifEmpty { listOf(it) }
            host.push(VideoScreen(host, videos, videos.indexOfFirst { v -> v.path == it.path }.coerceAtLeast(0), r))
            return
        }
        if (it.kind == Kind.AUDIO) {
            // It plays from here on (its page can be left; the shade and home have it), the list's other songs after it.
            val songs = all.filter { s -> s.kind == Kind.AUDIO && can(s) }.ifEmpty { listOf(it) }
            Music.play(host, songs, songs.indexOfFirst { s -> s.path == it.path }.coerceAtLeast(0))
            host.push(MusicScreen(host, r))
            return
        }
        val photos = if (it.kind == Kind.PHOTO) all.filter { p -> p.kind == Kind.PHOTO && can(p) }.ifEmpty { listOf(it) } else listOf(it)
        host.push(PreviewScreen(host, photos, photos.indexOfFirst { p -> p.path == it.path }.coerceAtLeast(0), r))
    }
}

/**
 * A file shown in Crate, grown out of its row: a photo (pinch or double tap to look closer, swipe to the
 * next in the folder, drag down to put it back, tap to hide everything but the photo), a PDF's pages, or
 * the words of a text file. Photos can be cropped and turned (into a new one beside them), and a text file's
 * words changed, both in place with a dock of their own. The dock: back, More (details, its folder, Move to trash held), Share, and Open with for another app.
 */
@SuppressLint("ViewConstructor")
class PreviewScreen(host: MainActivity, list: List<Item>, start: Int, from: RectF?) :
    GrowScreen(host, list[start].path, from, bottomAlign = false) {
    /** What it shows, in order (one renamed from its details takes its new name here too). */
    private val items = list.toMutableList()
    private var at = start
    private val item get() = items[at]
    private val photo = item.kind == Kind.PHOTO
    private val trail = Ui.text(context, "", 13f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.START }
    private val title = Ui.title(context, "", if (photo) 20f else 26f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }
    private val meta = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val head = Ui.vbox(context)
    private val dockRow = Ui.hbox(context)
    private val main = Handler(Looper.getMainLooper())
    private var photos: PhotoView? = null
    private var pdf: PdfDoc? = null
    private val pages = ArrayList<PdfPage>()
    // Tapping a photo hides the words and the dock (and brings them back).
    private val chromeK = Motion.text(1f)
    private var chromeRun: Motion.Runner? = null
    // Photos are decoded here, the one showing first, then either side (declared before init, which loads the first).
    private val photoPool = Executors.newSingleThreadExecutor()
    private val loading = HashSet<Int>()
    /** Counts changes to the list: a picture asked for before one belongs to another place now, and is dropped. */
    private var lists = 0
    // ⋯: what else there is to do with the one showing (above init, which puts it in the dock).
    private val moreButton = RoundButton(context, Glyphs.G.MORE) { more() }.apply { contentDescription = "More" }
    private var menu: MenuPop? = null
    // Cropping a photo, or changing a text file's words: each has its own row in the dock.
    private val rows = android.widget.FrameLayout(context)
    private val workRow = Ui.hbox(context)
    private val workWords = Ui.text(context, "", 14f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER; maxLines = 2 }
    private val turnButton = RoundButton(context, Glyphs.G.ROTATE) { cropper?.turn() }
    private val workDone = RoundButton(context, Glyphs.G.CHECK, filled = true) { if (cropping) saveCrop() else saveWords() }.apply { contentDescription = "Save" }
    private var cropper: Cropper? = null
    private var cropping = false
    private var body: android.widget.TextView? = null
    private var well: LinearLayout? = null
    private var field: android.widget.EditText? = null
    private var words: Words? = null
    private var typing = false
    private var busy = false

    init {
        head.addView(trail, Ui.lp())
        head.addView(title, Ui.lp(top = (2 * d).toInt()))
        head.addView(meta, Ui.lp(top = (4 * d).toInt()))

        dockRow.gravity = Gravity.CENTER_VERTICAL
        dockRow.minimumHeight = (66 * d).toInt()
        dockRow.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        dockRow.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        dockRow.addView(moreButton, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = (12 * d).toInt() })
        Hold.attach(moreButton) { _, _ -> Buzz.buzz(moreButton, Buzz.Kind.LONG); more() }
        // A text file's words, or a photo's edges, one tap away (when the file is yours, and Crate can write its kind).
        if (canChange()) dockRow.addView(RoundButton(context, if (photo) Glyphs.G.CROP else Glyphs.G.EDIT) { if (photo) startCrop() else startWords() },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = (12 * d).toInt() })
        dockRow.addView(RoundButton(context, Glyphs.G.SHARE) { Outside.share(host, listOf(item.file)) })
        dockRow.addView(RoundButton(context, Glyphs.G.OPEN, filled = true) { Outside.openWith(host, item.file) }.apply { contentDescription = "Open with" },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (12 * d).toInt() })
        workRow.gravity = Gravity.CENTER_VERTICAL
        workRow.minimumHeight = (66 * d).toInt()
        workRow.addView(RoundButton(context, Glyphs.G.CLOSE) { stopWork() })
        workRow.addView(workWords, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (10 * d).toInt(); rightMargin = (10 * d).toInt() })
        workRow.addView(turnButton, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = (12 * d).toInt() })
        workRow.addView(workDone)
        workRow.visibility = View.GONE
        rows.addView(dockRow, LayoutParams(Ui.MATCH, Ui.WRAP))
        rows.addView(workRow, LayoutParams(Ui.MATCH, Ui.WRAP))
        page.dock.addView(rows, Ui.lp())

        when {
            photo -> showPhotos()
            Kind.ext(item.name) == "pdf" -> showPdf()
            else -> showText()
        }
        said()
    }

    fun demoMore() { more() }
    fun demoDetails() = details()

    /** Whether the file (any of the photos) could be cropped or written in here. */
    private fun canChange() = !Outside.copyOnly(item.file) && (if (photo) items.any { Crops.can(it) } else Kind.ext(item.name) != "pdf" && item.size <= MOST_TEXT)

    // ---- Changing it ----

    /** The dock's own row while cropping or writing, or the usual one again. */
    private fun work(on: Boolean, words: String = "") {
        workWords.text = words
        turnButton.visibility = if (photo) View.VISIBLE else View.GONE
        if (on) { Motion.show(dockRow, false, quick = true); Motion.show(workRow, true, lift = 8f, after = 90L, grow = 0.04f) }
        else { Motion.show(workRow, false, quick = true); Motion.show(dockRow, true, lift = 8f, after = 90L, grow = 0.04f) }
    }

    override fun onBack(): Boolean { if (cropping || typing) { stopWork(); return true }; return false }
    override fun busyWithBack() = cropping || typing

    private fun stopWork() { if (busy) return; if (cropping) endCrop() else if (typing) leaveWords() }

    private fun startCrop() {
        if (cropping || busy) return
        val it = item
        if (!Crops.can(it)) { host.note("Crate can't crop this kind of picture"); return }
        cropping = true
        busy = true
        val c = cropper ?: Cropper(context).also { v ->
            v.setBackgroundColor(Retro.BG)
            v.visibility = View.GONE
            page.addView(v, 2, LayoutParams(Ui.MATCH, Ui.MATCH))
            cropper = v
        }
        c.top0 = (page.scroll.layoutParams as MarginLayoutParams).topMargin.toFloat()
        c.bottom0 = page.dock.height.toFloat()
        c.start(null)
        work(true, "Drag the corners to crop")
        Motion.show(head, false, quick = true)
        val px = max(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        Jobs.read({ cropPicture(it.file, px) }) { b ->
            busy = false
            if (!cropping) return@read
            if (b == null) { host.note("This photo can't be cropped here"); endCrop(); return@read }
            c.start(b)
            Motion.show(c, true, lift = 0f)
        }
    }

    private fun cropPicture(f: File, px: Int): Bitmap? = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { dec, info, _ ->
            val s = max(info.size.width, info.size.height).toFloat() / px
            if (s > 1f) dec.setTargetSize((info.size.width / s).toInt().coerceAtLeast(1), (info.size.height / s).toInt().coerceAtLeast(1))
        }
    } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }

    private fun endCrop() {
        cropping = false
        work(false)
        Motion.show(head, true, lift = 0f)
        cropper?.let { Motion.show(it, false, lift = 0f) }
    }

    /** The cropped photo is a new one beside this one, which stays as it was; the new one is what's shown next. */
    private fun saveCrop() {
        val c = cropper ?: return
        if (busy) return
        if (!c.changed) { endCrop(); return }
        busy = true
        workWords.text = "Saving"
        val old = item
        val turns = c.turns
        val part = RectF(c.crop)
        Jobs.inBackground({ try { Crops.make(old.file, turns, part) } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null } }) { f ->
            busy = false
            if (f == null) { workWords.text = "Drag the corners to crop"; Buzz.buzz(this, Buzz.Kind.REJECT); host.note("Couldn't save it: the phone may be full"); return@inBackground }
            Buzz.buzz(this, Buzz.Kind.CONFIRM)
            val i = items.indexOfFirst { it.path == old.path }.coerceAtLeast(0)
            items.add(i + 1, Item.of(f))
            swap(i + 1)
            endCrop()
            (under as? FolderScreen)?.reload()
            host.undo.show("Saved beside the first one, which stays as it was", forMs = 6000L) {
                Jobs.inBackground({ f.delete() }) {
                    val at0 = items.indexOfFirst { it.path == f.path }
                    if (at0 >= 0 && isAttachedToWindow) { items.removeAt(at0); swap(items.indexOfFirst { it.path == old.path }.coerceAtLeast(0)) }
                    (host.top() as? FolderScreen)?.reload() ?: (under as? FolderScreen)?.reload()
                }
            }
        }
    }

    /** The list changed under the photos: starts again from photo [i]. */
    private fun swap(i: Int) {
        val pv = photos ?: return
        at = i
        loading.clear()
        lists++
        pv.restart(items.size, i)
        rekey(item.path)
        said()
        load(i)
    }

    private fun startWords() {
        if (typing || busy) return
        val f = item.file
        busy = true
        Jobs.read({ try { if (f.length() > MOST_TEXT) null else Words.of(f.readBytes()) } catch (e: Exception) { null } }) { w ->
            busy = false
            if (!isAttachedToWindow) return@read
            if (w == null) { host.note("This one isn't plain text all through, so Crate leaves it as it is"); return@read }
            words = w
            write(w.text)
        }
    }

    /** The same words in the same place, now with a cursor. */
    private fun write(t: String) {
        val shown = body ?: return
        val box = well ?: return
        typing = true
        val e = field ?: Ui.input(context, "Nothing in it yet", mono = true, multiline = true).also { e ->
            e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13f)
            e.setLineSpacing(0f, 1.25f)
            e.setPadding(0, 0, 0, 0)
            e.gravity = Gravity.TOP
            // Lists of data and code are typed as they are; notes get the keyboard's help.
            if (Kind.ext(item.name) !in setOf("txt", "md", "markdown", "text"))
                e.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            e.typeface = Fonts.mono
            box.addView(e, Ui.lp())
            field = e
        }
        // The cursor starts at the first line on the screen, so nothing jumps.
        val y = page.scroll.scrollY + (36 * d).toInt() - offsetIn(shown)
        val at = shown.layout?.takeIf { page.scroll.scrollY > 0 && shown.text.length == t.length }?.let { l -> l.getLineStart(l.getLineForVertical(y.coerceAtLeast(0))) } ?: 0
        e.setText(t)
        e.visibility = View.VISIBLE
        shown.visibility = View.GONE
        work(true, "Changing the words")
        e.requestFocus()
        // After it's focused: taking focus moves the cursor to the end.
        e.setSelection(at.coerceIn(0, e.text.length))
        host.showKeyboard(e)
    }

    private fun endWords() {
        typing = false
        host.hideKeyboard()
        field?.let { it.clearFocus(); it.visibility = View.GONE }
        body?.visibility = View.VISIBLE
        work(false)
    }

    /** Left without saving: nothing typed is lost, the pill can still save it. */
    private fun leaveWords() {
        val t = field?.text?.toString() ?: ""
        val w = words
        endWords()
        if (w != null && t != w.text) host.undo.show("Not saved", "Save it", forMs = 8000L) { put(w, t) }
    }

    private fun saveWords() {
        val w = words ?: return
        if (busy) return
        val t = field?.text?.toString() ?: return
        endWords()
        if (t != w.text) put(w, t)
    }

    private fun put(w: Words, t: String) {
        val f = item.file
        busy = true
        Jobs.inBackground({
            try { val before = f.readBytes(); Words.write(f, w.bytes(t)); before } catch (e: Exception) { null }
        }) { before ->
            busy = false
            if (before == null) {
                Buzz.buzz(this, Buzz.Kind.REJECT)
                host.undo.show("Couldn't save it: the phone may be full", "Try again", forMs = 9000L) { put(w, t) }
                return@inBackground
            }
            Buzz.buzz(this, Buzz.Kind.CONFIRM)
            wrote(f, t)
            host.undo.show("Saved", forMs = 6000L) {
                Jobs.inBackground({ try { Words.write(f, before); true } catch (e: Exception) { false } }) { ok -> if (ok) wrote(f, w.text) else host.note("Couldn't put it back") }
            }
        }
    }

    private fun wrote(f: File, t: String) {
        body?.text = t.ifEmpty { "(Empty)" }
        items[at] = Item.of(f)
        meta.text = Sizes.words(item.size)
        (under as? FolderScreen)?.reload()
    }

    fun demoCrop() { startCrop(); postDelayed({ cropper?.demo() }, 1200) }
    fun demoWords() = startWords()
    fun demoCropped() { startCrop(); postDelayed({ cropper?.demo(); cropper?.turn(); saveCrop() }, 1200) }
    fun demoWrote(more: String) { startWords(); postDelayed({ field?.append(more); saveWords() }, 1200) }

    /** Its details sheet (from More, or holding the photo). */
    private fun details() {
        if (menu != null) return
        val i = at
        val s = DetailsSheet(host, item) { nf -> if (i in items.indices) { items[i] = Item.of(nf); if (i == at) { said(); rekey(nf.path) } } }
        addView(s, LayoutParams(Ui.MATCH, Ui.MATCH)); s.open()
    }

    /** More: its details, the folder it's in (landing on it), and Move to trash, held. */
    private fun more(): MenuPop? {
        if (menu != null) return null
        val it = item
        val f = it.file
        // A copy only shown here (from another app, Drive or a zip) isn't one of your files: nothing to find or throw away.
        val yours = !Outside.copyOnly(f)
        val rows = listOfNotNull(
            MenuPop.Row("Details", Glyphs.G.FILE) { details() },
            f.parentFile?.takeIf { yours }?.let { p -> MenuPop.Row("Show in ${Folders.nameOf(p)}", Glyphs.G.FOLDER) { host.push(FolderScreen(host, p, null).apply { focus = f.path }) } },
            if (yours) Pins.row(host, f) else null,
            if (yours) MenuPop.Row("Copy to…", Glyphs.G.COPY) { PlaceSheet.ask(host, listOf(f), move = false) {} } else null,
            if (yours) MenuPop.Row("Move to…", Glyphs.G.CUT) { PlaceSheet.ask(host, listOf(f), move = true, chosen = { host.pop() }) { (host.top() as? FolderScreen)?.reload() } } else null,
            if (yours) MenuPop.Row("Move to trash", Glyphs.G.TRASH, Retro.BRICK, holdMs = 700L) { Jobs.trash(host, listOf(f)) {}; host.pop() } else null,
        )
        lateinit var m: MenuPop
        m = MenuPop(context, moreButton, rows, { host.note(it) }, { if (menu === m) menu = null })
        menu = m
        m.open(this)
        return m
    }

    /** The name, where it is, and what it is ("3 of 12 · 2.4 MB · yesterday"), for [i] (the one showing unless said). */
    private fun said(i: Int = at) {
        val it = items[i]
        told = i
        trail.text = Folders.nameOf(it.file.parentFile ?: it.file)
        title.text = it.name
        val n = items.size
        if (photo) meta.text = listOfNotNull(if (n > 1) "${i + 1} of $n" else null, Sizes.words(it.size), Ago.say(it.modified)).joinToString(" · ")
    }
    private var told = -1

    /**
     * The words follow a swipe as it goes: fading out as the photo leaves, the next one's fading in as it
     * arrives (they change halfway, when neither shows), so they never jump.
     */
    private fun follow(from: Int, k: Float) {
        val u = abs(k).coerceAtMost(1f)
        val i = if (u >= 0.5f) from - (if (k > 0f) 1 else -1) else from
        if (i != told && i in items.indices) said(i)
        val a = Swipes.fade(u)
        trail.alpha = a; title.alpha = a; meta.alpha = a
    }

    // ---- Photos ----

    private fun showPhotos() {
        // The photo fills the screen under everything; the words float over it at the top.
        page.scroll.visibility = View.GONE
        val pv = PhotoView(context, items.size)
        photos = pv
        page.addView(pv, 1, LayoutParams(Ui.MATCH, Ui.MATCH))
        head.setPadding((24 * d).toInt(), 0, (24 * d).toInt(), (28 * d).toInt())
        head.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Retro.withAlpha(Retro.BG, 0.82f), Retro.withAlpha(Retro.BG, 0.5f), Color.TRANSPARENT))
        page.addView(head, 2, LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.TOP))
        page.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val top = (page.scroll.layoutParams as MarginLayoutParams).topMargin + (16 * d).toInt()
            if (head.paddingTop != top) head.setPadding(head.paddingLeft, top, head.paddingRight, head.paddingBottom)
        }
        pv.at = at
        pv.onMoved = { i -> at = i; rekey(item.path); load(i) }
        pv.onSwipe = { k -> follow(pv.at, k) }
        pv.onTap = { chrome(chromeK.target < 0.5f) }
        pv.onHold = { Buzz.buzz(pv, Buzz.Kind.LONG); details() }
        pv.onClose = { host.pop() }
        load(at)
    }

    /** Photo [i] and the ones either side, decoded in the background; the rest let go. */
    private fun load(i: Int) {
        val pv = photos ?: return
        if (photoPool.isShutdown) return
        val px = (max(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels) * 1.25f).toInt().coerceAtMost(3600)
        pv.keepOnly(i - 1..i + 1)
        loading.retainAll(i - 1..i + 1)
        val fresh = ArrayList<Int>()
        val g = lists
        for (j in listOf(i, i + 1, i - 1)) {
            if (j !in items.indices || pv.has(j) || j in loading) continue
            loading.add(j)
            fresh.add(j)
            val f = items[j].file
            // Each comes small and quick first (the one opening is there before the page has grown, those either
            // side before a swipe can reach them), then whole.
            if (!pv.hasAny(j)) photoPool.execute {
                if (abs(j - at) > 1) return@execute
                val small = decode(f, (px / 5).coerceAtLeast(320))
                main.post { if (g == lists && abs(j - at) <= 1 && small != null && !pv.has(j)) pv.put(j, small, rough = true) }
            }
        }
        for (j in fresh) {
            val f = items[j].file
            photoPool.execute {
                if (abs(j - at) > 1) { main.post { if (g == lists) loading.remove(j) }; return@execute }
                val dr = decode(f, px)
                main.post {
                    if (g != lists) return@post
                    loading.remove(j)
                    if (abs(j - at) <= 1) pv.put(j, dr)
                }
            }
        }
    }

    private fun decode(f: File, px: Int): Drawable? = try {
        ImageDecoder.decodeDrawable(ImageDecoder.createSource(f)) { dec, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val s = max(w, h).toFloat() / px
            if (s > 1f) dec.setTargetSize((w / s).toInt().coerceAtLeast(1), (h / s).toInt().coerceAtLeast(1))
        }
    } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }

    private fun chrome(on: Boolean) {
        chromeRun?.cancel()
        chromeK.to(if (on) 1f else 0f)
        if (on) page.dock.visibility = View.VISIBLE
        chromeRun = Motion.run(this, chromeK, { k ->
            val a = k.coerceIn(0f, 1f)
            head.alpha = a
            page.dock.alpha = a
        }, { if (chromeK.target < 0.5f) page.dock.visibility = View.INVISIBLE })
    }

    // ---- PDFs ----

    private fun showPdf() {
        val col = page.content
        col.setPadding((10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        head.setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (14 * d).toInt())
        col.addView(head, Ui.lp())
        meta.text = "PDF · ${Sizes.words(item.size)}"
        val doc = PdfDoc(item.file)
        pdf = doc
        doc.open { sizes ->
            if (sizes == null) { cantShow("This PDF can't be opened here: it may be locked with a password"); return@open }
            meta.text = "PDF · ${if (sizes.size == 1) "1 page" else "${sizes.size} pages"} · ${Sizes.words(item.size)}"
            for ((i, s) in sizes.withIndex()) {
                val p = PdfPage(context, i, s.second.toFloat() / s.first.coerceAtLeast(1))
                pages.add(p)
                col.addView(p, Ui.lp(top = if (i == 0) 0 else (10 * d).toInt()))
            }
            col.post { near() }
        }
        page.scroll.onScrolled { near() }
    }

    /** Pages within a screen of what's showing are drawn; those 3 screens away are let go. */
    private fun near() {
        if (!isAttachedToWindow) return
        val doc = pdf ?: return
        val h = page.scroll.height
        if (h == 0) return
        val y0 = page.scroll.scrollY
        for (p in pages) {
            val top = offsetIn(p)
            val bottom = top + p.height
            val close = bottom > y0 - h && top < y0 + 2 * h
            val far = bottom < y0 - 3 * h || top > y0 + 4 * h
            if (close && p.bitmap == null && !p.asked && p.width > 0) {
                p.asked = true
                doc.render(p.index, min(p.width, 1600)) { b -> p.asked = false; if (pages.contains(p)) p.arrive(b) else b?.recycle() }
            } else if (far && p.bitmap != null) {
                p.bitmap?.recycle(); p.bitmap = null; p.invalidate()
            }
        }
    }

    private fun offsetIn(v: View): Int {
        var y = 0
        var at: View? = v
        while (at != null && at !== page.scroll) { y += at.top; at = at.parent as? View }
        return y
    }

    // ---- Words ----

    private fun showText() {
        val col = page.content
        col.setPadding((10 * d).toInt(), (22 * d).toInt(), (10 * d).toInt(), (12 * d).toInt())
        head.setPadding((10 * d).toInt(), 0, (10 * d).toInt(), (14 * d).toInt())
        col.addView(head, Ui.lp())
        meta.text = Sizes.words(item.size)
        val body = Ui.text(context, "", 13f, Fonts.mono, Retro.withAlpha(Retro.INK, 0.9f)).apply {
            setLineSpacing(0f, 1.25f)
            setTextIsSelectable(true)
        }
        val well = Ui.vbox(context)
        this.body = body
        this.well = well
        well.background = Glass((18 * d), d, null, Glass.Depth.WELL)
        well.setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
        well.addView(body, Ui.lp())
        col.addView(well, Ui.lp())
        val f = item.file
        Jobs.read({ readText(f) }) { (words, cut) ->
            if (words == null) { cantShow("This file can't be read"); return@read }
            body.text = words.ifEmpty { "(Empty)" }
            if (cut) meta.text = "${Sizes.words(item.size)} · the first ${Sizes.words(MOST_TEXT.toLong())} shown"
        }
    }

    private fun readText(f: File): Pair<String?, Boolean> = try {
        f.inputStream().use { input ->
            val buf = ByteArray(MOST_TEXT)
            var n = 0
            while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
            val cut = input.read() >= 0
            // Cut mid-letter, the last few bytes might be half a character: dropped.
            String(buf, 0, n, Charsets.UTF_8).trimEnd('�') to cut
        }
    } catch (e: Exception) { null to false }

    private fun cantShow(words: String) {
        val mark = EmptyMark(context).apply { glyph = item.kind.glyph }
        val col = page.content
        col.addView(mark, Ui.lp(top = (40 * d).toInt()))
        col.addView(Ui.text(context, words, 15f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER }, Ui.lp(top = (10 * d).toInt()))
        mark.breathe()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        pdf?.close()
        for (p in pages) { p.bitmap?.recycle(); p.bitmap = null }
        photoPool.shutdown()
    }

    companion object {
        /** Words files are shown up to this much (a long log would take a while to lay out). */
        const val MOST_TEXT = 128 * 1024
    }

    // For screenshots (debug builds only).
    fun demoNext() { photos?.demoNext() }
}

/** One PDF page: white like paper, drawn when it's near the screen (its number until then). */
@SuppressLint("ViewConstructor")
class PdfPage(ctx: Context, val index: Int, private val aspect: Float) : View(ctx) {
    private val d = resources.displayMetrics.density
    var bitmap: Bitmap? = null
    var asked = false
    private val paper = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9A9A9A.toInt(); textSize = 13 * d; textAlign = Paint.Align.CENTER; typeface = Fonts.body }
    private val pic = Paint(Paint.FILTER_BITMAP_FLAG)
    private val r = RectF()
    private val clip = android.graphics.Path()
    private val number = "Page ${index + 1}"
    private val fade = Motion.text(1f)
    private var fadeRun: Motion.Runner? = null

    init { contentDescription = "Page ${index + 1}" }

    /** The page, drawn: it fades in over the paper and its number, rather than popping in. */
    fun arrive(b: Bitmap?) {
        bitmap = b
        fadeRun?.cancel()
        if (b == null || !Motion.on || !isShown) { fade.snap(1f); invalidate(); return }
        fade.snap(0f)
        fade.to(1f)
        fadeRun = Motion.run(this, fade, { invalidate() })
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * aspect).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        r.set(0f, 0f, w.toFloat(), h.toFloat())
        clip.reset()
        clip.addRoundRect(r, 8 * d, 8 * d, android.graphics.Path.Direction.CW)
    }

    override fun onDraw(c: Canvas) {
        c.save()
        c.clipPath(clip)
        c.drawRect(r, paper)
        val b = bitmap
        val k = if (b != null && !b.isRecycled) fade.value.coerceIn(0f, 1f) else 0f
        if (k < 1f) { words.alpha = (255 * (1f - k)).toInt(); c.drawText(number, r.centerX(), r.centerY(), words) }
        if (b != null && k > 0f) { pic.alpha = (255 * k).toInt(); c.drawBitmap(b, null, r, pic) }
        c.restore()
    }
}

/** A PDF read with Android's own PdfRenderer, one page at a time, away from the main thread. */
class PdfDoc(private val file: File) {
    private val pool = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var fd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    @Volatile private var closed = false

    /** Each page's size in points, or null if it can't be opened (locked, or damaged). */
    fun open(done: (List<Pair<Int, Int>>?) -> Unit) {
        pool.execute {
            val sizes = try {
                val f = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                fd = f
                val r = PdfRenderer(f)
                renderer = r
                (0 until r.pageCount).map { i -> r.openPage(i).use { p -> p.width to p.height } }
            } catch (e: Exception) { null }
            main.post { if (!closed) done(sizes) }
        }
    }

    fun render(i: Int, w: Int, done: (Bitmap?) -> Unit) {
        if (closed) return
        pool.execute {
            if (closed) return@execute
            val b = try {
                renderer?.openPage(i)?.use { p ->
                    val h = (w.toFloat() * p.height / p.width.coerceAtLeast(1)).toInt().coerceAtLeast(1)
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bm ->
                        bm.eraseColor(Color.WHITE)
                        p.render(bm, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            } catch (e: Exception) { null } catch (e: OutOfMemoryError) { null }
            main.post { if (closed) b?.recycle() else done(b) }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        pool.execute {
            try { renderer?.close() } catch (e: Exception) {}
            try { fd?.close() } catch (e: Exception) {}
        }
        pool.shutdown()
    }
}

/**
 * Photos side by side, one on the screen: pinch or double tap to look closer and drag around it; at its
 * own size, swipe to the next one or drag it down to put it back. Animated ones (GIFs) play.
 */
@SuppressLint("ViewConstructor")
class PhotoView(ctx: Context, private var count: Int) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val shown = HashMap<Int, Drawable?>()
    var at = 0
    var onMoved: (Int) -> Unit = {}
    var onTap: () -> Unit = {}
    var onHold: () -> Unit = {}
    var onClose: () -> Unit = {}
    // How close (1: the whole photo fits), and how far it's moved from the middle.
    private var zoom = 1f
    private var tx = 0f
    private var ty = 0f
    // Swiping between photos (a part of a photo's width and the gap after it), and dragging down to close.
    private var swipe = 0f
        set(v) { if (field != v) { field = v; onSwipe(v) } }
    /** How far a swipe has gone (-1 the next photo is here, 1 the last one), so the words can follow it. */
    var onSwipe: (Float) -> Unit = {}
    private val step get() = width + 16 * d
    private var drop = 0f
    private val m = Matrix()
    private val none = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Retro.withAlpha(Retro.INK, 0.5f); textSize = 15 * d; textAlign = Paint.Align.CENTER; typeface = Fonts.body }
    private var tracker: VelocityTracker? = null
    private var lastX = 0f
    private var lastY = 0f
    private var mode = 0 // 0 nothing yet, 1 panning, 2 swiping, 3 dropping
    private val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var run: Motion.Runner? = null

    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(g: ScaleGestureDetector): Boolean {
            run?.cancel()
            zoomAt(zoom * g.scaleFactor, g.focusX, g.focusY, rubber = true)
            mode = 1
            return true
        }
    })
    private val taps = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean { onTap(); return true }
        // Held still on the photo: its details.
        override fun onLongPress(e: MotionEvent) { if (mode == 0 && zoom <= 1.01f && swipe == 0f && e.pointerCount == 1) { mode = 4; onHold() } }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            Buzz.buzz(this@PhotoView, Buzz.Kind.TICK)
            glideZoom(if (zoom > 1.2f) 1f else 2.5f, e.x, e.y)
            return true
        }
    })

    // A photo still only small and quick (the whole one is on its way), and what each just replaced, which the
    // new one fades in over rather than popping.
    private val rough = HashSet<Int>()
    private val under = HashMap<Int, Drawable>()
    private val since = HashMap<Int, Long>()
    private val clock = Motion.Clock()

    /** Whether photo [i] is here whole (or can't be shown). */
    fun has(i: Int) = shown.containsKey(i) && i !in rough
    /** Whether anything of photo [i] is here yet, even small. */
    fun hasAny(i: Int) = shown.containsKey(i)

    fun put(i: Int, dr: Drawable?, rough: Boolean = false) {
        val old = shown[i]
        (old as? Animatable)?.stop()
        under.remove(i)?.callback = null
        if (old != null && dr != null && Motion.on) under[i] = old else old?.callback = null
        shown[i] = dr
        if (rough) this.rough.add(i) else this.rough.remove(i)
        dr?.callback = this
        if (Motion.on && dr != null) since[i] = clock.nowMs
        if (i == at) (dr as? Animatable)?.start()
        invalidate()
    }

    /** The list of photos changed: [n] of them now, photo [i] showing, all of them to be put in again. */
    fun restart(n: Int, i: Int) {
        run?.cancel()
        keepOnly(IntRange.EMPTY)
        count = n; at = i
        zoom = 1f; tx = 0f; ty = 0f; swipe = 0f; drop = 0f
        invalidate()
    }

    fun keepOnly(r: IntRange) {
        val gone = shown.keys.filter { it !in r }
        for (k in gone) {
            shown.remove(k)?.let { (it as? Animatable)?.stop(); it.callback = null }
            under.remove(k)?.callback = null
            rough.remove(k); since.remove(k)
        }
    }

    override fun verifyDrawable(who: Drawable): Boolean = shown.values.any { it === who } || under.values.any { it === who } || super.verifyDrawable(who)

    /** The scale at which [dr] fits the screen. */
    private fun fit(dr: Drawable): Float {
        val w = dr.intrinsicWidth.coerceAtLeast(1).toFloat()
        val h = dr.intrinsicHeight.coerceAtLeast(1).toFloat()
        return min(width / w, height / h)
    }

    private fun limits(): Pair<Float, Float> {
        val dr = shown[at] ?: return 0f to 0f
        val s = fit(dr) * zoom
        return max(0f, (dr.intrinsicWidth * s - width) / 2f) to max(0f, (dr.intrinsicHeight * s - height) / 2f)
    }

    private fun zoomAt(z: Float, fx: Float, fy: Float, rubber: Boolean) {
        val nz = if (rubber) z.coerceIn(0.7f, 8f) else z.coerceIn(1f, 6f)
        val k = nz / zoom
        // Keep the point under the fingers where it is.
        val cx = width / 2f
        val cy = height / 2f
        tx = (tx - (fx - cx)) * k + (fx - cx)
        ty = (ty - (fy - cy)) * k + (fy - cy)
        zoom = nz
        invalidate()
    }

    /** Double tap: in, with the tapped point staying where it is; or out, back to the whole photo. */
    private fun glideZoom(to: Float, fx: Float, fy: Float) {
        run?.cancel()
        val z0 = zoom
        val tx0 = tx
        val ty0 = ty
        zoomAt(to, fx, fy, rubber = true)
        clampPan()
        val tx1 = if (to == 1f) 0f else tx
        val ty1 = if (to == 1f) 0f else ty
        zoom = z0; tx = tx0; ty = ty0
        val s = Motion.sheet(0f)
        s.to(1f)
        run = Motion.run(this, s, { k ->
            zoom = z0 + (to - z0) * k
            tx = tx0 + (tx1 - tx0) * k
            ty = ty0 + (ty1 - ty0) * k
            invalidate()
        })
    }

    private fun clampPan() {
        val (lx, ly) = limits()
        tx = tx.coerceIn(-lx, lx)
        ty = ty.coerceIn(-ly, ly)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        // A new touch stops what's settling first, so a double tap's glide (started by this same touch) runs.
        if (e.actionMasked == MotionEvent.ACTION_DOWN) run?.cancel()
        scaler.onTouchEvent(e)
        taps.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracker?.recycle(); tracker = VelocityTracker.obtain()
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                mode = 0
            }
            MotionEvent.ACTION_POINTER_DOWN -> mode = 1
            // One finger of a pinch lifts: carry on from the one still down, without a jump.
            MotionEvent.ACTION_POINTER_UP -> {
                val keep = if (e.actionIndex == 0) 1 else 0
                lastX = e.getX(keep); lastY = e.getY(keep)
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(e)
                if (e.pointerCount > 1 || scaler.isInProgress) { lastX = e.x; lastY = e.y; return true }
                val dx = e.x - lastX
                val dy = e.y - lastY
                if (mode == 0 && (abs(e.x - downX) > slop || abs(e.y - downY) > slop)) {
                    mode = when {
                        zoom > 1.01f -> 1
                        abs(e.x - downX) > abs(e.y - downY) -> 2
                        e.y > downY -> 3
                        else -> 1
                    }
                }
                when (mode) {
                    1 -> { tx += dx; ty += dy; val (lx, ly) = limits(); tx = rubber(tx, lx); ty = rubber(ty, ly) }
                    2 -> {
                        var s = swipe + dx / step
                        // At the first or last photo it gives like rubber.
                        if ((at == 0 && s > 0f) || (at == count - 1 && s < 0f)) s = swipe + dx / step * 0.35f
                        swipe = s.coerceIn(-1f, 1f)
                    }
                    3 -> drop = (drop + dy).coerceAtLeast(0f)
                }
                lastX = e.x; lastY = e.y
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracker?.addMovement(e)
                tracker?.computeCurrentVelocity(1000)
                val vx = tracker?.xVelocity ?: 0f
                val vy = tracker?.yVelocity ?: 0f
                tracker?.recycle(); tracker = null
                when (mode) {
                    2 -> settleSwipe(vx)
                    3 -> if (drop > 110 * d || vy > 1600) { Buzz.buzz(this, Buzz.Kind.SOFT); onClose() } else settleBack()
                    else -> settleBack()
                }
                mode = 0
            }
        }
        return true
    }

    private fun rubber(v: Float, lim: Float): Float = when {
        v > lim -> lim + (v - lim) * 0.5f
        v < -lim -> -lim + (v + lim) * 0.5f
        else -> v
    }

    /** Lets go of a swipe: on to the next photo if it went far or fast enough, back otherwise. */
    private fun settleSwipe(vx: Float) {
        val go = when {
            (swipe < -0.22f || vx < -900) && at < count - 1 -> -1
            (swipe > 0.22f || vx > 900) && at > 0 -> 1
            else -> 0
        }
        // It carries on at the thumb's speed rather than stopping and starting again.
        val s = Motion.settle(0f)
        s.snap(swipe, vx / step.coerceAtLeast(1f))
        s.to(go.toFloat())
        run = Motion.run(this, s, { k -> swipe = k; invalidate() }, {
            if (go != 0) {
                (shown[at] as? Animatable)?.stop()
                at -= go
                swipe = 0f; zoom = 1f; tx = 0f; ty = 0f
                (shown[at] as? Animatable)?.start()
                onMoved(at)
                invalidate()
            }
        })
    }

    /** Back into place: zoom no less than the whole photo, no further than its edges, no drop. */
    private fun settleBack() {
        val z0 = zoom
        val tx0 = tx
        val ty0 = ty
        val d0 = drop
        val zEnd = z0.coerceIn(1f, 6f)
        zoom = zEnd
        val (lx, ly) = limits()
        zoom = z0
        val txEnd = if (zEnd == 1f) 0f else tx0.coerceIn(-lx, lx)
        val tyEnd = if (zEnd == 1f) 0f else ty0.coerceIn(-ly, ly)
        if (z0 == zEnd && tx0 == txEnd && ty0 == tyEnd && d0 == 0f && swipe == 0f) return
        val s = Motion.settle(0f)
        s.to(1f)
        val sw0 = swipe
        run = Motion.run(this, s, { k ->
            zoom = z0 + (zEnd - z0) * k
            tx = tx0 + (txEnd - tx0) * k
            ty = ty0 + (tyEnd - ty0) * k
            drop = d0 * (1f - k)
            swipe = sw0 * (1f - k)
            invalidate()
        })
    }

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        // Dragged down, the photo shrinks a little as it goes and what's behind shows.
        val dk = (drop / (height * 0.6f)).coerceIn(0f, 1f)
        for (j in at - 1..at + 1) {
            if (j < 0 || j >= count) continue
            val off = (j - at + swipe) * step
            if (off <= -width - 16 * d || off >= width + 16 * d) continue
            c.save()
            c.translate(off, 0f)
            val dr = shown[j]
            if (dr == null) {
                if (!shown.containsKey(j)) { c.restore(); continue }
                c.drawText("This photo can't be shown here", width / 2f, height / 2f, none)
                c.restore()
                continue
            }
            // Just arrived: it fades in over what was there (the quick small one, or nothing).
            val k = since[j]?.let { t -> ((clock.nowMs - t) / 200f).coerceIn(0f, 1f) } ?: 1f
            if (k < 1f) {
                under[j]?.let { u -> drawOne(c, u, j, dk, 255) }
                drawOne(c, dr, j, dk, (255 * k * (2f - k)).toInt())
                postInvalidateOnAnimation()
            } else {
                if (since.remove(j) != null) under.remove(j)?.callback = null
                drawOne(c, dr, j, dk, 255)
            }
            c.restore()
        }
    }

    /** [dr] (photo [j], whole or small: either fills the same place) fitted to the screen, zoomed and moved. */
    private fun drawOne(c: Canvas, dr: Drawable, j: Int, dk: Float, alpha: Int) {
        val w = dr.intrinsicWidth.coerceAtLeast(1)
        val h = dr.intrinsicHeight.coerceAtLeast(1)
        dr.setBounds(0, 0, w, h)
        val s = fit(dr) * (if (j == at) zoom else 1f) * (if (j == at) 1f - 0.25f * dk else 1f)
        m.reset()
        m.postTranslate(-w / 2f, -h / 2f)
        m.postScale(s, s)
        if (j == at) m.postTranslate(tx, ty + drop)
        m.postTranslate(width / 2f, height / 2f)
        c.save()
        c.concat(m)
        dr.alpha = alpha
        dr.draw(c)
        c.restore()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        for (dr in shown.values) { (dr as? Animatable)?.stop(); dr?.callback = null }
        for (dr in under.values) dr.callback = null
    }

    // For screenshots (debug builds only).
    fun demoNext() { if (at < count - 1) settleSwipe(-2000f) }
}
