package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import java.io.File

/**
 * Home, laid out like Notes' board, low: reading at the top (how full the phone is), then what you reach
 * for, nearest the thumb last: kinds of files, pinned folders, what's new, and the newest downloads just
 * above the dock. The dock: the menu, the big Phone button (every folder), and search.
 */
@SuppressLint("ViewConstructor")
class HomeScreen(host: MainActivity) : Screen(host), Opener {
    private val d = resources.displayMetrics.density
    private val prefs = CrateApp.prefs(context)
    private val page = Page(context, bottomAlign = true)
    private val title = Ui.title(context, "Crate", 40f)
    private val sub = Ui.text(context, "", 14f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val ring = RingView(context).apply { stroke = 4.5f; color = Retro.TEAL }
    private val ringFill = Motion.text(0f)
    private var ringRun: Motion.Runner? = null
    private val kindTiles = LinkedHashMap<Kind, KindTile>()
    private val trashTile = KindTile(context, Glyphs.G.TRASH, Retro.BRICK, "Trash", "Trash") { openTrash() }
    private val pinLabel = Ui.label(context, "Pinned")
    private val pinRow = Ui.hbox(context)
    private val pinScroll = HorizontalScrollView(context)
    private val pinChips = LinkedHashMap<String, Chip>()
    private val recentHead = Ui.hbox(context)
    private val recentCount = Ui.text(context, "", 13f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val recentRow = Ui.hbox(context)
    private val recentScroll = HorizontalScrollView(context)
    private val recentTiles = LinkedHashMap<String, RecentTile>()
    private val downHead = Ui.hbox(context)
    private val downCount = Ui.text(context, "", 13f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val downList = FileList(context)
    // As on Notes' board: the three side by side in the middle of the dock, the same room between each.
    private val menuButton = RoundButton(context, Glyphs.G.MENU) { openMenu() }.apply { size = 56 }
    private val phoneButton = RoundButton(context, Glyphs.G.PHONE, filled = true) { openPhone() }.apply { size = 66; contentDescription = "All files" }
    private val searchButton = RoundButton(context, Glyphs.G.SEARCH) { openSearch() }.apply { size = 56 }
    /** Carrying files, above the usual buttons: where they can go (the sheet that asks), or stop. */
    private val carryRow = Ui.hbox(context)
    private val carryButton = Ui.button(context, "", filled = true) { placeCarried() }
    /** What's playing: its name (tap: its page), pause, and stop. */
    private val playRow = Ui.hbox(context)
    private val songButton = Ui.button(context, "", glyph = Glyphs.G.MUSIC) { v -> host.push(MusicScreen(host, Ui.rectIn(v, this))) }.apply { glyphColor = Retro.AVOCADO; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val songPlay = RoundButton(context, Glyphs.G.PAUSE) { Music.toggle() }.apply { size = 48 }
    private val songChanged: () -> Unit = { song() }
    private var menu: MenuPop? = null
    private var lifted: String? = null
    private var firstLayout = true
    private val born = android.os.SystemClock.uptimeMillis()
    private val scene = HomeSky(context, this)

    override val way: Way get() = Way.FADE

    init {
        // The sky of what fills the phone, behind everything.
        addView(scene, LayoutParams(Ui.MATCH, Ui.MATCH))
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
        val col = page.content
        col.setPadding((14 * d).toInt(), (30 * d).toInt(), (14 * d).toInt(), (4 * d).toInt())

        // Reading: the name, and how much room is left, with a ring that fills as the phone does.
        val head = Ui.hbox(context)
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding((8 * d).toInt(), 0, (8 * d).toInt(), (18 * d).toInt())
        val words = Ui.vbox(context)
        words.addView(title, Ui.lp())
        words.addView(sub, Ui.lp(top = (2 * d).toInt()))
        head.addView(words, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        head.addView(ring, LinearLayout.LayoutParams((46 * d).toInt(), (46 * d).toInt()))
        // The ring opens what takes room (also in the menu, by the thumb).
        Ui.pressable(ring)
        ring.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); openRoom() }
        ring.contentDescription = "What takes room"
        col.addView(head, Ui.lp())

        // Kinds: 4 across.
        val kinds = listOf(Kind.PHOTO, Kind.VIDEO, Kind.AUDIO, Kind.DOC, Kind.APK, Kind.ARCHIVE, Kind.OTHER)
        val tiles = kinds.map { k ->
            KindTile(context, k.glyph, k.color, when (k) { Kind.DOC -> "Docs"; Kind.OTHER -> "Other"; else -> k.many }, k.many) { openKind(k) }
                .also { kindTiles[k] = it }
        } + trashTile
        for (line in tiles.chunked(4)) {
            val row = Ui.hbox(context)
            for (t in line) row.addView(t, LinearLayout.LayoutParams(0, (86 * d).toInt(), 1f).apply { leftMargin = (4 * d).toInt(); rightMargin = (4 * d).toInt() })
            col.addView(row, Ui.lp(bottom = (8 * d).toInt()))
        }

        // Pinned folders, as chips you can scroll across.
        pinLabel.setPadding((8 * d).toInt(), 0, 0, 0)
        col.addView(pinLabel, Ui.lp(top = (12 * d).toInt(), bottom = (8 * d).toInt()))
        pinScroll.isHorizontalScrollBarEnabled = false
        pinScroll.overScrollMode = View.OVER_SCROLL_NEVER
        pinScroll.clipToPadding = false
        pinRow.setPadding((4 * d).toInt(), 0, (4 * d).toInt(), 0)
        pinScroll.addView(pinRow)
        col.addView(pinScroll, Ui.lp())

        // What's new, any kind, newest first: the newest 20, and all of it on its own page from its heading.
        recentHead.gravity = Gravity.CENTER_VERTICAL
        recentHead.setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
        recentHead.addView(Ui.label(context, "Recent"), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        recentHead.addView(recentCount)
        Ui.pressable(recentHead, 0.97f)
        recentHead.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); openRecent() }
        col.addView(recentHead, Ui.lp(top = (12 * d).toInt(), bottom = (2 * d).toInt()))
        recentScroll.isHorizontalScrollBarEnabled = false
        recentScroll.overScrollMode = View.OVER_SCROLL_NEVER
        recentScroll.clipToPadding = false
        recentScroll.addView(recentRow)
        col.addView(recentScroll, Ui.lp())

        // Downloads, nearest the thumb: the newest 3, and the folder itself from its heading.
        downHead.gravity = Gravity.CENTER_VERTICAL
        downHead.setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
        downHead.addView(Ui.label(context, "Downloads"), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        downHead.addView(downCount)
        Ui.pressable(downHead, 0.97f)
        downHead.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); openFolder(downloads, Ui.rectIn(downHead, this)) }
        col.addView(downHead, Ui.lp(top = (14 * d).toInt(), bottom = (2 * d).toInt()))
        downList.frame = this
        downList.dates = prefs.dates
        downList.onOpen = { it, r -> if (it.dir) openFolder(it.file, r) else Preview.open(host, it, r, downList.shown) }
        downList.onHold = { it, r, _, _ -> Buzz.buzz(downList, Buzz.Kind.LONG); pickIn(it, r); null }
        col.addView(downList, Ui.lp())

        val row = FrameLayout(context)
        row.minimumHeight = (66 * d).toInt()
        val cluster = Ui.hbox(context)
        cluster.gravity = Gravity.CENTER_VERTICAL
        val gap = (18 * d).toInt()
        cluster.addView(menuButton)
        cluster.addView(phoneButton, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = gap; rightMargin = gap })
        cluster.addView(searchButton)
        row.addView(cluster, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        carryRow.gravity = Gravity.CENTER_VERTICAL
        carryRow.addView(carryButton, LinearLayout.LayoutParams(0, (52 * d).toInt(), 1f).apply { rightMargin = (10 * d).toInt() })
        carryRow.addView(RoundButton(context, Glyphs.G.CLOSE) { putDown(host) { carried() } }.apply { size = 48; contentDescription = "Stop carrying" })
        playRow.gravity = Gravity.CENTER_VERTICAL
        playRow.addView(songButton, LinearLayout.LayoutParams(0, (48 * d).toInt(), 1f).apply { rightMargin = (10 * d).toInt() })
        playRow.addView(songPlay, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = (8 * d).toInt() })
        playRow.addView(RoundButton(context, Glyphs.G.CLOSE) { Music.stop() }.apply { size = 48; contentDescription = "Stop the music" })
        page.dock.addView(playRow, Ui.lp(bottom = (8 * d).toInt()))
        Motion.put(playRow, Music.now != null)
        page.dock.addView(carryRow, Ui.lp(bottom = (8 * d).toInt()))
        Motion.put(carryRow, Carry.on)
        page.dock.addView(row, Ui.lp())
        Hold.attach(menuButton) { _, _ -> Buzz.buzz(menuButton, Buzz.Kind.LONG); openMenu() }
        // The kinds' glass shows the sky behind it: as they scroll, each is drawn again over where it is now.
        page.scroll.onScrolled { downList.scrolled(); for (t in tiles) t.invalidate() }
        page.scroll.onMoved { for (t in tiles) t.invalidate() }
        // Pulled down past the top and let go, everything stays lower, the kinds nearer the thumb (the top
        // left empty); pushed back up, a tap on the space above, or back puts it in its place.
        // Opened low: if it's taller than the screen, what's nearest the thumb shows first.
        page.scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (firstLayout && page.scroll.height > 0) { firstLayout = false; page.scroll.post { page.scroll.fullScroll(View.FOCUS_DOWN) } }
        }
        Library.last?.let { show(it) }
        refresh()
        Motion.enter(listOf(head) + col.let { c -> (1 until c.childCount).map { c.getChildAt(it) } }, step = 30L)
    }

    private val downloads get() = File(Folders.root, Places.DOWNLOADS)

    override fun onShown() {
        scene.go()
        downList.dates = prefs.dates
        refresh()
        carried()
    }

    private fun song() {
        val on = Music.now != null
        if (on) {
            songButton.text = Music.title.let { if (it.length > 26) it.take(25).trimEnd() + "…" else it }
            songPlay.glyph = if (Music.playing) Glyphs.G.PAUSE else Glyphs.G.PLAY
            songPlay.contentDescription = if (Music.playing) "Pause" else "Play"
            songPlay.invalidate()
        }
        if (on != (playRow.visibility == View.VISIBLE)) Motion.show(playRow, on)
    }

    /** Files carried out to home: the dock grows a row to put them somewhere from here. */
    private fun carried() {
        if (Carry.on) carryButton.text = "${if (Carry.move) "Move" else "Copy"} ${Jobs.count(Carry.files)} to…"
        if (Carry.on != (carryRow.visibility == View.VISIBLE)) Motion.show(carryRow, Carry.on)
    }

    private fun placeCarried() {
        val move = Carry.move
        PlaceSheet.ask(host, Carry.files, move, chosen = { Carry.stop(); carried() }) { refresh() }
    }

    // A drive plugged in or taken out while home shows: its chip comes or goes.
    private val volumes = object : android.os.storage.StorageManager.StorageVolumeCallback() {
        override fun onStateChanged(v: android.os.storage.StorageVolume) { post { if (Folders.findDrives(context)) { pins(); found() } } }
    }
    private val driveChanged: () -> Unit = { pins() }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Drive.changed.add(driveChanged)
        Music.changed.add(songChanged)
        song()
        context.getSystemService(android.os.storage.StorageManager::class.java)?.registerStorageVolumeCallback(context.mainExecutor, volumes)
    }
    override fun onDetachedFromWindow() {
        Drive.changed.remove(driveChanged)
        Music.changed.remove(songChanged)
        context.getSystemService(android.os.storage.StorageManager::class.java)?.unregisterStorageVolumeCallback(volumes)
        super.onDetachedFromWindow()
    }

    /** The kinds and Recent read again (a drive came, went, or was looked through). */
    fun found() = Library.refresh(context) { if (isAttachedToWindow) show(it) }

    private fun refresh() {
        val r = Room.now()
        sub.text = "${Sizes.words(r.free)} free of ${Sizes.words(r.total)}"
        ring.color = if (r.usedK > 0.9f) Retro.BRICK else Retro.TEAL
        ringFill.to(r.usedK)
        ringRun?.cancel()
        if (!Motion.on) { ringFill.snap(r.usedK); ring.progress = r.usedK } else ringRun = Motion.run(ring, ringFill, { k -> ring.progress = k })
        // Drives are looked for away from the main thread; the chips change once they're known.
        val app = context.applicationContext
        pins()
        Jobs.read({ Folders.findDrives(app) }) { changed -> if (changed) { pins(); found() } }
        Jobs.read({ Trash.list().size }) { n -> trashTile.set(n) }
        Library.refresh(context) { if (isAttachedToWindow) show(it) }
        Folders.list(downloads, false, Order.NEWEST) { l ->
            if (!isAttachedToWindow) return@list
            val files = l.items.filter { !it.dir }
            downCount.text = when (files.size) { 0 -> "Empty"; 1 -> "1 file"; else -> "${files.size} files" }
            downList.set(files.take(3), grid = false)
            appear(downList, files.isNotEmpty())
        }
    }

    /**
     * Something found a moment after home opened (what's recent, a drive plugged in, the newest downloads)
     * fades up into its place rather than popping in; before home has been laid out, it's simply there or not.
     */
    private fun appear(v: View, on: Boolean) {
        if (on == (v.visibility == View.VISIBLE)) return
        if (!isLaidOut || !isShown) { Motion.put(v, on); return }
        // Coming in once home has settled, what's under it glides down to make room rather than jumping.
        val col = page.content
        if (on && android.os.SystemClock.uptimeMillis() - born > 900L)
            Motion.flip((0 until col.childCount).map { col.getChildAt(it) }.filter { it !== v }) { Motion.show(v, true) }
        else Motion.show(v, on)
    }

    /** The kinds' counts and what's new, from Android's index of the phone. */
    private fun show(s: Library.Snapshot) {
        for ((k, t) in kindTiles) t.set(s.shelf(k).count)
        scene.set(Fill.of(s, Room.now()))
        val keep = s.recent.take(20)
        if (keep.map { it.path } != recentTiles.keys.toList()) {
            recentRow.removeAllViews()
            recentTiles.clear()
            for (it in keep) {
                val t = RecentTile(context, it, { v -> pickIn(it, Ui.rectIn(v, this)) }) { v -> Preview.open(host, it, Ui.rectIn(v, this), keep) }
                recentTiles[it.path] = t
                recentRow.addView(t, LinearLayout.LayoutParams((84 * d).toInt(), Ui.WRAP))
            }
        }
        val none = keep.isEmpty()
        if (!none) recentCount.text = "See all ${s.recent.size}"
        appear(recentHead, !none)
        appear(recentScroll, !none)
    }

    /** Drives plugged in (first), then what's pinned (folders and files), as chips in one row. */
    private fun pins() {
        val drives = Folders.drives
        val pinned = prefs.pinned.filter { File(it).exists() }
        // Google Drive first, once you've signed in to it (Settings › Google Drive).
        val cloud = if (Drive.signedIn(context)) listOf(DRIVE) else emptyList()
        val paths = cloud + drives.map { it.dir.path } + pinned.filter { p -> drives.none { it.dir.path == p } }
        if (paths != pinChips.keys.toList()) {
            pinRow.removeAllViews()
            pinChips.clear()
            for (p in paths) {
                if (p == DRIVE) {
                    val c = Chip(context, "Google Drive", Glyphs.G.CLOUD, Retro.TEAL) { v -> host.push(DriveScreen(host, from = Ui.rectIn(v, this))) }
                    pinChips[p] = c
                    pinRow.addView(c, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = (8 * d).toInt() })
                    continue
                }
                val f = File(p)
                val drive = Folders.driveAt(f)
                // A file pinned on its own opens as it would anywhere, growing out of its chip.
                if (drive == null && !f.isDirectory) {
                    val it = Item.of(f)
                    val name = f.name.let { n -> if (n.length > 22) n.take(11) + "…" + n.takeLast(9) else n }
                    val c = Chip(context, name, it.kind.glyph, it.kind.color) { v ->
                        val r = Ui.rectIn(v, this)
                        if (Zips.canOpen(f.name)) host.push(ZipScreen(host, f, r) {}) else Preview.open(host, it, r, listOf(it))
                    }
                    pinChips[p] = c
                    pinRow.addView(c, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = (8 * d).toInt() })
                    continue
                }
                val glyph = when { drive == null -> Glyphs.G.FOLDER; drive.usb -> Glyphs.G.USB; else -> Glyphs.G.SD }
                val c = Chip(context, Folders.nameOf(f), glyph, if (drive != null) Retro.TEAL else Retro.MUSTARD) { v -> openFolder(f, Ui.rectIn(v, this)) }
                pinChips[p] = c
                pinRow.addView(c, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = (8 * d).toInt() })
            }
        }
        // How much room each drive has left, on its chip.
        for (dr in drives) Jobs.read({ dr.dir.usableSpace }) { free -> if (free > 0L) (pinChips[dr.dir.path] as? Chip)?.words = "${dr.name} · ${Sizes.words(free)} free" }
        // In capitals, as every heading on home is.
        pinLabel.text = when {
            drives.isEmpty() && cloud.isNotEmpty() -> if (pinned.isEmpty()) "Drive" else "Drive and pinned"
            drives.isEmpty() -> "Pinned"
            pinned.isEmpty() -> if (drives.size == 1) "Drive" else "Drives"
            else -> "Drives and pinned"
        }.uppercase()
        val none = paths.isEmpty()
        appear(pinLabel, !none)
        appear(pinScroll, !none)
    }

    // ---- Opening things: each grows out of what was tapped ----

    private fun openPhone() = host.push(FolderScreen(host, Folders.root, spotOf(PHONE)))

    private fun openFolder(f: File, r: RectF) = host.push(FolderScreen(host, f, r))

    /** Held on home: its folder grows out of it with it already picked, the picking dock ready. */
    private fun pickIn(it: Item, r: RectF) {
        val p = it.file.parentFile ?: return
        host.push(FolderScreen(host, p, r).apply { pickFirst = it.path })
    }

    /** What takes room, grown out of the ring. */
    private fun openRoom(): Unit = host.push(RoomScreen(host, Ui.rectIn(ring, this)))

    /** Tidy up, grown out of the menu button. */
    private fun openTidy(): Unit = host.push(TidyScreen(host, Ui.rectIn(menuButton, this)))

    private fun openSearch(): Unit = host.push(SearchScreen(host, Folders.root, null, Ui.rectIn(searchButton, this), all = true))

    private fun openTrash(): Unit = host.push(TrashScreen(host, Ui.rectIn(trashTile, this)))

    /** Everything new in the last 30 days, grown out of Recent's heading. */
    private fun openRecent() = host.push(FolderScreen(host, Folders.root, Ui.rectIn(recentHead, this), recent = true))

    private fun openKind(k: Kind) = host.push(FolderScreen(host, Folders.root, kindTiles[k]?.let { Ui.rectIn(it, this) }, kind = k))

    /** What on home a screen grew out of: the Phone button, a kind, a pinned folder, Recent, Downloads, or a download. */
    private fun viewFor(key: String): View? = when {
        key == PHONE -> phoneButton
        key == TrashScreen.KEY -> trashTile
        key == RoomScreen.KEY -> ring
        key == TidyScreen.KEY -> menuButton
        key == SearchScreen.keyFor(Folders.root, null) -> searchButton
        key.startsWith(KIND) -> kindTiles[Kind.valueOf(key.removePrefix(KIND))]
        key == RECENT -> recentHead
        key == downloads.path -> downHead
        // The song playing shrinks back into its row in the dock, unless it came from something on the page.
        key == Music.now?.path && playRow.visibility == View.VISIBLE && pinChips[key] == null && recentTiles[key] == null -> songButton
        else -> pinChips[key] ?: recentTiles[key]
    }

    override fun spotOf(key: String): RectF? {
        val v = viewFor(key) ?: return downList.spotOf(key)
        if (!v.isShown) return null
        return Ui.rectIn(v, this)
    }
    override fun drawSpot(key: String, c: Canvas): Boolean {
        val v = viewFor(key) ?: return downList.drawRowOf(key, c)
        v.draw(c)
        return true
    }
    override fun lift(key: String?) {
        lifted?.let { viewFor(it)?.alpha = 1f }
        lifted = key
        downList.lifted = key
        key?.let { viewFor(it)?.alpha = 0f }
    }

    /** The menu: Room, Tidy up and Settings, as round buttons across the top. */
    private fun openMenu(): MenuPop? {
        if (menu != null) return null
        lateinit var m: MenuPop
        m = MenuPop(context, menuButton, emptyList(), { host.note(it) }, {
            if (menu === m) { menu = null; Motion.blurBehind(page, false) }
        }, listOf(
            MenuPop.Row("Room", Glyphs.G.PIE, Retro.TEAL) { openRoom() },
            MenuPop.Row("Tidy up", Glyphs.G.SPARKLE, Retro.MUSTARD) { openTidy() },
            MenuPop.Row("Settings", Glyphs.G.GEAR, Retro.ORANGE) { host.push(SettingsScreen(host)) },
        ))
        menu = m
        Motion.blurBehind(page, true)
        m.open(this)
        return m
    }

    override fun onBack(): Boolean {
        menu?.let { if (!it.closing) { it.close(); return true } }
        return false
    }

    // For screenshots (debug builds only).
    fun demoMenu() { openMenu() }
    fun demoPhone() { openPhone() }
    fun demoKind(k: Kind) { openKind(k) }
    fun demoRecent() = openRecent()
    fun demoTrash() = openTrash()
    fun demoRoom() = openRoom()
    fun demoTidy() = openTidy()
    fun demoSearch(q: String) {
        openSearch()
        (host.top() as? SearchScreen)?.let { s -> s.postDelayed({ s.demoSearch(q) }, 700) }
    }

    companion object {
        val PHONE: String get() = Folders.root.path
        const val KIND = "kind:"
        /** Recent's own page. */
        const val RECENT = "recent"
        /** Google Drive's chip (and the key its screen grows out of). */
        val DRIVE = DriveScreen.keyOf("root")
    }
}

/** Where things usually are on a phone. */
object Places {
    const val DOWNLOADS = "Download"
}

/** A kind of file on home (or the trash): its glyph in a well of its colour, its name, and how many there are. */
@SuppressLint("ViewConstructor")
class KindTile(ctx: Context, private val glyph: Glyphs.G, private val color: Int, private val label: String, said: String,
               onTap: () -> Unit) : View(ctx), Lit {
    private val d = resources.displayMetrics.density
    private val glass = Glass(22 * d, d)
    override val touch get() = glass.touch
    private val well = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 12.5f * d; color = Retro.INK; textAlign = Paint.Align.CENTER }
    private val num = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; textSize = 11.5f * d; color = Retro.DIM; textAlign = Paint.Align.CENTER; fontFeatureSettings = "tnum" }
    private var count = -1

    init {
        background = glass
        Ui.pressable(this, 0.94f)
        setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); onTap() }
        contentDescription = said
    }

    fun set(n: Int) { if (n != count) { count = n; invalidate() } }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val gy = 26 * d
        well.color = Retro.withAlpha(color, 0.16f)
        c.drawCircle(cx, gy, 17 * d, well)
        ink.color = color
        ink.strokeWidth = 1.8f * d
        Glyphs.draw(c, glyph, cx, gy, 19 * d, ink)
        c.drawText(label, cx, height - 24 * d, name)
        c.drawText(if (count < 0) " " else count.toString(), cx, height - 9 * d, num)
    }
}

/** A recent file: its picture (or its kind's glyph) and its name under it. */
@SuppressLint("ViewConstructor")
class RecentTile(ctx: Context, private val item: Item, onHold: ((View) -> Unit)? = null, onTap: (View) -> Unit) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val well = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val name = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; textSize = 11.5f * d; color = Retro.withAlpha(Retro.INK, 0.86f); textAlign = Paint.Align.CENTER }
    private val r = RectF()
    private val src = Rect()
    private val clip = Path()
    private var shown: CharSequence? = null

    init {
        Ui.pressable(this, 0.92f)
        setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); onTap(it) }
        if (onHold != null) setOnLongClickListener { Buzz.buzz(it, Buzz.Kind.LONG); onHold(it); true }
        contentDescription = item.name
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (96 * d).toInt())

    override fun onDraw(c: Canvas) {
        val s = 68 * d
        r.set((width - s) / 2f, 2 * d, (width + s) / 2f, 2 * d + s)
        val px = (s * 1.25f).toInt()
        val b = Thumbs.get(item, px) { if (it != null) invalidate() }
        if (b != null) {
            c.save()
            clip.reset(); clip.addRoundRect(r, 16 * d, 16 * d, Path.Direction.CW)
            c.clipPath(clip)
            src.set(0, 0, b.width, b.height)
            c.drawBitmap(b, src, r, pic)
            c.restore()
        } else {
            well.color = Retro.withAlpha(item.kind.color, 0.15f)
            c.drawRoundRect(r, 16 * d, 16 * d, well)
            ink.color = item.kind.color
            ink.strokeWidth = 1.8f * d
            Glyphs.draw(c, item.kind.glyph, r.centerX(), r.centerY(), 30 * d, ink)
        }
        // Without its ending (the tile already shows what it is), so more of the name fits.
        val bare = item.name.substringBeforeLast('.').ifEmpty { item.name }
        val t = shown ?: TextUtils.ellipsize(bare, name, width - 8 * d, TextUtils.TruncateAt.MIDDLE).also { shown = it }
        c.drawText(t, 0, t.length, width / 2f, r.bottom + 18 * d, name)
    }
}
