package com.theprobyte.files

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Zipping and unzipping with Java's own zip, never half done (as [Moves]: written under a hidden name,
 * put in place when whole). Unzipping never writes outside the new folder, whatever names the zip holds.
 * Plain files only (no Android), so it's tested on the computer.
 */
object Zips {
    /** Only .zip (and the zips by another name: .jar, .apks) can be opened; .rar, .7z and the rest can't. */
    fun canOpen(name: String) = Kind.ext(name) in setOf("zip", "jar", "apks", "xapk")

    /** Photos, videos and songs are squeezed already: zipped fast instead of hard. */
    private fun squeezed(name: String) = Kind.of(name).let { it == Kind.PHOTO || it == Kind.VIDEO || it == Kind.AUDIO || it == Kind.ARCHIVE || it == Kind.APK }

    /** A name for a zip of [sources]: the one thing's name, or the folder's name for several. */
    fun nameFor(sources: List<File>, into: File): String {
        val base = if (sources.size == 1) sources[0].name.let { n -> if (sources[0].isDirectory) n else n.substringBeforeLast('.').ifEmpty { n } }
            else into.name.ifEmpty { "Files" }
        return Moves.freeName(into, "$base.zip")
    }

    /** Zips [sources] (folders whole) into [dest]; [step] hears bytes read and returns false to stop. */
    fun zip(sources: List<File>, dest: File, step: (Long) -> Boolean) {
        val dir = dest.parentFile ?: throw IOException("Nowhere to put it")
        val part = File(dir, Moves.PART + System.nanoTime().toString(36) + "-" + dest.name.take(80))
        try {
            ZipOutputStream(FileOutputStream(part).buffered(256 * 1024)).use { z ->
                val buf = ByteArray(256 * 1024)
                // Two things with the same name from different folders (photos from all over): the second gets a number.
                val tops = HashSet<String>()
                for (src in sources) {
                    val base = src.parentFile
                    var top = src.name
                    var n = 2
                    while (!tops.add(top.lowercase())) {
                        val dot = src.name.lastIndexOf('.')
                        top = if (dot > 0 && !src.isDirectory) "${src.name.substring(0, dot)} ($n)${src.name.substring(dot)}" else "${src.name} ($n)"
                        n++
                    }
                    val all = if (src.isDirectory) src.walkTopDown().toList() else listOf(src)
                    for (f in all) {
                        // Never the zip itself, if it's being made inside what's zipped.
                        if (f.name.startsWith(Moves.PART)) continue
                        val inner = (if (base != null) f.relativeTo(base).path else f.name).replace(File.separatorChar, '/')
                        val rel = top + inner.substring(src.name.length)
                        if (f.isDirectory) {
                            z.putNextEntry(ZipEntry("$rel/").apply { time = f.lastModified() })
                            z.closeEntry()
                            continue
                        }
                        z.setLevel(if (squeezed(f.name)) Deflater.BEST_SPEED else Deflater.DEFAULT_COMPRESSION)
                        z.putNextEntry(ZipEntry(rel).apply { time = f.lastModified() })
                        FileInputStream(f).use { input ->
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                z.write(buf, 0, n)
                                if (!step(n.toLong())) throw Moves.Stopped()
                            }
                        }
                        z.closeEntry()
                    }
                }
                z.finish()
                z.flush()
            }
            FileOutputStream(part, true).use { it.fd.sync() }
            if (dest.exists() || !part.renameTo(dest)) throw IOException("Couldn't put it in place")
        } catch (e: IOException) {
            part.delete()
            throw e
        }
    }

    /**
     * Where an entry called [name] goes inside the new folder, or null if it would land outside it
     * (".." or a path from the root): such entries are left out.
     */
    fun safe(name: String): String? {
        val parts = name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." } || name.startsWith("/")) return null
        return parts.joinToString("/")
    }

    private fun open(zip: File): ZipFile = try { ZipFile(zip, Charsets.UTF_8) } catch (e: Exception) {
        // Zips made on older computers name things in an older way.
        ZipFile(zip, Charsets.ISO_8859_1)
    }

    /** One thing inside a zip: where it sits (made safe, as unzipping would put it), its size, when it changed. */
    class Entry(val path: String, val size: Long, val time: Long, val dir: Boolean) {
        val name get() = path.substringAfterLast('/')
    }

    /**
     * Everything in [zip], read from its list (nothing unpacked), folders it only implies included. Entries
     * that would land outside its folder are left out, as unzipping leaves them out.
     */
    fun list(zip: File): List<Entry> = open(zip).use { z ->
        val out = LinkedHashMap<String, Entry>()
        for (e in z.entries()) {
            val rel = safe(e.name) ?: continue
            // Each folder on the way, even when the zip doesn't list it.
            var at = rel.substringBeforeLast('/', "")
            while (at.isNotEmpty() && at !in out) { out[at] = Entry(at, 0L, 0L, true); at = at.substringBeforeLast('/', "") }
            if (e.isDirectory) { if (rel !in out) out[rel] = Entry(rel, 0L, e.time.coerceAtLeast(0L), true) }
            else out[rel] = Entry(rel, e.size.coerceAtLeast(0L), e.time.coerceAtLeast(0L), false)
        }
        // A folder with no time of its own says when its newest thing inside changed (not 1970).
        out.values.map { e ->
            if (!e.dir || e.time > 0L) e
            else Entry(e.path, 0L, out.values.filter { !it.dir && it.path.startsWith(e.path + "/") }.maxOfOrNull { it.time } ?: 0L, true)
        }
    }

    /** What sits right in [folder] ("" for the top) of a zip's [entries]. */
    fun inside(entries: List<Entry>, folder: String): List<Entry> {
        val pre = if (folder.isEmpty()) "" else "$folder/"
        return entries.filter { it.path.startsWith(pre) && it.path.length > pre.length && '/' !in it.path.substring(pre.length) }
    }

    /** How many files are under [folder], and their size unzipped. */
    fun under(entries: List<Entry>, folder: String): Pair<Int, Long> {
        val pre = if (folder.isEmpty()) "" else "$folder/"
        val files = entries.filter { !it.dir && it.path.startsWith(pre) }
        return files.size to files.sumOf { it.size }
    }

    /** Copies the one entry at [path] out of [zip] into [dest] (for looking at it; nothing else is unpacked). */
    fun one(zip: File, path: String, dest: File) {
        open(zip).use { z ->
            val e = z.entries().asSequence().firstOrNull { !it.isDirectory && safe(it.name) == path } ?: throw IOException("Not in the zip")
            dest.parentFile?.mkdirs()
            z.getInputStream(e).use { i -> FileOutputStream(dest).use { o -> i.copyTo(o, 256 * 1024) } }
            if (e.time > 0) dest.setLastModified(e.time)
        }
    }

    /** How many bytes unzipping [zip] writes (as far as the zip says). */
    fun sizeInside(zip: File): Long = open(zip).use { z -> z.entries().asSequence().sumOf { it.size.coerceAtLeast(0L) } }

    /**
     * Unzips [zip] into a new folder [dest] (which mustn't be there yet); how many files came out, and how
     * many entries were left out for pointing outside it.
     */
    fun unzip(zip: File, dest: File, step: (Long) -> Boolean): Pair<Int, Int> {
        val dir = dest.parentFile ?: throw IOException("Nowhere to put it")
        val part = File(dir, Moves.PART + System.nanoTime().toString(36) + "-" + dest.name.take(80))
        var files = 0
        var refused = 0
        try {
            if (!part.mkdirs()) throw IOException("Couldn't make a folder")
            val root = part.canonicalPath
            open(zip).use { z ->
                val buf = ByteArray(256 * 1024)
                for (e in z.entries()) {
                    val rel = safe(e.name)
                    if (rel == null) { refused++; continue }
                    val out = File(part, rel)
                    if (!out.canonicalPath.startsWith("$root/")) { refused++; continue }
                    if (e.isDirectory) { out.mkdirs(); continue }
                    out.parentFile?.mkdirs()
                    z.getInputStream(e).use { input ->
                        FileOutputStream(out).use { o ->
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n)
                                if (!step(n.toLong())) throw Moves.Stopped()
                            }
                            o.fd.sync()
                        }
                    }
                    if (e.time > 0) out.setLastModified(e.time)
                    files++
                }
            }
            if (dest.exists() || !part.renameTo(dest)) throw IOException("Couldn't put it in place")
        } catch (e: IOException) {
            part.deleteRecursively()
            throw e
        }
        return files to refused
    }
}
