package com.theprobyte.files

import android.app.AppOpsManager
import android.app.usage.StorageStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import java.io.File

/** One app you installed: how much room it takes and, with Usage access, when you last opened it. */
class AppInfo(
    val pkg: String,
    val label: String,
    /** The app itself (and its updates). */
    val app: Long,
    /** What it keeps (its cache counted in), or -1 if Android won't say without Usage access. */
    val data: Long,
    /** What it keeps that it can make again (part of [data]). */
    val cache: Long,
    /** When it was last opened, 0 if not in the last year, or -1 if Android won't say. */
    val lastUsed: Long,
    val installed: Long,
) {
    val total get() = app + data.coerceAtLeast(0L)
    /** What it keeps that isn't cache: sign-ins, downloads, settings, its own files. */
    val kept get() = (data - cache).coerceAtLeast(0L)
}

/**
 * The apps on the phone, read on the phone: names, sizes, when each was last opened. Sizes of what an app
 * keeps and when it was opened need Usage access (asked for kindly, never needed); without it, just the apps
 * themselves. Removing one goes through Android's own uninstaller, which asks first.
 */
object Apps {
    private const val DAY = 86_400_000L

    /** Whether Crate may read each app's data size and when it was opened (Settings › Usage access). */
    fun usageAllowed(ctx: Context): Boolean = try {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) { false }

    /** Android's Usage access page, at Crate's switch if it can. */
    fun askUsage(a: MainActivity) {
        try { a.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:" + a.packageName))) }
        catch (e: Exception) { a.launchOutside(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
    }

    /** Every app you installed (not Android's own, not Crate), biggest first. Slow: off the main thread. */
    fun read(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val allowed = usageAllowed(ctx)
        val stats = if (allowed) ctx.getSystemService(StorageStatsManager::class.java) else null
        val used = if (allowed) lastUsed(ctx) else emptyMap()
        val user = Process.myUserHandle()
        val out = ArrayList<AppInfo>()
        val apps = try { pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0)) } catch (e: Exception) { emptyList() }
        for (ai in apps) {
            if (ai.flags and ApplicationInfo.FLAG_SYSTEM != 0 || ai.packageName == ctx.packageName) continue
            val label = try { pm.getApplicationLabel(ai).toString() } catch (e: Exception) { ai.packageName }
            val installed = try { pm.getPackageInfo(ai.packageName, PackageManager.PackageInfoFlags.of(0)).firstInstallTime } catch (e: Exception) { 0L }
            val s = try { stats?.queryStatsForPackage(StorageManager.UUID_DEFAULT, ai.packageName, user) } catch (e: Exception) { null }
            val app = s?.appBytes ?: apkBytes(ai)
            out.add(AppInfo(ai.packageName, label, app, s?.dataBytes ?: -1L, s?.cacheBytes ?: 0L,
                if (allowed) used[ai.packageName] ?: 0L else -1L, installed))
        }
        out.sortByDescending { it.total }
        return out
    }

    /** The app's own files (without Usage access, that's all Android lets anyone count). */
    private fun apkBytes(ai: ApplicationInfo): Long =
        (listOfNotNull(ai.sourceDir) + ai.splitSourceDirs.orEmpty()).sumOf { File(it).length() }

    /** When each app was last in front, over the last year. */
    private fun lastUsed(ctx: Context): Map<String, Long> = try {
        val now = System.currentTimeMillis()
        val um = ctx.getSystemService(UsageStatsManager::class.java)
        um.queryAndAggregateUsageStats(now - 365 * DAY, now).mapValues { (_, u) -> u.lastTimeUsed.coerceAtLeast(0L) }
    } catch (e: Exception) { emptyMap() }

    /** The app's own icon, read off the main thread (its mark is made from it: [AppMarks]). */
    fun icon(ctx: Context, pkg: String): android.graphics.drawable.Drawable? =
        try { ctx.packageManager.getApplicationIcon(pkg) } catch (e: Exception) { null }

    /**
     * Android's own "clear every app's cache" (it asks first): open to Crate because it has All files
     * access. Each app's cache is what it can make again; nothing it keeps, no sign-ins, goes.
     */
    fun clearCaches(a: MainActivity): Boolean = try {
        @Suppress("DEPRECATION")
        a.startActivityForResult(Intent(StorageManager.ACTION_CLEAR_APP_CACHE), 41)
        true
    } catch (e: Exception) { false }

    /** Whether [pkg] is still on the phone (after Android's uninstaller has been). */
    fun there(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0)); true
    } catch (e: Exception) { false }

    /** Android's own uninstaller for [pkg]: it asks before it removes anything. */
    fun uninstall(a: MainActivity, pkg: String) {
        @Suppress("DEPRECATION")
        a.launchOutside(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
    }

    /** Android's page for the app (force stop, its storage, notifications). */
    fun info(a: MainActivity, pkg: String) = a.launchOutside(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))

    fun open(a: MainActivity, pkg: String) {
        val i = a.packageManager.getLaunchIntentForPackage(pkg)
        if (i == null) a.note("That one has nothing to open") else a.launchOutside(i)
    }

    /** When it was last opened, in words ("Opened today", "Not opened in 5 months"); null if Android won't say. */
    fun said(it: AppInfo, now: Long = System.currentTimeMillis()): String? {
        if (it.lastUsed < 0L) return null
        val since = if (it.lastUsed > 0L) it.lastUsed else return if (now - it.installed > 365 * DAY) "Not opened in a year" else "Not opened yet"
        val days = ((now - since) / DAY).toInt()
        return when {
            days < 1 -> "Opened today"
            days < 2 -> "Opened yesterday"
            days < 30 -> "Opened $days days ago"
            days < 60 -> "Not opened in a month"
            days < 365 -> "Not opened in ${days / 30} months"
            else -> "Not opened in a year"
        }
    }

    /** Not opened in 3 months or more: worth a look when making room. */
    fun idle(it: AppInfo, now: Long = System.currentTimeMillis()): Boolean =
        it.lastUsed >= 0L && (if (it.lastUsed == 0L) now - it.installed > 90 * DAY else now - it.lastUsed > 90 * DAY)
}
