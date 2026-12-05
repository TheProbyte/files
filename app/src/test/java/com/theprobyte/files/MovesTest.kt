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
