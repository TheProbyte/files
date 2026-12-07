package com.theprobyte.files

import org.junit.Assert.assertEquals
import org.junit.Test

/** Names another app gives a file it opens in Crate: kept as they are, unless a file name can't hold them. */
class OpenedTest {
    @Test fun plainNamesStay() {
        assertEquals("Lease 2026 signed.pdf", Opened.safeName("Lease 2026 signed.pdf"))
        assertEquals("Café menu.jpg", Opened.safeName("Café menu.jpg"))
    }

    @Test fun nothingOutsideItsFolder() {
        assertEquals("passwd", Opened.safeName("../../etc/passwd"))
        assertEquals("x.pdf", Opened.safeName("a/b/x.pdf"))
        assertEquals("secret", Opened.safeName("..secret"))
    }

    @Test fun marksAFileNameCantHold() {
        assertEquals("a b c.txt", Opened.safeName("a:b*c.txt"))
        assertEquals("line break.txt", Opened.safeName("line\nbreak.txt"))
    }

    @Test fun neverEmpty() {
        assertEquals("File", Opened.safeName(null))
        assertEquals("File", Opened.safeName(""))
        assertEquals("File", Opened.safeName("..."))
        assertEquals("File", Opened.safeName("dir/"))
    }

    @Test fun longNamesCut() {
        assertEquals(120, Opened.safeName("x".repeat(300)).length)
    }
}
