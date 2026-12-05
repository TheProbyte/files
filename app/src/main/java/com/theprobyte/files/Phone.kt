package com.theprobyte.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.Settings

/**
 * "All files access": Android's own page where you allow Crate to see every file. Crate never asks for
 * more than this, and has no internet, so what it sees stays on the phone.
 */
object Access {
    fun granted(): Boolean = try { Environment.isExternalStorageManager() } catch (e: Exception) { false }

    /** Opens Android's page for Crate's switch (or the list of apps, if that page isn't there). */
    fun ask(a: MainActivity) {
        val mine = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + a.packageName))
        try { a.startActivity(mine) } catch (e: Exception) {
            a.launchOutside(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
        }
    }
}

/** How much room the phone has: all of it, and what's free. */
class Room(val total: Long, val free: Long) {
    val used get() = (total - free).coerceAtLeast(0L)
    /** How full, 0 to 1. */
    val usedK get() = if (total <= 0L) 0f else used.toFloat() / total

    companion object {
        /** The phone's own storage, as Android counts it for the files you see. */
        fun now(): Room = try {
            val s = StatFs(Environment.getExternalStorageDirectory().path)
            Room(s.totalBytes, s.availableBytes)
        } catch (e: Exception) { Room(0L, 0L) }
    }
}

/** Sizes in words, as the phone's own Settings writes them (1000s, not 1024s). */
object Sizes {
    fun words(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L).toDouble()
        return when {
            b < 1000 -> "${bytes.coerceAtLeast(0L)} B"
            b < 1000_000 -> one(b / 1000) + " kB"
            b < 1000_000_000 -> one(b / 1000_000) + " MB"
            b < 1000_000_000_000 -> one(b / 1000_000_000) + " GB"
            else -> one(b / 1000_000_000_000) + " TB"
        }
    }

    /** One decimal under 100 (2.4, 18.6), none above (240); never "2.0". */
    private fun one(v: Double): String {
        if (v >= 100) return Math.round(v).toString()
        val r = Math.round(v * 10) / 10.0
        return if (r == Math.floor(r)) r.toLong().toString() else r.toString()
    }
}

/**
 * Updates without internet: the newest release opens in your browser (Crate can't look by itself).
 * Android only installs a build signed with Crate's own key over this one.
 */
object Updates {
    const val LATEST = "https://github.com/TheProbyte/files/releases/latest"
    const val ALL = "https://github.com/TheProbyte/files/releases"

    fun installedAt(ctx: Context): Long = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
    } catch (e: Exception) { 0L }
}
