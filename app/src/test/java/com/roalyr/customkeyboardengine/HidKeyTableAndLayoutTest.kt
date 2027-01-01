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
        val extended = CustomKeyboard.fromJson(readRawAsset("keyboard_hid_extended_default.json"), isHidMode = true)
        val mouse = CustomKeyboard.fromJson(readRawAsset("keyboard_hid_mouse_default.json"), isHidMode = true)
        val mouseButtons = CustomKeyboard.fromJson(readRawAsset("keyboard_hid_mouse_buttons_default.json"), isHidMode = true)
        val service = CustomKeyboard.fromJson(readRawAsset("keyboard_hid_service_default.json"), isHidMode = true)
        val clipboard = CustomKeyboard.fromJson(readRawAsset("keyboard_hid_clipboard_default.json"), isHidMode = true)

        assertTrue(qwerty.getAllKeys().isNotEmpty())
        assertTrue(extended.getAllKeys().isNotEmpty())
        assertEquals(1, mouse.getAllKeys().size)
        assertEquals(3, mouseButtons.getAllKeys().size)
        assertEquals(11, service.getAllKeys().size)
        assertEquals(16, clipboard.getAllKeys().size)

        // Keyboard, extended, touchpad, mouse buttons, and clipboard default heights all match (268 DP).
        assertEquals(268f, qwerty.totalLogicalHeight, 0.01f)
        assertEquals(268f, extended.totalLogicalHeight, 0.01f)
        assertEquals(268f, mouse.totalLogicalHeight, 0.01f)
        assertEquals(268f, mouseButtons.totalLogicalHeight, 0.01f)
        assertEquals(268f, clipboard.totalLogicalHeight, 0.01f)

        // Service bar renamed "Lay" -> "Layout", removed zoom keys, added sensitivity controls, and all keys are modifier-styled.
        assertEquals("Layout", service.getAllKeys().first { it.keyCodeHID == Constants.KEYCODE_HID_CYCLE_LAYOUT }.label)
        assertEquals("Sens-", service.getAllKeys().first { it.keyCodeHID == Constants.KEYCODE_HID_SENSITIVITY_DOWN }.label)
        assertEquals("Sens+", service.getAllKeys().first { it.keyCodeHID == Constants.KEYCODE_HID_SENSITIVITY_UP }.label)
        assertTrue(service.getAllKeys().all { it.isModifier == true })
        assertTrue(service.getAllKeys().none { it.keyCodeHID == Constants.KEYCODE_HID_WIDEN_MOUSE_PANEL })
        assertTrue(service.getAllKeys().none { it.keyCodeHID == Constants.KEYCODE_HID_NARROW_MOUSE_PANEL })
        assertTrue(service.getAllKeys().any { it.keyCodeHID == Constants.KEYCODE_HID_SENSITIVITY_DOWN })
        assertTrue(service.getAllKeys().any { it.keyCodeHID == Constants.KEYCODE_HID_SENSITIVITY_DISPLAY })
        assertTrue(service.getAllKeys().any { it.keyCodeHID == Constants.KEYCODE_HID_SENSITIVITY_UP })

        // Extended layout includes PrtSc, Ins, Home, PgUp, End, PgDn.
        val extCodes = extended.getAllKeys().mapNotNull { it.keyCodeHID }.toSet()
        listOf(70, 73, 74, 75, 77, 78).forEach { code ->
            assertTrue("Extended layout missing HID usage $code", code in extCodes)
        }

        // Every row in all HID default layouts sums to ~100 logical width.
        listOf(
            "qwerty" to qwerty,
            "extended" to extended,
            "mouse" to mouse,
            "mouseButtons" to mouseButtons,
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
    fun defaultMouseLayouts_haveFullTouchpadAndVerticalLmbRmbMmb321Stack() {
        val mouse = CustomKeyboard.fromJson(readRawAsset("keyboard_hid_mouse_default.json"), isHidMode = true)
        val pad = mouse.getKeyAt(50f, 120f)
        assertNotNull(pad)
        assertEquals(Constants.KEYCODE_HID_TOUCHPAD, pad?.keyCodeHID)
        assertTrue(pad?.label.isNullOrEmpty())
        assertEquals(true, pad?.isModifier)
        assertFalse(HidKeyTable.isStandardHardwareKey(Constants.KEYCODE_HID_TOUCHPAD))

        val buttons = CustomKeyboard.fromJson(readRawAsset("keyboard_hid_mouse_buttons_default.json"), isHidMode = true)
        assertEquals(Constants.KEYCODE_HID_MOUSE_LMB, buttons.rows[0].keys[0].keyCodeHID)
        assertEquals(134.0f, buttons.rows[0].keys[0].keyHeight ?: 0f, 0.01f)
        assertEquals(Constants.KEYCODE_HID_MOUSE_RMB, buttons.rows[1].keys[0].keyCodeHID)
        assertEquals(89.333f, buttons.rows[1].keys[0].keyHeight ?: 0f, 0.01f)
        assertEquals(Constants.KEYCODE_HID_MOUSE_MMB, buttons.rows[2].keys[0].keyCodeHID)
        assertEquals(44.667f, buttons.rows[2].keys[0].keyHeight ?: 0f, 0.01f)
    }

    @Test
    fun defaultHidQwertyAndExtended_upArrowAlignsAboveDown_withDummyFnNextToUp() {
        listOf("keyboard_hid_qwerty_default.json", "keyboard_hid_extended_default.json").forEach { file ->
            val kb = CustomKeyboard.fromJson(readRawAsset(file), isHidMode = true)
            val up = kb.getAllKeys().first { it.keyCodeHID == 82 }
            val down = kb.getAllKeys().first { it.keyCodeHID == 81 }
            assertEquals("$file up/down x", down.x, up.x, 0.05f)
            assertEquals("$file up/down w", down.keyWidth ?: 0f, up.keyWidth ?: 0f, 0.05f)

            val dummyFn = kb.rows[4].keys.last()
            assertEquals("$file dummy Fn keyCodeHID", Constants.KEYCODE_HID_IGNORE, dummyFn.keyCodeHID)
            assertTrue("$file dummy Fn label blank", dummyFn.label.isNullOrEmpty())
        }
    }
}
