package com.roalyr.customkeyboardengine

import android.content.Context
import android.content.res.Resources
import android.view.WindowManager
import kotlinx.serialization.json.Json
import java.io.File

class ClassFunctionsFiles {
    companion object {
        private const val TAG = "ClassFunctionsFiles"

        fun ensureMediaDirectoriesExistAndCopyDefaults(
            windowManager: WindowManager,
            context: Context,
            resources: Resources
        ): Boolean {
            val appDir = File(Constants.MEDIA_APP_DIRECTORY)
            val languageDir = File(Constants.MEDIA_LAYOUTS_LANGUAGE_DIRECTORY)
            val serviceDir = File(Constants.MEDIA_LAYOUTS_SERVICE_DIRECTORY)
            val hidDir = File(Constants.MEDIA_LAYOUTS_HID_DIRECTORY)

            // Ensure the language directory exists
            if (!languageDir.exists() && !languageDir.mkdirs()) {
                val errorMsg = "Failed to create language directory: ${languageDir.absolutePath}"
                ClassFunctionsPopups.showErrorPopup(windowManager, context, TAG, errorMsg)
                return false
            }

            // Ensure the service directory exists
            if (!serviceDir.exists() && !serviceDir.mkdirs()) {
                val errorMsg = "Failed to create service directory: ${serviceDir.absolutePath}"
                ClassFunctionsPopups.showErrorPopup(windowManager, context, TAG, errorMsg)
                return false
            }

            // Ensure the HID layouts directory exists
            if (!hidDir.exists() && !hidDir.mkdirs()) {
                val errorMsg = "Failed to create HID directory: ${hidDir.absolutePath}"
                ClassFunctionsPopups.showErrorPopup(windowManager, context, TAG, errorMsg)
                return false
            }

            // Ensure default files are copied (overwritten if they exist)
            return listOf(
                copyDefaultFileAlways(
                    "${languageDir.absolutePath}/${Constants.LAYOUT_LANGUAGE_DEFAULT}.json",
                    R.raw.keyboard_default,
                    context,
                    windowManager,
                    resources
                ),
                copyDefaultFileAlways(
                    "${serviceDir.absolutePath}/${Constants.LAYOUT_SERVICE_DEFAULT}.json",
                    R.raw.keyboard_service,
                    context,
                    windowManager,
                    resources
                ),
                copyDefaultFileAlways(
                    "${serviceDir.absolutePath}/${Constants.LAYOUT_CLIPBOARD_DEFAULT}.json",
                    R.raw.keyboard_clipboard_default,
                    context,
                    windowManager,
                    resources
                ),
                copyDefaultFileAlways(
                    "${hidDir.absolutePath}/${Constants.LAYOUT_HID_DEFAULT}.json",
                    R.raw.keyboard_hid_qwerty_default,
                    context,
                    windowManager,
                    resources
                ),
                copyDefaultFileAlways(
                    "${hidDir.absolutePath}/${Constants.LAYOUT_HID_EXTENDED_DEFAULT}.json",
                    R.raw.keyboard_hid_extended_default,
                    context,
                    windowManager,
                    resources
                ),
                copyDefaultFileAlways(
                    "${serviceDir.absolutePath}/${Constants.LAYOUT_HID_SERVICE_DEFAULT}.json",
                    R.raw.keyboard_hid_service_default,
                    context,
                    windowManager,
                    resources
                ),
                copyDefaultFileAlways(
                    "${serviceDir.absolutePath}/${Constants.LAYOUT_HID_MOUSE_DEFAULT}.json",
                    R.raw.keyboard_hid_mouse_default,
                    context,
                    windowManager,
                    resources
                ),
                copyDefaultFileAlways(
                    "${serviceDir.absolutePath}/${Constants.LAYOUT_HID_MOUSE_BUTTONS_DEFAULT}.json",
                    R.raw.keyboard_hid_mouse_buttons_default,
                    context,
                    windowManager,
                    resources
                ),
                copyDefaultFileAlways(
                    "${serviceDir.absolutePath}/${Constants.LAYOUT_HID_CLIPBOARD_DEFAULT}.json",
                    R.raw.keyboard_hid_clipboard_default,
                    context,
                    windowManager,
                    resources
                ),
                copyDefaultFileAlways(
                    "${appDir.absolutePath}/${Constants.REFERENCE_DEFAULT}",
                    R.raw.reference,
                    context,
                    windowManager,
                    resources
                )
            ).all { it } // Return true only if all operations succeeded
        }

        private fun copyDefaultFileAlways(
            targetPath: String,
            rawResourceId: Int,
            context: Context,
            windowManager: WindowManager,
            resources: Resources
        ): Boolean {
            return try {
                val targetFile = File(targetPath)
                resources.openRawResource(rawResourceId).use { inputStream ->
                    targetFile.outputStream().use { outputStream ->
                        inputStream.copyTo(outputStream)
                    }
                }
                //Log.i(TAG, "Copied (or overwritten) default file to: $targetPath")
                true
            } catch (e: Exception) {
                val errorMsg = "Failed to copy default file to $targetPath. Error: ${e.message}"
                ClassFunctionsPopups.showErrorPopup(windowManager, context, TAG, errorMsg)
                false
            }
        }
    }
}

object SettingsManager {
    private const val TAG = "SettingsManager"

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }

    @Volatile
    private var cachedSettings: KeyboardSettings? = null

    /**
     * Loads keyboard settings from user file or defaults with caching.
     *
     * Attempts to load `settings.json` from the media directory. If the file doesn't exist
     * or parsing fails, falls back to built-in defaults from `R.raw.settings_default`.
     * Result is cached for subsequent calls.
     *
     * @param context Android context for resource access.
     * @param onError Callback invoked if parsing fails (receives error message).
     * @return [KeyboardSettings] instance with user or default values (never null).
     */
    /**
     * Parses a JSON string into [KeyboardSettings], ignoring unknown keys and coercing defaults.
     */
    internal fun parseSettingsJson(content: String): KeyboardSettings {
        return json.decodeFromString<KeyboardSettings>(content)
    }

    /**
     * Loads settings from [userFile], invoking [fallbackProvider] if the file does not exist or fails to parse.
     */
    internal fun loadSettingsFromFile(
        userFile: File,
        fallbackProvider: () -> KeyboardSettings,
        onError: (String) -> Unit
    ): KeyboardSettings {
        return if (userFile.exists()) {
            try {
                parseSettingsJson(userFile.readText())
            } catch (e: Exception) {
                onError(
                    "Failed to parse ${Constants.SETTINGS_FILENAME} at ${userFile.absolutePath}: ${e.message}. " +
                        "Falling back to defaults."
                )
                fallbackProvider()
            }
        } else {
            fallbackProvider()
        }
    }

    fun loadSettings(
        context: Context,
        onError: (String) -> Unit
    ): KeyboardSettings {
        cachedSettings?.let { return it }

        val userFile = File(Constants.MEDIA_SETTINGS_FILE)
        val settings = loadSettingsFromFile(
            userFile = userFile,
            fallbackProvider = { loadDefaultSettings(context, onError) },
            onError = onError
        )

        cachedSettings = settings
        return settings
    }

    /**
     * Loads built-in default settings from resources.
     *
     * Falls back to hard-coded [KeyboardSettings]() constructor if resource parsing fails,
     * ensuring settings are always available (never null).
     *
     * @param context Android context for resource access.
     * @param onError Callback invoked if resource parsing fails (receives error message).
     * @return [KeyboardSettings] instance with default values (never null).
     */
    private fun loadDefaultSettings(
        context: Context,
        onError: (String) -> Unit
    ): KeyboardSettings {
        return try {
            val text = context.resources.openRawResource(R.raw.settings_default)
                .bufferedReader()
                .use { it.readText() }
            json.decodeFromString<KeyboardSettings>(text)
        } catch (e: Exception) {
            onError(
                "Failed to parse built-in default settings resource (R.raw.settings_default): ${e.message}. " +
                    "Using hardcoded defaults."
            )
            KeyboardSettings() // Hard-coded fallback; never null
        }
    }

    /**
     * Clears the cached settings, forcing a reload on the next [loadSettings] call.
     *
     * Useful when settings file has been updated externally and should be re-read.
     */
    fun reloadSettings() {
        cachedSettings = null
    }
}
