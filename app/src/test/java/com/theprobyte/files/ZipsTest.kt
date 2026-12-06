package com.theprobyte.files

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun zippedAndUnzippedTheSame() {
        val d = tmp.newFolder("d")
        val trip = File(d, "Trip").also { it.mkdirs() }
        File(trip, "day 1.jpg").writeBytes(ByteArray(300_000) { (it % 97).toByte() })
        File(trip, "notes/plan.txt").also { it.parentFile.mkdirs() }.writeText("Pack light")
        val budget = File(d, "Budget.csv").also { it.writeText("a,b\n1,2\n") }
        val name = Zips.nameFor(listOf(trip, budget), d)
        assertEquals("d.zip", name)
        val zip = File(d, name)
        Zips.zip(listOf(trip, budget), zip) { true }
        assertTrue(zip.isFile)
        val out = File(d, "out")
        val (files, refused) = Zips.unzip(zip, out) { true }
        assertEquals(3, files)
        assertEquals(0, refused)
        assertArrayEquals(File(trip, "day 1.jpg").readBytes(), File(out, "Trip/day 1.jpg").readBytes())
        assertEquals("Pack light", File(out, "Trip/notes/plan.txt").readText())
        assertEquals("a,b\n1,2\n", File(out, "Budget.csv").readText())
        assertTrue(d.list()!!.none { it.startsWith(Moves.PART) })
    }

    @Test fun whatsInsideIsListedWithoutUnzipping() {
        val d = tmp.newFolder("d")
        val zip = File(d, "Trip.zip")
        ZipOutputStream(FileOutputStream(zip)).use { z ->
            for ((n, words) in listOf("Trip/day 1.txt" to "sun", "Trip/notes/plan.txt" to "Pack light", "Budget.csv" to "a,b", "../evil.txt" to "no")) {
                z.putNextEntry(ZipEntry(n)); z.write(words.toByteArray()); z.closeEntry()
            }
        }
        val all = Zips.list(zip)
        // Folders it only implies are there; the one pointing outside isn't.
        assertEquals(setOf("Trip", "Trip/day 1.txt", "Trip/notes", "Trip/notes/plan.txt", "Budget.csv"), all.map { it.path }.toSet())
        assertEquals(setOf("Trip", "Budget.csv"), Zips.inside(all, "").map { it.path }.toSet())
        assertEquals(setOf("Trip/day 1.txt", "Trip/notes"), Zips.inside(all, "Trip").map { it.path }.toSet())
        assertEquals(2 to 13L, Zips.under(all, "Trip"))
        assertEquals(3, Zips.under(all, "").first)
        val out = File(d, "look/plan.txt")
        Zips.one(zip, "Trip/notes/plan.txt", out)
        assertEquals("Pack light", out.readText())
        assertFalse(File(d, "Trip").exists())
    }

    @Test fun oneFilesZipIsNamedAfterIt() {
        val d = tmp.newFolder("d")
        val f = File(d, "Lease.pdf").also { it.writeText("x") }
        assertEquals("Lease.zip", Zips.nameFor(listOf(f), d))
        File(d, "Lease.zip").writeText("taken")
        assertEquals("Lease (2).zip", Zips.nameFor(listOf(f), d))
    }

    @Test fun namesThatPointOutsideAreLeftOut() {
        assertNull(Zips.safe("../../etc/passwd"))
        assertNull(Zips.safe("/sdcard/evil.txt"))
        assertNull(Zips.safe("a/../../b"))
        assertEquals("a/b.txt", Zips.safe("./a//b.txt"))
        val d = tmp.newFolder("d")
        val zip = File(d, "evil.zip")
        ZipOutputStream(FileOutputStream(zip)).use { z ->
            for (n in listOf("../escape.txt", "ok/fine.txt")) { z.putNextEntry(ZipEntry(n)); z.write("x".toByteArray()); z.closeEntry() }
        }
        val (files, refused) = Zips.unzip(zip, File(d, "evil")) { true }
        assertEquals(1, files)
        assertEquals(1, refused)
        assertFalse(File(d, "escape.txt").exists())
        assertTrue(File(d, "evil/ok/fine.txt").isFile)
    }

    @Test fun sameNamesFromDifferentFoldersBothGoIn() {
        val d = tmp.newFolder("d")
        val a = File(d, "Camera/image.jpg").also { it.parentFile.mkdirs(); it.writeText("one") }
        val b = File(d, "Screenshots/image.jpg").also { it.parentFile.mkdirs(); it.writeText("two") }
        val zip = File(d, "photos.zip")
        Zips.zip(listOf(a, b), zip) { true }
        val out = File(d, "out")
        assertEquals(2, Zips.unzip(zip, out) { true }.first)
        assertEquals("one", File(out, "image.jpg").readText())
        assertEquals("two", File(out, "image (2).jpg").readText())
    }

    @Test fun stoppedLeavesNothing() {
        val d = tmp.newFolder("d")
        val big = File(d, "big.bin").also { it.writeBytes(ByteArray(2_000_000) { i -> (i * 31).toByte() }) }
        try { Zips.zip(listOf(big), File(d, "big.zip")) { false } } catch (e: Moves.Stopped) {}
        assertEquals(setOf("big.bin"), d.list()!!.toSet())
    }
}
