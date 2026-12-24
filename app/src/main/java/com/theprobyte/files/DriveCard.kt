package com.theprobyte.files

import android.annotation.SuppressLint
import android.content.Intent
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import java.io.File

/**
 * At the top of an SD card's or USB drive's page: how full it is, Back up (the phone's new photos, or any
 * folder, onto it), and Take it out (which hands over to Android's page: only Android may let go of a drive).
 */
@SuppressLint("ViewConstructor")
class DriveCard(private val host: MainActivity, private val drive: Folders.Drive) : LinearLayout(host) {
    private val d = resources.displayMetrics.density
    private val prefs = CrateApp.prefs(host)
    private val room = Ui.text(context, " ", 15.5f, Fonts.bodyMedium).apply { fontFeatureSettings = "tnum" }
    private val backed = Ui.text(context, "", 12.5f, Fonts.body, Retro.DIM)
    private val bar = RoomBar(context)
    private var shown = false
    /** Taking it out was asked for here: when it goes, that's said. */
    private var leaving = false

    init {
        orientation = VERTICAL
        background = Glass(22 * d, d, null, Glass.Depth.FLOAT).apply { glow = Retro.TEAL; glowX = 34 * d; glowY = 34 * d }
        setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
        addView(room, Ui.lp())
        addView(bar, Ui.lp(top = (10 * d).toInt(), h = (10 * d).toInt()))
        addView(backed, Ui.lp(top = (8 * d).toInt()))
        val row = Ui.hbox(context)
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(Ui.button(context, "Back up", glyph = Glyphs.G.LAYERS) { host.showSheet(BackupSheet(host, drive)) }, LayoutParams(0, (48 * d).toInt(), 1f).apply { rightMargin = (10 * d).toInt() })
        row.addView(Ui.button(context, "Take it out", glyph = Glyphs.G.UP) { takeOut() }, LayoutParams(0, (48 * d).toInt(), 1f))
        addView(row, Ui.lp(top = (12 * d).toInt()))
        refresh()
    }

    fun refresh() = Jobs.read({ Room(drive.dir.totalSpace, drive.dir.usableSpace) }) { r ->
        if (r.total <= 0L) return@read
        room.text = "${Sizes.words(r.free)} free of ${Sizes.words(r.total)}"
        bar.set(listOf(RoomBar.Part(r.usedK, if (r.usedK > 0.9f) Retro.BRICK else Retro.TEAL)), grow = !shown)
        shown = true
        val at = prefs.backedUp(drive.dir.name)
        backed.text = if (at > 0L) "Backed up ${Ago.say(at).replaceFirstChar { it.lowercase() }}" else "Nothing from the phone backed up here yet"
    }

    private fun takeOut() {
        if (Jobs.running > 0) { Buzz.buzz(this, Buzz.Kind.REJECT); host.note("Something's still being copied: stop it or let it finish first"); return }
        leaving = true
        host.undo.note("Android lets go of it: tap Eject beside ${drive.name}", 4000L)
        // The pill has a moment to be read before Android's page covers it.
        postDelayed({
            val pages = listOf(android.provider.Settings.ACTION_MEMORY_CARD_SETTINGS, android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS)
            for (p in pages) try { host.startActivity(Intent(p)); return@postDelayed } catch (e: Exception) {}
            host.note("Open Android's Settings, then Storage, to eject it")
        }, 1100L)
    }

    private val volumes = object : StorageManager.StorageVolumeCallback() {
        override fun onStateChanged(v: StorageVolume) { post { gone() } }
    }

    private fun gone() {
        if (!isAttachedToWindow) return
        Folders.findDrives(context)
        if (Folders.driveAt(drive.dir) != null) return
        // Taken out: its page has nothing to show any more.
        host.popTo { it is HomeScreen }
        host.undo.note(if (leaving) "You can take ${drive.name} out now" else "${drive.name} was taken out", 4000L)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        context.getSystemService(StorageManager::class.java)?.registerStorageVolumeCallback(context.mainExecutor, volumes)
    }
    override fun onDetachedFromWindow() {
        context.getSystemService(StorageManager::class.java)?.unregisterStorageVolumeCallback(volumes)
        super.onDetachedFromWindow()
    }
}

/**
 * Back up to a card: which folders (the camera's and Pictures to start with, any other can be added), each saying
 * how much is new, and one button that copies only that. Nothing on the card is taken away by it.
 */
@SuppressLint("ViewConstructor")
class BackupSheet(private val host: MainActivity, private val drive: Folders.Drive) : Sheet(host) {
    private val prefs = CrateApp.prefs(host)
    private val into = File(drive.dir, Backup.DIR)
    private val rows = Ui.vbox(context)
    private val subs = HashMap<String, android.widget.TextView>()
    private val plans = HashMap<String, Backup.Plan>()
    private val on = LinkedHashSet(prefs.backups)
    private var free = 0L
    private val go: LensButton = Ui.button(context, "Looking for what's new", filled = true, glyph = Glyphs.G.LAYERS) { start() }

    init {
        body.addView(Ui.text(context, "Back up to ${drive.name}", 22f, Fonts.display), Ui.lp())
        body.addView(Ui.text(context, "Copies what's new or changed into “${Backup.DIR}”. Things you delete on the phone stay there.", 13.5f, Fonts.body, Retro.DIM),
            Ui.lp(top = (4 * d).toInt(), bottom = (12 * d).toInt()))
        val scroll = ScrollView(context)
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(rows)
        body.addView(scroll, Ui.lp())
        body.addView(Ui.button(context, "Add a folder", glyph = Glyphs.G.PLUS) { add() }, Ui.lp(top = (12 * d).toInt(), h = (48 * d).toInt()))
        body.addView(go, Ui.lp(top = (10 * d).toInt(), h = (54 * d).toInt()))
        fill()
    }

    private fun fill() {
        val all = (listOf("DCIM", "Pictures").map { File(Folders.root, it).path } + on).distinct().map { File(it) }.filter { it.isDirectory }
        val views = all.map { f ->
            val r = Ui.row(context, if (f.name == "DCIM") "Camera" else Folders.nameOf(f), "Looking", Toggle(context, f.path in on) { v ->
                if (v) on.add(f.path) else on.remove(f.path)
                prefs.backups = on.toList()
                say()
            })
            // The row's second line says what's new in it, once that's known.
            ((r.getChildAt(0) as? LinearLayout)?.getChildAt(1) as? android.widget.TextView)?.let { subs[f.path] = it }
            r
        }
        rows.removeAllViews()
        rows.addView(SettingsUi.group(context, views), Ui.lp())
        say()
        // Each folder looked through in turn, its line saying what's new as it's known.
        for (f in all) Jobs.read({ (if (closing) null else Backup.plan(listOf(f), Folders.root, into) { closing }) to drive.dir.usableSpace }) { (p, room) ->
            if (p == null || closing) return@read
            plans[f.path] = p
            free = room
            subs[f.path]?.text = when { p.copies.isNotEmpty() -> "${files(p.copies.size)} to copy · ${Sizes.words(p.bytes)}"; p.have > 0 -> "All ${p.have} backed up"; else -> "Nothing in it" }
            say()
        }
    }

    private fun files(n: Int) = if (n == 1) "1 file" else "$n files"
    private fun ready() = on.all { it in plans || !File(it).isDirectory }
    private val total get() = on.sumOf { plans[it]?.bytes ?: 0L }
    private val count get() = on.sumOf { plans[it]?.copies?.size ?: 0 }

    private fun say() {
        val (words, ok) = when {
            on.isEmpty() -> "Pick a folder" to false
            !ready() -> "Looking for what's new" to false
            count == 0 -> "All backed up" to false
            total > free -> "Not enough room: ${Sizes.words(total)}" to false
            else -> "Copy ${files(count)} · ${Sizes.words(total)}" to true
        }
        go.swap(words, if (ok) Glyphs.G.LAYERS else null)
        go.alpha = if (ok) 1f else 0.5f
    }

    private fun start() {
        if (!ready() || count == 0 || total > free) { Buzz.buzz(go, Buzz.Kind.REJECT); Ui.shake(go); return }
        close()
        Jobs.backup(host, drive, on.map { File(it) })
    }

    private fun add() {
        close()
        host.showSheet(PlaceSheet(host, "Back up which folder?", "This folder", emptyList(), move = false) { f ->
            if (Folders.rootOf(f)?.path != Folders.root.path) host.note("Only folders on the phone can be backed up here")
            else { prefs.backups = (prefs.backups + f.path).distinct(); host.showSheet(BackupSheet(host, drive)) }
        })
    }
}
