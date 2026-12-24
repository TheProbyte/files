package com.theprobyte.files

import android.os.Environment
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.Executors

/** A file or folder as a row shows it: read once from the disk when its folder is listed. */
class Item(val file: File, val name: String, val dir: Boolean, val size: Long, val modified: Long, val kind: Kind) {
    /** How many things a folder holds (shown hidden ones aside); -1 until counted. */
    var count = -1
    /** A drawing and a colour of its own instead of its kind's (the phone, a drive), and its second line in words. */
    var mark: Glyphs.G? = null
    var tone = 0
    var note: String? = null
    val path: String get() = file.path

    companion object {
        fun of(f: File, showHidden: Boolean = false): Item {
            // One look at the disk for all three (not one each).
            val a = try { java.nio.file.Files.readAttributes(f.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java) } catch (e: Exception) { null }
            val dir = a?.isDirectory ?: f.isDirectory
            val size = if (dir) 0L else a?.size() ?: f.length()
            val at = a?.lastModifiedTime()?.toMillis() ?: f.lastModified()
            val it = Item(f, f.name, dir, size, at, if (dir) Kind.FOLDER else Kind.of(f.name))
            if (dir) it.count = f.list()?.count { showHidden || !it.startsWith(".") } ?: 0
            return it
        }
    }
}

/** How a folder is ordered. Folders always come first. */
object Order {
    const val NAME = 0
    const val NEWEST = 1
    const val BIGGEST = 2
    const val KIND = 3
    val NAMES = listOf("Name", "Newest", "Biggest", "Kind")
    /** Added to a sort to turn it round: oldest, smallest, Z to A. */
    const val FLIP = 16
    private val FLIPPED = listOf("Name, Z to A", "Oldest", "Smallest", "Kind, Z to A")

    fun base(by: Int) = (by and (FLIP - 1)).coerceIn(0, NAMES.size - 1)
    fun flipped(by: Int) = by and FLIP != 0
    /** What a sort is called as it is now: "Biggest", or turned round, "Smallest". */
    fun label(by: Int) = if (flipped(by)) FLIPPED[base(by)] else NAMES[base(by)]

    /**
     * Names as a person reads them: case and accents aside, and numbers by their value, so "IMG_2" comes
     * before "IMG_10" and "Track 9" before "Track 10".
     */
    val natural = Comparator<String> { a, b -> naturalCompare(a, b) }

    fun naturalCompare(a: String, b: String): Int = foldedCompare(Search.fold(a), Search.fold(b), a, b)

    /** [naturalCompare] for names already folded ([x] for [a], [y] for [b]): a big folder folds each name once. */
    fun foldedCompare(x: String, y: String, a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < x.length && j < y.length) {
            val c = x[i]
            val d = y[j]
            if (c.isDigit() && d.isDigit()) {
                var i2 = i; while (i2 < x.length && x[i2].isDigit()) i2++
                var j2 = j; while (j2 < y.length && y[j2].isDigit()) j2++
                val n1 = x.substring(i, i2).trimStart('0')
                val n2 = y.substring(j, j2).trimStart('0')
                if (n1.length != n2.length) return n1.length - n2.length
                val k = n1.compareTo(n2)
                if (k != 0) return k
                i = i2; j = j2
            } else {
                if (c != d) return c.compareTo(d)
                i++; j++
            }
        }
        val rest = (x.length - i) - (y.length - j)
        return if (rest != 0) rest else a.compareTo(b)
    }

    fun sort(items: List<Item>, by: Int): List<Item> {
        // Each name folded once (not once per comparison: a folder of 5,000 makes about 120,000 of those).
        val folded = java.util.IdentityHashMap<Item, String>(items.size)
        for (it in items) folded[it] = Search.fold(it.name)
        val byName = Comparator<Item> { p, q -> foldedCompare(folded[p]!!, folded[q]!!, p.name, q.name) }
        val f = flipped(by)
        // Turned round, only the first thing it orders by turns: things alike still go A to Z.
        fun <T> turn(c: Comparator<T>) = if (f) c.reversed() else c
        val inner: Comparator<Item> = when (base(by)) {
            NEWEST -> turn(compareByDescending<Item> { it.modified }).then(byName)
            BIGGEST -> turn(compareByDescending<Item> { if (it.dir) it.count.toLong() else it.size }).then(byName)
            KIND -> turn(compareBy<Item> { it.kind.ordinal }.thenBy { Kind.ext(it.name) }).then(byName)
            else -> turn(byName)
        }
        return items.sortedWith(compareByDescending<Item> { it.dir }.then(inner))
    }
}

/** Where things are on the phone, and folders read in the background (never on the main thread). */
object Folders {
    val root: File get() = Environment.getExternalStorageDirectory()

    /** An SD card or USB drive plugged in, as Android names it ("SD card", "SanDisk USB drive"). */
    class Drive(val dir: File, val name: String, val usb: Boolean, /** What Android's index calls it, if it keeps one of it. */ val volume: String? = null)

    /** The drives plugged in now (All files access reaches them as plain folders, as it does the phone's). */
    @Volatile var drives: List<Drive> = emptyList()
        private set

    /** Reads which drives are plugged in again; true if that changed. */
    fun findDrives(ctx: android.content.Context): Boolean {
        val sm = ctx.getSystemService(android.os.storage.StorageManager::class.java) ?: return false
        val now = sm.storageVolumes.filter { !it.isPrimary && it.state == Environment.MEDIA_MOUNTED }.mapNotNull { v ->
            val dir = v.directory ?: return@mapNotNull null
            val name = v.getDescription(ctx).ifBlank { "Drive" }
            Drive(dir, name, name.contains("USB", ignoreCase = true), v.mediaStoreVolumeName)
        }
        val changed = now.map { it.dir.path } != drives.map { it.dir.path }
        drives = now
        return changed
    }

    /** Where home's kinds, Recent and search look, in words: "the phone", "the phone and SD card". */
    val everywhere: String get() = when (drives.size) { 0 -> "the phone"; 1 -> "the phone and ${drives[0].name}"; else -> "the phone and ${drives.size} drives" }

    /** The phone's storage, then every drive. */
    val roots: List<File> get() = listOf(root) + drives.map { it.dir }

    /** Which storage [f] is on (the phone's, or a drive's top folder), or null if none. */
    fun rootOf(f: File): File? = roots.firstOrNull { f.path == it.path || f.path.startsWith(it.path + "/") }

    fun driveAt(f: File): Drive? = drives.firstOrNull { it.dir.path == f.path }

    private val pool = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    /** What a folder is called on screen: the phone's own storage is "Phone". */
    fun nameOf(f: File): String = if (f.path == root.path) "Phone" else driveAt(f)?.name ?: f.name

    /** Where [f] is, as you'd say it: "Phone › Download › Tickets". */
    fun trail(f: File): List<File> {
        val out = ArrayList<File>()
        var x: File? = f
        while (x != null) {
            out.add(0, x)
            if (x.path == root.path || driveAt(x) != null) break
            x = x.parentFile
        }
        return out
    }

    /** Whether [f] is inside the phone's storage or a drive's (so Crate may show and change it). */
    fun inside(f: File): Boolean {
        val p = try { f.canonicalPath } catch (e: Exception) { return false }
        return roots.any { r -> val c = try { r.canonicalPath } catch (e: Exception) { return@any false }; p == c || p.startsWith("$c/") }
    }

    class Listing(val items: List<Item>, val ok: Boolean, val hidden: Int)

    /** Lists [dir] (sorted [by]) away from the main thread; [done] hears on the main thread. */
    // The last look at each folder, so opening it again shows it at once (then it's read afresh).
    private val seen = android.util.LruCache<String, Listing>(64)
    private fun keyOf(dir: File, showHidden: Boolean, by: Int) = "${dir.path}|$showHidden|$by"

    /** How [dir] looked last time (main thread), or null. */
    fun cached(dir: File, showHidden: Boolean, by: Int): Listing? = seen.get(keyOf(dir, showHidden, by))

    fun list(dir: File, showHidden: Boolean, by: Int, done: (Listing) -> Unit) {
        pool.execute {
            val l = listNow(dir, showHidden, by)
            main.post { seen.put(keyOf(dir, showHidden, by), l); done(l) }
        }
    }

    // Folders likely to be opened next (the ones in the folder on screen) are read ahead, one at a time, quietly.
    private val ahead = Executors.newSingleThreadExecutor { r -> Thread(r, "ahead").apply { priority = Thread.MIN_PRIORITY } }

    /** Reads [dirs] ahead (at most 12), so they open already filled in. */
    fun readAhead(dirs: List<File>, showHidden: Boolean, order: (File) -> Int) {
        val want = dirs.take(12).map { it to order(it) }.filter { (d, by) -> cached(d, showHidden, by) == null }
        if (want.isEmpty()) return
        ahead.execute {
            for ((d, by) in want) {
                val l = listNow(d, showHidden, by)
                main.post { if (seen.get(keyOf(d, showHidden, by)) == null) seen.put(keyOf(d, showHidden, by), l) }
            }
        }
    }

    /** Whether two looks at a folder show the same things (so the screen needn't change). */
    fun same(a: Listing, b: Listing): Boolean {
        if (a.items.size != b.items.size || a.hidden != b.hidden || a.ok != b.ok) return false
        for (i in a.items.indices) {
            val x = a.items[i]; val y = b.items[i]
            if (x.path != y.path || x.size != y.size || x.modified != y.modified || x.count != y.count) return false
        }
        return true
    }

    fun listNow(dir: File, showHidden: Boolean, by: Int): Listing {
        val files = dir.listFiles() ?: return Listing(emptyList(), false, 0)
        var hidden = 0
        val items = ArrayList<Item>(files.size)
        for (f in files) {
            if (!showHidden && f.name.startsWith(".")) { hidden++; continue }
            items.add(Item.of(f, showHidden))
        }
        return Listing(Order.sort(items, by), true, hidden)
    }
}
