package com.theprobyte.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class TidyTest {
    @get:Rule val tmp = TemporaryFolder()
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L

    private val noApps = object : Tidy.Apps {
        override fun installed(pkg: String) = pkg == "com.here"
        override fun apkOf(f: File): Pair<String, Long>? = when (f.name) { "here.apk" -> "com.here" to 5L; "newer.apk" -> "com.here" to 9L; else -> null }
        override fun versionOf(pkg: String): Long? = if (pkg == "com.here") 7L else null
    }

    private fun item(f: File, at: Long = now) = Item(f, f.name, f.isDirectory, f.length(), at, Kind.of(f.name))
    private fun file(root: File, path: String, bytes: Int = 5000, fill: Int = 1) =
        File(root, path).also { it.parentFile.mkdirs(); it.writeBytes(ByteArray(bytes) { fill.toByte() }) }

    @Test fun copiesKeepTheCameraOneAndOnlyTrueCopiesCount() {
        val root = tmp.newFolder("phone")
        val cam = file(root, "DCIM/Camera/IMG_1.jpg")
        val dl = file(root, "Download/IMG_1.jpg")
        val other = file(root, "Download/IMG_2.jpg", fill = 2) // same size, different bytes
        val small = file(root, "a.txt", 10); file(root, "b.txt", 10)
        val found = Tidy.find(Tidy.Chore.DUPLICATES, listOf(item(dl, now - 9 * day), item(cam), item(other), item(small)), root, noApps, now)
        val b = found.bunches.single()
        assertTrue(b.oneStays)
        assertEquals(cam, b.picks.single { !it.go }.file)
        assertEquals(dl, b.picks.single { it.go }.file)
        assertEquals(5000L, found.goBytes)
    }

    @Test fun filesYouKeptAreNotSuggestedAgain() {
        val root = tmp.newFolder("phone")
        val a = file(root, "Pictures/Screenshots/a.png")
        val b = file(root, "Pictures/Screenshots/b.png", fill = 2)
        val shots = listOf(item(a, now - 40 * day), item(b, now - 41 * day))
        assertEquals(2, Tidy.find(Tidy.Chore.SCREENSHOTS, shots, root, noApps, now).picks.size)
        val one = Tidy.find(Tidy.Chore.SCREENSHOTS, shots, root, noApps, now, wanted = setOf(a.path))
        assertEquals(listOf(b), one.picks.map { it.file })
        assertTrue(Tidy.find(Tidy.Chore.SCREENSHOTS, shots, root, noApps, now, wanted = setOf(a.path, b.path)).empty)

        // A copy kept for good: with no other copy left to go, the bunch isn't suggested; the camera's own one can't be "kept".
        val cam = file(root, "DCIM/Camera/IMG_1.jpg", fill = 3)
        val dl = file(root, "Download/IMG_1.jpg", fill = 3)
        val copies = listOf(item(cam), item(dl, now - day))
        assertTrue(Tidy.find(Tidy.Chore.DUPLICATES, copies, root, noApps, now, wanted = setOf(dl.path)).empty)
        assertEquals(2, Tidy.find(Tidy.Chore.DUPLICATES, copies, root, noApps, now, wanted = setOf(cam.path)).picks.size)
    }

    @Test fun appFilesGoOnlyWhenThatVersionOrNewerIsInstalled() {
        val root = tmp.newFolder("phone")
        val a = file(root, "Download/here.apk")
        val b = file(root, "Download/newer.apk")
        val c = file(root, "Download/gone.apk")
        val found = Tidy.find(Tidy.Chore.APKS, listOf(item(a), item(b), item(c)), root, noApps, now)
        assertEquals(listOf(a), found.picks.map { it.file })
    }

    @Test fun screenshotsOlderThanAMonthByMonth() {
        val root = tmp.newFolder("phone")
        val old = file(root, "Pictures/Screenshots/Screenshot_1.png")
        val new = file(root, "Pictures/Screenshots/Screenshot_2.png")
        val found = Tidy.find(Tidy.Chore.SCREENSHOTS, listOf(item(old, now - 40 * day), item(new, now - 3 * day)), root, noApps, now)
        assertEquals(listOf(old), found.picks.map { it.file })
        assertTrue(found.picks.all { it.go })
    }

    @Test fun bigOldVideosAreFoundButNotPicked() {
        val root = tmp.newFolder("phone")
        val v = File(root, "Movies/Wedding.mp4").also { it.parentFile.mkdirs(); java.io.RandomAccessFile(it, "rw").use { r -> r.setLength(150_000_000L) } }
        val found = Tidy.find(Tidy.Chore.BIG_VIDEOS, listOf(item(v, now - 400 * day)), root, noApps, now)
        assertEquals(1, found.keepCount)
        assertEquals(0, found.goCount)
    }

    @Test fun aZipGoesOnlyWhenEverythingInItIsBeside() {
        val root = tmp.newFolder("phone")
        val z = File(root, "Download/Trip.zip").also { it.parentFile.mkdirs() }
        ZipOutputStream(z.outputStream()).use { o ->
            for (n in listOf("a.txt", "in/b.txt")) { o.putNextEntry(ZipEntry(n)); o.write(n.toByteArray()); o.closeEntry() }
        }
        val dir = File(root, "Download/Trip")
        File(dir, "a.txt").also { it.parentFile.mkdirs(); it.writeText("a.txt") }
        assertTrue(Tidy.find(Tidy.Chore.UNZIPPED, listOf(item(z)), root, noApps, now).empty)
        File(dir, "in/b.txt").also { it.parentFile.mkdirs(); it.writeText("in/b.txt") }
        assertEquals(listOf(z), Tidy.find(Tidy.Chore.UNZIPPED, listOf(item(z)), root, noApps, now).picks.map { it.file })
        // Changed since (another size): it isn't the same any more, so the zip stays.
        File(dir, "a.txt").writeText("changed since")
        assertTrue(Tidy.find(Tidy.Chore.UNZIPPED, listOf(item(z)), root, noApps, now).empty)
    }

    @Test fun emptyFoldersTopmostOnlyAndAndroidsOwnStay() {
        val root = tmp.newFolder("phone")
        File(root, "Old/empty/deeper").mkdirs()
        File(root, "Movies").mkdirs()                 // Android's own: stays
        File(root, "Music/Podcasts").mkdirs()         // inside Android's own: said
        File(root, "Notes/.nomedia").also { it.parentFile.mkdirs(); it.writeText("") } // a hidden file is something
        file(root, "Docs/a.txt"); File(root, "Docs/nothing").mkdirs()
        File(root, "Android/media/x").mkdirs()        // never looked in
        val found = Tidy.find(Tidy.Chore.EMPTY, emptyList(), root, noApps, now).picks.map { it.file.path.removePrefix(root.path + "/") }.sorted()
        assertEquals(listOf("Docs/nothing", "Music/Podcasts", "Old"), found)
    }

    @Test fun chatMediaPicksOnlyCopiesOfWhatYouSent() {
        val root = tmp.newFolder("phone")
        val got = file(root, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/IMG-1.jpg")
        val sent = file(root, "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/IMG-2.jpg")
        file(root, "Android/media/com.whatsapp/WhatsApp/Media/.Statuses/s.jpg")
        val found = Tidy.find(Tidy.Chore.CHAT, emptyList(), root, noApps, now)
        assertEquals("WhatsApp Images", found.bunches.single().title)
        assertEquals(listOf(sent), found.picks.filter { it.go }.map { it.file })
        assertEquals(listOf(got), found.picks.filter { !it.go }.map { it.file })
    }

    @Test fun leftoversAreFoldersOfAppsNoLongerHere() {
        val root = tmp.newFolder("phone")
        file(root, "Android/media/com.gone/x.bin")
        file(root, "Android/media/com.here/y.bin")
        val found = Tidy.find(Tidy.Chore.LEFTOVERS, emptyList(), root, noApps, now)
        assertEquals(listOf("com.gone"), found.picks.map { it.file.name })
        assertEquals(5000L, found.goBytes)
    }

    @Test fun burstsKeepTheCoverOrTheBiggest() {
        val root = tmp.newFolder("phone")
        val named = (0..2).map { file(root, "DCIM/Camera/PXL_1_BURST00${it}${if (it == 1) "_COVER" else ""}.jpg") }
        val quick = (0..3).map { i -> file(root, "DCIM/Camera/IMG_$i.jpg", 4000 + i) }
        val apart = file(root, "DCIM/Camera/IMG_later.jpg")
        val items = named.map { item(it) } + quick.mapIndexed { i, f -> item(f, now + 10 * day + i * 400L) } + item(apart, now + 20 * day)
        val found = Tidy.find(Tidy.Chore.BURSTS, items, root, noApps, now)
        assertEquals(2, found.bunches.size)
        val kept = found.picks.filter { !it.go }.map { it.file.name }.sorted()
        assertEquals(listOf("IMG_3.jpg", "PXL_1_BURST001_COVER.jpg"), kept)
        assertFalse(found.picks.any { it.file == apart })
    }
}
