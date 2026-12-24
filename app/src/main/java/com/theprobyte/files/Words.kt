package com.theprobyte.files

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * A text file's words, for changing them: read only if it's plain UTF-8 through and through (so nothing in it
 * can come back spoiled), and written back the way it was: the same line endings, the same mark at the start if
 * it had one, whole or not at all. Plain JVM, tested in WordsTest.
 */
class Words(val text: String, val crlf: Boolean, val mark: Boolean) {
    /** [t] as the file would hold it. */
    fun bytes(t: String): ByteArray {
        val out = ByteArrayOutputStream(t.length + 16)
        if (mark) out.write(MARK)
        out.write((if (crlf) t.replace("\r\n", "\n").replace("\n", "\r\n") else t).toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }

    companion object {
        private val MARK = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

        /** The words in [b], or null if they aren't plain UTF-8 (an older encoding, or not words at all). */
        fun of(b: ByteArray): Words? {
            val mark = b.size >= 3 && b[0] == MARK[0] && b[1] == MARK[1] && b[2] == MARK[2]
            val s = try {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(if (mark) ByteBuffer.wrap(b, 3, b.size - 3) else ByteBuffer.wrap(b)).toString()
            } catch (e: java.nio.charset.CharacterCodingException) { return null }
            if (s.indexOf('\u0000') >= 0) return null
            val pairs = Regex("\r\n").findAll(s).count()
            // Mixed endings, or old Mac ones, can't be put back as they were from plain lines: left alone.
            if (s.count { it == '\r' } != pairs || (pairs > 0 && s.count { it == '\n' } != pairs)) return null
            return Words(if (pairs > 0) s.replace("\r\n", "\n") else s, pairs > 0, mark)
        }

        /** Puts [b] in [f]'s place: written beside it whole, then renamed over it. */
        fun write(f: File, b: ByteArray) {
            val dir = f.parentFile ?: throw IOException("Nowhere to put it")
            val part = File(dir, Moves.PART + System.nanoTime().toString(36) + "-" + f.name.take(80))
            try {
                part.outputStream().use { o -> o.write(b); o.fd.sync() }
                if (!part.renameTo(f)) throw IOException("Couldn't put it in place")
            } catch (e: IOException) { part.delete(); throw e }
        }
    }
}
