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

    /** "Copy 3 here", "Move Lease.pdf here". */
    fun words(): String {
        val what = if (files.size == 1) files[0].name.let { if (it.length > 18) Jobs.count(files) else it } else "${files.size}"
        return "${if (move) "Move" else "Copy"} $what here"
    }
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
            val cut = dirs.filter { d -> Moves.sweep(File(d)) > 0 }
            try { Trash.sweep() } catch (e: Exception) {}
            // A copy cut short (the phone turned off) is said once, so nobody counts on it being there.
            if (cut.isNotEmpty()) main.post {
                tell(if (cut.size == 1) "Copying into ${Folders.nameOf(File(cut[0]))} was cut short last time. The half-made part was cleared"
                    else "${cut.size} copies were cut short last time. The half-made parts were cleared")
            }
        }
        p.partsIn = emptyList()
    }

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

    /** Copies (or moves) [files] into [into]; [after] runs on the main thread once it's done or undone. */
    fun transfer(a: MainActivity, files: List<File>, into: File, move: Boolean, after: () -> Unit) {
        val app = a.applicationContext
        val prefs = CrateApp.prefs(app)
        prefs.partsIn = (prefs.partsIn + into.path).distinct()
        running++
        val n = files.size
        val doing = say(files, move, false)
        a.undo.progress(doing, 0f)
        pool.execute {
            val total = Moves.bytesOf(files).coerceAtLeast(1L)
            var sent = 0L
            var shownAt = 0L
            val result: Moves.Done
            var failed: String? = null
            result = try {
                Moves.run(files, into, move) { b ->
                    sent += b
                    val now = SystemClock.uptimeMillis()
                    if (now - shownAt > 90) {
                        shownAt = now
                        val k = sent.toFloat() / total
                        main.post { a.undo.progress("$doing · ${(k * 100).toInt().coerceIn(0, 99)}%", k) }
                    }
                    true
                }
            } catch (e: Moves.Partly) {
                val where = Folders.rootOf(into)?.let { r -> if (r.path == Folders.root.path) "the phone" else Folders.nameOf(r) } ?: "the phone"
                failed = if (e.cause is Moves.Stopped) "Stopped" else "Couldn't finish: $where may be full"
                e.done
            }
            val did = say(result.made.map { it.second }, move, true)
            main.post {
                running--
                prefs.partsIn = prefs.partsIn - into.path
                val made = result.made
                when {
                    failed != null && made.isEmpty() -> a.undo.note(failed!!, 4000L)
                    // What did finish can still be undone.
                    failed != null -> a.undo.show("$failed (${made.size} of $n done)", forMs = 8000L) { undo(a, made, move, after) }
                    made.isEmpty() -> a.undo.note(nothingDone(result, move), 3000L)
                    else -> {
                        val where = Folders.nameOf(into)
                        a.undo.show("$did to $where" + (result.why()?.let { " · $it" } ?: "")) { undo(a, made, move, after) }
                    }
                }
                Buzz.buzz(a.window.decorView, if (failed != null) Buzz.Kind.REJECT else Buzz.Kind.CONFIRM)
                after()
            }
        }
    }

    /**
     * Something long with a line on the pill: [work] gets a step to call with each chunk's bytes (out of
     * [total], worked out in the background first); [done] hears the result, or what went wrong.
     */
    private fun <T> withProgress(a: MainActivity, words: String, into: File, total: () -> Long,
                                 work: ((Long) -> Boolean) -> T, done: (T?, String?) -> Unit) {
        val prefs = CrateApp.prefs(a)
        prefs.partsIn = (prefs.partsIn + into.path).distinct()
        running++
        a.undo.progress(words, 0f)
        pool.execute {
            val all = try { total().coerceAtLeast(1L) } catch (e: Exception) { 1L }
            var sent = 0L
            var shownAt = 0L
            var wrong: String? = null
            val r = try {
                work { b ->
                    sent += b
                    val now = SystemClock.uptimeMillis()
                    if (now - shownAt > 90) {
                        shownAt = now
                        val k = sent.toFloat() / all
                        main.post { a.undo.progress("$words · ${(k * 100).toInt().coerceIn(0, 99)}%", k) }
                    }
                    true
                }
            } catch (e: Moves.Stopped) { wrong = "Stopped"; null
            } catch (e: Exception) { wrong = "Couldn't finish: the phone may be full, or the file is damaged"; null }
            main.post {
                running--
                prefs.partsIn = prefs.partsIn - into.path
                Buzz.buzz(a.window.decorView, if (wrong != null) Buzz.Kind.REJECT else Buzz.Kind.CONFIRM)
                done(r, wrong)
            }
        }
    }

    /** Zips [files] into one .zip beside them; Undo takes the zip away. */
    fun zip(a: MainActivity, files: List<File>, into: File, after: () -> Unit) {
        val dest = File(into, Zips.nameFor(files, into))
        withProgress(a, "Zipping " + (if (files.size == 1) files[0].name.take(24) else "${files.size} items"), into,
            { Moves.bytesOf(files) }, { step -> Zips.zip(files, dest, step) }) { r, wrong ->
            after()
            if (r == null) { a.undo.note(wrong ?: "Couldn't zip it", 4000L); return@withProgress }
            a.undo.show("Made ${dest.name} · ${Sizes.words(dest.length())}") { inBackground({ dest.delete() }) { after() } }
        }
    }

    /** Unzips [zip] into a new folder beside it, named after it; Undo takes the folder away. */
    /** Unzips [zip] into a new folder beside it (or in [to]: a zip another app opened in Crate goes to Download). */
    fun unzip(a: MainActivity, zip: File, to: File? = null, after: () -> Unit) {
        val into = to ?: zip.parentFile ?: return
        val dest = File(into, Moves.freeName(into, zip.name.substringBeforeLast('.')))
        withProgress(a, "Unzipping ${zip.name.take(24)}", into, { Zips.sizeInside(zip) }, { step -> Zips.unzip(zip, dest, step) }) { r, wrong ->
            after()
            if (r == null) { a.undo.note(wrong ?: "Couldn't unzip it", 4000L); return@withProgress }
            val (n, refused) = r
            val what = if (n == 1) "1 file" else "$n files"
            a.undo.show(if (refused > 0) "Unzipped $what into ${dest.name} · $refused left out" else "Unzipped $what into ${dest.name}") {
                inBackground({ dest.deleteRecursively() }) { after() }
            }
        }
    }

    /** Takes a copy away again, or moves things back where they were. */
    private fun undo(a: MainActivity, made: List<Pair<File, File>>, move: Boolean, after: () -> Unit) {
        pool.execute {
            for ((from, to) in made.asReversed()) {
                if (move) {
                    // Something new took its old name meanwhile: it goes back beside it, with a number, never over it.
                    if (from.exists() || !to.renameTo(from)) try { Moves.run(listOf(to), from.parentFile!!, move = true) { true } } catch (e: Exception) {}
                } else to.deleteRecursively()
            }
            main.post { a.undo.note(if (move) "Moved back" else "Copies taken away"); after() }
        }
    }
}
