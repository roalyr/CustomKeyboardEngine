package com.roalyr.customkeyboardengine

/**
 * Metadata forced onto standard USB HID keyboard keys (Usage Page 0x07).
 */
data class HidHardwareKeyMeta(
    val label: String?,
    val shiftedLabel: String? = null,
    val icon: String? = null,
    val isModifier: Boolean = false,
    val preserveLabelCase: Boolean = true
)

/**
 * Pure Kotlin USB HID Usage Page 0x07 table, HID key classification helpers,
 * and printable ASCII-to-HID keystroke mapping.
 */
object HidKeyTable {
    const val MOD_LEFT_CTRL = 0x01
    const val MOD_LEFT_SHIFT = 0x02
    const val MOD_LEFT_ALT = 0x04
    const val MOD_LEFT_GUI = 0x08
    const val MOD_RIGHT_CTRL = 0x10
    const val MOD_RIGHT_SHIFT = 0x20
    const val MOD_RIGHT_ALT = 0x40
    const val MOD_RIGHT_GUI = 0x80

    const val MOUSE_BUTTON_LEFT = 0x01
    const val MOUSE_BUTTON_RIGHT = 0x02
    const val MOUSE_BUTTON_MIDDLE = 0x04

    const val USAGE_KEY_ERROR_NONE = 0x00
    const val MAX_6KRO_KEYS = 6

    private val hardwareKeyMetaMap: Map<Int, HidHardwareKeyMeta> = buildMap {
        // Letters A..Z (0x04..0x1D)
        for (i in 0 until 26) {
            val ch = ('a' + i).toString()
            put(0x04 + i, HidHardwareKeyMeta(label = ch, isModifier = false, preserveLabelCase = false))
        }

        // Digits 1..0 (0x1E..0x27)
        put(0x1E, HidHardwareKeyMeta(label = "1", shiftedLabel = "!"))
        put(0x1F, HidHardwareKeyMeta(label = "2", shiftedLabel = "@"))
        put(0x20, HidHardwareKeyMeta(label = "3", shiftedLabel = "#"))
        put(0x21, HidHardwareKeyMeta(label = "4", shiftedLabel = "$"))
        put(0x22, HidHardwareKeyMeta(label = "5", shiftedLabel = "%"))
        put(0x23, HidHardwareKeyMeta(label = "6", shiftedLabel = "^"))
        put(0x24, HidHardwareKeyMeta(label = "7", shiftedLabel = "&"))
        put(0x25, HidHardwareKeyMeta(label = "8", shiftedLabel = "*"))
        put(0x26, HidHardwareKeyMeta(label = "9", shiftedLabel = "("))
        put(0x27, HidHardwareKeyMeta(label = "0", shiftedLabel = ")"))

        // Core whitespace & control keys (0x28..0x2C)
        put(0x28, HidHardwareKeyMeta(label = "Ent", isModifier = true))
        put(0x29, HidHardwareKeyMeta(label = "Esc", isModifier = true))
        put(0x2A, HidHardwareKeyMeta(label = null, icon = "@drawable/ic_backspace", isModifier = true))
        put(0x2B, HidHardwareKeyMeta(label = null, icon = "@drawable/ic_tab", isModifier = true))
        put(0x2C, HidHardwareKeyMeta(label = "⎵", isModifier = false))

        // Symbols & punctuation (0x2D..0x38)
        put(0x2D, HidHardwareKeyMeta(label = "-", shiftedLabel = "_"))
        put(0x2E, HidHardwareKeyMeta(label = "=", shiftedLabel = "+"))
        put(0x2F, HidHardwareKeyMeta(label = "[", shiftedLabel = "{"))
        put(0x30, HidHardwareKeyMeta(label = "]", shiftedLabel = "}"))
        put(0x31, HidHardwareKeyMeta(label = "\\", shiftedLabel = "|"))
        put(0x32, HidHardwareKeyMeta(label = "#", shiftedLabel = "~"))
        put(0x33, HidHardwareKeyMeta(label = ";", shiftedLabel = ":"))
        put(0x34, HidHardwareKeyMeta(label = "'", shiftedLabel = "\""))
        put(0x35, HidHardwareKeyMeta(label = "`", shiftedLabel = "~"))
        put(0x36, HidHardwareKeyMeta(label = ",", shiftedLabel = "<"))
        put(0x37, HidHardwareKeyMeta(label = ".", shiftedLabel = ">"))
        put(0x38, HidHardwareKeyMeta(label = "/", shiftedLabel = "?"))

        // Caps Lock (0x39)
        put(0x39, HidHardwareKeyMeta(label = "Caps", isModifier = true))

        // Function keys F1..F12 (0x3A..0x45)
        for (i in 1..12) {
            put(0x39 + i, HidHardwareKeyMeta(label = "F$i", isModifier = true))
        }

        // Navigation & editing keys (0x46..0x52)
        put(0x46, HidHardwareKeyMeta(label = "Prt", isModifier = true))
        put(0x47, HidHardwareKeyMeta(label = "Scr", isModifier = true))
        put(0x48, HidHardwareKeyMeta(label = "Pau", isModifier = true))
        put(0x49, HidHardwareKeyMeta(label = "Ins", isModifier = true))
        put(0x4A, HidHardwareKeyMeta(label = "Home", isModifier = true))
        put(0x4B, HidHardwareKeyMeta(label = "PgU", isModifier = true))
        put(0x4C, HidHardwareKeyMeta(label = "Del", isModifier = true))
        put(0x4D, HidHardwareKeyMeta(label = "End", isModifier = true))
        put(0x4E, HidHardwareKeyMeta(label = "PgD", isModifier = true))
        put(0x4F, HidHardwareKeyMeta(label = null, icon = "@drawable/ic_right_triangle_arrow", isModifier = true))
        put(0x50, HidHardwareKeyMeta(label = null, icon = "@drawable/ic_left_triangle_arrow", isModifier = true))
        put(0x51, HidHardwareKeyMeta(label = null, icon = "@drawable/ic_down_triangle_arrow", isModifier = true))
        put(0x52, HidHardwareKeyMeta(label = null, icon = "@drawable/ic_up_triangle_arrow", isModifier = true))
        put(0x65, HidHardwareKeyMeta(label = "Menu", isModifier = true))

        // Modifier keys (0xE0..0xE7)
        put(0xE0, HidHardwareKeyMeta(label = "LCtrl", isModifier = true))
        put(0xE1, HidHardwareKeyMeta(label = "LShf", isModifier = true))
        put(0xE2, HidHardwareKeyMeta(label = "LAlt", isModifier = true))
        put(0xE3, HidHardwareKeyMeta(label = "Sup", isModifier = true))
        put(0xE4, HidHardwareKeyMeta(label = "RCtrl", isModifier = true))
        put(0xE5, HidHardwareKeyMeta(label = "RShf", isModifier = true))
        put(0xE6, HidHardwareKeyMeta(label = "RAlt", isModifier = true))
        put(0xE7, HidHardwareKeyMeta(label = "RSup", isModifier = true))
    }

    private val fallbackCustomLabels: Map<Int, String> = mapOf(
        Constants.KEYCODE_HID_MOUSE_LMB to "LMB",
        Constants.KEYCODE_HID_MOUSE_MMB to "MMB",
        Constants.KEYCODE_HID_MOUSE_RMB to "RMB",
        Constants.KEYCODE_HID_TOGGLE_MOUSE_PANEL to "Pad",
        Constants.KEYCODE_HID_SWAP_PANELS to "⇄",
        Constants.KEYCODE_HID_WIDEN_MOUSE_PANEL to "W+",
        Constants.KEYCODE_HID_NARROW_MOUSE_PANEL to "W-",
        Constants.KEYCODE_HID_SHIFT_UP to "▲",
        Constants.KEYCODE_HID_SHIFT_DOWN to "▼",
        Constants.KEYCODE_HID_CYCLE_LAYOUT to "Lay",
        Constants.KEYCODE_HID_BT_CONNECT to "BT",
        Constants.KEYCODE_HID_CLOSE_MODE to "✕",
        Constants.KEYCODE_HID_OPEN_CLIPBOARD to "Clip",
        Constants.KEYCODE_HID_CLIPBOARD_ERASE to "clear"
    )

    private val asciiToHidMap: Map<Char, Pair<Int, Int>> = buildMap {
        // Letters a-z and A-Z
        for (i in 0 until 26) {
            val usage = 0x04 + i
            put('a' + i, 0 to usage)
            put('A' + i, MOD_LEFT_SHIFT to usage)
        }
        // Digits 1-0 and shifted symbols
        val digits = "1234567890"
        val shiftedDigits = "!@#$%^&*()"
        for (i in digits.indices) {
            val usage = 0x1E + i
            put(digits[i], 0 to usage)
            put(shiftedDigits[i], MOD_LEFT_SHIFT to usage)
        }
        // Whitespace & control
        put('\n', 0 to 0x28)
        put('\r', 0 to 0x28)
        put('\t', 0 to 0x2B)
        put(' ', 0 to 0x2C)

        // Punctuation
        put('-', 0 to 0x2D)
        put('_', MOD_LEFT_SHIFT to 0x2D)
        put('=', 0 to 0x2E)
        put('+', MOD_LEFT_SHIFT to 0x2E)
        put('[', 0 to 0x2F)
        put('{', MOD_LEFT_SHIFT to 0x2F)
        put(']', 0 to 0x30)
        put('}', MOD_LEFT_SHIFT to 0x30)
        put('\\', 0 to 0x31)
        put('|', MOD_LEFT_SHIFT to 0x31)
        put(';', 0 to 0x33)
        put(':', MOD_LEFT_SHIFT to 0x33)
        put('\'', 0 to 0x34)
        put('"', MOD_LEFT_SHIFT to 0x34)
        put('`', 0 to 0x35)
        put('~', MOD_LEFT_SHIFT to 0x35)
        put(',', 0 to 0x36)
        put('<', MOD_LEFT_SHIFT to 0x36)
        put('.', 0 to 0x37)
        put('>', MOD_LEFT_SHIFT to 0x37)
        put('/', 0 to 0x38)
        put('?', MOD_LEFT_SHIFT to 0x38)
    }

    fun getHardwareKeyMeta(usage: Int?): HidHardwareKeyMeta? = usage?.let { hardwareKeyMetaMap[it] }

    fun isStandardHardwareKey(code: Int?): Boolean {
        return code != null && (code in 0x04..0x65 || code in 0xE0..0xE7)
    }

    fun isModifierUsage(code: Int?): Boolean {
        return code != null && code in 0xE0..0xE7
    }

    fun modifierBitForUsage(usage: Int): Int {
        return if (usage in 0xE0..0xE7) 1 shl (usage - 0xE0) else 0
    }

    fun isMouseButtonCode(code: Int?): Boolean {
        return code == Constants.KEYCODE_HID_MOUSE_LMB ||
            code == Constants.KEYCODE_HID_MOUSE_MMB ||
            code == Constants.KEYCODE_HID_MOUSE_RMB
    }

    fun mouseButtonBitForCode(code: Int): Int {
        return when (code) {
            Constants.KEYCODE_HID_MOUSE_LMB -> MOUSE_BUTTON_LEFT
            Constants.KEYCODE_HID_MOUSE_RMB -> MOUSE_BUTTON_RIGHT
            Constants.KEYCODE_HID_MOUSE_MMB -> MOUSE_BUTTON_MIDDLE
            else -> 0
        }
    }

    fun isTouchpadCode(code: Int?): Boolean {
        return code == Constants.KEYCODE_HID_TOUCHPAD
    }

    fun isHidServiceOrClipboardCode(code: Int?): Boolean {
        return code != null && code <= -1010
    }

    fun isHidNamespaceCode(code: Int?): Boolean {
        return code != null && code <= Constants.KEYCODE_HID_IGNORE
    }

    /**
     * Normalizes a [Key] when constructing a layout in HID mode.
     *
     * - Standard hardware keys (`0x04..0x65`, `0xE0..0xE7`) force canonical labels/icons/modifiers
     *   and disable software repeat and long-press actions so behavior matches real hardware.
     * - HID custom keys (`<= -1000`) preserve all JSON visual/behavior attributes, supplying a
     *   fallback label only when both `label` and `icon` are omitted (except blank-by-design keys).
     * - Any key without a valid HID code is returned unchanged and ignored by `HidTouchController`.
     */
    fun normalizeKeyForHid(key: Key): Key {
        val code = key.keyCodeHID
        if (isStandardHardwareKey(code)) {
            val meta = hardwareKeyMetaMap[code]
            return if (meta != null) {
                key.copy(
                    keyCode = null,
                    keyCodeLongPress = null,
                    label = meta.label,
                    labelLongPress = meta.shiftedLabel,
                    icon = meta.icon,
                    isRepeatable = false,
                    isModifier = meta.isModifier,
                    preserveLabelCase = meta.preserveLabelCase,
                    preserveSmallLabelCase = true
                )
            } else {
                key.copy(
                    keyCode = null,
                    keyCodeLongPress = null,
                    isRepeatable = false,
                    preserveSmallLabelCase = true
                )
            }
        }

        if (isHidNamespaceCode(code)) {
            val needsFallback = key.label.isNullOrEmpty() && key.icon.isNullOrEmpty()
            val fallbackLabel = if (needsFallback) fallbackCustomLabels[code] else null
            return if (fallbackLabel != null) {
                key.copy(label = fallbackLabel)
            } else {
                key
            }
        }

        return key
    }

    /**
     * Converts a printable ASCII character (plus `\n`, `\r`, `\t`) into `(modifierMask, hidUsageId)`.
     * Returns `null` for unsupported characters.
     */
    fun asciiToHidKeyStroke(ch: Char): Pair<Int, Int>? = asciiToHidMap[ch]
}
