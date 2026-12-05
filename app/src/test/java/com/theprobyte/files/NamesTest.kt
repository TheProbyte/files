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
