package com.roalyr.customkeyboardengine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ColorUtilsTest {

    @Test
    fun parseHexColor_supportsValidFormats() {
        assertEquals(0xFF6A5ACD.toInt(), ColorUtils.parseHexColor("#6A5ACD"))
        assertEquals(0xFF6A5ACD.toInt(), ColorUtils.parseHexColor("6a5acd"))
        assertEquals(0x806A5ACD.toInt(), ColorUtils.parseHexColor("#806A5ACD"))
        assertEquals(0x806A5ACD.toInt(), ColorUtils.parseHexColor("  806a5acd  "))
    }

    @Test
    fun parseHexColor_rejectsInvalidInputs() {
        assertNull(ColorUtils.parseHexColor(""))
        assertNull(ColorUtils.parseHexColor("   "))
        assertNull(ColorUtils.parseHexColor("#12345"))
        assertNull(ColorUtils.parseHexColor("#1234567"))
        assertNull(ColorUtils.parseHexColor("#GG0000"))
        assertNull(ColorUtils.parseHexColor("#+12345"))
        assertNull(ColorUtils.parseHexColor("invalid"))
    }

    @Test
    fun adjustColor_preservesAlphaAndClampsChannels() {
        val base = 0x806A5ACD.toInt()
        val unchanged = ColorUtils.adjustColor(base, 1f, 1f)
        assertEquals(base, unchanged)

        val brightened = ColorUtils.adjustColor(base, 10f, 1f)
        assertEquals(0x80FFFFFF.toInt(), brightened)

        val darkened = ColorUtils.adjustColor(base, 0f, 1f)
        assertEquals(0x80000000.toInt(), darkened)
    }
}
