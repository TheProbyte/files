package com.theprobyte.files

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files

class WordsTest {
    private fun dir() = Files.createTempDirectory("crate").toFile().apply { deleteOnExit() }

    @Test fun comesBackAsItWas() {
        for (s in listOf("", "one\ntwo\n", "one\r\ntwo\r\n", "\uFEFFcafé\r\nnaïve", "\uFEFFplain")) {
            val b = s.toByteArray()
            val w = Words.of(b)!!
            assertArrayEquals(s, b, w.bytes(w.text))
            assertFalse(w.text.contains('\r'))
        }
        val w = Words.of("a\r\nb\r\n".toByteArray())!!
        assertEquals("a\r\nb\r\nc\r\n", String(w.bytes("a\nb\nc\n")))
    }

    @Test fun leavesWhatItCouldSpoil() {
        assertNull(Words.of(byteArrayOf(0x63, 0x61, 0x66, 0xE9.toByte())))   // Latin-1 "café"
        assertNull(Words.of(byteArrayOf(0x61, 0, 0x62)))
        assertNull(Words.of("a\r\nb\nc".toByteArray()))
        assertNull(Words.of("a\rb".toByteArray()))
    }

    @Test fun writesWhole() {
        val d = dir()
        val f = java.io.File(d, "Ideas.md").apply { writeText("before") }
        Words.write(f, "after".toByteArray())
        assertEquals("after", f.readText())
        assertEquals(listOf("Ideas.md"), d.list()!!.toList())
    }

    @Test fun takesInWhatIsShared() {
        val d = dir()
        java.io.File(d, "Photo.jpg").writeText("mine")
        val at = Moves.takeIn(ByteArrayInputStream("theirs".toByteArray()), d, "Photo.jpg") { true }
        assertEquals("Photo (2).jpg", at.name)
        assertEquals("mine", java.io.File(d, "Photo.jpg").readText())
        // Cut short, or stopped: nothing left behind.
        val bad = object : InputStream() { var n = 0; override fun read(): Int = if (n++ < 10) 65 else throw IOException("gone") }
        try { Moves.takeIn(bad, d, "Song.mp3") { true }; fail() } catch (e: IOException) {}
        try { Moves.takeIn(ByteArrayInputStream(ByteArray(9)), d, "Song.mp3") { false }; fail() } catch (e: Moves.Stopped) {}
        assertEquals(setOf("Photo.jpg", "Photo (2).jpg"), d.list()!!.toSet())
    }

    @Test fun sharedWordsGetAName() {
        assertEquals("Shopping.txt", Saved.nameFor("milk\neggs", "Shopping"))
        assertEquals("milk.txt", Saved.nameFor("\n\nmilk\neggs", null))
        assertEquals("example.com lemon-tart.txt", Saved.nameFor("https://www.example.com/lemon-tart", null))
        assertEquals("Words.txt", Saved.nameFor("...", null))
        assertTrue(Saved.nameFor("word ".repeat(40), null).length < 56)
    }
}
