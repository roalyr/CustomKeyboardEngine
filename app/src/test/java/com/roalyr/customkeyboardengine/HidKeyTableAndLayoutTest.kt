package com.roalyr.customkeyboardengine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HidKeyTableAndLayoutTest {

    private fun readRawAsset(filename: String): String {
        val candidates = listOf(
            File("src/main/res/raw/$filename"),
            File("app/src/main/res/raw/$filename")
        )
        return candidates.first { it.exists() }.readText()
    }

    @Test
    fun allDefaultHidJsonAssets_parseCleanly_andHeightsMatch() {
        val qwerty = CustomKeyboard.fromJson(readRawAsset("keyboard_hid_qwerty_default.json"), isHidMode = true)
        val mouse = CustomKeyboard.fromJson(readRawAsset("keyboard_hid_mouse_default.json"), isHidMode = true)
        val service = CustomKeyboard.fromJson(readRawAsset("keyboard_hid_service_default.json"), isHidMode = true)
        val clipboard = CustomKeyboard.fromJson(readRawAsset("keyboard_hid_clipboard_default.json"), isHidMode = true)

        assertTrue(qwerty.getAllKeys().isNotEmpty())
        assertEquals(4, mouse.getAllKeys().size)
        assertEquals(10, service.getAllKeys().size)
        assertEquals(16, clipboard.getAllKeys().size)

        // Keyboard, mouse, and clipboard default total logical heights match cleanly (244 DP).
        assertEquals(244f, qwerty.totalLogicalHeight, 0.01f)
        assertEquals(244f, mouse.totalLogicalHeight, 0.01f)
        assertEquals(244f, clipboard.totalLogicalHeight, 0.01f)

        // Every row in all HID default layouts sums to ~100 logical width.
        listOf(
            "qwerty" to qwerty,
            "mouse" to mouse,
            "service" to service,
            "clipboard" to clipboard
        ).forEach { (name, kb) ->
            kb.rows.forEachIndexed { rowIdx, row ->
                val sum = row.keys.sumOf { ((it.keyWidth ?: 0f) + (it.logicalKeyGap ?: 0f)).toDouble() }
                assertEquals("$name row $rowIdx width sum", 100.0, sum, 0.05)
            }
        }
    }

    @Test
    fun standardHardwareKey_forcesLabelsAndDisablesRepeatAndLongPress() {
        val raw = Key(
            keyCode = 99,
            keyCodeHID = 0x1E, // 1 / !
            keyCodeLongPress = -21,
            label = "WRONG",
            labelLongPress = "NO",
            icon = "@drawable/ic_emoji",
            isRepeatable = true,
            isModifier = true,
            preserveLabelCase = false
        )
        val normalized = HidKeyTable.normalizeKeyForHid(raw)
        assertNull(normalized.keyCode)
        assertNull(normalized.keyCodeLongPress)
        assertEquals("1", normalized.label)
        assertEquals("!", normalized.labelLongPress)
        assertNull(normalized.icon)
        assertEquals(false, normalized.isRepeatable)
        assertEquals(false, normalized.isModifier)
        assertEquals(true, normalized.preserveLabelCase)
    }

    @Test
    fun hidServiceAndMouseKeys_preserveJsonCustomization_andUseFallbackOnlyWhenBlank() {
        val customService = Key(
            keyCodeHID = Constants.KEYCODE_HID_WIDEN_MOUSE_PANEL,
            label = "Wider",
            icon = "@drawable/ic_zoom_in",
            isRepeatable = true,
            isModifier = false
        )
        val normService = HidKeyTable.normalizeKeyForHid(customService)
        assertEquals("Wider", normService.label)
        assertEquals("@drawable/ic_zoom_in", normService.icon)
        assertEquals(true, normService.isRepeatable)
        assertEquals(false, normService.isModifier)

        val blankLmb = Key(keyCodeHID = Constants.KEYCODE_HID_MOUSE_LMB)
        val normLmb = HidKeyTable.normalizeKeyForHid(blankLmb)
        assertEquals("LMB", normLmb.label)

        val blankTouchpad = Key(keyCodeHID = Constants.KEYCODE_HID_TOUCHPAD)
        val normPad = HidKeyTable.normalizeKeyForHid(blankTouchpad)
        assertTrue(normPad.label.isNullOrEmpty())
    }

    @Test
    fun asciiToHidKeyStroke_mapsLettersDigitsSymbolsAndWhitespace() {
        assertEquals(0 to 0x04, HidKeyTable.asciiToHidKeyStroke('a'))
        assertEquals(HidKeyTable.MOD_LEFT_SHIFT to 0x04, HidKeyTable.asciiToHidKeyStroke('A'))
        assertEquals(0 to 0x1E, HidKeyTable.asciiToHidKeyStroke('1'))
        assertEquals(HidKeyTable.MOD_LEFT_SHIFT to 0x1E, HidKeyTable.asciiToHidKeyStroke('!'))
        assertEquals(0 to 0x28, HidKeyTable.asciiToHidKeyStroke('\n'))
        assertEquals(0 to 0x2B, HidKeyTable.asciiToHidKeyStroke('\t'))
        assertEquals(0 to 0x2C, HidKeyTable.asciiToHidKeyStroke(' '))
        assertNull(HidKeyTable.asciiToHidKeyStroke('é'))
    }

    @Test
    fun hidAsciiTyper_encodesKeyDownAndKeyUpPairs_andCountsSkippedChars() {
        val result = HidAsciiTyper.encode("ll!é")
        assertEquals(1, result.skippedCount)
        assertEquals(
            listOf(
                0 to listOf(0x0F),
                0 to emptyList(),
                0 to listOf(0x0F),
                0 to emptyList(),
                HidKeyTable.MOD_LEFT_SHIFT to listOf(0x1E),
                0 to emptyList()
            ),
            result.reports
        )
    }

    @Test
    fun defaultMouseLayout_hasTouchpadOnTopAndThreeButtonsOnBottom() {
        val mouse = CustomKeyboard.fromJson(readRawAsset("keyboard_hid_mouse_default.json"), isHidMode = true)
        val pad = mouse.getKeyAt(50f, 90f)
        assertNotNull(pad)
        assertEquals(Constants.KEYCODE_HID_TOUCHPAD, pad?.keyCodeHID)

        val lmb = mouse.getKeyAt(10f, 200f)
        val mmb = mouse.getKeyAt(50f, 200f)
        val rmb = mouse.getKeyAt(90f, 200f)
        assertEquals(Constants.KEYCODE_HID_MOUSE_LMB, lmb?.keyCodeHID)
        assertEquals(Constants.KEYCODE_HID_MOUSE_MMB, mmb?.keyCodeHID)
        assertEquals(Constants.KEYCODE_HID_MOUSE_RMB, rmb?.keyCodeHID)

        assertFalse(HidKeyTable.isStandardHardwareKey(Constants.KEYCODE_HID_TOUCHPAD))
    }
}
