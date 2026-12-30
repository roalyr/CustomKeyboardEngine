package com.roalyr.customkeyboardengine

import android.content.ClipboardManager
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import java.io.File

/**
 * Pure Kotlin helpers for key code mapping and key dispatch classification.
 * Testable on JVM without Android framework services.
 */
internal object KeyDispatchLogic {
    private val LABEL_TO_KEYCODE_MAP: Map<String, Int> = mapOf(
        "a" to KeyEvent.KEYCODE_A,
        "b" to KeyEvent.KEYCODE_B,
        "c" to KeyEvent.KEYCODE_C,
        "d" to KeyEvent.KEYCODE_D,
        "e" to KeyEvent.KEYCODE_E,
        "f" to KeyEvent.KEYCODE_F,
        "g" to KeyEvent.KEYCODE_G,
        "h" to KeyEvent.KEYCODE_H,
        "i" to KeyEvent.KEYCODE_I,
        "j" to KeyEvent.KEYCODE_J,
        "k" to KeyEvent.KEYCODE_K,
        "l" to KeyEvent.KEYCODE_L,
        "m" to KeyEvent.KEYCODE_M,
        "n" to KeyEvent.KEYCODE_N,
        "o" to KeyEvent.KEYCODE_O,
        "p" to KeyEvent.KEYCODE_P,
        "q" to KeyEvent.KEYCODE_Q,
        "r" to KeyEvent.KEYCODE_R,
        "s" to KeyEvent.KEYCODE_S,
        "t" to KeyEvent.KEYCODE_T,
        "u" to KeyEvent.KEYCODE_U,
        "v" to KeyEvent.KEYCODE_V,
        "w" to KeyEvent.KEYCODE_W,
        "x" to KeyEvent.KEYCODE_X,
        "y" to KeyEvent.KEYCODE_Y,
        "z" to KeyEvent.KEYCODE_Z,

        "0" to KeyEvent.KEYCODE_0,
        "1" to KeyEvent.KEYCODE_1,
        "2" to KeyEvent.KEYCODE_2,
        "3" to KeyEvent.KEYCODE_3,
        "4" to KeyEvent.KEYCODE_4,
        "5" to KeyEvent.KEYCODE_5,
        "6" to KeyEvent.KEYCODE_6,
        "7" to KeyEvent.KEYCODE_7,
        "8" to KeyEvent.KEYCODE_8,
        "9" to KeyEvent.KEYCODE_9,

        " " to KeyEvent.KEYCODE_SPACE,
        "." to KeyEvent.KEYCODE_PERIOD,
        "," to KeyEvent.KEYCODE_COMMA,
        ";" to KeyEvent.KEYCODE_SEMICOLON,
        "'" to KeyEvent.KEYCODE_APOSTROPHE,
        "/" to KeyEvent.KEYCODE_SLASH,
        "\\" to KeyEvent.KEYCODE_BACKSLASH,
        "`" to KeyEvent.KEYCODE_GRAVE,
        "[" to KeyEvent.KEYCODE_LEFT_BRACKET,
        "]" to KeyEvent.KEYCODE_RIGHT_BRACKET,
        "-" to KeyEvent.KEYCODE_MINUS,
        "=" to KeyEvent.KEYCODE_EQUALS
    )

    fun getKeycodeFromLabel(label: String): Int? = LABEL_TO_KEYCODE_MAP[label.lowercase()]

    fun shouldIgnoreKey(code: Int?): Boolean = code == Constants.KEYCODE_IGNORE

    fun isCustomKeyCode(code: Int?): Boolean {
        return code != null && code in Constants.KEYCODE_OPEN_CLIPBOARD..Constants.KEYCODE_CLOSE_FLOATING_KEYBOARD
    }
}

/**
 * Pure Kotlin tracker for sticky Shift/Ctrl/Alt modifiers and Caps Lock state.
 */
internal class MetaStateTracker {
    var isShiftOn: Boolean = false
        private set
    var isCtrlOn: Boolean = false
        private set
    var isAltOn: Boolean = false
        private set
    var isCapsLockOn: Boolean = false
        private set
    var metaState: Int = 0
        private set

    fun toggleShift() {
        metaState = metaState xor KeyEvent.META_SHIFT_ON
        isShiftOn = !isShiftOn
    }

    fun toggleCtrl() {
        metaState = metaState xor KeyEvent.META_CTRL_ON
        isCtrlOn = !isCtrlOn
    }

    fun toggleAlt() {
        metaState = metaState xor KeyEvent.META_ALT_ON
        isAltOn = !isAltOn
    }

    fun toggleCapsLock() {
        isCapsLockOn = !isCapsLockOn
    }

    fun effectiveMetaState(): Int {
        return if (isCapsLockOn) {
            metaState or KeyEvent.META_CAPS_LOCK_ON
        } else {
            metaState
        }
    }

    fun resetOneShot() {
        metaState = 0
        isShiftOn = false
        isCtrlOn = false
        isAltOn = false
    }
}

class CustomKeyboardService : InputMethodService() {

    private lateinit var windowManager: WindowManager
    private var floatingKeyboardView: CustomKeyboardView? = null
    private var keyboardView: CustomKeyboardView? = null
    private var serviceKeyboardView: CustomKeyboardView? = null
    private var inputView: View? = null

    private var languageLayouts = mutableListOf<Pair<CustomKeyboard, Boolean>>()
    private var serviceLayouts = mutableMapOf<String, Pair<CustomKeyboard, Boolean>>()
    private var currentLanguageLayoutIndex = 0

    private var isFloatingKeyboardOpen = false
    private var isFloatingKeyboard = false
    private var floatingKeyboardWidth: Int = 0
    private var floatingKeyboardHeight: Int = 0
    private var floatingKeyboardPosX: Int = 0
    private var floatingKeyboardPosY: Int = 0

    private var screenWidth: Int = 0
    private var screenHeight: Int = 0

    private val metaTracker = MetaStateTracker()
    private var modifiedMetaState = 0

    private var lastConfig: Configuration? = null

    private lateinit var clipboardManager: ClipboardManager
    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        updateClipboardMap()
    }
    private var isClipboardOpen = false

    private lateinit var settings: KeyboardSettings

    private var lastSettingsError: String? = null
    private var layoutsFreshFromCreateInputView = false
    private var rebuiltInSuperConfigChange = false

    companion object {
        private const val TAG = "CustomKeyboardService"
        private const val RELEVANT_CONFIG_CHANGES =
            ActivityInfo.CONFIG_ORIENTATION or
                ActivityInfo.CONFIG_SCREEN_SIZE or
                ActivityInfo.CONFIG_SMALLEST_SCREEN_SIZE or
                ActivityInfo.CONFIG_DENSITY or
                ActivityInfo.CONFIG_UI_MODE
    }

    ////////////////////////////////////////////
    // Init the keyboard
    override fun onCreateInputView(): View? {
        closeFloatingKeyboard()
        reloadKeyboardLayouts()
        layoutsFreshFromCreateInputView = true
        rebuiltInSuperConfigChange = true
        return buildBoundInputView()
    }

    override fun onCreate() {
        initWindowManager()
        initClipboardManager()
        loadKeyboardSettings()
        lastConfig = Configuration(resources.configuration)
        CustomKeyboardClipboard.ensureMapSize(Constants.CLIPBOARD_MAX_SIZE)
        super.onCreate()
    }

    private fun loadKeyboardSettings() {
        var encounteredError = false
        settings = SettingsManager.loadSettings(this) { error ->
            encounteredError = true
            if (error == lastSettingsError) return@loadSettings
            lastSettingsError = error
            Handler(Looper.getMainLooper()).post {
                ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, error)
            }
        }
        if (!encounteredError) {
            lastSettingsError = null
        }
    }

    override fun onDestroy() {
        closeAllKeyboards()
        if (::windowManager.isInitialized) {
            ClassFunctionsPopups.dismissErrorPopup(windowManager)
        }
        clipboardManager.removePrimaryClipChangedListener(clipboardListener)
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        val diff = lastConfig?.diff(newConfig) ?: RELEVANT_CONFIG_CHANGES
        lastConfig = Configuration(newConfig)

        if (!isInputViewShown && !isFloatingKeyboardOpen) {
            closeStandardKeyboard()
            closeServiceKeyboard()
            inputView = null
            layoutsFreshFromCreateInputView = false
            super.onConfigurationChanged(newConfig)
            return
        }

        layoutsFreshFromCreateInputView = false
        rebuiltInSuperConfigChange = false
        super.onConfigurationChanged(newConfig)

        if ((diff and RELEVANT_CONFIG_CHANGES) != 0) {
            if (!rebuiltInSuperConfigChange) {
                recreateKeyboards()
            }
            rebuiltInSuperConfigChange = false
            if (isFloatingKeyboardOpen) {
                floatingKeyboardView?.post {
                    floatingKeyboardHeight = floatingKeyboardView?.measuredHeight ?: floatingKeyboardHeight
                    clampFloatingKeyboardPosition()
                    updateFloatingKeyboard(invalidateView = false)
                }
            }
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        if (layoutsFreshFromCreateInputView) {
            layoutsFreshFromCreateInputView = false
            if (!canUpdateActiveViewsInPlace(requireAttached = false) ||
                getActivePrimaryKeyboardView()?.keyboard == null
            ) {
                recreateKeyboards()
            }
            super.onStartInputView(info, restarting)
            return
        }

        val needsInit = languageLayouts.isEmpty() ||
            !canUpdateActiveViewsInPlace(requireAttached = false) ||
            getActivePrimaryKeyboardView()?.keyboard == null

        if (!restarting || needsInit) {
            reloadKeyboardLayouts()
            if (canUpdateActiveViewsInPlace(requireAttached = true)) {
                updateActiveViewsInPlace()
            } else {
                recreateKeyboards()
            }
        }
        super.onStartInputView(info, restarting)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        keyboardView?.cancelAllEvents()
        floatingKeyboardView?.cancelAllEvents()
        serviceKeyboardView?.cancelAllEvents()
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        keyboardView?.cancelAllEvents()
        floatingKeyboardView?.cancelAllEvents()
        serviceKeyboardView?.cancelAllEvents()
    }

    private fun initClipboardManager() {
        clipboardManager = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboardManager.addPrimaryClipChangedListener(clipboardListener)
    }

    ////////////////////////////////////////////
    // Handle window creation and inflation
    private fun createInputView() {
        inputView = layoutInflater.inflate(R.layout.standard_keyboard_view, null)
    }

    private fun initWindowManager() {
        if (::windowManager.isInitialized) return
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    private fun getActivePrimaryKeyboardView(): CustomKeyboardView? {
        return if (isFloatingKeyboard) floatingKeyboardView else keyboardView
    }

    private fun canUpdateActiveViewsInPlace(requireAttached: Boolean = true): Boolean {
        val root = inputView ?: return false
        if (requireAttached && !root.isAttachedToWindow) return false
        return if (isFloatingKeyboard) {
            val svc = root.findViewById<View?>(R.id.service_keyboard_view)
            floatingKeyboardView != null &&
                (!requireAttached || floatingKeyboardView?.isAttachedToWindow == true) &&
                isFloatingKeyboardOpen &&
                serviceKeyboardView != null &&
                svc === serviceKeyboardView &&
                serviceKeyboardView?.visibility == View.VISIBLE
        } else {
            val kb = root.findViewById<View?>(R.id.keyboard_view)
            keyboardView != null &&
                kb === keyboardView &&
                keyboardView?.visibility == View.VISIBLE
        }
    }

    private fun applyKeyboardToView(view: CustomKeyboardView?, customKeyboard: CustomKeyboard?) {
        if (view == null || customKeyboard == null) return
        view.updateKeyboard(customKeyboard)
        view.updateSettings(settings)
        view.updateMetaState(
            metaTracker.isShiftOn,
            metaTracker.isCtrlOn,
            metaTracker.isAltOn,
            metaTracker.isCapsLockOn
        )
        val clipboardKeys = customKeyboard.getAllKeys().filter { it.keyCode == Constants.KEYCODE_CLIPBOARD_ENTRY }
        if (clipboardKeys.isNotEmpty()) {
            CustomKeyboardClipboard.initializeClipboardKeys(clipboardKeys.map { it.id })
            synchronizeClipboardKeys(view)
        }
        setKeyboardActionListener(view)
    }

    private fun createKeyboardLayout(
        keyboardView: CustomKeyboardView?
    ): CustomKeyboardView? {
        val layout = if (isClipboardOpen) getClipboardLayout() else getLanguageLayout()

        return layout?.let { (customKeyboard) ->
            applyKeyboardToView(keyboardView, customKeyboard)
            keyboardView
        } ?: run {
            val errorMsg = "No valid ${if (isClipboardOpen) "clipboard" else "language"} layout found."
            ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
            null
        }
    }

    private fun updateActiveViewsInPlace() {
        val targetLayout = if (isClipboardOpen) getClipboardLayout()?.first else getLanguageLayout()?.first
        val primaryView = getActivePrimaryKeyboardView()
        if (targetLayout == null || primaryView == null) {
            recreateKeyboards()
            return
        }

        applyKeyboardToView(primaryView, targetLayout)

        if (isFloatingKeyboard) {
            serviceLayouts[Constants.LAYOUT_SERVICE_DEFAULT]?.first?.let { serviceKeyboard ->
                applyKeyboardToView(serviceKeyboardView, serviceKeyboard)
            }
            floatingKeyboardView?.post {
                floatingKeyboardHeight = floatingKeyboardView?.measuredHeight ?: floatingKeyboardHeight
                clampFloatingKeyboardPosition()
                updateFloatingKeyboard(invalidateView = false)
            }
        }
    }

    private fun createFloatingKeyboard() {
        if (!Settings.canDrawOverlays(this)) {
            val errorMsg = "Overlay permission denied"
            ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
            return
        }

        floatingKeyboardView = layoutInflater.inflate(R.layout.floating_keyboard_view, null) as? CustomKeyboardView

        val keyboard = createKeyboardLayout(floatingKeyboardView)
        if (keyboard == null) {
            floatingKeyboardView = null
            val errorMsg = "Failed to initialize floating keyboard."
            ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
            return
        }

        val params = WindowManager.LayoutParams(
            floatingKeyboardWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            floatingKeyboardPosX,
            floatingKeyboardPosY,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )

        try {
            windowManager.addView(floatingKeyboardView, params)
            isFloatingKeyboardOpen = true
            floatingKeyboardView?.post {
                floatingKeyboardHeight = floatingKeyboardView?.measuredHeight ?: 0
                clampFloatingKeyboardPosition()
                updateFloatingKeyboard(invalidateView = false)
            }
        } catch (e: Exception) {
            floatingKeyboardView = null
            val errorMsg = "Failed to add floating keyboard view: ${e.message}"
            ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
        }
    }

    private fun createStandardKeyboard(): View? {
        val rootView = inputView ?: run {
            val errorMsg = "Input view is null."
            ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
            return null
        }

        rootView.findViewById<View?>(R.id.service_keyboard_view)?.visibility = View.GONE
        keyboardView = rootView.findViewById(R.id.keyboard_view) as? CustomKeyboardView
        keyboardView?.visibility = View.VISIBLE

        val keyboard = createKeyboardLayout(keyboardView)
        if (keyboard == null) {
            val errorMsg = "Failed to initialize standard keyboard."
            ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
        }

        return rootView
    }

    private fun createServiceKeyboard(): View? {
        val rootView = inputView ?: run {
            val errorMsg = "Input view is null."
            ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
            return null
        }

        rootView.findViewById<View?>(R.id.keyboard_view)?.visibility = View.GONE
        serviceKeyboardView = rootView.findViewById(R.id.service_keyboard_view) as? CustomKeyboardView
        serviceKeyboardView?.visibility = View.VISIBLE

        serviceKeyboardView?.let { view ->
            val customKeyboardPair = serviceLayouts[Constants.LAYOUT_SERVICE_DEFAULT]
            if (customKeyboardPair != null) {
                applyKeyboardToView(view, customKeyboardPair.first)
            } else {
                val errorMsg = "Service keyboard layout not found."
                ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
            }
        } ?: run {
            val errorMsg = "Service keyboard view not found."
            ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
        }

        return rootView
    }

    ////////////////////////////////////////////
    // Unified method for keyboard switching
    private fun cycleLanguageLayout() {
        if (languageLayouts.isEmpty()) {
            reloadKeyboardLayouts()
        }
        if (languageLayouts.isEmpty()) return

        currentLanguageLayoutIndex = (currentLanguageLayoutIndex + 1) % languageLayouts.size
        reloadKeyboardLayouts()
        if (canUpdateActiveViewsInPlace()) {
            updateActiveViewsInPlace()
        } else {
            recreateKeyboards()
        }
    }

    private fun toggleClipboardLayout() {
        isClipboardOpen = !isClipboardOpen
        if (languageLayouts.isEmpty() || serviceLayouts.isEmpty()) {
            reloadKeyboardLayouts()
        }
        if (canUpdateActiveViewsInPlace()) {
            updateActiveViewsInPlace()
        } else {
            recreateKeyboards()
        }
    }

    private fun getLanguageLayout(): Pair<CustomKeyboard, Boolean>? {
        return languageLayouts.getOrNull(currentLanguageLayoutIndex)
    }

    private fun getClipboardLayout(): Pair<CustomKeyboard, Boolean>? {
        val clipboardLayout = serviceLayouts[Constants.LAYOUT_CLIPBOARD_DEFAULT]
        if (clipboardLayout == null) {
            Log.w(TAG, "Clipboard layout not found.")
        }
        return clipboardLayout
    }

    private fun switchKeyboardMode() {
        isFloatingKeyboard = !isFloatingKeyboard
        reloadKeyboardLayouts()
        recreateKeyboards()
    }

    private fun buildBoundInputView(): View? {
        closeStandardKeyboard()
        closeServiceKeyboard()
        if (languageLayouts.isEmpty() || serviceLayouts.isEmpty()) {
            reloadKeyboardLayouts()
        }
        screenHeight = getScreenHeight()
        screenWidth = getScreenWidth()

        createInputView()

        if (isFloatingKeyboard) {
            if (floatingKeyboardWidth == 0 || floatingKeyboardWidth > screenWidth) {
                floatingKeyboardWidth = screenWidth
            }
            createServiceKeyboard()
            if (!isFloatingKeyboardOpen || floatingKeyboardView == null) {
                createFloatingKeyboard()
            } else {
                val targetLayout = if (isClipboardOpen) getClipboardLayout()?.first else getLanguageLayout()?.first
                applyKeyboardToView(floatingKeyboardView, targetLayout)
            }
        } else {
            createStandardKeyboard()
        }
        return inputView
    }

    private fun recreateKeyboards() {
        closeAllKeyboards()
        inputView = null
        val newInputView = buildBoundInputView()

        newInputView?.let {
            setInputView(it)
        } ?: run {
            val errorMsg = "Error creating new input view"
            ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
        }
    }

    ////////////////////////////////////////////
    // Helper functions for closing keyboards
    private fun closeAllKeyboards() {
        closeStandardKeyboard()
        closeServiceKeyboard()
        closeFloatingKeyboard()
    }

    private fun closeFloatingKeyboard() {
        floatingKeyboardView?.let { view ->
            view.cancelAllEvents()
            if (isFloatingKeyboardOpen && ::windowManager.isInitialized) {
                try {
                    windowManager.removeView(view)
                } catch (e: Exception) {
                    val errorMsg = "Error closing floating keyboard: ${e.message}"
                    ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
                } finally {
                    isFloatingKeyboardOpen = false
                    floatingKeyboardView = null
                }
            }
        }
    }

    private fun closeStandardKeyboard() {
        keyboardView?.let { view ->
            view.cancelAllEvents()
            keyboardView = null
        }
    }

    private fun closeServiceKeyboard() {
        serviceKeyboardView?.let { view ->
            view.cancelAllEvents()
            serviceKeyboardView = null
        }
    }

    ////////////////////////////////////////////
    // Helper functions
    private fun invalidateAllKeysOnAllKeyboards() {
        floatingKeyboardView?.invalidateAllKeys()
        keyboardView?.invalidateAllKeys()
        serviceKeyboardView?.invalidateAllKeys()
    }

    private fun syncMetaStateToViews() {
        val shift = metaTracker.isShiftOn
        val ctrl = metaTracker.isCtrlOn
        val alt = metaTracker.isAltOn
        val caps = metaTracker.isCapsLockOn
        keyboardView?.updateMetaState(shift, ctrl, alt, caps)
        floatingKeyboardView?.updateMetaState(shift, ctrl, alt, caps)
        serviceKeyboardView?.updateMetaState(shift, ctrl, alt, caps)
    }

    ////////////////////////////////////////////
    // Helper functions for floating keyboard
    private fun clampFloatingKeyboardPosition() {
        screenWidth = getScreenWidth()
        screenHeight = getScreenHeight()

        val maxOffsetX = (screenWidth / 2 - floatingKeyboardWidth / 2).coerceAtLeast(0)
        floatingKeyboardPosX = floatingKeyboardPosX.coerceIn(-maxOffsetX, maxOffsetX)

        val density = resources.displayMetrics.density
        val bottomOffsetPx = (Constants.KEYBOARD_TRANSLATION_BOTTOM_OFFSET * density).toInt()
        val coerceTop = (-(screenHeight / 2.0 - floatingKeyboardHeight / 2.0)).toInt()
        val coerceBottom = (screenHeight / 2.0 - bottomOffsetPx - floatingKeyboardHeight / 2.0).toInt()
        floatingKeyboardPosY = if (coerceTop <= coerceBottom) {
            floatingKeyboardPosY.coerceIn(coerceTop, coerceBottom)
        } else {
            coerceTop
        }
    }

    private fun updateFloatingKeyboard(invalidateView: Boolean = false) {
        if (isFloatingKeyboardOpen && ::windowManager.isInitialized) {
            floatingKeyboardView?.let { view ->
                screenWidth = getScreenWidth()

                val params = WindowManager.LayoutParams(
                    floatingKeyboardWidth,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    floatingKeyboardPosX,
                    floatingKeyboardPosY,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                )

                windowManager.updateViewLayout(view, params)
                if (invalidateView) {
                    view.invalidateAllKeys()
                }
            }
        }
    }

    private fun resizeFloatingKeyboard(increment: Int) {
        if (isFloatingKeyboardOpen) {
            screenWidth = getScreenWidth()
            floatingKeyboardWidth = (floatingKeyboardWidth + increment)
                .coerceIn(settings.keyboardMinimalWidth, screenWidth)
            clampFloatingKeyboardPosition()
            updateFloatingKeyboard(invalidateView = true)
            floatingKeyboardView?.post {
                floatingKeyboardHeight = floatingKeyboardView?.measuredHeight ?: floatingKeyboardHeight
                clampFloatingKeyboardPosition()
                updateFloatingKeyboard(invalidateView = false)
            }
        }
    }

    private fun translateFloatingKeyboard(xOffset: Int) {
        if (isFloatingKeyboardOpen) {
            floatingKeyboardPosX += xOffset
            clampFloatingKeyboardPosition()
            updateFloatingKeyboard(invalidateView = false)
        }
    }

    private fun translateVertFloatingKeyboard(yOffset: Int) {
        if (isFloatingKeyboardOpen) {
            floatingKeyboardPosY += yOffset
            clampFloatingKeyboardPosition()
            updateFloatingKeyboard(invalidateView = false)
        }
    }

    @Suppress("DEPRECATION")
    private fun getScreenWidth(): Int {
        val displayMetrics = DisplayMetrics()
        windowManager.defaultDisplay.getMetrics(displayMetrics)
        return displayMetrics.widthPixels
    }

    @Suppress("DEPRECATION")
    private fun getScreenHeight(): Int {
        val displayMetrics = DisplayMetrics()
        windowManager.defaultDisplay.getMetrics(displayMetrics)
        return displayMetrics.heightPixels
    }

    ////////////////////////////////////////////
    // Listeners
    private fun setKeyboardActionListener(keyboardView: CustomKeyboardView) {
        keyboardView.setOnKeyboardActionListener(object : CustomKeyboardView.OnKeyboardActionListener {

            override fun onKey(code: Int?, label: CharSequence?) {
                if (KeyDispatchLogic.shouldIgnoreKey(code)) {
                    return
                }
                if (code != null && handleCustomKey(code, label)) {
                    return
                }
                when (code) {
                    KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_SHIFT_RIGHT -> {
                        metaTracker.toggleShift()
                        syncMetaStateToViews()
                    }
                    KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.KEYCODE_CTRL_RIGHT -> {
                        metaTracker.toggleCtrl()
                        syncMetaStateToViews()
                    }
                    KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_ALT_RIGHT -> {
                        metaTracker.toggleAlt()
                        syncMetaStateToViews()
                    }
                    KeyEvent.KEYCODE_CAPS_LOCK -> {
                        metaTracker.toggleCapsLock()
                        syncMetaStateToViews()
                    }
                    else -> {
                        modifiedMetaState = metaTracker.effectiveMetaState()
                        handleKey(code, label)
                        metaTracker.resetOneShot()
                        syncMetaStateToViews()
                    }
                }
            }
        })
    }

    ////////////////////////////////////////////
    // Handle key events
    private fun handleKey(code: Int?, label: CharSequence?) {
        // Defensive: KEYCODE_IGNORE or empty key performs no action.
        if (KeyDispatchLogic.shouldIgnoreKey(code)) return
        if (code == null && label.isNullOrBlank()) return

        if (code != null) {
            injectKeyEvent(code, modifiedMetaState)
            return
        }

        val keyLabel = label?.toString() ?: return
        val codeFromLabel = KeyDispatchLogic.getKeycodeFromLabel(keyLabel)
        if (codeFromLabel != null) {
            injectKeyEvent(codeFromLabel, modifiedMetaState)
        } else {
            val finalKeyLabel = if (metaTracker.isShiftOn || metaTracker.isCapsLockOn) {
                keyLabel.uppercase()
            } else {
                keyLabel.lowercase()
            }
            currentInputConnection?.commitText(finalKeyLabel, 1)
        }
    }

    private fun handleCustomKey(code: Int?, label: CharSequence?): Boolean {
        if (!KeyDispatchLogic.isCustomKeyCode(code)) return false

        when (code) {
            Constants.KEYCODE_CLOSE_FLOATING_KEYBOARD -> {
                if (isFloatingKeyboardOpen) {
                    closeFloatingKeyboard()
                }
            }
            Constants.KEYCODE_OPEN_FLOATING_KEYBOARD -> {
                if (!isFloatingKeyboardOpen) {
                    createFloatingKeyboard()
                }
            }
            Constants.KEYCODE_SWITCH_KEYBOARD_MODE -> switchKeyboardMode()
            Constants.KEYCODE_ENLARGE_FLOATING_KEYBOARD -> resizeFloatingKeyboard(+settings.keyboardScaleIncrement)
            Constants.KEYCODE_SHRINK_FLOATING_KEYBOARD -> resizeFloatingKeyboard(-settings.keyboardScaleIncrement)
            Constants.KEYCODE_ENLARGE_FLOATING_KEYBOARD_VERT,
            Constants.KEYCODE_SHRINK_FLOATING_KEYBOARD_VERT -> {
                // Reserved custom keycodes: consume safely without falling through to KeyEvent injection.
            }
            Constants.KEYCODE_MOVE_FLOATING_KEYBOARD_LEFT -> translateFloatingKeyboard(-settings.keyboardTranslationIncrement)
            Constants.KEYCODE_MOVE_FLOATING_KEYBOARD_RIGHT -> translateFloatingKeyboard(settings.keyboardTranslationIncrement)
            Constants.KEYCODE_MOVE_FLOATING_KEYBOARD_UP -> translateVertFloatingKeyboard(-settings.keyboardTranslationIncrement)
            Constants.KEYCODE_MOVE_FLOATING_KEYBOARD_DOWN -> translateVertFloatingKeyboard(settings.keyboardTranslationIncrement)
            Constants.KEYCODE_CYCLE_LANGUAGE_LAYOUT -> cycleLanguageLayout()
            Constants.KEYCODE_CLIPBOARD_ENTRY -> {
                val text = label?.toString().orEmpty()
                if (text.isNotEmpty()) {
                    currentInputConnection?.commitText(text, 1)
                }
            }
            Constants.KEYCODE_CLIPBOARD_ERASE -> {
                CustomKeyboardClipboard.clearClipboard()
                getActivePrimaryKeyboardView()?.let { synchronizeClipboardKeys(it) }
            }
            Constants.KEYCODE_OPEN_CLIPBOARD -> toggleClipboardLayout()
        }
        return true
    }

    ////////////////////////////////////////////
    // Event injections
    private fun injectMetaModifierKeys(metaState: Int, action: Int) {
        if (metaState and KeyEvent.META_SHIFT_ON != 0) {
            injectKeyEventInternal(action, KeyEvent.KEYCODE_SHIFT_LEFT, 0)
        }
        if (metaState and KeyEvent.META_CTRL_ON != 0) {
            injectKeyEventInternal(action, KeyEvent.KEYCODE_CTRL_LEFT, 0)
        }
        if (metaState and KeyEvent.META_ALT_ON != 0) {
            injectKeyEventInternal(action, KeyEvent.KEYCODE_ALT_LEFT, 0)
        }
    }

    private fun injectKeyEvent(keyCode: Int, metaState: Int) {
        injectMetaModifierKeys(metaState, KeyEvent.ACTION_DOWN)
        injectKeyEventInternal(KeyEvent.ACTION_DOWN, keyCode, metaState)
        injectKeyEventInternal(KeyEvent.ACTION_UP, keyCode, metaState)
        injectMetaModifierKeys(metaState, KeyEvent.ACTION_UP)
    }

    private fun injectKeyEventInternal(action: Int, keyCode: Int, metaState: Int) {
        val eventTime = SystemClock.uptimeMillis()
        val event = KeyEvent(eventTime, eventTime, action, keyCode, 0, metaState)
        currentInputConnection?.sendKeyEvent(event)
    }

    ////////////////////////////////////////////
    // Clipboard management
    private fun updateClipboardMap() {
        val systemClipboardText = getClipboardText()
        if (systemClipboardText != null && !CustomKeyboardClipboard.containsValue(systemClipboardText)) {
            CustomKeyboardClipboard.addClipboardEntry(systemClipboardText)
        }

        val activeView = getActivePrimaryKeyboardView() ?: return
        if (activeView.keyboard?.getAllKeys()?.any { it.keyCode == Constants.KEYCODE_CLIPBOARD_ENTRY } == true) {
            synchronizeClipboardKeys(activeView)
        }
    }

    private fun synchronizeClipboardKeys(targetView: CustomKeyboardView) {
        val allKeys = targetView.keyboard?.getAllKeys() ?: return
        var changed = false

        allKeys.forEach { key ->
            if (key.keyCode == Constants.KEYCODE_CLIPBOARD_ENTRY) {
                val newLabel = CustomKeyboardClipboard.getClipboardEntry(key.id) ?: ""
                if (key.label != newLabel) {
                    key.label = newLabel
                    changed = true
                }
            }
        }
        if (changed) {
            targetView.invalidateAllKeys()
        }
    }

    private fun getClipboardText(): String? {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        return clipboard.primaryClip?.getItemAt(0)?.text?.toString()
    }

    ////////////////////////////////////////////
    // Keyboard reloading
    private fun reloadKeyboardLayouts() {
        SettingsManager.reloadSettings()
        loadKeyboardSettings()

        languageLayouts.clear()
        serviceLayouts.clear()

        val languageDirectory = File(Constants.MEDIA_LAYOUTS_LANGUAGE_DIRECTORY)
        val serviceDirectory = File(Constants.MEDIA_LAYOUTS_SERVICE_DIRECTORY)

        // Reload language layouts
        reloadLayouts(
            directory = languageDirectory,
            layoutType = "Language",
            onFileParsed = { keyboard, _, isFallback ->
                languageLayouts.add(Pair(keyboard, isFallback))
            },
            onFallback = {
                if (languageLayouts.isEmpty()) {
                    loadFallbackLayoutSafe("Language")?.let { fallback ->
                        languageLayouts.add(Pair(fallback, true))
                        Log.w(TAG, "Using fallback language layout.")
                    }
                }
            }
        )

        // Scan service directory once for both service and clipboard layouts
        reloadLayouts(
            directory = serviceDirectory,
            layoutType = "Service",
            onFileParsed = { keyboard, fileName, isFallback ->
                serviceLayouts[fileName] = Pair(keyboard, isFallback)
            },
            onFallback = { /* Individual fallbacks checked below */ }
        )

        if (!serviceLayouts.containsKey(Constants.LAYOUT_SERVICE_DEFAULT)) {
            loadFallbackLayoutSafe("Service")?.let { fallback ->
                serviceLayouts[Constants.LAYOUT_SERVICE_DEFAULT] = Pair(fallback, true)
                Log.w(TAG, "Using fallback service layout.")
            }
        }

        if (!serviceLayouts.containsKey(Constants.LAYOUT_CLIPBOARD_DEFAULT)) {
            loadFallbackLayoutSafe("Clipboard")?.let { fallback ->
                serviceLayouts[Constants.LAYOUT_CLIPBOARD_DEFAULT] = Pair(fallback, true)
                Log.w(TAG, "Using fallback clipboard layout.")
            }
        }

        if (currentLanguageLayoutIndex >= languageLayouts.size || currentLanguageLayoutIndex < 0) {
            currentLanguageLayoutIndex = 0
        }
    }

    private fun reloadLayouts(
        directory: File,
        layoutType: String,
        onFileParsed: (CustomKeyboard, String, Boolean) -> Unit,
        onFallback: () -> Unit
    ) {
        if (!directory.exists() || !directory.isDirectory) {
            val errorMsg = "$layoutType layouts directory does not exist or is not a directory: ${directory.absolutePath}"
            ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
            onFallback()
            return
        }

        val files = directory.listFiles()
            ?.filter { it.isFile && it.canRead() && it.name.endsWith(".json") }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()

        if (files.isEmpty()) {
            onFallback()
            return
        }

        var parsedCount = 0
        files.forEach { file ->
            try {
                CustomKeyboard.fromJsonFile(this, file, settings) { error ->
                    ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, error)
                }?.let { keyboard ->
                    onFileParsed(keyboard, file.nameWithoutExtension, false)
                    parsedCount++
                }
            } catch (e: Exception) {
                val parseError = "Failed to parse. ${e.message}"
                ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, parseError)
            }
        }

        if (parsedCount == 0) {
            onFallback()
        }
    }

    private fun loadFallbackLayoutSafe(layoutType: String): CustomKeyboard? {
        return try {
            when (layoutType) {
                "Language" -> loadFallbackLayout(R.raw.keyboard_default, "language")
                "Service" -> loadFallbackLayout(R.raw.keyboard_service, "service")
                "Clipboard" -> loadFallbackLayout(R.raw.keyboard_clipboard_default, "clipboard")
                else -> throw IllegalArgumentException("Unknown layout type: $layoutType")
            }
        } catch (e: Exception) {
            val errorMsg = "Failed to load fallback layout: ${e.message}"
            ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
            null
        }
    }

    /**
     * Loads a fallback keyboard layout from raw resources.
     *
     * @param resourceId The raw resource ID of the JSON layout.
     * @param layoutName A descriptive name for the layout (used in error messages).
     * @return A [CustomKeyboard] instance parsed from the resource.
     * @throws Exception if parsing fails.
     */
    private fun loadFallbackLayout(resourceId: Int, layoutName: String): CustomKeyboard {
        return try {
            val json = resources.openRawResource(resourceId).bufferedReader().use { it.readText() }
            CustomKeyboard.fromJson(json, settings)
        } catch (e: Exception) {
            val errorMsg = "Error loading fallback $layoutName layout: ${e.message}"
            ClassFunctionsPopups.showErrorPopup(windowManager, this, TAG, errorMsg)
            throw e
        }
    }
}
