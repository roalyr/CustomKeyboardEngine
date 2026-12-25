package com.roalyr.customkeyboardengine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ClipboardAndSettingsTest {

    @Test
    fun clipboard_fifoShiftingDeduplicationClearAndReinit() {
        CustomKeyboardClipboard.initializeClipboardKeys(listOf(0, 1, 2))
        CustomKeyboardClipboard.clearClipboard()

        CustomKeyboardClipboard.addClipboardEntry("first")
        CustomKeyboardClipboard.addClipboardEntry("second")
        CustomKeyboardClipboard.addClipboardEntry("third")

        assertEquals("third", CustomKeyboardClipboard.getClipboardEntry(0))
        assertEquals("second", CustomKeyboardClipboard.getClipboardEntry(1))
        assertEquals("first", CustomKeyboardClipboard.getClipboardEntry(2))

        // Duplicate entry is ignored.
        CustomKeyboardClipboard.addClipboardEntry("second")
        assertEquals("third", CustomKeyboardClipboard.getClipboardEntry(0))
        assertTrue(CustomKeyboardClipboard.containsValue("second"))

        // Fourth entry shifts out oldest.
        CustomKeyboardClipboard.addClipboardEntry("fourth")
        assertEquals("fourth", CustomKeyboardClipboard.getClipboardEntry(0))
        assertFalse(CustomKeyboardClipboard.containsValue("first"))

        // Re-initializing with new key IDs preserves entries by index.
        CustomKeyboardClipboard.initializeClipboardKeys(listOf(10, 11, 12))
        assertEquals("fourth", CustomKeyboardClipboard.getClipboardEntry(10))
        assertEquals("third", CustomKeyboardClipboard.getClipboardEntry(11))
        assertEquals("second", CustomKeyboardClipboard.getClipboardEntry(12))

        CustomKeyboardClipboard.clearClipboard()
        assertNull(CustomKeyboardClipboard.getClipboardEntry(10))
        assertNull(CustomKeyboardClipboard.getClipboardEntry(11))
        assertNull(CustomKeyboardClipboard.getClipboardEntry(12))
    }

    @Test
    fun settingsManager_parsesPartialJsonAndIgnoresUnknownKeys() {
        val partial = """{ "themeMode": 1, "customAccentColor": "#DC143C", "unknownKey": 42 }"""
        val settings = SettingsManager.parseSettingsJson(partial)

        assertEquals(1, settings.themeMode)
        assertEquals("#DC143C", settings.customAccentColor)
        assertEquals(Constants.DEFAULT_KEY_HEIGHT, settings.defaultKeyHeight, 0.001f)
    }

    @Test
    fun settingsManager_malformedJsonInvokesOnErrorAndFallsBackToDefaults() {
        val tempFile = File.createTempFile("bad_settings", ".json")
        try {
            tempFile.writeText("{ not valid json")
            var capturedError: String? = null
            val fallback = KeyboardSettings(themeMode = Constants.THEME_MODE_DARK)

            val loaded = SettingsManager.loadSettingsFromFile(
                userFile = tempFile,
                fallbackProvider = { fallback },
                onError = { capturedError = it }
            )

            assertEquals(fallback, loaded)
            assertTrue(capturedError?.contains("Failed to parse") == true)
        } finally {
            tempFile.delete()
        }
    }
}
