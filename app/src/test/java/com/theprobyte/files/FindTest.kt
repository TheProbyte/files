package com.theprobyte.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FindTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun phone(): File {
        val r = tmp.newFolder("phone")
        File(r, "Documents/Taxes 2025").mkdirs()
        File(r, "Download").mkdirs()
        File(r, "Documents/Taxes 2025/Return 2025.pdf").writeText("x")
        File(r, "Documents/Lease 2026 signed.pdf").writeText("x")
        File(r, "Download/Leaflet.pdf").writeText("x")
        File(r, "Download/.secret.txt").writeText("x")
        File(r, "Android/data/app/lease.db").also { it.parentFile.mkdirs() }.writeText("x")
        File(r, ".hidden/lease.txt").also { it.parentFile.mkdirs() }.writeText("x")
        File(r, "Download/${Moves.PART}abc-Lease.pdf").writeText("x")
        return r
    }

    @Test fun walksWhatAPersonWouldSee() {
        val r = phone()
        val names = Names.walk(r, showHidden = false, phoneRoot = r).map { it.name }.toSet()
        assertTrue("Lease 2026 signed.pdf" in names)
        assertTrue("Taxes 2025" in names)
        assertFalse("lease.db" in names)
        assertFalse("lease.txt" in names)
        assertFalse(".secret.txt" in names)
        assertTrue(names.none { it.startsWith(Moves.PART) })
        val all = Names.walk(r, showHidden = true, phoneRoot = r).map { it.name }.toSet()
        assertTrue(".secret.txt" in all && "lease.txt" in all)
        assertFalse("lease.db" in all)
    }

    @Test fun bestFirst() {
        val r = phone()
        val items = Names.walk(r, false, r)
        assertEquals(listOf("Lease 2026 signed.pdf"), Names.find(items, "lease").map { it.name })
        assertEquals(listOf("Leaflet.pdf"), Names.find(items, "leaflet").map { it.name })
        // A letter wrong is forgiven in a word of 5 or more.
        assertEquals("Taxes 2025", Names.find(items, "taxez").first().name)
        // Both match the same way: the folder first.
        assertEquals(listOf("Taxes 2025", "Return 2025.pdf"), Names.find(items, "2025").map { it.name })
        assertTrue(Names.find(items, "  ").isEmpty())
    }

    /** The quick way through every name ranks each one as the careful way does. */
    @Test fun quickRankAgreesWithMatch() {
        val names = listOf("Café receipts.pdf", "Boarding pass LIS-AMS.pdf", "Budget.csv", "Old budget 2024.csv", "Lease.pdf",
            "Leaflet.pdf", "Taxes 2025", "ÉTÉ photos", "über-notes.md", "IMG_20261030_093344.jpg")
        val queries = listOf("cafe", "pass boarding", "bording", "budget", "lase", "taxez", "ete", "uber", "2026", "img 0933", "budget.csv")
        val tmpList = ArrayList<IntArray>()
        for (n in names) for (q in queries) {
            val slow = Search.match(n, q)?.let { Search.rank(it) }
            val quick = Search.rankOf(Search.fold(n), Search.words(q), Search.fold(q.trim()), tmpList)
            assertEquals("$n / $q", slow, quick)
        }
    }

    @Test fun aNewerSearchStopsAnOlderOne() {
        val items = (1..10_000).map { Item(File("/p/file $it.txt"), "file $it.txt", false, 1L, it.toLong(), Kind.DOC) }
        assertEquals(null, Names.find(Names.Index(items), "file") { true })
        assertEquals(300, Names.find(Names.Index(items), "file")!!.size)
    }

    @Test fun narrowedByKindSizeAndDate() {
        fun f(n: String, size: Long, at: Long) = Item(File("/p/$n"), n, false, size, at, Kind.of(n))
        val items = listOf(f("beach.jpg", 3_000_000, 100), f("beach.mp4", 300_000_000, 50), f("party.mp4", 900_000_000, 10),
            Item(File("/p/Beach"), "Beach", true, 0L, 100, Kind.FOLDER))
        assertEquals(listOf("beach.mp4"), Names.find(items, "beach", want = Names.Want(kind = Kind.VIDEO)).map { it.name })
        // Nothing typed: everything that fits, the biggest first when a size is asked for; never a folder.
        assertEquals(listOf("party.mp4", "beach.mp4"), Names.find(items, "", want = Names.Want(atLeast = 100_000_000)).map { it.name })
        assertEquals(listOf("beach.jpg"), Names.find(items, "", want = Names.Want(under = 10_000_000)).map { it.name })
        assertEquals(listOf("beach.jpg", "Beach"), Names.find(items, "", want = Names.Want(since = 60)).map { it.name })
        assertEquals(listOf("party.mp4"), Names.find(items, " ", want = Names.Want(before = 50)).map { it.name })
        assertTrue(Names.find(items, "").isEmpty())
    }
}
