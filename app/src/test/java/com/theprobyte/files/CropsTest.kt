package com.theprobyte.files

import org.junit.Assert.*
import org.junit.Test

class CropsTest {
    /** What the cropper does to its frame on each quarter turn. */
    private fun turn(a: FloatArray) = floatArrayOf(1f - a[3], a[0], 1f - a[1], a[2])

    @Test fun turnedFramesFindTheirWayBack() {
        val a = floatArrayOf(0.1f, 0.2f, 0.7f, 0.9f)
        var t = a
        for (n in 0..4) {
            assertArrayEquals("$n turns", a, Crops.back(n, t[0], t[1], t[2], t[3]), 1e-5f)
            t = turn(t)
        }
    }

    @Test fun names() {
        assertEquals("IMG_1 cropped.jpg", Crops.nameFor("IMG_1.jpg"))
        assertEquals("IMG_1 cropped.jpg", Crops.nameFor("IMG_1 cropped.jpg"))
        assertEquals("IMG_1 cropped.jpg", Crops.nameFor("IMG_1.HEIC"))
        assertEquals("Shot cropped.PNG", Crops.nameFor("Shot.PNG"))
    }
}
