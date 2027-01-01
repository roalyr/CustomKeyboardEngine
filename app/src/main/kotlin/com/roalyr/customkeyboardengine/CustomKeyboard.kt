package com.roalyr.customkeyboardengine

import android.content.Context
import android.view.KeyEvent
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Represents the root keyboard layout structure with default spacing and sizing values.
 *
 * @property rows List of [Row] objects defining the keyboard layout.
 * @property defaultKeyHeight Default height for all keys in DP (fallback for Row and Key levels).
 * @property defaultKeyWidth Default width for all keys as percentage of row width.
 * @property defaultLogicalRowGap Default vertical gap between rows in DP.
 * @property defaultLogicalKeyGap Default horizontal gap between keys as percentage of row width.
 */
@Serializable
data class KeyboardLayout(
    val rows: List<Row>,
    val defaultKeyHeight: Float? = null, // Absolute logical DP (null = use settings or Constants)
    val defaultKeyWidth: Float? = null,  // Percentage of row width (null = use settings or Constants)
    val defaultLogicalRowGap: Float? = null, // Absolute logical DP (null = use settings or Constants)
    val defaultLogicalKeyGap: Float? = null  // Percentage of row width (null = use settings or Constants)
)

/**
 * Represents a single row in the keyboard with optional overrides for spacing and sizing.
 *
 * @property keys List of [Key] objects in this row.
 * @property logicalRowGap Optional vertical gap below this row; overrides [KeyboardLayout.defaultLogicalRowGap].
 * @property defaultKeyHeight Optional height for keys in this row; overrides [KeyboardLayout.defaultKeyHeight].
 * @property defaultKeyWidth Optional width for keys in this row; overrides [KeyboardLayout.defaultKeyWidth].
 * @property defaultLogicalKeyGap Optional horizontal gap for keys in this row; overrides [KeyboardLayout.defaultLogicalKeyGap].
 */
@Serializable
data class Row(
    val keys: List<Key>,
    val logicalRowGap: Float? = null, // Overrides KeyboardLayout.defaultLogicalRowGap for this row
    val defaultKeyHeight: Float? = null, // Overrides KeyboardLayout.defaultKeyHeight for this row
    val defaultKeyWidth: Float? = null, // Overrides KeyboardLayout.defaultKeyWidth for this row
    val defaultLogicalKeyGap: Float? = null // Overrides KeyboardLayout.defaultLogicalKeyGap for this row
)

/**
 * Represents a single key in the keyboard with positioning, styling, and action properties.
 *
 * @property keyCode Primary key code; if null, the key commits its [label].
 * @property keyCodeLongPress Optional key code triggered on long press.
 * @property label Primary text displayed on the key.
 * @property labelLongPress Optional secondary text shown on long press.
 * @property icon Optional path to drawable icon (e.g., `@drawable/ic_backspace`).
 * @property keyWidth Optional width as percentage of row width.
 * @property keyHeight Optional height in DP.
 * @property logicalKeyGap Optional horizontal gap to next key as percentage of row width.
 * @property isRepeatable If true, key repeats when held (automatically overridden to false if long press is defined).
 * @property isModifier If true, key is rendered as a modifier key (e.g., Shift, Tab).
 * @property preserveLabelCase If true, label case is not changed by Shift or Caps Lock.
 * @property preserveSmallLabelCase If true, small label case is not changed by Shift or Caps Lock.
 * @property x Logical X position (auto-calculated, do not set manually).
 * @property y Logical Y position (auto-calculated, do not set manually).
 * @property id Unique key identifier within layout (auto-calculated, do not set manually).
 */
@Serializable
data class Key(
    val keyCode: Int? = null,
    val keyCodeHID: Int? = null,
    val keyCodeLongPress: Int? = null,
    var label: String? = null,
    val labelLongPress: String? = null,
    val icon: String? = null,
    val comment: String? = null,

    var keyWidth: Float? = null, // Width percentage
    var keyHeight: Float? = null, // Absolute logical DP
    var logicalKeyGap: Float? = null, // Gap percentage

    val isRepeatable: Boolean? = false,
    val isModifier: Boolean? = false,

    val preserveLabelCase: Boolean? = false,
    val preserveSmallLabelCase: Boolean? = false,

    var x: Float = 0f, // Logical X
    var y: Float = 0f,  // Logical Y
    var id: Int = 0 // Unique ID for each key
) {
    /** True when this key defines a long-press key code or non-empty long-press label. */
    val hasLongPress: Boolean
        get() = keyCodeLongPress != null || !labelLongPress.isNullOrEmpty()

    /** True only when the key is repeatable AND does not define a long-press action. */
    val isEffectivelyRepeatable: Boolean
        get() = (isRepeatable == true) && !hasLongPress
}

/**
 * Pure helper to resolve displayed key label casing based on current meta state.
 */
object LabelCaseResolver {
    private val metaKeyCodes = setOf(
        KeyEvent.KEYCODE_SHIFT_LEFT,
        KeyEvent.KEYCODE_SHIFT_RIGHT,
        KeyEvent.KEYCODE_CTRL_LEFT,
        KeyEvent.KEYCODE_CTRL_RIGHT,
        KeyEvent.KEYCODE_ALT_LEFT,
        KeyEvent.KEYCODE_ALT_RIGHT,
        KeyEvent.KEYCODE_CAPS_LOCK
    )

    private fun isMetaKeyToggled(
        code: Int?,
        isShiftOn: Boolean,
        isCtrlOn: Boolean,
        isAltOn: Boolean,
        isCapsLockOn: Boolean
    ): Boolean {
        return when (code) {
            KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> isShiftOn
            KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> isCtrlOn
            KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> isAltOn
            KeyEvent.KEYCODE_CAPS_LOCK -> isCapsLockOn
            else -> false
        }
    }

    fun resolve(
        text: String?,
        keyCode: Int?,
        isModifier: Boolean?,
        preserveCase: Boolean?,
        isShiftOn: Boolean,
        isCtrlOn: Boolean,
        isAltOn: Boolean,
        isCapsLockOn: Boolean
    ): String? {
        if (text == null || preserveCase == true) return text

        val isMetaKey = keyCode != null && keyCode in metaKeyCodes
        val isToggled = isMetaKeyToggled(keyCode, isShiftOn, isCtrlOn, isAltOn, isCapsLockOn)

        return when {
            isMetaKey && isToggled -> text.uppercase()
            isMetaKey && !isToggled -> text.lowercase()
            isModifier == true -> text
            isShiftOn || isCapsLockOn -> text.uppercase()
            else -> text.lowercase()
        }
    }
}

/**
 * User-overridable settings loaded from `settings.json`.
 *
 * All properties are non-null with defaults so kotlinx.serialization can safely coerce missing or null values.
 */
@Serializable
data class KeyboardSettings(
    // Keyboard dimensions
    val keyboardMinimalWidth: Int = Constants.KEYBOARD_MINIMAL_WIDTH,
    val keyboardMinimalHeight: Int = Constants.KEYBOARD_MINIMAL_HEIGHT,

    // Translation/Scale
    val keyboardTranslationIncrement: Int = Constants.KEYBOARD_TRANSLATION_INCREMENT,
    val keyboardScaleIncrement: Int = Constants.KEYBOARD_SCALE_INCREMENT,

    // Key defaults
    val defaultKeyHeight: Float = Constants.DEFAULT_KEY_HEIGHT,
    val defaultKeyWidth: Float = Constants.DEFAULT_KEY_WIDTH,
    val defaultLogicalRowGap: Float = Constants.DEFAULT_LOGICAL_ROW_GAP,
    val defaultLogicalKeyGap: Float = Constants.DEFAULT_LOGICAL_KEY_GAP,

    // Rendering
    val renderedKeyGap: Float = Constants.DEFAULT_RENDERED_KEY_GAP,
    val renderedRowGap: Float = Constants.DEFAULT_RENDERED_ROW_GAP,
    val keyCornerRadiusFactor: Float = Constants.DEFAULT_KEY_CORNER_RADIUS_FACTOR,
    val maxKeyLabelSize: Float = Constants.DEFAULT_MAX_KEY_LABEL_SIZE,

    // Touch correction (pixel offset applied to touch coordinates)
    val touchCorrectionX: Float = Constants.DEFAULT_TOUCH_CORRECTION_X,
    val touchCorrectionY: Float = Constants.DEFAULT_TOUCH_CORRECTION_Y,

    // HID touchpad tuning
    val touchpadSensitivity: Float = Constants.DEFAULT_TOUCHPAD_SENSITIVITY,
    val touchpadTapToClick: Boolean = Constants.DEFAULT_TOUCHPAD_TAP_TO_CLICK,
    val hidKeepAlive: Boolean = Constants.DEFAULT_HID_KEEP_ALIVE,
    val hidSidePanelWidthFraction: Float = Constants.HID_FIXED_SIDE_PANEL_WIDTH_FRACTION,
    val hidSidePanelInnerRatio: Float = Constants.HID_MOUSE_BUTTONS_INNER_WEIGHT,

    // Theme overrides
    val themeMode: Int = Constants.DEFAULT_THEME_MODE,        // 0=system, 1=dark, 2=light
    val customAccentColor: String = Constants.DEFAULT_CUSTOM_ACCENT_COLOR  // Empty=system, else Hex string (#RRGGBB or #AARRGGBB)
)


/**
 * Manages keyboard layout structure, key positioning, and layout calculations.
 *
 * @property layout The root [KeyboardLayout] configuration.
 * @property settings Optional user settings for defaults override.
 * @property rows Computed list of [Row] objects with calculated positions and dimensions.
 */
class CustomKeyboard(
    private val layout: KeyboardLayout,
    private val settings: KeyboardSettings? = null,
    private val isHidMode: Boolean = false
) {
    /** Compatibility constructor accepting Android [Context]. */
    constructor(
        @Suppress("UNUSED_PARAMETER") context: Context,
        layout: KeyboardLayout,
        settings: KeyboardSettings? = null,
        isHidMode: Boolean = false
    ) : this(layout, settings, isHidMode)

    // Effective default values: Layout JSON > Settings > Constants
    private val effectiveDefaultKeyHeight: Float
        get() = layout.defaultKeyHeight ?: settings?.defaultKeyHeight ?: Constants.DEFAULT_KEY_HEIGHT
    private val effectiveDefaultKeyWidth: Float
        get() = layout.defaultKeyWidth ?: settings?.defaultKeyWidth ?: Constants.DEFAULT_KEY_WIDTH
    private val effectiveDefaultLogicalRowGap: Float
        get() = layout.defaultLogicalRowGap ?: settings?.defaultLogicalRowGap ?: Constants.DEFAULT_LOGICAL_ROW_GAP
    private val effectiveDefaultLogicalKeyGap: Float
        get() = layout.defaultLogicalKeyGap ?: settings?.defaultLogicalKeyGap ?: Constants.DEFAULT_LOGICAL_KEY_GAP

    /** Pre-calculated rows with computed key positions and dimensions. */
    val rows: List<Row> = buildRows(layout)

    /** Cached flat list of all keys in layout order to avoid per-touch allocations. */
    private val allKeysCache: List<Key> = rows.flatMap { it.keys }

    /**
     * Total logical width of the keyboard (fixed at 100 logical units).
     */
    val totalLogicalWidth: Float
        get() = Constants.TOTAL_LOGICAL_WIDTH

    /**
     * Total logical height of the keyboard, pre-computed as sum of all row heights and gaps.
     */
    val totalLogicalHeight: Float = rows.fold(0f) { acc, row ->
        val rowHeight = row.defaultKeyHeight ?: effectiveDefaultKeyHeight
        val rowGap = row.logicalRowGap ?: effectiveDefaultLogicalRowGap
        acc + rowHeight + rowGap
    }

    /**
     * Constructs keyboard rows with calculated positions and dimensions for each key.
     *
     * Performs cascade resolution of sizing and spacing values from Key → Row → KeyboardLayout.
     * Assigns unique IDs and logical coordinates (x, y) to each key.
     * Normalizes [Key.isRepeatable] to `false` when long-press is defined.
     *
     * @param layout The keyboard layout containing row definitions.
     * @return List of rows with calculated key positions and dimensions.
     * @throws IllegalArgumentException if layout contains no rows.
     */
    private fun buildRows(layout: KeyboardLayout): List<Row> {
        val builtRows = mutableListOf<Row>()
        var currentY = 0f
        var uniqueIdCounter = 0 // Unique ID for all keys

        layout.rows.forEach { row ->
            val rowHeight = row.defaultKeyHeight ?: effectiveDefaultKeyHeight
            val rowGap = row.logicalRowGap ?: effectiveDefaultLogicalRowGap
            val defaultWidth = row.defaultKeyWidth ?: effectiveDefaultKeyWidth
            val defaultGap = row.defaultLogicalKeyGap ?: effectiveDefaultLogicalKeyGap

            var currentX = 0f
            val keys = row.keys.map { rawKey ->
                val resolvedWidth = rawKey.keyWidth ?: defaultWidth
                val resolvedHeight = rawKey.keyHeight ?: rowHeight
                val resolvedGap = rawKey.logicalKeyGap ?: defaultGap
                val resolvedKey = rawKey.copy(
                    keyWidth = resolvedWidth,
                    keyHeight = resolvedHeight,
                    logicalKeyGap = resolvedGap,
                    isRepeatable = if (rawKey.hasLongPress) false else rawKey.isRepeatable,
                    x = currentX,
                    y = currentY,
                    id = uniqueIdCounter++
                )
                val key = if (isHidMode) HidKeyTable.normalizeKeyForHid(resolvedKey) else resolvedKey
                currentX += resolvedWidth + resolvedGap
                key
            }

            builtRows.add(Row(keys, rowGap, rowHeight, defaultWidth, defaultGap))
            currentY += rowHeight + rowGap
        }
        if (builtRows.isEmpty()) {
            throw IllegalArgumentException("No rows defined in the keyboard layout")
        }
        return builtRows
    }

    /**
     * Retrieves all keys from all rows in the keyboard layout.
     *
     * @return Cached flat list of all [Key] objects in layout order.
     */
    fun getAllKeys(): List<Key> = allKeysCache

    /**
     * Retrieves the key at the specified logical coordinates.
     *
     * Uses hit-testing to find the key containing the point (x, y).
     *
     * @param x Logical X coordinate.
     * @param y Logical Y coordinate.
     * @return The [Key] at the given coordinates, or null if no key is found.
     */
    fun getKeyAt(x: Float, y: Float): Key? {
        return allKeysCache.firstOrNull { key ->
            x >= key.x && x < (key.x + (key.keyWidth ?: 0f)) &&
                y >= key.y && y < (key.y + (key.keyHeight ?: 0f))
        }
    }

    /**
     * Retrieves a key by its key code or long-press key code.
     *
     * @param code The key code to search for (matches either [Key.keyCode] or [Key.keyCodeLongPress]).
     * @return The [Key] with the matching code, or null if not found.
     */
    fun getKeyByCode(code: Int): Key? {
        return allKeysCache.firstOrNull { it.keyCode == code || it.keyCodeLongPress == code }
    }

    companion object {
        private const val TAG = "CustomKeyboard"
        private val jsonParser = Json {
            coerceInputValues = true
            ignoreUnknownKeys = true
        }

        /**
         * Creates a [CustomKeyboard] instance from a JSON string without requiring an Android [Context].
         */
        fun fromJson(
            json: String,
            settings: KeyboardSettings? = null,
            isHidMode: Boolean = false
        ): CustomKeyboard {
            val layout = jsonParser.decodeFromString<KeyboardLayout>(json)
            return CustomKeyboard(layout, settings, isHidMode)
        }

        /**
         * Creates a [CustomKeyboard] instance from a JSON string.
         *
         * Uses kotlinx.serialization with [coerceInputValues] enabled to handle missing optional fields gracefully.
         *
         * @param context Android context for resource access.
         * @param json JSON string containing keyboard layout definition.
         * @param settings Optional user settings to override layout defaults.
         * @return New [CustomKeyboard] instance.
         * @throws kotlinx.serialization.SerializationException if JSON is invalid or cannot be parsed.
         */
        fun fromJson(
            @Suppress("UNUSED_PARAMETER") context: Context,
            json: String,
            settings: KeyboardSettings? = null,
            isHidMode: Boolean = false
        ): CustomKeyboard = fromJson(json, settings, isHidMode)

        /**
         * Creates a [CustomKeyboard] instance from a JSON file.
         *
         * Safely handles file reading errors and parsing exceptions via callback.
         *
         * @param context Android context for resource access.
         * @param file File containing keyboard layout JSON definition.
         * @param settings Optional user settings to override layout defaults.
         * @param onError Callback invoked with error message if parsing fails.
         * @return New [CustomKeyboard] instance, or null if parsing failed.
         */
        fun fromJsonFile(
            @Suppress("UNUSED_PARAMETER") context: Context,
            file: File,
            settings: KeyboardSettings? = null,
            isHidMode: Boolean = false,
            onError: (String) -> Unit
        ): CustomKeyboard? {
            return try {
                val content = file.readText()
                fromJson(content, settings, isHidMode)
            } catch (e: Exception) {
                val errorMessage = "$TAG: Error parsing file ${file.name}: ${e.message}"
                onError(errorMessage)
                null
            }
        }
    }
}
