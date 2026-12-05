package com.theprobyte.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NamesTest {
    @Test fun namesInTheOrderAPersonReadsThem() {
        val names = listOf("IMG_10.jpg", "img_2.jpg", "Track 9.mp3", "Track 10.mp3", "Éclair.txt", "eclair 2.txt", "apple", "Zebra", "007 file", "7 file")
        val sorted = names.sortedWith(Order.natural)
        assertEquals(listOf("007 file", "7 file", "apple", "eclair 2.txt", "Éclair.txt", "img_2.jpg", "IMG_10.jpg", "Track 9.mp3", "Track 10.mp3", "Zebra"), sorted)
    }

    @Test fun sortsTurnRoundButFoldersStayFirst() {
        fun item(n: String, size: Long, at: Long, dir: Boolean = false) =
            Item(java.io.File("/x/$n"), n, dir, size, at, if (dir) Kind.FOLDER else Kind.of(n))
        val all = listOf(item("b.jpg", 30, 2), item("a.jpg", 10, 3), item("c.pdf", 10, 1), item("Zips", 0, 9, true))
        fun names(by: Int) = Order.sort(all, by).map { it.name }
        assertEquals(listOf("Zips", "b.jpg", "a.jpg", "c.pdf"), names(Order.BIGGEST))
        // Smallest first; the two the same size still go A to Z.
        assertEquals(listOf("Zips", "a.jpg", "c.pdf", "b.jpg"), names(Order.BIGGEST or Order.FLIP))
        assertEquals(listOf("Zips", "c.pdf", "b.jpg", "a.jpg"), names(Order.NAME or Order.FLIP))
        assertEquals(listOf("Zips", "c.pdf", "b.jpg", "a.jpg"), names(Order.NEWEST or Order.FLIP))
        assertEquals("Smallest", Order.label(Order.BIGGEST or Order.FLIP))
        assertEquals("Oldest", Order.label(Order.NEWEST xor Order.FLIP))
    }

    @Test fun kindsFromTheName() {
        assertEquals(Kind.PHOTO, Kind.of("IMG_20261128.JPG"))
        assertEquals(Kind.VIDEO, Kind.of("trip.mkv"))
        assertEquals(Kind.AUDIO, Kind.of("song.opus"))
        assertEquals(Kind.DOC, Kind.of("Lease.pdf"))
        assertEquals(Kind.DOC, Kind.of("notes.md"))
        assertEquals(Kind.APK, Kind.of("Crate-0.1.9.apk"))
        assertEquals(Kind.ARCHIVE, Kind.of("photos.tar.gz"))
        assertEquals(Kind.OTHER, Kind.of("README"))
        assertEquals(Kind.OTHER, Kind.of("thing.xyz"))
        assertTrue(Kind.isText("build.gradle"))
    }

    @Test fun searchForgivesCaseAccentsAndOneLetter() {
        assertNotNull(Search.match("Café receipts.pdf", "cafe"))
        assertNotNull(Search.match("Boarding pass LIS-AMS.pdf", "pass boarding"))
        // One letter wrong in a long word is forgiven; in a short one it isn't.
        assertNotNull(Search.match("Boarding pass.pdf", "bording"))
        assertNull(Search.match("Lease.pdf", "lase"))
        assertNull(Search.match("Lease.pdf", "tickets"))
        // The name itself ranks above a name that only has it inside.
        val exact = Search.match("Budget.csv", "budget")!!
        val inside = Search.match("Old budget 2024.csv", "budget")!!
        assertTrue(Search.rank(exact) < Search.rank(inside))
        // What's lit is where the word is, in the name as written.
        val m = Search.match("Café receipts.pdf", "receipts")!!
        assertEquals(5, m.lit[0][0]); assertEquals(13, m.lit[0][1])
    }
}
