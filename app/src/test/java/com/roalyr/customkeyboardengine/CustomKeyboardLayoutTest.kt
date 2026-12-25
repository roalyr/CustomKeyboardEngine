package com.roalyr.customkeyboardengine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CustomKeyboardLayoutTest {

    private fun readRawAsset(filename: String): String {
        val candidates = listOf(
            File("src/main/res/raw/$filename"),
            File("app/src/main/res/raw/$filename")
        )
        return candidates.first { it.exists() }.readText()
    }

    @Test
    fun cascadePriority_keyOverridesRowOverridesLayoutOverridesSettings() {
        val settings = KeyboardSettings(
            defaultKeyHeight = 30f,
            defaultKeyWidth = 20f,
            defaultLogicalRowGap = 2f,
            defaultLogicalKeyGap = 1f
        )
        val layout = KeyboardLayout(
            defaultKeyHeight = 40f,
            defaultLogicalRowGap = 5f,
            rows = listOf(
                Row(
                    defaultKeyHeight = 50f,
                    keys = listOf(
                        Key(label = "a"),
                        Key(label = "b", keyHeight = 60f, keyWidth = 15f)
                    )
                ),
                Row(
                    keys = listOf(Key(label = "c"))
                )
            )
        )

        val keyboard = CustomKeyboard(layout, settings)
        val all = keyboard.getAllKeys()

        assertEquals(50f, all[0].keyHeight)
        assertEquals(20f, all[0].keyWidth) // fell through to settings
        assertEquals(60f, all[1].keyHeight)
        assertEquals(15f, all[1].keyWidth)
        assertEquals(40f, all[2].keyHeight) // fell through to layout

        // Row 0: 50 + 5 = 55; Row 1: 40 + 5 = 45 -> total 100
        assertEquals(100f, keyboard.totalLogicalHeight, 0.001f)
    }

    @Test
    fun buildRows_normalizesIsRepeatableToFalseWhenLongPressDefined() {
        val layout = KeyboardLayout(
            rows = listOf(
                Row(
                    keys = listOf(
                        Key(label = "1", labelLongPress = "!", isRepeatable = true),
                        Key(label = "shf", keyCodeLongPress = 115, isRepeatable = true),
                        Key(label = "w", labelLongPress = "", isRepeatable = true),
                        Key(label = "d", isRepeatable = true)
                    )
                )
            )
        )

        val keys = CustomKeyboard(layout).getAllKeys()
        assertEquals(false, keys[0].isRepeatable)
        assertFalse(keys[0].isEffectivelyRepeatable)
        assertEquals(false, keys[1].isRepeatable)
        assertFalse(keys[1].isEffectivelyRepeatable)
        // Empty labelLongPress with null keyCodeLongPress does not count as long press.
        assertEquals(true, keys[2].isRepeatable)
        assertTrue(keys[2].isEffectivelyRepeatable)
        assertEquals(true, keys[3].isRepeatable)
        assertTrue(keys[3].isEffectivelyRepeatable)
    }

    @Test
    fun fractionalHitTesting_onDefaultLayout_hitsDownArrowNotLeftArrow() {
        val keyboard = CustomKeyboard.fromJson(readRawAsset("keyboard_default.json"))
        // Row 6 starts at y = 6 * 45 = 270. Down arrow x starts at 76.668.
        val key = keyboard.getKeyAt(76.9f, 280f)
        assertNotNull(key)
        assertEquals(20, key?.keyCode) // KEYCODE_DPAD_DOWN
    }

    @Test
    fun builtInRawJsonAssets_parseCleanlyAndUseNormalizedIconPrefix() {
        val defaultKb = CustomKeyboard.fromJson(readRawAsset("keyboard_default.json"))
        val serviceKb = CustomKeyboard.fromJson(readRawAsset("keyboard_service.json"))
        val clipboardKb = CustomKeyboard.fromJson(readRawAsset("keyboard_clipboard_default.json"))
        val defaultSettings = SettingsManager.parseSettingsJson(readRawAsset("settings_default.json"))

        assertTrue(defaultKb.getAllKeys().isNotEmpty())
        assertEquals(9, serviceKb.getAllKeys().size)
        assertEquals(18, clipboardKb.getAllKeys().size)
        assertEquals(KeyboardSettings(), defaultSettings)

        val allKeys = defaultKb.getAllKeys() + serviceKb.getAllKeys() + clipboardKb.getAllKeys()
        allKeys.mapNotNull { it.icon }.forEach { icon ->
            assertTrue("Icon should start with @drawable/: $icon", icon.startsWith("@drawable/"))
        }
    }
}
