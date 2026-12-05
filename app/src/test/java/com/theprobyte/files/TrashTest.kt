package com.theprobyte.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TrashTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun thrownAwayAndPutBack() {
        val phone = tmp.newFolder("phone")
        val can = TrashCan(File(phone, ".crate-trash"))
        val f = File(phone, "Download/Lease.pdf").also { it.parentFile.mkdirs(); it.writeText("lease") }
        val e = can.put(listOf(f)).single()!!
        assertFalse(f.exists())
        assertEquals("Lease.pdf", can.list().single().name)
        assertEquals(f.path, can.list().single().from)
        val back = can.putBack(can.list().single())
        assertEquals(f, back)
        assertEquals("lease", f.readText())
        assertTrue(can.list().isEmpty())
        assertFalse(e.box.exists())
    }

    @Test fun putBackWhereTheNameIsTakenGetsANumber() {
        val phone = tmp.newFolder("phone")
        val can = TrashCan(File(phone, ".crate-trash"))
        val f = File(phone, "Budget.csv").also { it.writeText("old") }
        can.put(listOf(f))
        f.writeText("new")
        val back = can.putBack(can.list().single())!!
        assertEquals("Budget (2).csv", back.name)
        assertEquals("new", f.readText())
    }

    @Test fun aFolderComesBackEvenIfItsFolderWentToo() {
        val phone = tmp.newFolder("phone")
        val can = TrashCan(File(phone, ".crate-trash"))
        val f = File(phone, "Trip/day1/photo.jpg").also { it.parentFile.mkdirs(); it.writeText("x") }
        can.put(listOf(f))
        File(phone, "Trip").deleteRecursively()
        assertEquals(f, can.putBack(can.list().single()))
    }

    @Test fun after30DaysItsGoneForGood() {
        val phone = tmp.newFolder("phone")
        val can = TrashCan(File(phone, ".crate-trash"))
        val now = 1_800_000_000_000L
        val old = File(phone, "old.txt").also { it.writeText("o") }
        val new = File(phone, "new.txt").also { it.writeText("n") }
        can.put(listOf(old), now - 31 * TrashCan.DAY)
        can.put(listOf(new), now - 2 * TrashCan.DAY)
        assertEquals(28, can.list().first { it.name == "new.txt" }.daysLeft(now))
        assertEquals(1, can.sweep(now))
        assertEquals(listOf("new.txt"), can.list().map { it.name })
    }

    @Test fun theTrashNeverGoesInItself() {
        val phone = tmp.newFolder("phone")
        val can = TrashCan(File(phone, ".crate-trash"))
        can.root.mkdirs()
        assertNull(can.put(listOf(can.root)).single())
        assertNull(can.put(listOf(phone)).single())
    }
}
