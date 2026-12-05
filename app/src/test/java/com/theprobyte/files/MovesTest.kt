package com.theprobyte.files

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MovesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(dir: File, name: String, bytes: Int = 1000): File =
        File(dir, name).also { it.parentFile.mkdirs(); it.writeBytes(ByteArray(bytes) { i -> (i % 251).toByte() }) }

    @Test fun manyRenamedInOrderKeepingTheirEndings() {
        val d = tmp.newFolder()
        val a = file(d, "x.jpg"); val b = file(d, "y.PNG"); val c = File(d, "Trip").also { it.mkdirs() }
        assertEquals(listOf("Beach 0.jpg", "Beach 1.PNG", "Beach 2"), Moves.numbered("Beach", listOf(a, b, c)))
        assertEquals(listOf("Beach 1.jpg", "Beach 2.PNG"), Moves.numbered("Beach 1", listOf(a, b)))
        assertEquals(listOf("IMG_009.jpg", "IMG_010.PNG"), Moves.numbered("IMG_009", listOf(a, b)))
        assertEquals(listOf("trip_0.jpg"), Moves.numbered("trip_", listOf(a)))
        assertEquals(null, Moves.renameAll(listOf(a, b), Moves.numbered("Beach", listOf(a, b))))
        assertTrue(File(d, "Beach 0.jpg").exists()); assertTrue(File(d, "Beach 1.PNG").exists()); assertFalse(a.exists())
        // Two picked files can swap names.
        val p = File(d, "Beach 0.jpg"); val q = File(d, "Beach 1.PNG")
        assertEquals(null, Moves.renameAll(listOf(p, q), listOf("Beach 1.jpg", "Beach 0.PNG")))
        assertEquals(setOf("Beach 1.jpg", "Beach 0.PNG", "Trip"), d.list()!!.toSet())
        // Never over something that wasn't picked: then nothing changes at all.
        val r = File(d, "Beach 1.jpg")
        assertEquals("Trip is already there", Moves.renameAll(listOf(r), listOf("Trip")))
        assertTrue(r.exists())
    }

    @Test fun whatsLeftOutSaysWhy() {
        val d = tmp.newFolder()
        val box = File(d, "Box").also { it.mkdirs() }
        val inBox = file(box, "a.txt")
        val ghost = File(d, "ghost.txt")
        val r = Moves.run(listOf(box, inBox, ghost), box, move = true) { true }
        assertEquals(0, r.made.size)
        assertEquals("1 can't go into itself · 1 already there · 1 was gone", r.why())
        assertEquals(null, Moves.run(listOf(file(d, "b.txt")), box, move = false) { true }.why())
    }

    @Test fun aMoveAcrossDrivesKeepsWhatArrivedMeanwhile() {
        val d = tmp.newFolder()
        val src = File(d, "DCIM").also { it.mkdirs() }
        file(src, "a.jpg"); file(src, "Camera/b.jpg"); file(src, "c.jpg", 500)
        val copy = File(d, "copy")
        Moves.copyWhole(src, copy) { true }
        // While the copy was made, a new photo arrived and one grew.
        file(src, "Camera/new.jpg")
        file(src, "c.jpg", 900)
        assertFalse(Moves.removeCopied(src, copy))
        assertFalse(File(src, "a.jpg").exists())
        assertFalse(File(src, "Camera/b.jpg").exists())
        assertTrue(File(src, "Camera/new.jpg").exists())
        assertTrue(File(src, "c.jpg").exists())
        // With nothing new, it all goes.
        val src2 = File(d, "Music").also { it.mkdirs() }
        file(src2, "x.mp3"); file(src2, "y/z.mp3")
        val copy2 = File(d, "copy2")
        Moves.copyWhole(src2, copy2) { true }
        assertTrue(Moves.removeCopied(src2, copy2))
        assertFalse(src2.exists())
    }

    @Test fun aFreeNameKeepsTheEnding() {
        val d = tmp.newFolder()
        assertEquals("Lease.pdf", Moves.freeName(d, "Lease.pdf"))
        file(d, "Lease.pdf")
        assertEquals("Lease (2).pdf", Moves.freeName(d, "Lease.pdf"))
        file(d, "Lease (2).pdf")
        assertEquals("Lease (3).pdf", Moves.freeName(d, "Lease (2).pdf"))
        file(d, "photos.tar.gz")
        assertEquals("photos (2).tar.gz", Moves.freeName(d, "photos.tar.gz"))
        File(d, "Taxes").mkdir()
        assertEquals("Taxes (2)", Moves.freeName(d, "Taxes"))
    }

    @Test fun aFolderIsCopiedWholeAndTheOriginalStays() {
        val a = tmp.newFolder("a")
        val b = tmp.newFolder("b")
        file(a, "Trip/day 1.jpg", 300_000)
        file(a, "Trip/notes/plan.txt", 50)
        val seen = longArrayOf(0)
        val done = Moves.run(listOf(File(a, "Trip")), b, move = false) { seen[0] += it; true }
        assertEquals(300_050L, seen[0])
        assertEquals(File(b, "Trip"), done.made.single().second)
        assertArrayEquals(File(a, "Trip/day 1.jpg").readBytes(), File(b, "Trip/day 1.jpg").readBytes())
        assertTrue(File(b, "Trip/notes/plan.txt").isFile)
        assertTrue(File(a, "Trip/day 1.jpg").isFile)
        // No part left behind.
        assertTrue(b.list()!!.none { it.startsWith(Moves.PART) })
    }

    @Test fun aSecondCopyGetsANumber() {
        val a = tmp.newFolder("a")
        val src = file(a, "Budget.csv")
        Moves.run(listOf(src), a, move = false) { true }
        assertTrue(File(a, "Budget (2).csv").isFile)
    }

    @Test fun movingIsOneRenameAndCanBeUndone() {
        val a = tmp.newFolder("a")
        val b = tmp.newFolder("b")
        val src = file(a, "Lease.pdf")
        val done = Moves.run(listOf(src), b, move = true) { true }
        assertFalse(src.exists())
        val (from, to) = done.made.single()
        assertTrue(to.isFile)
        assertTrue(to.renameTo(from))
        assertTrue(src.isFile)
    }

    @Test fun stoppedPartWayLeavesNothingHalfDone() {
        val a = tmp.newFolder("a")
        val b = tmp.newFolder("b")
        val first = file(a, "one.bin", 10_000)
        val big = file(a, "two.bin", 2_000_000)
        var bytes = 0L
        try {
            Moves.run(listOf(first, big), b, move = false) { bytes += it; bytes < 600_000 }
            fail("It should have stopped")
        } catch (e: Moves.Partly) {
            // The first was whole, so it stays (and can be undone); the second was never put in place.
            assertEquals(listOf("one.bin"), e.done.made.map { it.second.name })
        }
        assertEquals(setOf("one.bin"), b.list()!!.toSet())
        assertTrue(big.isFile)
    }

    @Test fun aFolderNeverGoesIntoItself() {
        val a = tmp.newFolder("a")
        val inner = File(a, "Trip/inner").also { it.mkdirs() }
        val done = Moves.run(listOf(File(a, "Trip")), inner, move = false) { true }
        assertEquals(1, done.skipped)
        assertTrue(done.made.isEmpty())
        assertTrue(inner.list()!!.isEmpty())
    }
}
