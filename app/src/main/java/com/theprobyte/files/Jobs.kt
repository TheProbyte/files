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
        val what = if (files.size == 1) files[0].name.let { if (it.length > 18) "1 file" else it } else "${files.size}"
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
        pool.execute {
            val r = work()
            main.post { then(r) }
        }
    }

    /** Throws [files] away (into Crate's trash), with Undo to put them back. */
    fun trash(a: MainActivity, files: List<File>, after: () -> Unit) {
        inBackground({ Trash.can.put(files).filterNotNull() }) { gone ->
            after()
            if (gone.isEmpty()) { a.note("Couldn't move that to the trash"); return@inBackground }
            Buzz.buzz(a.window.decorView, Buzz.Kind.CONFIRM)
            val what = if (gone.size == 1) gone[0].name.let { if (it.length > 24) "1 item" else it } else "${gone.size} items"
            a.undo.show("$what moved to the trash") {
                inBackground({ gone.mapNotNull { Trash.can.putBack(it) } }) { after() }
            }
        }
    }

    /** Clears parts left where a job was going when Crate last stopped, and what's been in the trash 30 days. */
    fun sweep(ctx: Context) {
        val p = CrateApp.prefs(ctx)
        val dirs = p.partsIn
        pool.execute {
            for (d in dirs) Moves.sweep(File(d))
            try { Trash.can.sweep() } catch (e: Exception) {}
        }
        p.partsIn = emptyList()
    }

    private fun say(n: Int, move: Boolean, done: Boolean): String {
        val what = if (n == 1) "1 file" else "$n files"
        return if (done) "$what ${if (move) "moved" else "copied"}" else "${if (move) "Moving" else "Copying"} $what"
    }

    /** Copies (or moves) [files] into [into]; [after] runs on the main thread once it's done or undone. */
    fun transfer(a: MainActivity, files: List<File>, into: File, move: Boolean, after: () -> Unit) {
        val app = a.applicationContext
        val prefs = CrateApp.prefs(app)
        prefs.partsIn = (prefs.partsIn + into.path).distinct()
        running++
        val n = files.size
        a.undo.progress(say(n, move, false), 0f)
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
                        main.post { a.undo.progress("${say(n, move, false)} · ${(k * 100).toInt().coerceIn(0, 99)}%", k) }
                    }
                    true
                }
            } catch (e: Moves.Partly) {
                failed = if (e.cause is Moves.Stopped) "Stopped" else "Couldn't finish: the phone may be full"
                e.done
            }
            main.post {
                running--
                prefs.partsIn = prefs.partsIn - into.path
                val made = result.made
                when {
                    failed != null -> a.undo.note(if (made.isEmpty()) failed!! else "$failed (${made.size} of $n done)", 4000L)
                    made.isEmpty() -> a.undo.note(if (move) "Already there" else "Nothing to copy", 2500L)
                    else -> {
                        val where = Folders.nameOf(into)
                        a.undo.show("${say(made.size, move, true)} to $where") { undo(a, made, move, after) }
                    }
                }
                Buzz.buzz(a.window.decorView, if (failed != null) Buzz.Kind.REJECT else Buzz.Kind.CONFIRM)
                after()
            }
        }
    }

    /** Takes a copy away again, or moves things back where they were. */
    private fun undo(a: MainActivity, made: List<Pair<File, File>>, move: Boolean, after: () -> Unit) {
        pool.execute {
            for ((from, to) in made.asReversed()) {
                if (move) {
                    if (!to.renameTo(from)) try { Moves.run(listOf(to), from.parentFile!!, move = true) { true } } catch (e: Exception) {}
                } else to.deleteRecursively()
            }
            main.post { a.undo.note(if (move) "Moved back" else "Copies taken away"); after() }
        }
    }
}
