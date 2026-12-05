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
        File(root, ".nomedia").let { if (!it.exists()) it.createNewFile() }
        return files.map { f ->
            if (!f.exists() || Moves.within(f, root) || Moves.within(root, f)) return@map null
            val box = File(root, "$now-${System.nanoTime().toString(36)}")
            if (!box.mkdirs()) return@map null
            File(box, NOTE).writeText(f.path)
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

/** The phone's trash. */
object Trash {
    const val DIR = ".crate-trash"
    val can: TrashCan get() = TrashCan(java.io.File(Folders.root, DIR))
}
