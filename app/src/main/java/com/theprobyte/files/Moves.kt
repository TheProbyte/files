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

    /** What a job did, so it can be undone: each thing made (or moved) and where it came from. */
    class Done(val made: List<Pair<File, File>>, val gone: Int = 0, val intoItself: Int = 0, val alreadyThere: Int = 0) {
        val skipped get() = gone + intoItself + alreadyThere

        /** Why some were left out, in a few words ("1 can't go into itself"), or null. */
        fun why(): String? = listOfNotNull(
            intoItself.takeIf { it > 0 }?.let { "$it can't go into itself" },
            alreadyThere.takeIf { it > 0 }?.let { "$it already there" },
            gone.takeIf { it > 0 }?.let { if (it == 1) "1 was gone" else "$it were gone" },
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
     * Copies (or, with [move], moves) each of [sources] into [into], under a free name. [step] hears every
     * chunk's bytes and returns false to stop: then whatever was part way is taken away, and what was
     * finished so far stays (and is in what's thrown, for undoing).
     */
    fun run(sources: List<File>, into: File, move: Boolean, step: (Long) -> Boolean): Done {
        val made = ArrayList<Pair<File, File>>()
        var gone = 0
        var intoItself = 0
        var already = 0
        fun done() = Done(made, gone, intoItself, already)
        for (src in sources) {
            if (!src.exists()) { gone++; continue }
            if (src.isDirectory && within(into, src)) { intoItself++; continue }
            // Moving something into the folder it's already in changes nothing.
            if (move && src.parentFile?.canonicalPath == into.canonicalPath) { already++; continue }
            val dest = File(into, freeName(into, src.name))
            if (move && src.renameTo(dest)) {
                made.add(src to dest)
                step(bytesOf(listOf(dest)))
                continue
            }
            try {
                copyWhole(src, dest, step)
            } catch (e: Stopped) {
                throw Partly(done(), e)
            } catch (e: IOException) {
                throw Partly(done(), e)
            }
            if (move) {
                // The copy is whole: only now does the original go, and only what was copied (a photo the
                // camera saved into the folder meanwhile stays where it is).
                removeCopied(src, dest)
            }
            made.add(src to dest)
        }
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

    /** [src] (a file or a whole folder) to [dest], under a hidden name until it's all there. */
    fun copyWhole(src: File, dest: File, step: (Long) -> Boolean) {
        val dir = dest.parentFile ?: throw IOException("Nowhere to put it")
        val part = File(dir, PART + System.nanoTime().toString(36) + "-" + dest.name.take(80))
        try {
            if (src.isDirectory) copyTree(src, part, step) else copyFile(src, part, step)
            if (dest.exists() || !part.renameTo(dest)) throw IOException("Couldn't put it in place")
        } catch (e: IOException) {
            part.deleteRecursively()
            throw e
        }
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

    /** Parts left by a copy that was stopped when the phone turned off: taken away. */
    /** Clears half-made parts in [dir]; how many there were. */
    fun sweep(dir: File): Int {
        var n = 0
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
}
