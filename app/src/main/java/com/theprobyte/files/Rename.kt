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
                Pins.moved(host, was, to)
                after(to)
                host.undo.show("Renamed to $name") {
                    // Never over something new that took the old name meanwhile.
                    if (was.exists()) host.note("Something new is called ${was.name} now, so it stays $name")
                    else if (to.renameTo(was)) { Pins.moved(host, to, was); after(was) }
                }
                null
            }
        }
    }
}

/** What's pinned to home: folders and single files, in the order they were pinned. */
object Pins {
    fun has(host: MainActivity, f: File) = f.path in CrateApp.prefs(host).pinned

    fun set(host: MainActivity, f: File, on: Boolean) {
        val prefs = CrateApp.prefs(host)
        val now = prefs.pinned.filter { it != f.path }
        prefs.pinned = if (on) now + f.path else now
        val name = Folders.nameOf(f).let { if (it.length > 24) it.take(12) + "…" + it.takeLast(9) else it }
        host.undo.show(if (on) "$name pinned to home" else "$name unpinned") { set(host, f, !on) }
    }

    /** A menu's row for it: Pin to home, or Unpin from home. */
    fun row(host: MainActivity, f: File, first: () -> Unit = {}): MenuPop.Row {
        val on = has(host, f)
        return MenuPop.Row(if (on) "Unpin from home" else "Pin to home", if (on) Glyphs.G.PIN_FILLED else Glyphs.G.PIN) { first(); set(host, f, !on) }
    }

    /** Something renamed or moved stays pinned (and so does anything pinned inside it); a folder keeps its order too. */
    fun moved(ctx: android.content.Context, from: File, to: File) {
        Music.moved(from, to)
        val prefs = CrateApp.prefs(ctx)
        val p = prefs.pinned
        val a = from.path
        if (p.any { it == a || it.startsWith("$a/") }) prefs.pinned = p.map { if (it == a || it.startsWith("$a/")) to.path + it.removePrefix(a) else it }.distinct()
        prefs.sortMoved(a, to.path)
    }
}
