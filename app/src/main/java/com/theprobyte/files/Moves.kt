package com.theprobyte.files

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/**
 * Copying and moving files and folders so that nothing is ever left half done: a copy is written under a
 * hidden name beside where it's going (".crate-part-…"), and only renamed into place once every byte is
 * there. If it's stopped or fails, the part is taken away and the place looks as it did. A move on the
 * same storage is one rename; otherwise it's a whole copy first, and the original goes only after.
 * Plain files only (no Android), so it's tested on the computer.
 */
object Moves {
    const val PART = ".crate-part-"

    class Stopped : IOException("Stopped")

    /**
     * What to do with something whose name is taken where it's going: both kept (it gets a number), the one there
     * replaced, or left out. (Folders meeting folders are put together for the last two.)
     */
    enum class Clash { KEEP, REPLACE, SKIP }

    /** What a job did, so it can be undone: each thing made (or moved) and where it came from. */
    class Done(val made: List<Pair<File, File>>, val gone: Int = 0, val intoItself: Int = 0, val alreadyThere: Int = 0, val left: Int = 0) {
        val skipped get() = gone + intoItself + alreadyThere + left

        /** Why some were left out, in a few words ("1 can't go into itself"), or null. */
        fun why(): String? = listOfNotNull(
            intoItself.takeIf { it > 0 }?.let { "$it can't go into itself" },
            alreadyThere.takeIf { it > 0 }?.let { "$it already there" },
            gone.takeIf { it > 0 }?.let { if (it == 1) "1 was gone" else "$it were gone" },
            left.takeIf { it > 0 }?.let { "$it skipped" },
        ).joinToString(" · ").ifEmpty { null }
    }

    /** A name not taken in [dir]: the name itself, then "Lease (2).pdf", "Lease (3).pdf"… */
    fun freeName(dir: File, name: String): String {
        if (!File(dir, name).exists()) return name
        val dot = name.lastIndexOf('.')
        // A folder or a file with no ending gets its number at the end; ".tar.gz" keeps both endings.
        val cut = when {
            dot <= 0 -> name.length
            name.lowercase().endsWith(".tar.gz") && name.length > 7 -> name.length - 7
            else -> dot
        }
        val base = name.substring(0, cut).replace(Regex(" \\((\\d+)\\)$"), "")
        val ext = name.substring(cut)
        var n = 2
        while (true) {
            val t = "$base ($n)$ext"
            if (!File(dir, t).exists()) return t
            n++
        }
    }

    /** Whether [inner] is [outer] or somewhere inside it (a folder can't go into itself). */
    fun within(inner: File, outer: File): Boolean {
        val a = inner.canonicalPath
        val b = outer.canonicalPath
        return a == b || a.startsWith("$b/")
    }

    /** How many bytes are in [files], folders and all. */
    fun bytesOf(files: List<File>): Long = files.sumOf { f -> if (f.isDirectory) f.walkTopDown().filter { it.isFile }.sumOf { it.length() } else f.length() }

    /**
     * Which of [sources] would meet something of the same name in [into] that isn't themselves (nor holds
     * them: a folder can't be replaced by something inside it).
     */
    fun clashes(sources: List<File>, into: File): List<File> {
        return sources.filter { src ->
            val dest = File(into, src.name)
            dest.exists() && !within(src, dest) && !(src.isDirectory && within(into, src))
        }
    }

    /**
     * Copies (or, with [move], moves) each of [sources] into [into]. A name already taken there goes as
     * [clash] says: a number added, the one there set aside first ([aside]: into the trash; it gives back how
     * to undo that, or null if it couldn't, and then both are kept), or left out; with those last two, a folder
     * meeting a folder is put together with it, name by name. [step] hears every
     * chunk's bytes and returns false to stop: then whatever was part way is taken away, and what was
     * finished so far stays (and is in what's thrown, for undoing).
     */
    fun run(sources: List<File>, into: File, move: Boolean, clash: Clash = Clash.KEEP, aside: (File) -> (() -> Unit)? = { null },
            step: (Long) -> Boolean): Done {
        val made = ArrayList<Pair<File, File>>()
        var gone = 0
        var intoItself = 0
        var already = 0
        var left = 0
        fun done() = Done(made.toList(), gone, intoItself, already, left)
        fun go(sources: List<File>, into: File) {
            for (src in sources) {
                if (!src.exists()) { gone++; continue }
                if (src.isDirectory && within(into, src)) { intoItself++; continue }
                // Moving something into the folder it's already in changes nothing.
                if (move && src.parentFile?.canonicalPath == into.canonicalPath) { already++; continue }
                val taken = File(into, src.name)
                // (Two picked from different folders can share a name: what this job just put there is never replaced or skipped for.)
                val meets = taken.exists() && !within(src, taken) && made.none { it.second.path.equals(taken.path, ignoreCase = true) }
                if (meets && clash != Clash.KEEP && src.isDirectory && taken.isDirectory) {
                    // A folder meeting a folder: what's in one goes into the other, and the names in it are looked at
                    // the same way. Nothing already there goes, unless a file of the same name replaces it.
                    go(src.listFiles()?.filter { !it.name.startsWith(PART) } ?: emptyList(), taken)
                    // Only an empty folder can go.
                    if (move) src.delete()
                    continue
                }
                if (meets && clash == Clash.SKIP) { left++; continue }
                var dest = File(into, freeName(into, src.name))
                if (meets && clash == Clash.REPLACE) {
                    // The one there goes to the trash just before this takes its place; a move that turns out to need
                    // a whole copy (another drive) puts it back until the copy is whole.
                    val back = aside(taken)
                    if (back != null) {
                        if (move && src.renameTo(taken)) {
                            made.add(src to taken)
                            if (!step(bytesOf(listOf(taken)))) throw Partly(done(), Stopped())
                            continue
                        }
                        back()
                        dest = taken
                    }
                }
                if ((dest != taken || !meets) && move && src.renameTo(dest)) {
                    made.add(src to dest)
                    if (!step(bytesOf(listOf(dest)))) throw Partly(done(), Stopped())
                    continue
                }
                var back: (() -> Unit)? = null
                try {
                    dest = copyWhole(src, dest, { if (dest == taken && meets) back = aside(taken); back != null }, step)
                } catch (e: IOException) {
                    // (Stopped is one of these too.)
                    back?.invoke()
                    throw Partly(done(), e)
                }
                if (move) {
                    // The copy is whole: only now does the original go, and only what was copied (a photo the
                    // camera saved into the folder meanwhile stays where it is).
                    removeCopied(src, dest)
                }
                made.add(src to dest)
            }
        }
        go(sources, into)
        return done()
    }

    /**
     * Takes away from [src] only what [copy] holds a whole copy of: a file still the same size, a folder
     * once it's empty. Anything that arrived or changed in [src] meanwhile stays. True if [src] is all gone.
     */
    fun removeCopied(src: File, copy: File): Boolean {
        if (!src.isDirectory) return if (copy.isFile && copy.length() == src.length()) src.delete() else false
        val kids = copy.listFiles() ?: return false
        for (k in kids) {
            val s = File(src, k.name)
            if (s.exists()) removeCopied(s, k)
        }
        // Only an empty folder can go.
        return src.delete()
    }

    /** Stopped or failed part way: [done] is what was finished before. */
    class Partly(val done: Done, cause: IOException) : IOException(cause.message, cause)

    /**
     * [src] (a file or a whole folder) to [dest], under a hidden name until it's all there; where it ended up.
     * If something is there by then, [clear] may set it aside (true if it did); if not, this gets a free name.
     */
    fun copyWhole(src: File, dest: File, clear: () -> Boolean = { false }, step: (Long) -> Boolean): File {
        val dir = dest.parentFile ?: throw IOException("Nowhere to put it")
        val part = File(dir, PART + System.nanoTime().toString(36) + "-" + dest.name.take(80))
        try {
            if (src.isDirectory) copyTree(src, part, step) else copyFile(src, part, step)
            val at = if (dest.exists() && !clear()) File(dir, freeName(dir, dest.name)) else dest
            if (at.exists() || !part.renameTo(at)) throw IOException("Couldn't put it in place")
            return at
        } catch (e: IOException) {
            part.deleteRecursively()
            throw e
        }
    }

    /** What [input] holds, as [name] in [dir] (a free name if it's taken), under a hidden name until it's all there; [input] is closed. */
    fun takeIn(input: java.io.InputStream, dir: File, name: String, step: (Long) -> Boolean): File {
        val part = File(dir, PART + System.nanoTime().toString(36) + "-" + name.take(80))
        try {
            input.use { i ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = i.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (!step(n.toLong())) throw Stopped()
                    }
                    out.fd.sync()
                }
            }
            val at = File(dir, freeName(dir, name))
            if (!part.renameTo(at)) throw IOException("Couldn't put it in place")
            return at
        } catch (e: Exception) { part.delete(); throw e }
    }

    private fun copyTree(src: File, to: File, step: (Long) -> Boolean) {
        if (!to.mkdirs() && !to.isDirectory) throw IOException("Couldn't make a folder")
        val kids = src.listFiles() ?: throw IOException("Couldn't read a folder")
        for (k in kids) {
            val t = File(to, k.name)
            if (k.isDirectory) copyTree(k, t, step) else copyFile(k, t, step)
        }
        to.setLastModified(src.lastModified())
    }

    private fun copyFile(src: File, to: File, step: (Long) -> Boolean) {
        val buf = ByteArray(256 * 1024)
        FileInputStream(src).use { input ->
            FileOutputStream(to).use { out ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (!step(n.toLong())) throw Stopped()
                }
                // On the disk for real before it's renamed into place.
                out.fd.sync()
            }
        }
        to.setLastModified(src.lastModified())
    }

    /** Clears parts a cut-short copy left in [dir] (and, with [deep], in the folders in it); how many there were. */
    fun sweep(dir: File, deep: Boolean = false): Int {
        var n = 0
        if (deep) dir.listFiles()?.forEach { if (it.isDirectory && !it.name.startsWith(PART) && it.name != "Android") n += sweep(it, true) }
        dir.listFiles()?.forEach { if (it.name.startsWith(PART)) { it.deleteRecursively(); n++ } }
        return n
    }

    // ---- Renaming many at once ----

    /**
     * New names for [files], in order, from one [name] as typed: "Beach" gives "Beach 0.jpg", "Beach 1.png"…
     * (each keeps its own ending; folders have none). A name ending in a number counts on from it, its
     * width kept: "Beach 1" gives 1, 2, 3; "IMG_007" gives 007, 008.
     */
    fun numbered(name: String, files: List<File>): List<String> {
        val digits = name.takeLastWhile { it.isDigit() }.take(9)
        val stem = name.dropLast(digits.length)
        val first = digits.toLongOrNull() ?: 0L
        val joint = if (digits.isNotEmpty() || stem.isEmpty() || stem.last() in " _-.") "" else " "
        return files.mapIndexed { i, f ->
            val n = (first + i).toString().padStart(digits.length, '0')
            val dot = f.name.lastIndexOf('.')
            val ext = if (!f.isDirectory && dot > 0) f.name.substring(dot) else ""
            stem + joint + n + ext
        }
    }

    /**
     * Gives each of [files] the name beside it in [names], in its own folder; never over something else.
     * Returns what to say if it couldn't (nothing is changed then), or null when every one is renamed.
     * Done in two steps (each to a hidden name, then to its new one), so two picked files can swap names.
     */
    fun renameAll(files: List<File>, names: List<String>): String? {
        val mine = files.map { it.path.lowercase() }.toHashSet()
        val to = files.zip(names) { f, n -> File(f.parentFile, n) }
        if (to.map { it.path.lowercase() }.toSet().size != to.size) return "Two would get the same name"
        to.firstOrNull { it.exists() && it.path.lowercase() !in mine }?.let { return "${it.name} is already there" }
        val tag = System.nanoTime().toString(36)
        // Not a part: these are whole files, and the sweep at start must never take them.
        val mid = files.mapIndexed { i, f -> File(f.parentFile, ".crate-renaming-$tag-$i") }
        var k = 0
        while (k < files.size && files[k].renameTo(mid[k])) k++
        if (k < files.size) {
            // One wouldn't go: the ones already moved go back, so nothing is half done.
            for (j in 0 until k) mid[j].renameTo(files[j])
            return "Android didn't let Crate rename ${files[k].name}"
        }
        for (j in files.indices) if (!mid[j].renameTo(to[j])) mid[j].renameTo(files[j])
        return null
    }

    // ---- How long it'll take ----

    /** How fast a copy is going, for "2 min left": steadied over the last few seconds, and quiet until it's sure. */
    class Pace(private val total: Long, private val from: Long) {
        private var speed = 0.0
        private var lastAt = from
        private var lastSent = 0L

        /** [sent] of the bytes by [now] (ms): the time left in words, or null while it's early or nearly done. */
        fun left(sent: Long, now: Long): String? {
            val dt = now - lastAt
            if (dt >= 500L) {
                val v = (sent - lastSent) * 1000.0 / dt
                speed = if (speed == 0.0) v else speed * 0.8 + v * 0.2
                lastAt = now
                lastSent = sent
            }
            if (now - from < 3000L || speed < 1.0) return null
            return words(((total - sent) / speed).toLong())
        }

        companion object {
            /** "2 min left", "40 s left"; nothing under 5 s. */
            fun words(s: Long): String? = when {
                s < 5 -> null
                s < 55 -> "${(s + 9) / 10 * 10} s left"
                s < 3570 -> "${((s + 30) / 60).coerceAtLeast(1)} min left"
                else -> { val h = (s + 1800) / 3600; "$h h left" }
            }
        }
    }
}
