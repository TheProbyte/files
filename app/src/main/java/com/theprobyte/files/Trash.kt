package com.theprobyte.files

import java.io.File

/**
 * Crate's own trash, a hidden folder on the same storage ("…/.crate-trash"), so throwing something away
 * is one rename, and so is putting it back. Each thing goes into a box of its own, with a note of where it
 * was. After 30 days it's gone for good. Plain files only (no Android), so it's tested on the computer.
 */
class TrashCan(val root: File) {
    /** Something in the trash: the [file] itself (in its [box]), where it was, and when it was thrown away. */
    class Entry(val box: File, val file: File, val from: String, val at: Long) {
        val name: String get() = file.name
        fun daysLeft(now: Long = System.currentTimeMillis()): Int =
            (KEEP_DAYS - ((now - at) / DAY).toInt()).coerceAtLeast(0)
    }

    companion object {
        const val KEEP_DAYS = 30
        const val DAY = 86_400_000L
        private const val NOTE = ".from"
    }

    /** Throws [files] away; what's in the trash for each, in order (null where it couldn't be). */
    fun put(files: List<File>, now: Long = System.currentTimeMillis()): List<Entry?> {
        root.mkdirs()
        // Nothing in the trash shows in Android's photo and music apps.
        try { File(root, ".nomedia").let { if (!it.exists()) it.createNewFile() } } catch (e: Exception) {}
        return files.map { f ->
            // A file called just like the note would take its place in the box (and be lost): it stays where it is.
            if (!f.exists() || f.name == NOTE || Moves.within(f, root) || Moves.within(root, f)) return@map null
            val box = File(root, "$now-${System.nanoTime().toString(36)}")
            if (!box.mkdirs()) return@map null
            // A full phone can't take the note: the file then stays where it was, untouched.
            try { File(box, NOTE).writeText(f.path) } catch (e: Exception) { box.deleteRecursively(); return@map null }
            val inside = File(box, f.name)
            if (f.renameTo(inside)) Entry(box, inside, f.path, now)
            else { box.deleteRecursively(); null }
        }
    }

    /** Everything in the trash, newest first. */
    fun list(): List<Entry> {
        val boxes = root.listFiles { b -> b.isDirectory } ?: return emptyList()
        return boxes.mapNotNull { read(it) }.sortedByDescending { it.at }
    }

    private fun read(box: File): Entry? {
        val from = File(box, NOTE).takeIf { it.isFile }?.readText()?.trim() ?: return null
        val inside = box.listFiles { f -> f.name != NOTE }?.firstOrNull() ?: return null
        val at = box.name.substringBefore('-').toLongOrNull() ?: box.lastModified()
        return Entry(box, inside, from, at)
    }

    /** Puts [e] back where it was (its folder made again if it's gone; a number added if the name's taken). */
    fun putBack(e: Entry): File? {
        val was = File(e.from)
        val dir = was.parentFile ?: return null
        if (!dir.isDirectory && !dir.mkdirs()) return null
        val to = File(dir, Moves.freeName(dir, was.name))
        if (!e.file.renameTo(to)) return null
        e.box.deleteRecursively()
        return to
    }

    /** Gone for good. */
    fun forget(e: Entry) { e.box.deleteRecursively() }

    /** Takes away what's been in the trash for 30 days or more; how many went. */
    fun sweep(now: Long = System.currentTimeMillis()): Int {
        var n = 0
        for (e in list()) if (now - e.at >= KEEP_DAYS * DAY) { forget(e); n++ }
        // Boxes left empty (put back by hand, say).
        root.listFiles { b -> b.isDirectory }?.forEach { if (read(it) == null && (it.list()?.none { n -> n != NOTE } != false)) it.deleteRecursively() }
        return n
    }

    fun bytes(entries: List<Entry> = list()): Long = Moves.bytesOf(entries.map { it.file })
}

/**
 * The trash: one can on each storage (the phone's, each drive's), so throwing something away never copies
 * it from a drive onto the phone. Seen together, as one trash.
 */
object Trash {
    const val DIR = ".crate-trash"
    /** The phone's own. */
    val can: TrashCan get() = TrashCan(File(Folders.root, DIR))
    private fun canFor(f: File) = TrashCan(File(Folders.rootOf(f) ?: Folders.root, DIR))
    private val cans: List<TrashCan> get() = Folders.roots.map { TrashCan(File(it, DIR)) }

    fun put(files: List<File>): List<TrashCan.Entry?> = files.map { f -> canFor(f).put(listOf(f)).first() }
    fun list(): List<TrashCan.Entry> = cans.flatMap { it.list() }.sortedByDescending { it.at }
    fun putBack(e: TrashCan.Entry): File? { val c = e.box.parentFile ?: return null; return TrashCan(c).putBack(e) }
    fun forget(e: TrashCan.Entry) { val c = e.box.parentFile ?: return; TrashCan(c).forget(e) }
    fun sweep() { for (c in cans) try { c.sweep() } catch (e: Exception) {} }
}
