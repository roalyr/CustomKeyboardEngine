package com.roalyr.customkeyboardengine

import android.os.Environment

class Constants {
    companion object{
        const val LAYOUT_LANGUAGE_DEFAULT = "keyboard_en_default"
        const val LAYOUT_SERVICE_DEFAULT = "keyboard_service_default"
        const val LAYOUT_CLIPBOARD_DEFAULT = "keyboard_clipboard_default"
        const val LAYOUT_HID_DEFAULT = "keyboard_hid_qwerty_default"
        const val LAYOUT_HID_EXTENDED_DEFAULT = "keyboard_hid_extended_default"
        const val LAYOUT_HID_SERVICE_DEFAULT = "keyboard_hid_service_default"
        const val LAYOUT_HID_MOUSE_DEFAULT = "keyboard_hid_mouse_default"
        const val LAYOUT_HID_MOUSE_BUTTONS_DEFAULT = "keyboard_hid_mouse_buttons_default"
        const val LAYOUT_HID_CLIPBOARD_DEFAULT = "keyboard_hid_clipboard_default"
        const val REFERENCE_DEFAULT = "reference.md"

        // Keyboard internals.
        const val KEYBOARD_MINIMAL_WIDTH = 500
        const val KEYBOARD_MINIMAL_HEIGHT = 500
        const val KEYBOARD_TRANSLATION_INCREMENT = 50
        const val KEYBOARD_TRANSLATION_TOP_OFFSET = 20
        const val KEYBOARD_TRANSLATION_BOTTOM_OFFSET = 40
        const val KEYBOARD_SCALE_INCREMENT = 50
        const val KEYCODE_IGNORE = -1 // Placeholder key code for short or long press to perform no action
        const val CLIPBOARD_MAX_SIZE = 10 // Define maximum clipboard size

        // Key timing constants (milliseconds)
        const val LONGPRESS_TIMEOUT_MS = 250L
        const val REPEAT_START_DELAY_MS = 250L
        const val REPEAT_INTERVAL_MS = 50L

        // Touch correction defaults (in pixels, applied after scaling)
        const val DEFAULT_TOUCH_CORRECTION_X = 0f
        const val DEFAULT_TOUCH_CORRECTION_Y = 0f

        // Custom keycodes.
        const val KEYCODE_CLOSE_FLOATING_KEYBOARD = -10
        const val KEYCODE_OPEN_FLOATING_KEYBOARD = -11
        const val KEYCODE_SWITCH_KEYBOARD_MODE = -12
        const val KEYCODE_ENLARGE_FLOATING_KEYBOARD = -13
        const val KEYCODE_SHRINK_FLOATING_KEYBOARD = -14
        const val KEYCODE_ENLARGE_FLOATING_KEYBOARD_VERT = -15
        const val KEYCODE_SHRINK_FLOATING_KEYBOARD_VERT = -16
        const val KEYCODE_MOVE_FLOATING_KEYBOARD_LEFT = -17
        const val KEYCODE_MOVE_FLOATING_KEYBOARD_RIGHT = -18
        const val KEYCODE_MOVE_FLOATING_KEYBOARD_UP = -19
        const val KEYCODE_MOVE_FLOATING_KEYBOARD_DOWN = -20
        const val KEYCODE_CYCLE_LANGUAGE_LAYOUT = -21
        const val KEYCODE_CLIPBOARD_ENTRY = -22
        const val KEYCODE_CLIPBOARD_ERASE = -23
        const val KEYCODE_OPEN_CLIPBOARD = -24

        // Dedicated HID-only keycode namespace (<= -1000).
        const val KEYCODE_HID_IGNORE = -1000
        const val KEYCODE_HID_MOUSE_LMB = -1001
        const val KEYCODE_HID_MOUSE_MMB = -1002
        const val KEYCODE_HID_MOUSE_RMB = -1003
        const val KEYCODE_HID_TOUCHPAD = -1004
        const val KEYCODE_HID_TOGGLE_MOUSE_PANEL = -1010
        const val KEYCODE_HID_SWAP_PANELS = -1011
        const val KEYCODE_HID_WIDEN_MOUSE_PANEL = -1012
        const val KEYCODE_HID_NARROW_MOUSE_PANEL = -1013
        const val KEYCODE_HID_SHIFT_UP = -1014
        const val KEYCODE_HID_SHIFT_DOWN = -1015
        const val KEYCODE_HID_CYCLE_LAYOUT = -1016
        const val KEYCODE_HID_BT_CONNECT = -1017
        const val KEYCODE_HID_CLOSE_MODE = -1018
        const val KEYCODE_HID_OPEN_CLIPBOARD = -1020
        const val KEYCODE_HID_CLIPBOARD_ENTRY = -1021
        const val KEYCODE_HID_CLIPBOARD_ERASE = -1022
        const val KEYCODE_HID_SENSITIVITY_DOWN = -1023
        const val KEYCODE_HID_SENSITIVITY_DISPLAY = -1024
        const val KEYCODE_HID_SENSITIVITY_UP = -1025

        // HID touchpad & split panel defaults.
        const val DEFAULT_TOUCHPAD_SENSITIVITY = 1.0f
        const val TOUCHPAD_SENSITIVITY_MIN = 0.2f
        const val TOUCHPAD_SENSITIVITY_MAX = 4.0f
        const val TOUCHPAD_SENSITIVITY_STEP = 0.1f
        const val DEFAULT_TOUCHPAD_TAP_TO_CLICK = true
        const val DEFAULT_HID_KEEP_ALIVE = true
        const val HID_KEEP_ALIVE_INTERVAL_MS = 1500L
        const val TOUCHPAD_TAP_TIMEOUT_MS = 200L
        const val TOUCHPAD_TAP_SLOP_PX = 14f
        const val TOUCHPAD_TAP_SLOP_DP = 6f
        const val TOUCHPAD_TAP_CLICK_DURATION_MS = 25L
        const val TOUCHPAD_DOUBLE_TAP_WINDOW_MS = 300L
        const val HID_DEFAULT_MOUSE_PANEL_WIDTH_FRACTION = 0.14f
        const val HID_MIN_MOUSE_PANEL_WIDTH_FRACTION = 0.14f
        const val HID_MAX_MOUSE_PANEL_WIDTH_FRACTION = 0.45f
        const val HID_FIXED_SIDE_PANEL_WIDTH_FRACTION = 0.14f
        const val HID_MOUSE_BUTTONS_INNER_WEIGHT = 0.92f
        const val HID_MOUSE_BUTTONS_WIDTH_FRACTION = 0.08f

        // Default values.
        const val DEFAULT_KEY_HEIGHT = 40f // Logical DP
        const val DEFAULT_KEY_WIDTH = 10f  // Percentage of row width
        const val DEFAULT_LOGICAL_ROW_GAP = 0f // Logical DP
        const val DEFAULT_LOGICAL_KEY_GAP = 0f // Percentage of row width
        const val TOTAL_LOGICAL_WIDTH = 100f

        // Rendering defaults.
        const val DEFAULT_RENDERED_KEY_GAP = 5f
        const val DEFAULT_RENDERED_ROW_GAP = 5f
        const val DEFAULT_KEY_CORNER_RADIUS_FACTOR = 0.1f

        /**
         * Default accent color used for rendering when theme resolution fails.
         * Value: Soft purple (#6A5ACD)
         */
        const val DEFAULT_ACCENT_COLOR = 0xFF6A5ACD.toInt()

        /**
         * Default text color for dark theme rendering.
         * Value: Light grey (#CCCCCC)
         */
        const val TEXT_COLOR_DARK_THEME = 0xFFCCCCCC.toInt()

        /**
         * Default text color for light theme rendering.
         * Value: Dark grey (#333333)
         */
        const val TEXT_COLOR_LIGHT_THEME = 0xFF333333.toInt()

        /**
         * Margin from the top of the screen for error popups.
         */
        const val ERROR_POPUP_MARGIN_TOP = 50

        // Rendering text size factors (relative to key height)
        const val TEXT_SIZE_FACTOR_ICON = 0.6f
        const val TEXT_SIZE_FACTOR_SMALL_LABEL = 0.32f
        const val TEXT_SIZE_FACTOR_PRIMARY_LABEL = 0.37f
        const val TEXT_SIZE_FACTOR_CENTERED_LABEL = 0.5f
        const val TEXT_SIZE_FACTOR_MODIFIER_LABEL = 0.4f
        const val DEFAULT_MAX_KEY_LABEL_SIZE = 22.0f // Logical DP cap for primary key labels (<= 0 disables)
        const val SMALL_LABEL_Y_POSITION_FACTOR = 0.35f
        const val LABEL_Y_OFFSET_FACTOR = 0.3f
        const val CLIPBOARD_KEY_PADDING_FACTOR = 0.1f

        // Theme override constants
        const val THEME_MODE_SYSTEM = 0  // Follow system dark/light
        const val THEME_MODE_DARK = 1    // Force dark theme
        const val THEME_MODE_LIGHT = 2   // Force light theme
        const val DEFAULT_THEME_MODE = THEME_MODE_SYSTEM
        const val DEFAULT_CUSTOM_ACCENT_COLOR = ""  // Empty = use system accent

        // Paths
        private const val APP_MEDIA_NAME = "com.roalyr.customkeyboardengine"
        private const val LAYOUTS_DIRECTORY_NAME = "layouts"
        private const val LAYOUTS_LANGUAGE_NAME = "layouts-language"
        private const val LAYOUTS_SERVICE_NAME = "layouts-service"
        private const val LAYOUTS_HID_NAME = "layouts-hid"

        // Settings file constants
        /**
         * Filename for user-overridable settings (`settings.json`).
         * Located at: `Android/media/com.roalyr.customkeyboardengine/settings.json`
         */
        const val SETTINGS_FILENAME = "settings.json"

        /**
         * Resource name for default settings (`R.raw.settings_default`).
         * Used as fallback when user settings are missing or invalid.
         */
        const val SETTINGS_DEFAULT = "settings_default"

        val MEDIA_APP_DIRECTORY: String
            get() = "${Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS).parent}/Android/media/$APP_MEDIA_NAME/"

        val MEDIA_LAYOUTS_LANGUAGE_DIRECTORY: String
            get() = "$MEDIA_APP_DIRECTORY/$LAYOUTS_DIRECTORY_NAME/$LAYOUTS_LANGUAGE_NAME"

        val MEDIA_LAYOUTS_SERVICE_DIRECTORY: String
            get() = "$MEDIA_APP_DIRECTORY/$LAYOUTS_DIRECTORY_NAME/$LAYOUTS_SERVICE_NAME"

        val MEDIA_LAYOUTS_HID_DIRECTORY: String
            get() = "$MEDIA_APP_DIRECTORY/$LAYOUTS_DIRECTORY_NAME/$LAYOUTS_HID_NAME"

        val MEDIA_SETTINGS_FILE: String
            get() = "${MEDIA_APP_DIRECTORY}${SETTINGS_FILENAME}"

    }

    object PermissionTypes {
        const val EXTRA_TYPE = "EXTRA_PERMISSION_TYPE"
        const val OVERLAY = "PERMISSION_TYPE_OVERLAY"
        const val STORAGE = "PERMISSION_TYPE_STORAGE"
        const val BLUETOOTH = "PERMISSION_TYPE_BLUETOOTH"
    }

    object RequestCodes {
        const val STORAGE_PERMISSIONS = 1001
        const val BLUETOOTH_PERMISSIONS = 1002
    }


}