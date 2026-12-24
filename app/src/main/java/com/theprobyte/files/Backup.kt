package com.theprobyte.files

import java.io.File
import java.io.IOException

/**
 * Backing folders up to a drive: only what isn't there yet, or has changed since, laid out as it is on the
 * phone. Nothing on the drive is ever taken away: a file deleted on the phone stays in its backup, and one that
 * changed has its older copy set aside first. Plain JVM, tested in `BackupTest`.
 */
object Backup {
    /** The folder it makes on the drive. */
    const val DIR = "Crate backup"

    /** What one backup would do: each new or changed file and where it goes, their size, and how many are there already. */
    class Plan(val copies: List<Pair<File, File>>, val bytes: Long, val have: Int)

    /** Looks through [from] (folders under [root]) against what's in [into]. Hidden things and the Android folder are left out. */
    fun plan(from: List<File>, root: File, into: File, stop: () -> Boolean = { false }): Plan {
        val copies = ArrayList<Pair<File, File>>()
        var bytes = 0L
        var have = 0
        val done = HashSet<String>()
        val android = File(root, "Android").path
        fun look(dir: File, to: File) {
            // A folder picked twice (or inside another one picked) is looked through once.
            if (stop() || dir.path == android || !done.add(dir.path)) return
            // What's there by name, listed once: asking a card about each file in turn is slow.
            val there = HashMap<String, File>()
            to.listFiles()?.forEach { there[it.name] = it }
            for (f in dir.listFiles() ?: return) {
                if (f.name.startsWith(".")) continue
                if (f.isDirectory) look(f, File(to, f.name))
                else {
                    val b = there[f.name]
                    if (b != null && same(f.length(), f.lastModified(), b.length(), b.lastModified())) have++
                    else { copies.add(f to File(to, f.name)); bytes += f.length() }
                }
            }
        }
        for (d in from) look(d, if (d.path == root.path) into else File(into, d.path.removePrefix(root.path + "/")))
        return Plan(copies, bytes, have)
    }

    /**
     * Whether a file and its backup are the same: the same size, and not changed since. Cards keep dates to 2
     * seconds, and in local time, so the same date can read some whole quarter hours off after a trip: that's
     * still the same file.
     */
    fun same(size: Long, at: Long, backSize: Long, backAt: Long): Boolean {
        if (size != backSize) return false
        val later = at - backAt
        if (later <= 2_000L) return true
        val off = later % QUARTER
        return later <= 26 * 4 * QUARTER && (off <= 2_000L || off >= QUARTER - 2_000L)
    }
    private const val QUARTER = 15 * 60_000L

    /** How it went: how many were copied, how many couldn't be read (gone meanwhile), and what stopped it. */
    class Did(val copied: Int, val left: Int, val wrong: IOException?)

    /** Copies what [plan] says. [aside] sets an older copy aside (null if it couldn't, and then it's kept beside the new one). */
    fun run(plan: Plan, aside: (File) -> (() -> Unit)?, step: (Long) -> Boolean): Did {
        var n = 0
        var left = 0
        for ((src, dest) in plan.copies) {
            if (!src.isFile) { left++; continue }
            var back: (() -> Unit)? = null
            try {
                val dir = dest.parentFile ?: continue
                if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) throw IOException("Couldn't make a folder")
                Moves.copyWhole(src, dest, { back = aside(dest); !dest.exists() }, step)
                n++
            } catch (e: IOException) {
                back?.invoke()
                return Did(n, left, e)
            }
        }
        return Did(n, left, null)
    }
}
