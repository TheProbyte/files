package com.theprobyte.files

import java.io.File

/** Renaming one file or folder in place, from wherever it's asked (its folder, its details), with Undo. */
object Rename {
    /** What's wrong with [name] as a name, or null if it's a name a file can have. */
    fun check(name: String): String? = when {
        name.isEmpty() -> "It needs a name"
        name == "." || name == ".." -> "That name is kept for Android"
        name.contains('/') || name.contains('\u0000') -> "A name can't have a / in it"
        name.toByteArray().size > 255 -> "That's too long for a name"
        else -> null
    }

    /**
     * Gives [was] the name [name], beside where it is. Says what's wrong, or null once it's done: then
     * [after] hears where it is now (and again, with the old place, if Undo puts it back).
     */
    fun one(host: MainActivity, was: File, name: String, after: (File) -> Unit): String? {
        check(name)?.let { return it }
        if (name == was.name) return null
        val to = File(was.parentFile ?: return "Android didn't let Crate rename it", name)
        return when {
            to.exists() && !to.path.equals(was.path, ignoreCase = true) -> "There's already something called that here"
            !was.renameTo(to) -> "Android didn't let Crate rename it"
            else -> {
                movedPin(host, was, to)
                after(to)
                host.undo.show("Renamed to $name") {
                    // Never over something new that took the old name meanwhile.
                    if (was.exists()) host.note("Something new is called ${was.name} now, so it stays $name")
                    else if (to.renameTo(was)) { movedPin(host, to, was); after(was) }
                }
                null
            }
        }
    }

    /** A pinned folder that's renamed stays pinned. */
    fun movedPin(host: MainActivity, from: File, to: File) {
        val prefs = CrateApp.prefs(host)
        val p = prefs.pinned
        if (from.path in p) prefs.pinned = p.map { if (it == from.path) to.path else it }
    }
}
