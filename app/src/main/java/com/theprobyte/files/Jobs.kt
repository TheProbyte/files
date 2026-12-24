package com.theprobyte.files

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.util.concurrent.Executors

/**
 * Files on their way somewhere: picked with Copy or Move, carried while you go to where they belong,
 * then put there with the dock's "Copy here" (or "Move here"). Kept in memory only.
 */
object Carry {
    var files: List<File> = emptyList()
        private set
    var move = false
        private set
    val on get() = files.isNotEmpty()

    fun start(f: List<File>, move: Boolean) { files = f; this.move = move }
    fun stop() { files = emptyList() }

    /** "Copy 3 here", "Move 1 here". */
    fun words(): String = "${if (move) "Move" else "Copy"} ${files.size} here"
}

/**
 * Copies and moves, one at a time and in order, away from the main thread. The pill shows how far
 * along it is; when it's done it says so, with Undo. A job that was cut short (the phone turned off)
 * leaves only hidden parts, swept away the next time Crate opens.
 */
object Jobs {
    private val pool = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    var running = 0
        private set

    /** [work] in the background, in order with every copy and move; [then] hears on the main thread. */
    fun <T> inBackground(work: () -> T, then: (T) -> Unit) {
        // Something going wrong (a full phone, a drive taken out) is said on the pill, never a crash.
        val why = if (Folders.drives.isEmpty()) "That couldn't be done: the phone may be full"
            else "That couldn't be done: the phone may be full, or a drive was taken out"
        pool.execute {
            val r = try { Result.success(work()) } catch (e: Exception) { Result.failure(e) }
            main.post { r.fold(then) { tell(why) } }
        }
    }

    private val reader = Executors.newSingleThreadExecutor()

    /** Reading only (a list, a count, a text): on its own thread, so it never waits behind a long copy. */
    fun <T> read(work: () -> T, then: (T) -> Unit) {
        reader.execute {
            val r = try { Result.success(work()) } catch (e: Exception) { Result.failure(e) }
            main.post { r.onSuccess(then) }
        }
    }

    /** Where trouble in the background is said (the activity's pill). */
    var trouble: ((String) -> Unit)? = null
        set(v) { field = v; untold?.let { m -> if (v != null) { untold = null; main.postDelayed({ trouble?.invoke(m) }, 900) } } }

    /** Throws [files] away (into Crate's trash), with Undo to put them back. */
    fun trash(a: MainActivity, all: List<File>, after: () -> Unit) {
        // The Android folder (apps' own files) stays, whoever asks.
        val files = all.filterNot { Guard.kept(it) }
        if (files.isEmpty()) { a.note("The Android folder stays: apps keep their files in it"); return }
        inBackground({
            // How many files go with the folders, so it's said (a folder can hold more than it looks).
            val inside = files.filter { it.isDirectory }.sumOf { d -> d.walkTopDown().onFail { _, _ -> }.count { it.isFile } }
            Trash.put(files).filterNotNull() to inside
        }) { (gone, inside) ->
            after()
            if (gone.isEmpty()) { a.note("Couldn't move that to the trash"); return@inBackground }
            Buzz.buzz(a.window.decorView, Buzz.Kind.CONFIRM)
            val what = if (gone.size == 1) gone[0].name.let { if (it.length > 24) "1 item" else it } else "${gone.size} items"
            val with = when (inside) { 0 -> ""; 1 -> ", 1 file in it"; else -> ", $inside files in ${if (gone.size == 1) "it" else "them"}" }
            a.undo.show("$what moved to the trash$with", forMs = if (inside > 0) 8000L else 5000L) {
                inBackground({ gone.mapNotNull { Trash.putBack(it) } }) { after() }
            }
        }
    }

    /** Clears parts left where a job was going when Crate last stopped, and what's been in the trash 30 days. */
    fun sweep(ctx: Context) {
        val p = CrateApp.prefs(ctx)
        val dirs = p.partsIn
        pool.execute {
            val cut = dirs.filter { d -> Moves.sweep(File(d.removeSuffix(DEEP)), deep = d.endsWith(DEEP)) > 0 }.map { it.removeSuffix(DEEP) }
            try { Trash.sweep() } catch (e: Exception) {}
            // A copy cut short (the phone turned off) is said once, so nobody counts on it being there.
            if (cut.isNotEmpty()) main.post {
                tell(if (cut.size == 1) "Copying into ${Folders.nameOf(File(cut[0]))} was cut short last time. The half-made part was cleared"
                    else "${cut.size} copies were cut short last time. The half-made parts were cleared")
            }
        }
        p.partsIn = emptyList()
    }

    /** At the end of a folder remembered in `prefs.partsIn`: files were going into folders inside it too. */
    private const val DEEP = "//deep"

    private var untold: String? = null

    /** Says [msg] on the pill (or as soon as there is one). */
    private fun tell(msg: String) { trouble?.invoke(msg) ?: run { untold = msg } }

    /** Why nothing was copied or moved, in a few words. */
    private fun nothingDone(r: Moves.Done, move: Boolean): String = when {
        r.skipped == 1 && r.intoItself == 1 -> "A folder can't go into itself"
        r.skipped == 1 && r.alreadyThere == 1 -> "Already there"
        r.skipped == 1 && r.gone == 1 -> "It's gone: moved or deleted meanwhile"
        else -> (if (move) "Nothing moved" else "Nothing copied") + (r.why()?.let { ": $it" } ?: "")
    }

    /** "3 files", "1 folder", "4 items" (files and folders together). */
    fun count(files: List<File>): String {
        val n = files.size
        val dirs = files.count { it.isDirectory }
        return when {
            dirs == 0 -> if (n == 1) "1 file" else "$n files"
            dirs == n -> if (n == 1) "1 folder" else "$n folders"
            else -> "$n items"
        }
    }

    private fun say(files: List<File>, move: Boolean, done: Boolean): String {
        val what = count(files)
        return if (done) "$what ${if (move) "moved" else "copied"}" else "${if (move) "Moving" else "Copying"} $what"
    }

    // ---- Which window says it ----

    /** The Crate window on screen now (a job can outlive the one that started it). */
    private var here: java.lang.ref.WeakReference<MainActivity>? = null
    /** Whether Crate is on screen. */
    var showing = false
        private set

    fun came(a: MainActivity) { here = java.lang.ref.WeakReference(a); showing = true; CopyService.clearDone(a) }
    fun went(a: MainActivity) {
        if (here?.get() !== a) return
        showing = false
        // Leaving with something still going: from here it runs with its line in the shade, so Android leaves it be.
        if (running > 0) CopyService.start(a)
    }
    fun seen(a: MainActivity): MainActivity = here?.get()?.takeIf { !it.isDestroyed } ?: a

    // ---- Putting files somewhere ----

    /**
     * Copies (or moves) [files] into [into], after a look at whether they fit and whether names are taken there
     * (then it asks what to do about those). The way in for everything that puts files somewhere. [begun] hears
     * once they're really on their way.
     */
    fun send(a: MainActivity, files: List<File>, into: File, move: Boolean, begun: () -> Unit = {}, after: () -> Unit) {
        if (files.isEmpty()) return
        class Look(val there: Boolean, val need: Long, val free: Long, val taken: List<File>)
        read({
            val root = Folders.rootOf(into)?.path
            // On the same storage a move takes no room at all.
            val need = Moves.bytesOf(if (move) files.filter { Folders.rootOf(it)?.path != root } else files)
            Look(into.isDirectory, need, into.usableSpace, if (into.isDirectory) Moves.clashes(files, into) else emptyList())
        }) { l ->
            val w = seen(a)
            if (!l.there) { refuse(w, "${Folders.nameOf(into)} isn't there any more"); after(); return@read }
            if (l.need > l.free) {
                refuse(w, "Not enough room: that's ${Sizes.words(l.need)}, and ${driveName(into)} has ${Sizes.words(l.free)} free")
                return@read
            }
            val p = CrateApp.prefs(a)
            p.places = (listOf(into.path) + p.places.filter { it != into.path }).take(6)
            // A long one shows in the shade too, once Android's been told it may (asked once).
            if (l.need > BIG && !p.askedNotify) { p.askedNotify = true; CopyService.ask(w) }
            if (l.taken.isEmpty()) { begun(); transfer(a, files, into, move, after = after) }
            else w.showSheet(ClashSheet(w, l.taken, files.size, into, move) { c -> begun(); transfer(a, files, into, move, c, after) })
        }
    }

    private const val BIG = 300_000_000L

    private fun refuse(a: MainActivity, why: String) { Buzz.buzz(a.window.decorView, Buzz.Kind.REJECT); a.undo.note(why, 5000L) }

    /** "the phone", or a drive by its name. */
    private fun driveName(f: File) = Folders.rootOf(f)?.let { r -> if (r.path == Folders.root.path) "the phone" else Folders.nameOf(r) } ?: "the phone"

    /** Why a copy into [into] couldn't finish, as far as it can be told. */
    private fun whyNot(e: Throwable?, into: File): String {
        val m = generateSequence(e) { it.cause }.mapNotNull { it.message }.joinToString(" ")
        return when {
            e is Moves.Stopped -> "Stopped"
            "ENOSPC" in m -> "Couldn't finish: ${driveName(into)} is full"
            "EFBIG" in m -> "Couldn't finish: ${driveName(into)} can't hold a file over 4 GB"
            !into.isDirectory -> "Couldn't finish: the drive was taken out"
            else -> "Couldn't finish: ${driveName(into)} may be full"
        }
    }

    /** Copies (or moves) [files] into [into]; [after] runs on the main thread once it's done or undone. */
    fun transfer(a: MainActivity, files: List<File>, into: File, move: Boolean, clash: Moves.Clash = Moves.Clash.KEEP, after: () -> Unit) {
        val n = files.size
        var failed: String? = null
        // What was there under the same names, now in the trash.
        val replaced = ArrayList<TrashCan.Entry>()
        val aside = { f: File -> Trash.put(listOf(f)).first()?.let { e -> replaced.add(e); { replaced.remove(e); Trash.putBack(e); Unit } } }
        withProgress(a, say(files, move, false), into, { Moves.bytesOf(files) }, { step ->
            try { Moves.run(files, into, move, clash, aside, step) }
            catch (e: Moves.Partly) { failed = whyNot(e.cause, into); e.done }
        }, deep = clash != Moves.Clash.KEEP) { r, wrong ->
            val w = seen(a)
            val made = r?.made ?: emptyList()
            // Anything pinned stays pinned where it went.
            if (move) for ((f, t) in made) Pins.moved(w, f, t)
            val back = { undo(a, made, move, replaced, after) }
            // To where they went, unless that's what's on screen.
            val there = made.firstOrNull()?.second?.path
            val on = w.top() as? FolderScreen
            val also = if (there == null || on?.isFolder(into) == true) null else "Show" to { w.showIn(into, there) }
            when {
                r == null -> w.undo.note(wrong ?: "Couldn't finish", 4000L)
                failed != null && made.isEmpty() -> w.undo.note(failed!!, 4000L)
                // What did finish can still be undone.
                failed != null -> w.undo.show("$failed (${made.size} of $n done)", forMs = 8000L, also = also, undo = back)
                made.isEmpty() -> w.undo.note(nothingDone(r, move), 3000L)
                else -> w.undo.show("${say(made.map { it.second }, move, true)} to ${Folders.nameOf(into)}" +
                    (if (replaced.isNotEmpty()) " · ${replaced.size} replaced" else "") + (r.why()?.let { " · $it" } ?: ""),
                    forMs = if (also != null || replaced.isNotEmpty()) 7000L else 5000L, also = also, undo = back)
            }
            Buzz.buzz(w.window.decorView, if (failed != null || r == null) Buzz.Kind.REJECT else Buzz.Kind.CONFIRM)
            if (r != null) done(w, failed ?: "${say(made.map { it.second }, move, true)} to ${Folders.nameOf(into)}")
            after()
        }
    }

    // ---- Anything long: its line on the pill, Stop, and the shade ----

    /** What's under way, first to last (the first one's running). Main thread, but for [Going.stop]. */
    private val going = ArrayList<Going>()
    private class Going(val words: String) { @Volatile var stop = false; val since = SystemClock.uptimeMillis() }

    /** For screenshots (debug builds only): each chunk takes this many ms longer, so there's something to see. */
    @Volatile var demoSlow = 0L

    /** Stops what's running now (the pill's Stop, or the shade's). */
    fun stop() { going.firstOrNull()?.stop = true }

    /** What the shade says once Crate is out of sight and it's done. */
    fun done(a: MainActivity, words: String) { if (!showing) CopyService.done(a, words) }

    /**
     * Something long with a line on the pill: [work] gets a step to call with each chunk's bytes (out of
     * [total], worked out in the background first), which says when it's been stopped; [done] hears the
     * result, or what went wrong. After a second it also has a line in the shade, so leaving Crate doesn't end it.
     */
    fun <T> withProgress(a: MainActivity, words: String, into: File?, total: () -> Long,
                         work: ((Long) -> Boolean) -> T, on: java.util.concurrent.Executor = pool, deep: Boolean = false, done: (T?, String?) -> Unit) {
        val app = a.applicationContext
        val prefs = CrateApp.prefs(app)
        val parts = into?.let { it.path + if (deep) DEEP else "" }
        if (parts != null) prefs.partsIn = (prefs.partsIn + parts).distinct()
        running++
        val g = Going(words)
        going.add(g)
        val stop = { g.stop = true; seen(a).undo.progress("Stopping", 0f) }
        seen(a).undo.progress(words, 0f, stop)
        main.postDelayed({ if (g in going && showing) CopyService.start(app) }, 1000L)
        on.execute {
            val all = try { total().coerceAtLeast(1L) } catch (e: Exception) { 1L }
            val from = SystemClock.uptimeMillis()
            val pace = Moves.Pace(all, from)
            var sent = 0L
            var shownAt = 0L
            var shadeAt = from
            var wrong: String? = null
            val r = try {
                work { b ->
                    sent += b
                    if (demoSlow > 0L) Thread.sleep(demoSlow)
                    val now = SystemClock.uptimeMillis()
                    if (now - shownAt > 90 && !g.stop) {
                        shownAt = now
                        val k = (sent.toFloat() / all).coerceIn(0f, 1f)
                        val far = "${(k * 100).toInt().coerceIn(0, 99)}%" + (pace.left(sent, now)?.let { " · $it" } ?: "")
                        // The shade hears once a second: Android drops notifications that change faster.
                        val shade = now - shadeAt > 1000L
                        if (shade) shadeAt = now
                        main.post {
                            if (g in going && !g.stop) seen(a).undo.progress("$words · $far", k, stop)
                            if (shade) CopyService.say(app, words, far, k)
                        }
                    }
                    !g.stop
                }
            } catch (e: Exception) { wrong = if (into != null) whyNot(e, into) else if (e is Moves.Stopped) "Stopped" else "Couldn't finish"; null }
            main.post {
                running--
                going.remove(g)
                if (running == 0) CopyService.stop(app)
                if (parts != null) prefs.partsIn = prefs.partsIn - parts
                done(r, wrong)
            }
        }
    }

    /** Copies what's new in [from] into [drive]'s backup folder; an older copy of a changed file goes to that drive's trash. */
    fun backup(a: MainActivity, drive: Folders.Drive, from: List<File>) {
        val into = File(drive.dir, Backup.DIR)
        var plan: Backup.Plan? = null
        withProgress(a, "Backing up", drive.dir, { Backup.plan(from, Folders.root, into).also { plan = it }.bytes }, { step ->
            Backup.run(plan ?: Backup.plan(from, Folders.root, into), { f -> Trash.put(listOf(f)).first()?.let { e -> { Trash.putBack(e); Unit } } }, step)
        }, deep = true) { r, wrong ->
            val w = seen(a)
            val n = r?.copied ?: 0
            val what = if (n == 1) "1 file" else "$n files"
            val why = r?.wrong?.let { whyNot(it, drive.dir) } ?: wrong
            if (why == null) CrateApp.prefs(a).backedUpNow(drive.dir.name)
            val words = when { why == null -> "$what backed up to ${drive.name}"; n > 0 -> "$why ($what backed up)"; else -> why }
            if (n > 0) w.undo.show(words, "Show", forMs = 6000L) { w.showIn(drive.dir, into.path) } else w.undo.note(words, 4000L)
            Buzz.buzz(w.window.decorView, if (why == null) Buzz.Kind.CONFIRM else Buzz.Kind.REJECT)
            done(w, words)
            (w.top() as? FolderScreen)?.reload()
        }
    }

    /** Zips [files] into one .zip beside them; Undo takes the zip away. */
    fun zip(a: MainActivity, files: List<File>, into: File, after: () -> Unit) {
        val dest = File(into, Zips.nameFor(files, into))
        withProgress(a, "Zipping " + (if (files.size == 1) files[0].name.take(24) else "${files.size} items"), into,
            { Moves.bytesOf(files) }, { step -> Zips.zip(files, dest, step) }) { r, wrong ->
            after()
            val w = seen(a)
            Buzz.buzz(w.window.decorView, if (r == null) Buzz.Kind.REJECT else Buzz.Kind.CONFIRM)
            if (r == null) { w.undo.note(wrong ?: "Couldn't zip it", 4000L); return@withProgress }
            done(w, "Made ${dest.name}")
            w.undo.show("Made ${dest.name} · ${Sizes.words(dest.length())}") { inBackground({ dest.delete() }) { after() } }
        }
    }

    /** Unzips [zip] into a new folder beside it (or in [to]: a zip another app opened in Crate goes to Download). */
    fun unzip(a: MainActivity, zip: File, to: File? = null, after: () -> Unit) {
        val into = to ?: zip.parentFile ?: return
        val dest = File(into, Moves.freeName(into, zip.name.substringBeforeLast('.')))
        withProgress(a, "Unzipping ${zip.name.take(24)}", into, { Zips.sizeInside(zip) }, { step -> Zips.unzip(zip, dest, step) }) { r, wrong ->
            after()
            val w = seen(a)
            Buzz.buzz(w.window.decorView, if (r == null) Buzz.Kind.REJECT else Buzz.Kind.CONFIRM)
            if (r == null) {
                w.undo.note(if (wrong == "Stopped") wrong else "Couldn't unzip it: ${driveName(into)} may be full, or the zip is damaged", 4000L)
                return@withProgress
            }
            val (n, refused) = r
            val what = if (n == 1) "1 file" else "$n files"
            done(w, "Unzipped $what")
            w.undo.show(if (refused > 0) "Unzipped $what into ${dest.name} · $refused left out" else "Unzipped $what into ${dest.name}") {
                inBackground({ dest.deleteRecursively() }) { after() }
            }
        }
    }

    /** Takes a copy away again, or moves things back where they were; what was [replaced] comes back from the trash. */
    private fun undo(a: MainActivity, made: List<Pair<File, File>>, move: Boolean, replaced: List<TrashCan.Entry>, after: () -> Unit) {
        val put = { for (e in replaced) Trash.putBack(e) }
        if (!move) {
            inBackground({ for ((_, to) in made.asReversed()) to.deleteRecursively(); put() }) { seen(a).undo.note("Copies taken away"); after() }
            return
        }
        withProgress(a, "Moving ${count(made.map { it.second })} back", made.firstOrNull()?.first?.parentFile, { Moves.bytesOf(made.map { it.second }) }, { step ->
            for ((from, to) in made.asReversed()) {
                // A folder it came out of may have gone once it was empty.
                from.parentFile?.mkdirs()
                // Something new took its old name meanwhile: it goes back beside it, with a number, never over it.
                if (!from.exists() && to.renameTo(from)) continue
                try { Moves.run(listOf(to), from.parentFile!!, move = true, step = step) }
                catch (e: Moves.Partly) { throw e.cause ?: e }
            }
            put()
        }) { r, wrong ->
            for ((from, to) in made) if (from.exists() && !to.exists()) Pins.moved(a, to, from)
            seen(a).undo.note(if (r == null) "Not all moved back: ${wrong?.lowercase()}" else "Moved back", if (r == null) 4000L else 2200L)
            after()
        }
    }
}
