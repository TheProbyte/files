package com.theprobyte.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.View
import java.io.File
import java.io.IOException

/**
 * "Save to Crate" in another app's share menu: over that app, Where to? rises at once, and what was shared goes
 * straight into the folder picked (nothing is kept in between). Then it says so, with Undo and Show, and gives
 * you back to where you were. Words shared on their own are kept as a text file.
 */
class SaveActivity : MainActivity() {
    private val main = Handler(Looper.getMainLooper())
    private var saving = false
    private var chosen = false

    override fun start() {
        val b = Blank(this)
        // A tap on the empty page leaves, once there's nothing left to wait for.
        b.setOnClickListener { if (!saving) finish() }
        replaceAll(b)
        DebugHooks.handle(this, intent)
        ask(intent)
    }

    // No welcome, no updates: just what was shared.
    override fun resumed() { top()?.onShown() }

    override fun pop() {
        // The other app's leave to read lasts only while this page is open: it stays until it's all here (Stop is on the pill).
        if (depth <= 1) { if (saving) Buzz.buzz(window.decorView, Buzz.Kind.REJECT) else finish() } else super.pop()
    }

    @Suppress("DEPRECATION")
    private fun ask(i: Intent?) {
        val uris = when (i?.action) {
            Intent.ACTION_SEND -> listOfNotNull(i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE -> i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }.filter { it.scheme == "content" }
        val words = i?.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.takeIf { uris.isEmpty() && it.isNotBlank() }
        val title = i?.getStringExtra(Intent.EXTRA_SUBJECT)
        val type = i?.type
        when {
            !Access.granted() -> { leave("Open Crate and allow All files access first"); return }
            uris.isEmpty() && words == null -> { leave("Nothing in there Crate can save"); return }
        }
        val app = applicationContext
        Jobs.read({ if (words != null) listOf(Saved.words(words, title)) else uris.map { Saved.of(app, it, type) } }) { all ->
            if (isFinishing || isDestroyed) return@read
            val one = all.singleOrNull()
            val s = PlaceSheet(this, if (one != null) "Save ${one.name.let { if (it.length > 22) "1 file" else it }}" else "Save ${all.size} files", "Save here",
                emptyList(), move = false, gone = { main.postDelayed({ if (!chosen) finish() }, 320) }) { into -> chosen = true; put(all, into) }
            sheet = s
            showSheet(s)
        }
    }

    private var sheet: PlaceSheet? = null
    /** For screenshots (debug builds only): saved into [f]. */
    fun demoSave(f: File) { sheet?.demoChoose(f) }

    private fun leave(why: String) { undo.note(why, 2600L); main.postDelayed({ finish() }, 2400) }

    private fun put(all: List<Saved>, into: File) {
        saving = true
        val app = applicationContext
        val p = CrateApp.prefs(this)
        p.places = (listOf(into.path) + p.places.filter { it != into.path }).take(6)
        val what = { n: Int -> if (n == 1) "1 file" else "$n files" }
        val made = ArrayList<File>()
        var missed = 0
        Jobs.withProgress(this, "Saving ${what(all.size)}", into, { all.sumOf { it.size } }, { step ->
            for (s in all) {
                try { made.add(Moves.takeIn(s.open(app), into, s.name, step)) }
                catch (e: Moves.Stopped) { throw e }
                // One the other app wouldn't hand over: the rest still come (but a full phone stops it all).
                catch (e: Exception) { if (into.usableSpace < 4_000_000L) throw e; missed++ }
            }
            true
        }) { r, wrong ->
            saving = false
            val undoIt = {
                Jobs.inBackground({ made.forEach { it.delete() } }) { undo.note("Taken away again"); main.postDelayed({ if (depth <= 1) finish() }, 1800) }
                Unit
            }
            Buzz.buzz(window.decorView, if (r == null || made.isEmpty()) Buzz.Kind.REJECT else Buzz.Kind.CONFIRM)
            if (made.isEmpty()) { leave(wrong ?: "The other app didn't hand it over"); return@withProgress }
            var stay = false
            val words = "${what(made.size)} saved to ${Folders.nameOf(into)}"
            Jobs.done(this, words)
            undo.show(words + when { r == null -> " · ${(wrong ?: "Stopped").lowercase()}"; missed > 0 -> " · $missed couldn't be read"; else -> "" }, forMs = 5000L,
                also = "Show" to { stay = true; showIn(into, made[0].path) }) { stay = true; undoIt() }
            main.postDelayed({ if (!stay && depth <= 1) finish() }, 5200)
        }
    }
}

/** One thing another app shared: what to call it, how big it says it is, and how to read it. */
class Saved(val name: String, val size: Long, private val from: Uri?, private val words: ByteArray?) {
    fun open(ctx: Context): java.io.InputStream =
        words?.inputStream() ?: ctx.contentResolver.openInputStream(from!!) ?: throw IOException("Nothing to read")

    companion object {
        fun of(ctx: Context, u: Uri, type: String?): Saved {
            var size = 0L
            try {
                ctx.contentResolver.query(u, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) size = c.getLong(0) }
            } catch (e: Exception) {}
            return Saved(Opened.nameOf(ctx, u, type), size.coerceAtLeast(0L), u, null)
        }

        /** Words on their own: a text file called what they're about, or their first few words. */
        fun words(w: String, title: String?): Saved {
            val b = (w.trimEnd() + "\n").toByteArray()
            return Saved(nameFor(w, title), b.size.toLong(), null, b)
        }

        /** Tested in OpenedTest. */
        fun nameFor(w: String, title: String?): String {
            val first = title?.takeIf { it.isNotBlank() } ?: w.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
            // A link's own marks aren't words: "example.com lemon tart".
            val plain = first.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.").replace('/', ' ').trim()
            val cut = if (plain.length <= 48) plain else plain.take(48).substringBeforeLast(' ', plain.take(48))
            return Opened.safeName(cut.trim('.', ' ').ifEmpty { "Words" }) + ".txt"
        }
    }
}
