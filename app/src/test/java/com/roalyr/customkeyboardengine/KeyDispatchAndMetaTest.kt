package com.roalyr.customkeyboardengine

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyDispatchAndMetaTest {

    @Test
    fun keycodeIgnore_isDetectedForNoOp() {
        assertTrue(KeyDispatchLogic.shouldIgnoreKey(Constants.KEYCODE_IGNORE))
        assertFalse(KeyDispatchLogic.shouldIgnoreKey(null))
        assertFalse(KeyDispatchLogic.shouldIgnoreKey(KeyEvent.KEYCODE_A))
    }

    @Test
    fun customKeycodes_allRecognizedAndNeverNullOrNormalKeys() {
        val customCodes = listOf(
            Constants.KEYCODE_CLOSE_FLOATING_KEYBOARD,
            Constants.KEYCODE_OPEN_FLOATING_KEYBOARD,
            Constants.KEYCODE_SWITCH_KEYBOARD_MODE,
            Constants.KEYCODE_ENLARGE_FLOATING_KEYBOARD,
            Constants.KEYCODE_SHRINK_FLOATING_KEYBOARD,
            Constants.KEYCODE_ENLARGE_FLOATING_KEYBOARD_VERT,
            Constants.KEYCODE_SHRINK_FLOATING_KEYBOARD_VERT,
            Constants.KEYCODE_MOVE_FLOATING_KEYBOARD_LEFT,
            Constants.KEYCODE_MOVE_FLOATING_KEYBOARD_RIGHT,
            Constants.KEYCODE_MOVE_FLOATING_KEYBOARD_UP,
            Constants.KEYCODE_MOVE_FLOATING_KEYBOARD_DOWN,
            Constants.KEYCODE_CYCLE_LANGUAGE_LAYOUT,
            Constants.KEYCODE_CLIPBOARD_ENTRY,
            Constants.KEYCODE_CLIPBOARD_ERASE,
            Constants.KEYCODE_OPEN_CLIPBOARD
        )

        customCodes.forEach { code ->
            assertTrue("Expected custom keycode: $code", KeyDispatchLogic.isCustomKeyCode(code))
        }
        assertFalse(KeyDispatchLogic.isCustomKeyCode(Constants.KEYCODE_IGNORE))
        assertFalse(KeyDispatchLogic.isCustomKeyCode(KeyEvent.KEYCODE_ENTER))
        assertFalse(KeyDispatchLogic.isCustomKeyCode(null))
    }

    @Test
    fun labelToKeycodeLookup_isCaseInsensitive() {
        assertEquals(KeyEvent.KEYCODE_A, KeyDispatchLogic.getKeycodeFromLabel("a"))
        assertEquals(KeyEvent.KEYCODE_A, KeyDispatchLogic.getKeycodeFromLabel("A"))
        assertEquals(KeyEvent.KEYCODE_SPACE, KeyDispatchLogic.getKeycodeFromLabel(" "))
        assertNull(KeyDispatchLogic.getKeycodeFromLabel("clear"))
        assertNull(KeyDispatchLogic.getKeycodeFromLabel("var"))
    }

    @Test
    fun metaStateTracker_togglesCombinesAndResetsOnlyOneShotModifiers() {
        val tracker = MetaStateTracker()
        tracker.toggleShift()
        tracker.toggleCtrl()
        tracker.toggleAlt()
        tracker.toggleCapsLock()

        val expected = KeyEvent.META_SHIFT_ON or
            KeyEvent.META_CTRL_ON or
            KeyEvent.META_ALT_ON or
            KeyEvent.META_CAPS_LOCK_ON
        assertEquals(expected, tracker.effectiveMetaState())

        tracker.resetOneShot()
        assertFalse(tracker.isShiftOn)
        assertFalse(tracker.isCtrlOn)
        assertFalse(tracker.isAltOn)
        assertTrue(tracker.isCapsLockOn)
        assertEquals(KeyEvent.META_CAPS_LOCK_ON, tracker.effectiveMetaState())

        tracker.toggleCapsLock()
        assertEquals(0, tracker.effectiveMetaState())
    }

    @Test
    fun labelCaseResolver_handlesNormalMetaModifierPreserveAndNullIsModifier() {
        // Normal key shifts with Shift or Caps
        assertEquals("a", LabelCaseResolver.resolve("A", null, false, false, false, false, false, false))
        assertEquals("A", LabelCaseResolver.resolve("a", null, false, false, true, false, false, false))
        assertEquals("A", LabelCaseResolver.resolve("a", null, null, false, false, false, false, true))

        // Meta key uppercases when toggled on, lowercases when off
        assertEquals(
            "SHF",
            LabelCaseResolver.resolve("shf", KeyEvent.KEYCODE_SHIFT_LEFT, true, false, true, false, false, false)
        )
        assertEquals(
            "shf",
            LabelCaseResolver.resolve("SHF", KeyEvent.KEYCODE_SHIFT_LEFT, true, false, false, false, false, false)
        )

        // Non-meta modifier keeps its exact label
        assertEquals(
            "Ent",
            LabelCaseResolver.resolve("Ent", KeyEvent.KEYCODE_ENTER, true, false, true, false, false, true)
        )

        // preserveCase always returns original text
        assertEquals(
            "AbC",
            LabelCaseResolver.resolve("AbC", null, false, true, true, false, false, true)
        )
    }
}
