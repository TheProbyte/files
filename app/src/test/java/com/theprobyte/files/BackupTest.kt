package com.theprobyte.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BackupTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun file(root: File, path: String, bytes: Int, at: Long = 1_700_000_000_000L) =
        File(root, path).also { it.parentFile.mkdirs(); it.writeBytes(ByteArray(bytes)); it.setLastModified(at) }

    @Test fun onlyNewAndChangedFilesGoAndNothingIsTakenAway() {
        val phone = tmp.newFolder("phone")
        val back = File(tmp.newFolder("card"), Backup.DIR)
        file(phone, "DCIM/Camera/a.jpg", 100)
        file(phone, "DCIM/Camera/b.jpg", 200)
        file(phone, "DCIM/.thumbnails/x", 5)
        file(phone, "Android/data/y", 5)
        val from = listOf(File(phone, "DCIM"), File(phone, "DCIM/Camera"))
        val first = Backup.plan(from, phone, back)
        assertEquals(2, first.copies.size)
        assertEquals(300L, first.bytes)
        assertEquals(2, Backup.run(first, { null }) { true }.copied)
        assertEquals(100L, File(back, "DCIM/Camera/a.jpg").length())
        // Again: nothing to do.
        assertEquals(0, Backup.plan(from, phone, back).copies.size)
        // One new, one edited, one deleted on the phone.
        file(phone, "DCIM/Camera/c.jpg", 50)
        file(phone, "DCIM/Camera/a.jpg", 120, 1_700_000_500_000L)
        File(phone, "DCIM/Camera/b.jpg").delete()
        val next = Backup.plan(from, phone, back)
        assertEquals(setOf("a.jpg", "c.jpg"), next.copies.map { it.first.name }.toSet())
        val set = ArrayList<String>()
        Backup.run(next, { f -> set.add(f.name); f.delete(); {} }) { true }
        assertEquals(listOf("a.jpg"), set)
        assertEquals(120L, File(back, "DCIM/Camera/a.jpg").length())
        assertTrue(File(back, "DCIM/Camera/b.jpg").exists())
        // The whole phone, but not Android's folder.
        assertEquals(0, Backup.plan(listOf(phone), phone, back).copies.size)
    }

    @Test fun stoppedPartWayKeepsWhatWasDoneAndTheOlderCopy() {
        val phone = tmp.newFolder("phone")
        val back = tmp.newFolder("back")
        file(phone, "D/a", 10, 1_700_000_900_000L)
        val old = file(back, "D/a", 8)
        val did = Backup.run(Backup.plan(listOf(File(phone, "D")), phone, back), { null }) { false }
        assertEquals(0, did.copied)
        assertTrue(did.wrong is Moves.Stopped)
        assertEquals(8L, old.length())
        assertEquals(1, File(back, "D").listFiles()!!.size)
    }

    @Test fun datesOnACardAreForgiven() {
        val t = 1_700_000_000_000L
        assertTrue(Backup.same(5, t + 1_500, 5, t))
        assertTrue(Backup.same(5, t, 5, t + 90_000))
        assertTrue(Backup.same(5, t + 3_600_000, 5, t))
        assertFalse(Backup.same(5, t + 3_600_000 + 60_000, 5, t))
        assertFalse(Backup.same(6, t, 5, t))
    }
}
