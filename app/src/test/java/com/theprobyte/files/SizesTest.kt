package com.theprobyte.files

import org.junit.Assert.assertEquals
import org.junit.Test

class SizesTest {
    @Test fun sizesReadAsTheSettingsAppWritesThem() {
        assertEquals("0 B", Sizes.words(0))
        assertEquals("999 B", Sizes.words(999))
        assertEquals("1 kB", Sizes.words(1000))
        assertEquals("2.4 MB", Sizes.words(2_400_000))
        assertEquals("18.6 GB", Sizes.words(18_600_000_000))
        assertEquals("240 GB", Sizes.words(240_000_000_000))
        assertEquals("1 TB", Sizes.words(1_000_000_000_000))
    }
}
