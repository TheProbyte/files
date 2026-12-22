package com.theprobyte.files

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.File
import java.util.concurrent.Executors

/**
 * Every file on the phone by kind, from Android's own index of the storage (the one the Photos and Files
 * apps read), so home can say how many photos there are without walking every folder. Read in the
 * background, kept in memory, read again when home shows. Hidden files and Android's own app folders
 * are left out, as a person would.
 */
object Library {
    class Shelf(val kind: Kind, val items: List<Item>) {
        val count get() = items.size
        val bytes: Long by lazy { items.sumOf { it.size } }
    }

    class Snapshot(val shelves: Map<Kind, Shelf>, val recent: List<Item>, val at: Long) {
        fun shelf(k: Kind) = shelves[k] ?: Shelf(k, emptyList())

        // A kind's files in a sort's order, worked out once, away from the main thread (thousands of photos
        // sorted while a screen grows open would stop it for a moment).
        private val sorted = java.util.concurrent.ConcurrentHashMap<String, List<Item>>()
        /** [k] in [by]'s order if it's been worked out already, else null. */
        fun sortedNow(k: Kind, by: Int): List<Item>? = sorted["${k.name}/$by"]
        /** [k] in [by]'s order: off the main thread. */
        fun sorted(k: Kind, by: Int): List<Item> = sorted.getOrPut("${k.name}/$by") { Order.sort(shelf(k).items, by) }
    }

    @Volatile var last: Snapshot? = null
        private set
    private val pool = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var reading = false
    private val waiting = ArrayList<(Snapshot) -> Unit>()

    /** Reads the index again in the background; [done] hears on the main thread. */
    fun refresh(ctx: Context, done: (Snapshot) -> Unit) {
        waiting.add(done)
        if (reading) return
        reading = true
        val app = ctx.applicationContext
        pool.execute {
            val s = try { read(app) } catch (e: Exception) { last ?: Snapshot(emptyMap(), emptyList(), 0L) }
            // Every kind ready in the order folders are shown in, so a kind opens already sorted.
            val by = CrateApp.prefs(app).sort
            for (k in s.shelves.keys) s.sorted(k, by)
            main.post {
                reading = false
                last = s
                val w = ArrayList(waiting)
                waiting.clear()
                for (f in w) f(s)
            }
        }
    }

    /** Whether [path] is somewhere a person would look: not hidden, not in Android's own app folders. */
    fun ordinary(path: String, root: String): Boolean {
        if (!path.startsWith("$root/")) return false
        val rest = path.substring(root.length + 1)
        if (rest.startsWith("Android/")) return false
        return !rest.startsWith(".") && !rest.contains("/.")
    }

    private fun read(ctx: Context): Snapshot {
        val root = Folders.root.path
        val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val cols = arrayOf(MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE)
        val byKind = HashMap<Kind, ArrayList<Item>>()
        val all = ArrayList<Item>()
        ctx.contentResolver.query(uri, cols, null, null, null)?.use { c ->
            val iData = c.getColumnIndexOrThrow(cols[0])
            val iSize = c.getColumnIndexOrThrow(cols[1])
            val iDate = c.getColumnIndexOrThrow(cols[2])
            val iMime = c.getColumnIndexOrThrow(cols[3])
            while (c.moveToNext()) {
                val path = c.getString(iData) ?: continue
                if (!ordinary(path, root)) continue
                val name = path.substringAfterLast('/')
                // Folders are in the index too, with no type: only those are looked at on the disk.
                if (c.isNull(iMime) && File(path).isDirectory) continue
                val kind = Kind.of(name)
                var size = c.getLong(iSize)
                var at = c.getLong(iDate) * 1000L
                // The index sometimes notes a file before it's written (no size, no date): the disk says.
                if (size <= 0L || at <= 0L) {
                    val f = File(path)
                    if (!f.exists()) continue
                    size = f.length(); at = f.lastModified()
                }
                val it = Item(File(path), name, false, size, at, kind)
                byKind.getOrPut(kind) { ArrayList() }.add(it)
                all.add(it)
            }
        }
        val newest = compareByDescending<Item> { it.modified }
        val shelves = byKind.mapValues { (k, v) -> Shelf(k, v.sortedWith(newest)) }
        // Recent: every file from the last 30 days, any kind, newest first (home shows the first 20, its page all).
        val since = System.currentTimeMillis() - 30L * 86_400_000L
        val recent = all.filter { it.modified >= since }.sortedWith(newest)
        return Snapshot(shelves, recent, System.currentTimeMillis())
    }
}
