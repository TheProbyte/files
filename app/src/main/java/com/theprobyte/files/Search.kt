package com.theprobyte.files

import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.text.Normalizer

/**
 * Notes' forgiving search, for names: every word you type is somewhere in the name, in any order, accents
 * and case aside; a word of 5 letters or more is also found with one letter wrong, missing or extra.
 */
object Search {
    /** Lower case with accents taken off, so "cafe" finds "Café". */
    fun fold(s: String): String {
        // Most names are plain letters: lower case is all they need.
        if (s.all { it.code < 128 }) return s.lowercase()
        val n = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        val sb = StringBuilder(n.length)
        for (c in n) if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) sb.append(c)
        return sb.toString()
    }

    /** The words of a query, folded, in order. */
    fun words(query: String): List<String> = fold(query).split(SPLIT).filter { it.isNotEmpty() }
    private val SPLIT = Regex("[\\s,]+")

    /** Only words this long are found with a letter wrong, missing or extra. */
    const val FORGIVE = 5

    /**
     * How a name matched: where each word was found (start and end pairs, in the name as written), how many
     * words needed a letter forgiven, and whether the first word starts the name or one of its words.
     */
    class Match(val lit: List<IntArray>, val fuzzy: Int, val starts: Boolean, val exact: Boolean)

    /** [name] matched against [query], or null if a word isn't in it. */
    fun match(name: String, query: String): Match? {
        val ws = words(query)
        if (ws.isEmpty()) return Match(emptyList(), 0, false, false)
        val f = Folded(name)
        val lit = ArrayList<IntArray>()
        var fuzzy = 0
        var starts = false
        val tmp = ArrayList<IntArray>()
        for ((k, w) in ws.withIndex()) {
            tmp.clear()
            var i = f.folded.indexOf(w)
            while (i >= 0) { tmp.add(intArrayOf(i, i + w.length)); i = f.folded.indexOf(w, i + w.length) }
            if (tmp.isEmpty()) {
                near(f.folded, w, tmp)
                if (tmp.isEmpty()) return null
                fuzzy++
            }
            if (k == 0) starts = tmp.any { it[0] == 0 || !f.folded[it[0] - 1].isLetterOrDigit() }
            for (s in tmp) lit.add(intArrayOf(f.start(s[0]), f.end(s[1])))
        }
        lit.sortBy { it[0] }
        val whole = fold(query.trim()) == f.folded || fold(query.trim()) == fold(name.substringBeforeLast('.'))
        return Match(lit, fuzzy, starts, whole)
    }

    /**
     * [rank] of a name already folded ([f]) for words already folded ([ws]; [whole] is the query folded
     * whole), or null if a word isn't in it. The quick way, for going through every name on the phone.
     */
    fun rankOf(f: String, ws: List<String>, whole: String, tmp: MutableList<IntArray>): Int? {
        var fuzzy = 0
        var starts = false
        for ((k, w) in ws.withIndex()) {
            var i = f.indexOf(w)
            if (i < 0) {
                tmp.clear()
                near(f, w, tmp)
                if (tmp.isEmpty()) return null
                fuzzy++
                if (k == 0) starts = tmp.any { it[0] == 0 || !f[it[0] - 1].isLetterOrDigit() }
            } else if (k == 0) {
                while (i >= 0 && !starts) {
                    starts = i == 0 || !f[i - 1].isLetterOrDigit()
                    i = f.indexOf(w, i + 1)
                }
            }
        }
        val exact = whole == f || whole == f.substringBeforeLast('.')
        return (if (exact) 0 else 10) + (if (starts) 0 else 5) + fuzzy * 20
    }

    /** Better matches first: the name itself, then names starting with it, then the rest; a forgiven letter last. */
    fun rank(m: Match): Int = (if (m.exact) 0 else 10) + (if (m.starts) 0 else 5) + m.fuzzy * 20

    /** A name folded for finding, with each folded letter's place in the name as written. */
    private class Folded(val text: String) {
        val folded: String
        val map: IntArray

        init {
            val sb = StringBuilder(text.length)
            var at = IntArray(text.length + 4)
            var n = 0
            var i = 0
            while (i < text.length) {
                val c = text[i]
                val w = if (Character.isHighSurrogate(c) && i + 1 < text.length && Character.isLowSurrogate(text[i + 1])) 2 else 1
                val f = if (c.code < 128) c.lowercaseChar().toString() else fold(text.substring(i, i + w))
                for (x in f) {
                    if (n == at.size) at = at.copyOf(at.size * 2)
                    sb.append(x); at[n++] = i
                }
                i += w
            }
            folded = sb.toString()
            map = at.copyOf(n)
        }

        fun start(a: Int) = if (a < map.size) map[a] else text.length
        fun end(b: Int): Int {
            if (b <= 0) return 0
            if (b > map.size) return text.length
            var e = map[b - 1] + 1
            while (e < text.length && (Character.isLowSurrogate(text[e]) || Character.getType(text[e]) == Character.NON_SPACING_MARK.toInt())) e++
            return e
        }
    }

    /**
     * Where [w] is in [t] with exactly one letter wrong, missing or extra (start and end pairs, in [t],
     * none overlapping). Notes' way: matching inside longer text, one column at a time.
     */
    fun near(t: String, w: String, out: MutableList<IntArray>) {
        val m = w.length
        if (m < FORGIVE || t.length < m - 1) return
        // One change leaves one half of the word as it was: no use looking where neither half is.
        if (!t.contains(w.substring(0, m / 2)) && !t.contains(w.substring(m / 2))) return
        var cost = IntArray(m + 1) { it }
        var from = IntArray(m + 1)
        var nc = IntArray(m + 1)
        var nf = IntArray(m + 1)
        var best = -1
        var bestCost = 9
        var bestStart = 0
        for (j in 1..t.length) {
            nc[0] = 0; nf[0] = j
            val c = t[j - 1]
            for (i in 1..m) {
                val sub = cost[i - 1] + if (w[i - 1] == c) 0 else 1
                val del = cost[i] + 1
                val ins = nc[i - 1] + 1
                if (sub <= del && sub <= ins) { nc[i] = sub; nf[i] = from[i - 1] }
                else if (ins <= del) { nc[i] = ins; nf[i] = nf[i - 1] }
                else { nc[i] = del; nf[i] = from[i] }
            }
            val k = nc[m]
            // A run of ends next to each other is one place: keep its best.
            if (k <= 1) {
                if (best >= 0 && nf[m] < best) {
                    if (k < bestCost || (k == bestCost && j - nf[m] == m)) { best = j; bestCost = k; bestStart = nf[m] }
                } else {
                    if (best >= 0 && bestCost == 1) out.add(intArrayOf(bestStart, best))
                    best = j; bestCost = k; bestStart = nf[m]
                }
            }
            var x = cost; cost = nc; nc = x
            x = from; from = nf; nf = x
        }
        if (best >= 0 && bestCost == 1) out.add(intArrayOf(bestStart, best))
        // A word found with a letter forgiven is lit whole.
        for (p in out) {
            while (p[0] > 0 && t[p[0] - 1].isLetterOrDigit()) p[0]--
            while (p[1] < t.length && t[p[1]].isLetterOrDigit()) p[1]++
        }
    }
}

/**
 * Every name under a folder, read once in the background when search opens (Android's own app folders and
 * hidden things left out, as on home), kept in memory while Crate is open and read again each time.
 * Finding in it is plain JVM ([find]), tested in `FindTest`.
 */
object Names {
    /** At most this many names are kept (a phone rarely has half as many). */
    const val MOST = 300_000

    /** Every file and folder under [root], [showHidden] or not; [stop] says to give up early. */
    fun walk(root: File, showHidden: Boolean, phoneRoot: File, stop: () -> Boolean = { false }): List<Item> {
        val out = ArrayList<Item>()
        val start = root.toPath()
        val android = File(phoneRoot, "Android").toPath()
        try {
            Files.walkFileTree(start, emptySet(), 40, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, a: BasicFileAttributes): FileVisitResult {
                    if (stop() || out.size >= MOST) return FileVisitResult.TERMINATE
                    if (dir == start) return FileVisitResult.CONTINUE
                    val name = dir.fileName?.toString() ?: return FileVisitResult.SKIP_SUBTREE
                    if (dir == android || name.startsWith(Moves.PART) || name == Trash.DIR) return FileVisitResult.SKIP_SUBTREE
                    if (!showHidden && name.startsWith(".")) return FileVisitResult.SKIP_SUBTREE
                    out.add(Item(dir.toFile(), name, true, 0L, a.lastModifiedTime().toMillis(), Kind.FOLDER))
                    return FileVisitResult.CONTINUE
                }
                override fun visitFile(file: Path, a: BasicFileAttributes): FileVisitResult {
                    val name = file.fileName?.toString() ?: return FileVisitResult.CONTINUE
                    if (name.startsWith(Moves.PART) || (!showHidden && name.startsWith("."))) return FileVisitResult.CONTINUE
                    if (a.isDirectory) return FileVisitResult.CONTINUE
                    out.add(Item(file.toFile(), name, false, a.size(), a.lastModifiedTime().toMillis(), Kind.of(name)))
                    return FileVisitResult.CONTINUE
                }
                // A folder Android keeps to itself is passed by, not a reason to stop.
                override fun visitFileFailed(file: Path, e: java.io.IOException) = FileVisitResult.CONTINUE
            })
        } catch (e: Exception) {}
        return out
    }

    /**
     * The best [most] of [items] for [query]: the name itself first, then names starting with it, then the
     * rest, a forgiven letter last; among equals folders first, then the newest.
     */
    fun find(items: List<Item>, query: String, most: Int = 300, want: Want = Want()): List<Item> = find(Index(items), query, most, want)!!

    /** What a search is narrowed to: a kind, a size (at least, and under), and when it last changed (since, and before). */
    data class Want(val kind: Kind? = null, val atLeast: Long = 0L, val under: Long = Long.MAX_VALUE, val since: Long = 0L, val before: Long = Long.MAX_VALUE) {
        private val sized get() = atLeast > 0L || under != Long.MAX_VALUE
        val any get() = kind == null && !sized && since == 0L && before == Long.MAX_VALUE
        fun has(it: Item): Boolean = (kind == null || it.kind == kind) && it.modified >= since && it.modified < before &&
            // A folder's own size isn't known, so asking for a size leaves folders out.
            (!sized || (!it.dir && it.size >= atLeast && it.size < under))
        /** With nothing typed: the biggest first when a size is asked for, else the newest. */
        val order: Comparator<Item> get() = if (atLeast > 0L) compareByDescending { it.size } else compareByDescending { it.modified }
    }

    /** Names folded once, so each letter typed looks through them quickly. */
    class Index(val items: List<Item>) {
        val folded = Array(items.size) { Search.fold(items[it].name) }
    }

    /** As above, over an [Index]; null if [stop] says a newer search came along first. */
    fun find(index: Index, query: String, most: Int = 300, want: Want = Want(), stop: () -> Boolean = { false }): List<Item>? {
        val ws = Search.words(query)
        // Nothing typed, but narrowed: everything that fits.
        if (ws.isEmpty()) return if (want.any) emptyList() else index.items.filter { want.has(it) }.sortedWith(want.order).take(most)
        val whole = Search.fold(query.trim())
        val tmp = ArrayList<IntArray>()
        val hits = ArrayList<Pair<Item, Int>>()
        val items = index.items
        for (i in items.indices) {
            if (i and 4095 == 0 && stop()) return null
            if (!want.has(items[i])) continue
            val r = Search.rankOf(index.folded[i], ws, whole, tmp) ?: continue
            hits.add(items[i] to r)
        }
        hits.sortWith(compareBy<Pair<Item, Int>> { it.second }.thenBy { if (it.first.dir) 0 else 1 }.thenByDescending { it.first.modified })
        return hits.take(most).map { it.first }
    }
}
