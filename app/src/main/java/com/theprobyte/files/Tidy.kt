package com.theprobyte.files

import java.io.File
import java.security.MessageDigest
import java.util.Calendar
import java.util.zip.ZipFile

/**
 * Tidy up: places where room can be made, each looked for on the phone and only ever suggested. Nothing
 * goes until the person has seen, in its review, what stays and what goes, changed whatever they like, and
 * held the button; even then it goes to Crate's trash (30 days, and Undo). Plain JVM, tested in `TidyTest`.
 */
object Tidy {
    private const val DAY = 86_400_000L
    private const val MB = 1_000_000L

    /** One kind of tidying: its name, what it looks for, and (in the review) what it means, in plain words. */
    enum class Chore(val title: String, val blurb: String, val explain: String) {
        DUPLICATES("Copies", "The same file more than once",
            "These files are exactly the same, byte for byte. One of each stays: the one in your camera or the oldest."),
        APKS("App files already installed", "Installers for apps you have",
            "These app files are for apps already on the phone, at the same version or older. The apps stay; only the installers go."),
        SCREENSHOTS("Old screenshots", "Older than 30 days",
            "Screenshots from more than a month ago. Keep any you still need."),
        BIG_VIDEOS("Big videos", "Over 100 MB, not changed in 6 months",
            "Big videos nobody has changed in half a year. Nothing is picked: they may be memories, so you choose."),
        UNZIPPED("Zips already unzipped", "Everything in them is beside them",
            "Each zip has a folder beside it holding everything in it, the same size. The folders stay; the zips go."),
        EMPTY("Empty folders", "Nothing inside, not even hidden files",
            "Folders with nothing in them at all. Android's own folders always stay."),
        CHAT("Chat media", "Photos, videos and more from chats",
            "What chat apps saved on the phone. Copies of what you sent are picked; the rest stays until you pick it."),
        LEFTOVERS("Left by removed apps", "Folders of apps no longer here",
            "Each folder belongs to an app that isn't on the phone any more."),
        BURSTS("Bursts", "Many photos of one moment",
            "Photos taken in quick succession. One of each stays: the cover, or the most detailed."),
    }

    /** One file (or folder) a chore found. [go]: whether it's to go to the trash; changed in the review. */
    class Pick(val file: File, val size: Long, val modified: Long, var go: Boolean, val why: String? = null) {
        val dir get() = file.isDirectory
        /** Whether Tidy up suggested it go (before any change in the review). */
        val suggested = go
    }

    /** Things found together (copies of one file, a month of screenshots). [oneStays]: one of them always stays. */
    class Bunch(val title: String, val picks: List<Pick>, val oneStays: Boolean = false) {
        /** Could be kept for good: anything but the one of copies or a burst that always stays. */
        fun keepable(p: Pick) = p.suggested || !oneStays
    }

    class Found(val chore: Chore, val bunches: List<Bunch>) {
        val picks get() = bunches.flatMap { it.picks }
        val goCount get() = bunches.sumOf { b -> b.picks.count { it.go } }
        val goBytes get() = bunches.sumOf { b -> b.picks.filter { it.go }.sumOf { it.size } }
        val keepCount get() = bunches.sumOf { b -> b.picks.count { !it.go } }
        val keepBytes get() = bunches.sumOf { b -> b.picks.filter { !it.go }.sumOf { it.size } }
        /** What could be made, if everything suggested went. */
        val empty get() = bunches.isEmpty()
    }

    /** What only the phone can say about apps. */
    interface Apps {
        fun installed(pkg: String): Boolean
        /** The package and version an app file is for, or null if it isn't one. */
        fun apkOf(f: File): Pair<String, Long>?
        /** The version installed, or null. */
        fun versionOf(pkg: String): Long?
    }

    fun find(chore: Chore, files: List<Item>, root: File, apps: Apps, now: Long = System.currentTimeMillis(),
             hash: (File) -> String? = ::sha256, wanted: Set<String> = emptySet()): Found {
        val seen = files.filter { !it.dir && ordinary(it.file, root) }
        val b = when (chore) {
            Chore.DUPLICATES -> duplicates(seen, hash)
            Chore.APKS -> installedApks(seen, apps)
            Chore.SCREENSHOTS -> screenshots(seen, now)
            Chore.BIG_VIDEOS -> bigVideos(seen, now)
            Chore.UNZIPPED -> unzipped(seen)
            Chore.EMPTY -> emptyFolders(root)
            Chore.CHAT -> chatMedia(root)
            Chore.LEFTOVERS -> leftovers(root, apps)
            Chore.BURSTS -> bursts(seen)
        }
        return Found(chore, if (wanted.isEmpty()) b else without(b, wanted))
    }

    /**
     * [bunches] with the files you said to keep left out. A bunch of copies or a burst with nothing left that
     * could go isn't suggested any more; nor is a bunch with nothing left at all.
     */
    fun without(bunches: List<Bunch>, wanted: Set<String>): List<Bunch> = bunches.mapNotNull { b ->
        val left = b.picks.filter { !(it.file.path in wanted && b.keepable(it)) }
        when {
            left.size == b.picks.size -> b
            left.isEmpty() -> null
            b.oneStays && left.none { it.suggested } -> null
            else -> Bunch(b.title, left, b.oneStays)
        }
    }

    /** Not hidden, not in the Android folder, not in Crate's trash. */
    fun ordinary(f: File, root: File): Boolean {
        val rel = f.path.removePrefix(root.path).trimStart('/')
        if (rel == f.path) return true
        val parts = rel.split('/')
        return parts.none { it.startsWith(".") } && parts.firstOrNull() != "Android"
    }

    // ---- Copies ----

    private val ORIGINALS = listOf("/DCIM/", "/Pictures/", "/Movies/", "/Music/", "/Documents/")

    fun duplicates(files: List<Item>, hash: (File) -> String?): List<Bunch> {
        val out = ArrayList<Bunch>()
        // Only files of the same size can be the same; small ones (a few kB) aren't worth the look.
        for ((_, same) in files.filter { it.size >= 4096 }.groupBy { it.size }) {
            if (same.size < 2) continue
            for ((_, copies) in same.groupBy { hash(it.file) ?: "?" + it.path }) {
                if (copies.size < 2) continue
                // The one in the camera (or a folder of its own kind) stays; else the oldest; else the shortest path.
                val keep = copies.sortedWith(compareBy<Item>({ if (ORIGINALS.any { o -> it.path.contains(o) }) 0 else 1 }, { it.modified }, { it.path.length })).first()
                out.add(Bunch("${copies.size} copies of ${keep.name}",
                    copies.sortedBy { it !== keep }.map { Pick(it.file, it.size, it.modified, it !== keep, if (it === keep) "This one stays" else null) }, oneStays = true))
            }
        }
        return out.sortedByDescending { b -> b.picks.filter { it.go }.sumOf { it.size } }
    }

    fun sha256(f: File): String? = try {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (e: Exception) { null }

    // ---- App files already installed ----

    fun installedApks(files: List<Item>, apps: Apps): List<Bunch> {
        val picks = files.filter { it.kind == Kind.APK }.mapNotNull { f ->
            val (pkg, v) = apps.apkOf(f.file) ?: return@mapNotNull null
            val have = apps.versionOf(pkg) ?: return@mapNotNull null
            if (have < v) return@mapNotNull null
            Pick(f.file, f.size, f.modified, true, if (have == v) "Same version installed" else "A newer version is installed")
        }
        return if (picks.isEmpty()) emptyList() else listOf(Bunch("Installed already", picks.sortedByDescending { it.size }))
    }

    // ---- Old screenshots ----

    fun screenshots(files: List<Item>, now: Long): List<Bunch> {
        val old = files.filter { it.kind == Kind.PHOTO && it.file.parentFile?.name == "Screenshots" && now - it.modified > 30 * DAY }
        val cal = Calendar.getInstance()
        // A month at a time, newest first.
        return old.groupBy { cal.timeInMillis = it.modified; cal.get(Calendar.YEAR) * 12 + cal.get(Calendar.MONTH) }
            .toSortedMap(compareByDescending { it })
            .map { (ym, list) ->
                Bunch("${MONTHS[ym % 12]} ${ym / 12}", list.sortedByDescending { it.modified }.map { Pick(it.file, it.size, it.modified, true) })
            }
    }

    private val MONTHS = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")

    // ---- Big videos ----

    fun bigVideos(files: List<Item>, now: Long): List<Bunch> {
        val big = files.filter { it.kind == Kind.VIDEO && it.size >= 100 * MB && now - it.modified > 180 * DAY }
        return if (big.isEmpty()) emptyList() else listOf(Bunch("Not changed in 6 months", big.sortedByDescending { it.size }.map { Pick(it.file, it.size, it.modified, false) }))
    }

    // ---- Zips already unzipped ----

    fun unzipped(files: List<Item>): List<Bunch> {
        val picks = files.filter { Kind.ext(it.name) == "zip" }.mapNotNull { z ->
            val dir = z.file.parentFile ?: return@mapNotNull null
            val stem = z.name.substringBeforeLast('.')
            val beside = dir.listFiles { f -> f.isDirectory && (f.name == stem || f.name.startsWith("$stem (")) }.orEmpty()
            val home = beside.firstOrNull { holds(z.file, it) } ?: return@mapNotNull null
            Pick(z.file, z.size, z.modified, true, "All in ${home.name}")
        }
        return if (picks.isEmpty()) emptyList() else listOf(Bunch("Unzipped beside them", picks.sortedByDescending { it.size }))
    }

    /** Whether everything in [zip] is in [dir] (or in [dir] less the zip's one top folder), each the same size. */
    fun holds(zip: File, dir: File): Boolean = try {
        ZipFile(zip).use { z ->
            val entries = z.entries().toList().filter { !it.isDirectory && !it.name.contains("..") && !it.name.startsWith("/") }
            if (entries.isEmpty()) return false
            fun all(base: (String) -> File) = entries.all { e -> base(e.name).let { f -> f.isFile && (e.size < 0 || f.length() == e.size) } }
            all { File(dir, it) } || all { File(dir, it.substringAfter('/')) }
        }
    } catch (e: Exception) { false }

    // ---- Empty folders ----

    fun emptyFolders(root: File): List<Bunch> {
        val out = ArrayList<Pick>()
        // Whether [d] holds nothing at all (only folders as empty). [stays]: it's kept whatever (the phone's
        // storage, Android's own folders), so the empty folders inside it are said instead. The topmost empty
        // folder is said, not each empty one inside it; a hidden file or folder counts as something.
        fun walk(d: File, stays: Boolean): Boolean {
            val kids = d.listFiles() ?: return false
            var empty = true
            val emptyKids = ArrayList<File>()
            for (k in kids) {
                if (k.isDirectory && !k.name.startsWith(".") && !(d == root && k.name == "Android")) {
                    val kStays = d == root && k.name in Guard.OWN
                    if (walk(k, kStays) && !kStays) emptyKids.add(k) else empty = false
                } else empty = false
            }
            if (!empty || stays) for (k in emptyKids)
                out.add(Pick(k, 0L, k.lastModified(), true, if ((k.list()?.size ?: 0) > 0) "Only empty folders inside" else null))
            return empty && !stays
        }
        walk(root, true)
        return if (out.isEmpty()) emptyList() else listOf(Bunch("Empty", out.sortedBy { it.file.path.lowercase() }))
    }

    // ---- Chat media ----

    /** Where chat apps keep what they save (WhatsApp, WhatsApp Business, Telegram), old places and new. */
    fun chatPlaces(root: File): List<Pair<String, File>> = listOf(
        "WhatsApp" to File(root, "Android/media/com.whatsapp/WhatsApp/Media"),
        "WhatsApp" to File(root, "WhatsApp/Media"),
        "WhatsApp Business" to File(root, "Android/media/com.whatsapp.w4b/WhatsApp Business/Media"),
        "Telegram" to File(root, "Android/media/org.telegram.messenger/Telegram"),
        "Telegram" to File(root, "Telegram"),
    ).filter { it.second.isDirectory }

    fun chatMedia(root: File): List<Bunch> {
        val out = ArrayList<Bunch>()
        for ((app, place) in chatPlaces(root)) {
            for (sub in place.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }.orEmpty().sortedBy { it.name }) {
                val files = sub.walkTopDown().onEnter { !it.name.startsWith(".") }.filter { it.isFile && !it.name.startsWith(".") }.toList()
                if (files.isEmpty()) continue
                val name = if (sub.name.startsWith(app)) sub.name else "$app ${sub.name}"
                val picks = files.map { f ->
                    // What you sent is a copy: the original is where you sent it from.
                    val sent = f.parentFile?.name == "Sent"
                    Pick(f, f.length(), f.lastModified(), sent, if (sent) "A copy of one you sent" else null)
                }.sortedWith(compareByDescending<Pick> { it.go }.thenByDescending { it.size })
                out.add(Bunch(name, picks))
            }
        }
        return out.sortedByDescending { b -> b.picks.sumOf { it.size } }
    }

    // ---- Left by removed apps ----

    fun leftovers(root: File, apps: Apps): List<Bunch> {
        val media = File(root, "Android/media")
        val picks = media.listFiles { f -> f.isDirectory && f.name.contains('.') && !f.name.startsWith(".") }.orEmpty()
            .filter { !apps.installed(it.name) }
            .map { d ->
                val size = d.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                Pick(d, size, d.lastModified(), true, d.name)
            }
        return if (picks.isEmpty()) emptyList() else listOf(Bunch("Apps no longer here", picks.sortedByDescending { it.size }))
    }

    // ---- Bursts ----

    private val BURST = Regex("^(.*?)_?BURST\\d+", RegexOption.IGNORE_CASE)

    fun bursts(files: List<Item>): List<Bunch> {
        val photos = files.filter { it.kind == Kind.PHOTO && it.path.contains("/DCIM/") }
        val groups = ArrayList<List<Item>>()
        // Named as bursts (PXL_…_BURST001.jpg): by their shared start.
        val named = photos.filter { BURST.containsMatchIn(it.name) }
        named.groupBy { (it.file.parent ?: "") + "|" + BURST.find(it.name)!!.groupValues[1] }.values.filter { it.size >= 2 }.forEach { groups.add(it) }
        // Others: 3 or more taken within a second of each other, in one camera folder.
        val rest = photos.filter { !BURST.containsMatchIn(it.name) }
        for ((_, inDir) in rest.groupBy { it.file.parent }) {
            val sorted = inDir.sortedBy { it.modified }
            var run = ArrayList<Item>()
            fun close() { if (run.size in 3..40) groups.add(run); run = ArrayList() }
            for (p in sorted) {
                if (run.isNotEmpty() && p.modified - run.last().modified > 1000L) close()
                run.add(p)
            }
            close()
        }
        return groups.map { g ->
            val keep = g.firstOrNull { it.name.contains("COVER", ignoreCase = true) } ?: g.maxByOrNull { it.size }!!
            val ordered = g.sortedBy { it.modified }
            Bunch("${g.size} of one moment", ordered.map { Pick(it.file, it.size, it.modified, it !== keep, if (it === keep) "This one stays" else null) }, oneStays = true)
        }.sortedByDescending { b -> b.picks.firstOrNull()?.modified ?: 0L }
    }
}
