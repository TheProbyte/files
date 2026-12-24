package com.theprobyte.files

import android.content.Context
import android.content.SharedPreferences

/** Crate's settings: how it looks and feels, how folders are shown, which ones are pinned. No files live here. */
class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.getSharedPreferences("crate_settings", Context.MODE_PRIVATE)

    private fun int(k: String, d: Int) = sp.getInt(k, d)
    private fun bool(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun put(k: String, v: Int) = sp.edit().putInt(k, v).apply()
    private fun put(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()

    /** Look for a newer version every few hours while Crate is open. */
    var autoCheckUpdates: Boolean
        get() = bool("autoCheckUpdates", true)
        set(v) = put("autoCheckUpdates", v)

    /** When it last asked GitHub. */
    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0L)
        set(v) = sp.edit().putLong("lastUpdateCheck", v).apply()

    /** 0 = off, 1 = one buzz, 2 = stronger. */
    var haptics: Int
        get() = int("haptics", 1)
        set(v) = put("haptics", v)

    /** Pure black behind everything instead of Bloom's warm near-black. */
    var pureBlack: Boolean
        get() = bool("pureBlack", false)
        set(v) = put("pureBlack", v)

    /** The titles' font: one of [Fonts.NAMES]. */
    var appFont: Int
        get() = int("appFont", 0)
        set(v) = put("appFont", v)

    /** Colours from a photo you picked (Settings › Look), instead of Bloom's. */
    var wallColors: Boolean
        get() = bool("wallColors", false)
        set(v) = put("wallColors", v)

    var wallPhotoColors: IntArray?
        get() = sp.getString("wallPhoto", null)?.split(',')?.mapNotNull { it.toLongOrNull(16)?.toInt() }
            ?.takeIf { it.size >= 4 }?.toIntArray()
        set(v) = sp.edit().putString("wallPhoto", v?.joinToString(",") { Integer.toHexString(it) }).apply()

    /** Things scroll under a frosted dock (on), or a plain one (off, a little lighter to draw). */
    var frostedDock: Boolean
        get() = bool("frostedDock", true)
        set(v) = put("frostedDock", v)

    /** Folders as a grid of tiles (on) or lines (off). */
    var grid: Boolean
        get() = bool("grid", false)
        set(v) = put("grid", v)

    /** How folders are ordered: one of [Order]'s. */
    var sort: Int
        get() = int("sort", 0)
        set(v) = put("sort", v)

    /** A folder's own order, by its path (or a kind's page, by its name), where it isn't the usual one. */
    private var own: Map<String, Int>? = null
    private fun owns(): Map<String, Int> = own ?: (sp.getString("sorts", "") ?: "").split('\n').mapNotNull { l ->
        val i = l.indexOf(' ')
        if (i <= 0) null else l.substring(0, i).toIntOrNull()?.let { l.substring(i + 1) to it }
    }.toMap(LinkedHashMap()).also { own = it }
    private fun setOwns(m: Map<String, Int>) {
        // The oldest are let go past 400: a folder nobody's opened in years.
        val keep = if (m.size > 400) m.entries.drop(m.size - 400).associate { it.toPair() } else m
        own = keep
        sp.edit().putString("sorts", keep.entries.joinToString("\n") { "${it.value} ${it.key}" }).apply()
    }
    fun sortOf(key: String): Int = owns()[key] ?: sort
    fun hasOwnSort(key: String) = key in owns()
    fun setSort(key: String, by: Int) = setOwns(LinkedHashMap(owns()).also { it.remove(key); if (by != sort) it[key] = by })
    /** [by] for every folder: their own orders are forgotten; how it was, to undo it. */
    fun sortAll(by: Int): () -> Unit {
        val was = owns()
        val usual = sort
        sort = by
        setOwns(emptyMap())
        return { sort = usual; setOwns(was) }
    }
    /** A folder renamed or moved keeps its order (and the folders in it theirs). */
    fun sortMoved(from: String, to: String) {
        if (owns().keys.none { it == from || it.startsWith("$from/") }) return
        setOwns(owns().entries.associate { (k, v) -> (if (k == from || k.startsWith("$from/")) to + k.removePrefix(from) else k) to v })
    }

    /** Whether it's been said that a sort is that folder's alone. */
    var saidSort: Boolean
        get() = bool("saidSort", false)
        set(v) = put("saidSort", v)

    /** Each line's date on its right (Settings › Look). */
    var dates: Boolean
        get() = bool("dates", false)
        set(v) = put("dates", v)

    /** Files and folders whose names start with a dot. */
    var showHidden: Boolean
        get() = bool("showHidden", false)
        set(v) = put("showHidden", v)

    /** Files you told Tidy up to keep (their paths): it doesn't suggest them again. */
    var wanted: Set<String>
        get() = (sp.getString("wanted", "") ?: "").split('\n').filter { it.isNotEmpty() }.toSet()
        set(v) = sp.edit().putString("wanted", v.joinToString("\n")).apply()

    /** Google Drive: what keeps Crate signed in (sealed with the phone's Keystore key, see Drive), whose Drive it is,
     *  and a sign-in waiting for Google's answer. */
    var driveSeal: String
        get() = sp.getString("driveSeal", "") ?: ""
        set(v) = sp.edit().putString("driveSeal", v).apply()
    var driveEmail: String
        get() = sp.getString("driveEmail", "") ?: ""
        set(v) = sp.edit().putString("driveEmail", v).apply()
    var drivePending: String
        get() = sp.getString("drivePending", "") ?: ""
        set(v) = sp.edit().putString("drivePending", v).commit().let { }

    /** Folders and files pinned to the home screen, in the order you pinned them (their paths). */
    var pinned: List<String>
        get() = (sp.getString("pinned", "") ?: "").split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("pinned", v.joinToString("\n")).apply()

    /** Where files were last copied or moved to, newest first: offered first the next time. */
    var places: List<String>
        get() = (sp.getString("places", "") ?: "").split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("places", v.joinToString("\n")).apply()

    /** Folders the Back up sheet copies to a card (the camera's to start with). */
    var backups: List<String>
        get() = (sp.getString("backups", null) ?: java.io.File(Folders.root, "DCIM").path).split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("backups", v.joinToString("\n")).apply()

    /** When the phone was last backed up to a drive (told apart by the folder Android gives it), or 0. */
    fun backedUp(drive: String): Long = sp.getLong("backedUp/$drive", 0L)
    fun backedUpNow(drive: String) = sp.edit().putLong("backedUp/$drive", System.currentTimeMillis()).apply()

    /** Whether Crate has asked to show long copies in the shade (once, before the first long one). */
    var askedNotify: Boolean
        get() = bool("askedNotify", false)
        set(v) = put("askedNotify", v)

    /** Folders a copy or move was writing into when Crate last stopped: its hidden parts are swept from them. */
    var partsIn: List<String>
        get() = (sp.getString("partsIn", "") ?: "").split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("partsIn", v.joinToString("\n")).commit().let { }

    /** A small meter at the top saying how smooth the last few seconds were (Settings › Help). */
    var showSmoothness: Boolean
        get() = bool("smoothness", false)
        set(v) = put("smoothness", v)
}
