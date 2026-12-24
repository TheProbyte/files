package com.theprobyte.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.pdf.PdfDocument
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/**
 * Debug builds only: made-up files on the emulator's storage for the screenshots, laid out once. Photos
 * are drawn here (skies, seas, hills), PDFs written with Android's own PdfDocument, an app file is Crate
 * itself, one short video is real (debug assets), and big videos and songs are empty files of the right size (no picture, so they show their glyph).
 */
object MadeUp {
    private const val DAY = 86_400_000L
    private val now = System.currentTimeMillis()

    fun layOut(ctx: Context) {
        if (!Access.granted()) return
        val root = Folders.root
        if (File(root, "DCIM/Camera/IMG_20261128_143022.jpg").exists()) return
        try { make(ctx, root) } catch (e: Exception) { android.util.Log.w("MadeUp", "Couldn't lay out made-up files", e) }
    }

    /** A few things thrown away 3, 11 and 29 days ago (the last goes within a day), so the trash has something in it. */
    fun trashSome() {
        if (!Access.granted() || Trash.can.list().isNotEmpty()) return
        val dl = dir(Folders.root, "Download")
        val a = File(dl, "Old invoice.pdf").also { pdf(it, "Invoice 0412", listOf("Paid in full"), 40.0) }
        val b = File(dl, "IMG_20260914_101010.jpg").also { photo(it, 77, 80.0) }
        val c = File(dl, "draft notes.txt").also { text(it, "Things to pack\n", 50.0) }
        Trash.can.put(listOf(a), now - 3 * DAY)
        Trash.can.put(listOf(b), now - 11 * DAY)
        Trash.can.put(listOf(c), now - 29 * DAY)
    }

    /** A few things on a plugged-in drive (an SD card from a camera, say), laid out once. */
    fun onDrive(dir: File) {
        if (File(dir, "Camera manual.pdf").exists()) return
        try {
            val cam = dir(dir, "DCIM/100CANON")
            for (i in 0 until 5) photo(File(cam, "IMG_${4120 + i}.JPG"), 60 + i, 40.0 + i)
            pdf(File(dir, "Camera manual.pdf"), "Camera manual", listOf("Chapter 1: getting started"), 400.0)
            dir(dir, "Backups 2024")
        } catch (e: Exception) { android.util.Log.w("MadeUp", "Couldn't lay out the drive", e) }
    }

    private fun make(ctx: Context, root: File) {
        val dl = dir(root, "Download")
        pdf(File(dl, "Boarding pass LIS-AMS.pdf"), "Boarding pass", listOf("Lisbon to Amsterdam", "Seat 14A · Gate 32", "Boards 07:40"), 0.3)
        pdf(File(dl, "Lease 2026 signed.pdf"), "Lease agreement", listOf("Flat 3, 12 Harbour Lane", "From 1 January 2026", "Signed by both"), 2.0)
        pdf(File(dl, "Concert tickets.pdf"), "Two tickets", listOf("The Paper Kites", "Row F · Seats 11 and 12"), 5.0)
        File(ctx.applicationInfo.sourceDir).copyTo(File(dl, "Crate-0.1.9.apk"), overwrite = true).setLastModified(now - (1.2 * DAY).toLong())
        photo(File(dl, "wallpaper-dunes.jpg"), 7, 0.8)
        text(File(dl, "Recipe - lemon tart.txt"), "Lemon tart\n\n3 lemons, 150 g sugar, 3 eggs, 100 g butter.\n", 9.0)
        sparse(File(dl, "pixel-factory-image.zip"), 2_480_000_000L, 21.0)
        zip(File(dl, "Holiday photos.zip"), 12.0)

        val cam = dir(root, "DCIM/Camera")
        val stamps = listOf("20261128_143022", "20261128_142911", "20261127_191544", "20261124_083012", "20261121_181504",
            "20261121_180233", "20261119_124411", "20261115_160937", "20261112_071856", "20261108_174520", "20261103_115802", "20261030_093344")
        for ((i, s) in stamps.withIndex()) photo(File(cam, "IMG_$s.jpg"), i + 1, i * 2.3 + 0.1)
        // Two short videos that really play (a sky drifting through its colours, with a sea's hush), side by side
        // for swiping from one to the other. The second ends with a little empty box, so it isn't a copy.
        File(cam, "VID_20261126_173012.mp4").also { v -> ctx.assets.open("sea.mp4").use { i -> v.outputStream().use { o -> i.copyTo(o) } }; age(v, 1.0) }
        File(cam, "VID_20261121_181504.mp4").also { v ->
            ctx.assets.open("sea.mp4").use { i -> v.outputStream().use { o -> i.copyTo(o); o.write(byteArrayOf(0, 0, 0, 16, 'f'.code.toByte(), 'r'.code.toByte(), 'e'.code.toByte(), 'e'.code.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)) } }
            age(v, 14.0)
        }
        dir(root, "DCIM/.thumbnails")

        val shots = dir(root, "Pictures/Screenshots")
        for (i in 1..4) photo(File(shots, "Screenshot_2026112${i}-10${i}215.png"), 40 + i, i * 3.0, png = true)

        val docs = dir(root, "Documents")
        pdf(File(docs, "CV - 2026.pdf"), "Curriculum vitae", listOf("Designer and builder", "Lisbon"), 30.0)
        text(File(docs, "Budget.csv"), "Month,Rent,Food\nOctober,950,320\nNovember,950,298\n", 4.0)
        text(File(docs, "Ideas.md"), "# Ideas\n\n- A file manager in Bloom's colours\n", 1.5)
        val taxes = dir(root, "Documents/Taxes 2025")
        pdf(File(taxes, "Return 2025.pdf"), "Tax return 2025", listOf("Filed 28 April"), 220.0)
        pdf(File(taxes, "Receipts January to June.pdf"), "Receipts", listOf("January to June"), 160.0)
        dir(root, "Documents/Notes export")
        // A long folder (a year of receipts), for the scroll bar.
        val receipts = dir(root, "Documents/Receipts")
        for (i in 1..72) text(File(receipts, "Receipt %03d.txt".format(i)), "Receipt $i\nPaid\n", 400.0 - i * 2)

        val music = dir(root, "Music")
        sparse(File(music, "Night drive.mp3"), 7_240_000L, 40.0)
        sparse(File(music, "Rain on the roof.flac"), 31_800_000L, 60.0)
        sparse(File(music, "01 Morning light.m4a"), 5_100_000L, 90.0)
        // A long recording, so sound has a band of its own in home's sky and a current in Room's tank.
        sparse(File(music, "Sunday rehearsal.wav"), 540_000_000L, 12.0)
        dir(root, "Music/Podcasts")
        sparse(File(dir(root, "Movies"), "Lisbon trip.mp4"), 384_000_000L, 25.0)
        tidyable(root, cam, shots, dl)
        for (d in listOf("Download", "DCIM/Camera", "Pictures/Screenshots", "Documents", "Music", "Movies")) File(root, d).setLastModified(now - DAY)
    }

    /** Two short tunes that really play (soft notes, written as sound). */
    fun tunes() {
        val music = File(Folders.root, "Music")
        for ((n, name) in listOf("Tide song.wav", "Slow tide.wav").withIndex()) {
            val f = File(music, name)
            if (f.exists()) continue
            val rate = 8000
            val secs = 95
            val b = java.nio.ByteBuffer.allocate(44 + rate * secs * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + rate * secs * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
                .putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(rate * secs * 2)
            val notes = doubleArrayOf(220.0, 277.2, 329.6, 440.0)
            for (i in 0 until rate * secs) b.putShort((4000 * Math.sin(2 * Math.PI * notes[(i / rate + n) % 4] * i / rate)).toInt().toShort())
            f.writeBytes(b.array())
            age(f, 3.0 + n)
        }
    }

    /** As if the song had a cover and a name of its own. */
    fun sleeve(a: MainActivity) {
        val b = android.graphics.Bitmap.createBitmap(600, 600, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(b)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        p.shader = android.graphics.LinearGradient(0f, 0f, 0f, 600f, 0xFFE9A35B.toInt(), 0xFF7A3B5E.toInt(), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 600f, 600f, p)
        p.shader = null
        p.color = 0xFFFFE3B0.toInt(); c.drawCircle(300f, 270f, 120f, p)
        p.color = 0xFF2B3A67.toInt(); c.drawRect(0f, 380f, 600f, 600f, p)
        val l = listOf("Tide song.wav", "Slow tide.wav", "Rain on the roof.flac").map { Item.of(File(Folders.root, "Music/$it")) }
        Music.demo(a, l, 0, Music.Tags("Tide song", "The Harbour Lights", "Low Water", b))
    }

    /** Things Tidy up finds: copies, old screenshots, a burst, a big old video, an unzipped zip, empty folders, chat media, a removed app's folder. */
    private fun tidyable(root: File, cam: File, shots: File, dl: File) {
        // Copies: a camera photo saved twice into Download, and the lease kept in Documents too.
        val orig = File(cam, "IMG_20261128_143022.jpg")
        orig.copyTo(File(dl, "IMG_20261128_143022.jpg"), overwrite = true).also { age(it, 0.5) }
        orig.copyTo(File(dl, "IMG_20261128_143022 (1).jpg"), overwrite = true).also { age(it, 0.4) }
        File(dl, "Lease 2026 signed.pdf").copyTo(File(root, "Documents/Lease 2026 signed.pdf"), overwrite = true).also { age(it, 3.0) }
        // Screenshots from a month or two ago.
        for ((i, days) in listOf(35.0, 48.0, 52.0, 71.0).withIndex()) photo(File(shots, "Screenshot_2026%02d0%d-09%d512.png".format(10 - i / 2, i + 1, i)), 50 + i, days, png = true)
        // A burst of 4, one the cover.
        for (i in 0..3) photo(File(cam, "PXL_20261119_172205123_BURST00$i${if (i == 0) "_COVER" else ""}.jpg"), 90 + i, 16.0 + i * 0.00001)
        // A big video nobody has touched in over a year.
        sparse(File(dir(root, "Movies"), "Wedding 2025.mp4"), 820_000_000L, 400.0)
        // A zip with its folder already unzipped beside it.
        val zf = File(dl, "Old project.zip")
        val out = dir(dl.parentFile!!, "Download/Old project")
        ZipOutputStream(FileOutputStream(zf)).use { z ->
            for (i in 1..3) {
                val words = "Sketch $i of the old project\n".repeat(300).toByteArray()
                z.putNextEntry(ZipEntry("sketch-$i.txt")); z.write(words); z.closeEntry()
                File(out, "sketch-$i.txt").writeBytes(words)
            }
        }
        age(zf, 60.0)
        // Empty folders (Documents/Notes export and Music/Podcasts are empty already).
        dir(root, "Old phone backup/2019/Photos")
        // Chat media: photos and a video saved by a chat app, and copies of ones sent.
        try {
            val wa = dir(root, "Android/media/com.whatsapp/WhatsApp/Media")
            val imgs = dir(wa, "WhatsApp Images")
            for (i in 1..3) photo(File(imgs, "IMG-2026110$i-WA000$i.jpg"), 30 + i, 20.0 + i)
            val sent = dir(wa, "WhatsApp Images/Sent")
            for (i in 1..2) photo(File(sent, "IMG-2026111$i-WA001$i.jpg"), 35 + i, 12.0 + i)
            sparse(File(dir(wa, "WhatsApp Video"), "VID-20260930-WA0004.mp4"), 24_600_000L, 66.0)
            // A removed game's folder, left behind.
            sparse(File(dir(root, "Android/media/com.example.oldgame/cache"), "levels.pak"), 96_000_000L, 300.0)
        } catch (e: Exception) { android.util.Log.w("MadeUp", "Couldn't lay out chat media", e) }
    }

    private fun dir(root: File, path: String) = File(root, path).also { it.mkdirs() }

    private fun age(f: File, days: Double) = f.setLastModified(now - (days * DAY).toLong())

    private fun text(f: File, s: String, days: Double) { f.writeText(s); age(f, days) }

    private fun sparse(f: File, size: Long, days: Double) {
        RandomAccessFile(f, "rw").use { it.setLength(size) }
        age(f, days)
    }

    /** A made-up photo: a sky fading into a sea or hills, a sun, a few soft clouds. */
    private fun photo(f: File, seed: Int, days: Double, png: Boolean = false) {
        val r = Random(seed * 7919)
        val w = 960
        val h = if (png) 2000 else 720
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val skies = listOf(
            intArrayOf(0xFF2B4C7E.toInt(), 0xFFF2A65A.toInt()), intArrayOf(0xFF6FA8DC.toInt(), 0xFFE8F1F8.toInt()),
            intArrayOf(0xFF3D2C5E.toInt(), 0xFFE36C5A.toInt()), intArrayOf(0xFF8FC1D4.toInt(), 0xFFF6E3B4.toInt()),
            intArrayOf(0xFF1E3A5F.toInt(), 0xFF7FB2C9.toInt()), intArrayOf(0xFFF4B183.toInt(), 0xFFFBE7C6.toInt()))
        val sky = skies[seed % skies.size]
        p.shader = LinearGradient(0f, 0f, 0f, h * 0.65f, sky[0], sky[1], Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.color = 0xFFFFF1C9.toInt()
        c.drawCircle(w * (0.2f + r.nextFloat() * 0.6f), h * (0.25f + r.nextFloat() * 0.2f), 40f + r.nextFloat() * 50f, p)
        p.color = 0x55FFFFFF
        repeat(3) { c.drawOval(r.nextFloat() * w, r.nextFloat() * h * 0.4f, r.nextFloat() * w + 200f, r.nextFloat() * h * 0.4f + 60f, p) }
        val ground = listOf(0xFF2F6E73.toInt(), 0xFF5F7F3A.toInt(), 0xFF8C5A3C.toInt(), 0xFF24506E.toInt())[r.nextInt(4)]
        p.color = ground
        val path = android.graphics.Path()
        path.moveTo(0f, h * 0.62f)
        var x = 0f
        while (x <= w) { path.lineTo(x, h * (0.58f + r.nextFloat() * 0.08f)); x += w / 6f }
        path.lineTo(w.toFloat(), h.toFloat()); path.lineTo(0f, h.toFloat()); path.close()
        c.drawPath(path, p)
        p.color = 0x33000000
        c.drawRect(0f, h * 0.8f, w.toFloat(), h.toFloat(), p)
        FileOutputStream(f).use { b.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 82, it) }
        b.recycle()
        age(f, days)
    }

    /** A one-page PDF with a heading and a few lines, written by Android's PdfDocument. */
    private fun pdf(f: File, title: String, lines: List<String>, days: Double) {
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val c = page.canvas
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFF1F2A44.toInt()
        c.drawRect(0f, 0f, 595f, 120f, p)
        p.color = 0xFFFFFFFF.toInt(); p.textSize = 34f; p.isFakeBoldText = true
        c.drawText(title, 48f, 78f, p)
        p.color = 0xFF333333.toInt(); p.textSize = 18f; p.isFakeBoldText = false
        for ((i, l) in lines.withIndex()) c.drawText(l, 48f, 190f + i * 34f, p)
        p.color = 0xFFDDDDDD.toInt()
        for (i in 0..10) c.drawRect(48f, 340f + i * 30f, 547f - (i % 3) * 90f, 350f + i * 30f, p)
        doc.finishPage(page)
        FileOutputStream(f).use { doc.writeTo(it) }
        doc.close()
        age(f, days)
    }

    /** A zip with words at the top and a folder of drawn photos in it, for Look inside. */
    private fun zip(f: File, days: Double) {
        val tmp = File(f.parentFile, ".made-up-photo.jpg")
        ZipOutputStream(FileOutputStream(f)).use { z ->
            for (i in 1..3) { z.putNextEntry(ZipEntry("beach-$i.txt")); z.write("A day at the beach, part $i\n".repeat(200).toByteArray()); z.closeEntry() }
            for (i in 1..5) {
                photo(tmp, 40 + i, days)
                z.putNextEntry(ZipEntry("Beach/IMG_2026081${i}_10${i}412.jpg")); z.write(tmp.readBytes()); z.closeEntry()
            }
            z.putNextEntry(ZipEntry("Beach/Sunsets/")); z.closeEntry()
            photo(tmp, 51, days)
            z.putNextEntry(ZipEntry("Beach/Sunsets/IMG_20260814_203010.jpg")); z.write(tmp.readBytes()); z.closeEntry()
        }
        tmp.delete()
        age(f, days)
    }
}
