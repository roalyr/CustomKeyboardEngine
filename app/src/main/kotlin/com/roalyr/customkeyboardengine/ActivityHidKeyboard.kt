package com.roalyr.customkeyboardengine

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full-screen landscape Bluetooth HID Keyboard & Trackpad activity.
 *
 * Layout hierarchy (strictly non-overlapping, top-aligned by default):
 * - Root vertical LinearLayout (MATCH_PARENT x MATCH_PARENT, solid theme background)
 *   - topSpacer (height = verticalOffsetPx, adjustable via shift up/down service keys)
 *   - hidServiceView (full width, natural DP height)
 *   - splitContainer (horizontal LinearLayout, full width, WRAP_CONTENT height, Gravity.TOP)
 *     - hidKeyboardView (natural DP height)
 *     - hidMouseView (natural DP height, swappable left/right, resizable width)
 */
@RequiresApi(Build.VERSION_CODES.P)
class ActivityHidKeyboard : AppCompatActivity(), BluetoothHidController.Listener {

    companion object {
        private const val TAG = "ActivityHidKeyboard"
    }

    private lateinit var rootLayout: LinearLayout
    private lateinit var topSpacer: View
    private lateinit var hidServiceView: CustomKeyboardView
    private lateinit var splitContainer: LinearLayout
    private lateinit var mouseContainer: LinearLayout
    private lateinit var mouseGapView: View
    private lateinit var mouseButtonsContainer: LinearLayout
    private lateinit var mouseButtonsGapView: View
    private lateinit var hidKeyboardView: CustomKeyboardView
    private lateinit var hidMouseView: CustomKeyboardView
    private lateinit var hidMouseButtonsView: CustomKeyboardView

    private lateinit var settings: KeyboardSettings
    private lateinit var hidController: BluetoothHidController
    private lateinit var stateAggregator: HidStateAggregator
    private lateinit var asciiTyper: HidAsciiTyper

    private lateinit var clipboardManager: ClipboardManager
    private val clipboardListener = ClipboardManager.OnPrimaryClipChangedListener {
        updateClipboardMap()
    }

    private var hidLayouts = mutableListOf<CustomKeyboard>()
    private var currentHidLayoutIndex = 0
    private var serviceLayout: CustomKeyboard? = null
    private var mouseLayout: CustomKeyboard? = null
    private var mouseButtonsLayout: CustomKeyboard? = null
    private var clipboardLayout: CustomKeyboard? = null

    private var isMousePanelOpen = true
    private var isMouseOnLeft = false
    private var mouseWidthFraction = Constants.HID_DEFAULT_MOUSE_PANEL_WIDTH_FRACTION
    private var isClipboardOpen = false
    private var verticalOffsetPx = 0
    private var currentTouchpadSensitivity: Float = Constants.DEFAULT_TOUCHPAD_SENSITIVITY
    private var lastLoadedSettingsSensitivity: Float = Constants.DEFAULT_TOUCHPAD_SENSITIVITY

    private var currentModifierMask = 0
    private var isHostCapsLockOn = false
    private var lastBtState = BluetoothHidController.ConnectionState.IDLE
    private var lastBtDeviceName: String? = null

    // In-app discovery & bonding state so pairing never forces ActivityHidKeyboard into background.
    private val discoveredDevices = mutableListOf<BluetoothDevice>()
    private var discoveryAdapter: ArrayAdapter<String>? = null
    private var discoveryDialog: AlertDialog? = null
    private var pendingBondAddress: String? = null
    private var isReceiverRegistered = false

    private val bluetoothReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    if (device != null && discoveredDevices.none { it.address == device.address }) {
                        discoveredDevices.add(device)
                        val label = "${hidController.safeDeviceName(device)} (${device.address})"
                        discoveryAdapter?.add(label)
                        discoveryAdapter?.notifyDataSetChanged()
                    }
                }

                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                    if (device != null && device.address == pendingBondAddress) {
                        when (bondState) {
                            BluetoothDevice.BOND_BONDED -> {
                                pendingBondAddress = null
                                Toast.makeText(
                                    this@ActivityHidKeyboard,
                                    "Paired with ${hidController.safeDeviceName(device)} — connecting HID…",
                                    Toast.LENGTH_SHORT
                                ).show()
                                hidController.connect(device)
                            }
                            BluetoothDevice.BOND_NONE -> {
                                pendingBondAddress = null
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            Toast.makeText(this, getString(R.string.toast_hid_requires_api28), Toast.LENGTH_LONG).show()
            finish()
            return
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildLayout()
        applyImmersiveMode()

        // Keep UID importance at IMPORTANCE_FOREGROUND_SERVICE (125) so AOSP HidDeviceService
        // never unregisters our 0x1124 SDP record during pairing/discoverability dialogs.
        HidForegroundService.start(this, "Bluetooth HID profile registering…")
        registerBluetoothReceiver()

        SettingsManager.reloadSettings()
        settings = SettingsManager.loadSettings(this) { error ->
            Log.e(TAG, error)
        }
        lastLoadedSettingsSensitivity = settings.touchpadSensitivity
        currentTouchpadSensitivity = settings.touchpadSensitivity.coerceIn(
            Constants.TOUCHPAD_SENSITIVITY_MIN,
            Constants.TOUCHPAD_SENSITIVITY_MAX
        )

        clipboardManager = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboardManager.addPrimaryClipChangedListener(clipboardListener)
        CustomKeyboardClipboard.ensureMapSize(Constants.CLIPBOARD_MAX_SIZE)

        hidController = BluetoothHidController(this, this).apply {
            setKeepAliveEnabled(settings.hidKeepAlive)
        }
        stateAggregator = HidStateAggregator(
            onKeyboardReport = { modMask, pressedUsages ->
                currentModifierMask = modMask
                syncMetaVisualState()
                hidController.sendKeyboardReport(modMask, pressedUsages)
            },
            onMouseButtonsReport = { buttonsMask ->
                hidController.sendMouseButtons(buttonsMask)
            },
            onMouseMoveReport = { dx, dy ->
                hidController.sendMouseMove(dx, dy)
            },
            onServiceAction = { code, label ->
                handleHidServiceAction(code, label)
            },
            onTouchpadWakeReport = {
                hidController.sendWakePing()
            }
        )

        asciiTyper = HidAsciiTyper(
            sendKeyboardReport = { mod, usages ->
                hidController.sendKeyboardReport(mod, usages)
            },
            scheduler = hidKeyboardView.createHidTouchScheduler()
        )

        attachHidTouchControllers()
        loadAllHidLayouts()
        applyLayoutsToViews()
        updateSplitContainerOrderAndSizes()
        updateThemeBackground()

        hidController.ensureStarted()
        updateClipboardMap()

        // Prompt Bluetooth connection dialog on first open once SDP registration settles.
        hidServiceView.postDelayed({
            if (!isFinishing && hidController.getCurrentState() != BluetoothHidController.ConnectionState.CONNECTED) {
                showBluetoothConnectDialog()
            }
        }, 500L)
    }

    override fun onResume() {
        super.onResume()
        applyImmersiveMode()
        if (::hidServiceView.isInitialized) {
            SettingsManager.reloadSettings()
            settings = SettingsManager.loadSettings(this) { error ->
                Log.e(TAG, error)
            }
            if (settings.touchpadSensitivity != lastLoadedSettingsSensitivity) {
                lastLoadedSettingsSensitivity = settings.touchpadSensitivity
                currentTouchpadSensitivity = settings.touchpadSensitivity.coerceIn(
                    Constants.TOUCHPAD_SENSITIVITY_MIN,
                    Constants.TOUCHPAD_SENSITIVITY_MAX
                )
                updateSensitivityDisplayBadge()
            }
            if (::hidController.isInitialized) {
                hidController.setKeepAliveEnabled(settings.hidKeepAlive)
            }
            hidServiceView.updateSettings(settings)
            hidKeyboardView.updateSettings(settings)
            hidMouseView.updateSettings(settings)
            hidMouseButtonsView.updateSettings(settings)
            updateSplitContainerOrderAndSizes()
            updateThemeBackground()
        }
        HidForegroundService.start(this)
        if (::hidController.isInitialized) {
            hidController.ensureStarted()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applyImmersiveMode()
        } else {
            cancelAllInputs()
        }
    }

    override fun onPause() {
        super.onPause()
        cancelAllInputs()
    }

    override fun onDestroy() {
        stopDiscoverySafe()
        discoveryDialog?.dismiss()
        discoveryDialog = null
        unregisterBluetoothReceiver()
        cancelAllInputs()
        if (::clipboardManager.isInitialized) {
            clipboardManager.removePrimaryClipChangedListener(clipboardListener)
        }
        if (::hidController.isInitialized) {
            hidController.stop()
        }
        HidForegroundService.stop(this)
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        showExitConfirmationDialog()
    }

    private fun registerBluetoothReceiver() {
        if (isReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        registerReceiver(bluetoothReceiver, filter)
        isReceiverRegistered = true
    }

    private fun unregisterBluetoothReceiver() {
        if (!isReceiverRegistered) return
        try {
            unregisterReceiver(bluetoothReceiver)
        } catch (_: Exception) {
        }
        isReceiverRegistered = false
    }

    private fun buildLayout() {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            gravity = Gravity.TOP
        }

        topSpacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        }

        hidServiceView = CustomKeyboardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        splitContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        hidKeyboardView = CustomKeyboardView(this)
        hidMouseView = CustomKeyboardView(this).apply {
            isSoundEffectsEnabled = false
        }
        hidMouseButtonsView = CustomKeyboardView(this)
        mouseContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            weightSum = 1f
        }
        mouseGapView = View(this)
        mouseButtonsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            weightSum = 1f
        }
        mouseButtonsGapView = View(this)

        rootLayout.addView(topSpacer)
        rootLayout.addView(hidServiceView)
        rootLayout.addView(splitContainer)

        setContentView(rootLayout)
    }

    private fun attachHidTouchControllers() {
        val sensitivityProvider: () -> Float = { currentTouchpadSensitivity }
        val tapToClickProvider: () -> Boolean = { settings.touchpadTapToClick }
        val densityTapSlopPx = Constants.TOUCHPAD_TAP_SLOP_DP * resources.displayMetrics.density
        hidServiceView.setHidTouchController(
            HidTouchController(
                scheduler = hidServiceView.createHidTouchScheduler(),
                listener = stateAggregator.createListener("service"),
                sensitivityProvider = sensitivityProvider,
                tapToClickProvider = tapToClickProvider,
                tapSlopPx = densityTapSlopPx
            )
        )
        hidKeyboardView.setHidTouchController(
            HidTouchController(
                scheduler = hidKeyboardView.createHidTouchScheduler(),
                listener = stateAggregator.createListener("keyboard"),
                sensitivityProvider = sensitivityProvider,
                tapToClickProvider = tapToClickProvider,
                tapSlopPx = densityTapSlopPx
            )
        )
        hidMouseView.setHidTouchController(
            HidTouchController(
                scheduler = hidMouseView.createHidTouchScheduler(),
                listener = stateAggregator.createListener("mouse"),
                sensitivityProvider = sensitivityProvider,
                tapToClickProvider = tapToClickProvider,
                tapSlopPx = densityTapSlopPx
            )
        )
        hidMouseButtonsView.setHidTouchController(
            HidTouchController(
                scheduler = hidMouseButtonsView.createHidTouchScheduler(),
                listener = stateAggregator.createListener("mouse_buttons"),
                sensitivityProvider = sensitivityProvider,
                tapToClickProvider = tapToClickProvider,
                tapSlopPx = densityTapSlopPx
            )
        )
    }

    private fun loadAllHidLayouts() {
        hidLayouts.clear()
        val hidDir = File(Constants.MEDIA_LAYOUTS_HID_DIRECTORY)
        if (hidDir.exists() && hidDir.isDirectory) {
            hidDir.listFiles()
                ?.filter { it.isFile && it.canRead() && it.name.endsWith(".json") }
                ?.sortedBy { it.name.lowercase() }
                ?.forEach { file ->
                    CustomKeyboard.fromJsonFile(this, file, settings, isHidMode = true) { err ->
                        Log.e(TAG, err)
                    }?.let { hidLayouts.add(it) }
                }
        }
        if (hidLayouts.isEmpty()) {
            loadRawHidLayout(R.raw.keyboard_hid_qwerty_default)?.let { hidLayouts.add(it) }
            loadRawHidLayout(R.raw.keyboard_hid_extended_default)?.let { hidLayouts.add(it) }
        }
        if (currentHidLayoutIndex !in hidLayouts.indices) {
            currentHidLayoutIndex = 0
        }

        serviceLayout = loadServiceHidLayout(
            Constants.LAYOUT_HID_SERVICE_DEFAULT,
            R.raw.keyboard_hid_service_default
        )
        mouseLayout = loadServiceHidLayout(
            Constants.LAYOUT_HID_MOUSE_DEFAULT,
            R.raw.keyboard_hid_mouse_default
        )
        mouseButtonsLayout = loadServiceHidLayout(
            Constants.LAYOUT_HID_MOUSE_BUTTONS_DEFAULT,
            R.raw.keyboard_hid_mouse_buttons_default
        )
        clipboardLayout = loadServiceHidLayout(
            Constants.LAYOUT_HID_CLIPBOARD_DEFAULT,
            R.raw.keyboard_hid_clipboard_default
        )
    }

    private fun loadServiceHidLayout(nameWithoutExt: String, fallbackRawRes: Int): CustomKeyboard? {
        val file = File(Constants.MEDIA_LAYOUTS_SERVICE_DIRECTORY, "$nameWithoutExt.json")
        if (file.exists() && file.canRead()) {
            CustomKeyboard.fromJsonFile(this, file, settings, isHidMode = true) { err ->
                Log.e(TAG, err)
            }?.let { return it }
        }
        return loadRawHidLayout(fallbackRawRes)
    }

    private fun loadRawHidLayout(rawResId: Int): CustomKeyboard? {
        return try {
            val json = resources.openRawResource(rawResId).bufferedReader().use { it.readText() }
            CustomKeyboard.fromJson(json, settings, isHidMode = true)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse raw HID layout $rawResId: ${e.message}")
            null
        }
    }

    private fun applyLayoutsToViews() {
        hidServiceView.updateSettings(settings)
        hidKeyboardView.updateSettings(settings)
        hidMouseView.updateSettings(settings)
        hidMouseButtonsView.updateSettings(settings)

        serviceLayout?.let { hidServiceView.updateKeyboard(it) }
        mouseLayout?.let { hidMouseView.updateKeyboard(it) }
        mouseButtonsLayout?.let { hidMouseButtonsView.updateKeyboard(it) }

        val activeMain = if (isClipboardOpen) clipboardLayout else hidLayouts.getOrNull(currentHidLayoutIndex)
        activeMain?.let { keyboard ->
            hidKeyboardView.updateKeyboard(keyboard)
            val clipKeys = keyboard.getAllKeys().filter { it.keyCodeHID == Constants.KEYCODE_HID_CLIPBOARD_ENTRY }
            if (clipKeys.isNotEmpty()) {
                CustomKeyboardClipboard.initializeClipboardKeys(clipKeys.map { it.id })
                synchronizeClipboardKeys()
            }
        }
        updateBtKeyStatusBadge()
        updateSensitivityDisplayBadge()
        syncMetaVisualState()
        updateThemeBackground()
    }

    private fun updateSensitivityDisplayBadge() {
        val serviceKb = hidServiceView.keyboard ?: return
        val text = String.format(Locale.US, "%.1f", currentTouchpadSensitivity)
        var changed = false
        serviceKb.getAllKeys().forEach { key ->
            if (key.keyCodeHID == Constants.KEYCODE_HID_SENSITIVITY_DISPLAY) {
                if (key.label != text) {
                    key.label = text
                    changed = true
                }
            }
        }
        if (changed) {
            hidServiceView.invalidateAllKeys()
        }
    }

    private fun adjustTouchpadSensitivity(delta: Float) {
        val stepped = ((currentTouchpadSensitivity + delta) * 10f).roundToInt() / 10f
        currentTouchpadSensitivity = stepped.coerceIn(
            Constants.TOUCHPAD_SENSITIVITY_MIN,
            Constants.TOUCHPAD_SENSITIVITY_MAX
        )
        updateSensitivityDisplayBadge()
    }

    private fun updateBtKeyStatusBadge() {
        val serviceKb = hidServiceView.keyboard ?: return
        val badge = when (lastBtState) {
            BluetoothHidController.ConnectionState.CONNECTED -> "BT:ON"
            BluetoothHidController.ConnectionState.CONNECTING -> "BT:.."
            BluetoothHidController.ConnectionState.READY -> "BT:RDY"
            BluetoothHidController.ConnectionState.REGISTERING -> "BT:REG"
            BluetoothHidController.ConnectionState.IDLE -> "BT:OFF"
            BluetoothHidController.ConnectionState.UNAVAILABLE -> "BT:ERR"
        }
        var changed = false
        serviceKb.getAllKeys().forEach { key ->
            if (key.keyCodeHID == Constants.KEYCODE_HID_BT_CONNECT && key.icon.isNullOrEmpty()) {
                if (key.label != badge) {
                    key.label = badge
                    changed = true
                }
            }
        }
        if (changed) {
            hidServiceView.invalidateAllKeys()
        }
    }

    private fun updateThemeBackground() {
        val bg = hidKeyboardView.getResolvedBackgroundColor()
        rootLayout.setBackgroundColor(bg)
        splitContainer.setBackgroundColor(bg)
        mouseContainer.setBackgroundColor(bg)
        mouseGapView.setBackgroundColor(bg)
        mouseButtonsContainer.setBackgroundColor(bg)
        mouseButtonsGapView.setBackgroundColor(bg)
        topSpacer.setBackgroundColor(bg)
    }

    private fun updateSplitContainerOrderAndSizes() {
        splitContainer.removeAllViews()
        mouseContainer.removeAllViews()
        mouseButtonsContainer.removeAllViews()
        splitContainer.weightSum = 1f

        if (isMousePanelOpen) {
            val sideWeight = settings.hidSidePanelWidthFraction.coerceIn(0.05f, 0.40f)
            val kbWeight = (1f - sideWeight - sideWeight).coerceAtLeast(0.40f)
            val innerPanelWeight = settings.hidSidePanelInnerRatio.coerceIn(0.50f, 1.0f)
            val gapInnerWeight = (1f - innerPanelWeight).coerceAtLeast(0f)

            val kbParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                kbWeight
            )
            val mouseContainerParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                sideWeight
            )
            val buttonsContainerParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                sideWeight
            )
            val mouseInnerParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                innerPanelWeight
            )
            val mouseGapInnerParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                gapInnerWeight
            )
            val buttonsInnerParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                innerPanelWeight
            )
            val gapInnerParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                gapInnerWeight
            )

            hidKeyboardView.layoutParams = kbParams
            mouseContainer.layoutParams = mouseContainerParams
            hidMouseView.layoutParams = mouseInnerParams
            mouseGapView.layoutParams = mouseGapInnerParams
            mouseButtonsContainer.layoutParams = buttonsContainerParams
            hidMouseButtonsView.layoutParams = buttonsInnerParams
            mouseButtonsGapView.layoutParams = gapInnerParams
            mouseContainer.visibility = View.VISIBLE
            hidMouseView.visibility = View.VISIBLE
            mouseButtonsContainer.visibility = View.VISIBLE
            hidMouseButtonsView.visibility = View.VISIBLE

            if (isMouseOnLeft) {
                mouseContainer.addView(hidMouseView)
                mouseContainer.addView(mouseGapView)
                mouseButtonsContainer.addView(mouseButtonsGapView)
                mouseButtonsContainer.addView(hidMouseButtonsView)
                splitContainer.addView(mouseContainer)
                splitContainer.addView(hidKeyboardView)
                splitContainer.addView(mouseButtonsContainer)
            } else {
                mouseButtonsContainer.addView(hidMouseButtonsView)
                mouseButtonsContainer.addView(mouseButtonsGapView)
                mouseContainer.addView(mouseGapView)
                mouseContainer.addView(hidMouseView)
                splitContainer.addView(mouseButtonsContainer)
                splitContainer.addView(hidKeyboardView)
                splitContainer.addView(mouseContainer)
            }
        } else {
            hidKeyboardView.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            mouseContainer.visibility = View.GONE
            hidMouseView.visibility = View.GONE
            mouseButtonsContainer.visibility = View.GONE
            hidMouseButtonsView.visibility = View.GONE
            splitContainer.addView(hidKeyboardView)
        }

        splitContainer.post { clampVerticalOffset() }
    }

    private fun clampVerticalOffset() {
        val screenHeight = rootLayout.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val stackHeight = hidServiceView.height + splitContainer.height
        val maxOffset = (screenHeight - stackHeight).coerceAtLeast(0)
        verticalOffsetPx = verticalOffsetPx.coerceIn(0, maxOffset)
        val params = topSpacer.layoutParams
        if (params.height != verticalOffsetPx) {
            params.height = verticalOffsetPx
            topSpacer.layoutParams = params
        }
    }

    private fun handleHidServiceAction(code: Int?, label: CharSequence?) {
        when (code) {
            Constants.KEYCODE_HID_TOGGLE_MOUSE_PANEL -> {
                hidMouseView.cancelAllEvents()
                hidMouseButtonsView.cancelAllEvents()
                isMousePanelOpen = !isMousePanelOpen
                updateSplitContainerOrderAndSizes()
            }

            Constants.KEYCODE_HID_SWAP_PANELS -> {
                isMouseOnLeft = !isMouseOnLeft
                updateSplitContainerOrderAndSizes()
            }

            Constants.KEYCODE_HID_WIDEN_MOUSE_PANEL -> {
                adjustMousePanelWidth(+settings.keyboardScaleIncrement)
            }

            Constants.KEYCODE_HID_NARROW_MOUSE_PANEL -> {
                adjustMousePanelWidth(-settings.keyboardScaleIncrement)
            }

            Constants.KEYCODE_HID_SHIFT_UP -> {
                verticalOffsetPx -= settings.keyboardTranslationIncrement
                clampVerticalOffset()
            }

            Constants.KEYCODE_HID_SHIFT_DOWN -> {
                verticalOffsetPx += settings.keyboardTranslationIncrement
                clampVerticalOffset()
            }

            Constants.KEYCODE_HID_CYCLE_LAYOUT -> {
                if (hidLayouts.isNotEmpty()) {
                    hidKeyboardView.cancelAllEvents()
                    isClipboardOpen = false
                    currentHidLayoutIndex = (currentHidLayoutIndex + 1) % hidLayouts.size
                    applyLayoutsToViews()
                    splitContainer.post { clampVerticalOffset() }
                }
            }

            Constants.KEYCODE_HID_OPEN_CLIPBOARD -> {
                hidKeyboardView.cancelAllEvents()
                isClipboardOpen = !isClipboardOpen
                applyLayoutsToViews()
                if (isClipboardOpen) {
                    updateClipboardMap()
                }
                splitContainer.post { clampVerticalOffset() }
            }

            Constants.KEYCODE_HID_CLIPBOARD_ENTRY -> {
                val text = label?.toString().orEmpty()
                if (text.isNotEmpty()) {
                    asciiTyper.typeText(text) { skipped ->
                        if (skipped > 0) {
                            Toast.makeText(
                                this,
                                getString(R.string.toast_hid_clipboard_skipped, skipped),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            }

            Constants.KEYCODE_HID_CLIPBOARD_ERASE -> {
                CustomKeyboardClipboard.clearClipboard()
                synchronizeClipboardKeys()
            }

            Constants.KEYCODE_HID_SENSITIVITY_DOWN -> {
                adjustTouchpadSensitivity(-Constants.TOUCHPAD_SENSITIVITY_STEP)
            }

            Constants.KEYCODE_HID_SENSITIVITY_UP -> {
                adjustTouchpadSensitivity(+Constants.TOUCHPAD_SENSITIVITY_STEP)
            }

            Constants.KEYCODE_HID_BT_CONNECT -> {
                showBluetoothConnectDialog()
            }

            Constants.KEYCODE_HID_CLOSE_MODE -> {
                showExitConfirmationDialog()
            }
        }
    }

    private fun adjustMousePanelWidth(deltaPx: Int) {
        if (!isMousePanelOpen) return
        val totalWidth = (rootLayout.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels)
            .coerceAtLeast(1)
        val deltaFraction = deltaPx.toFloat() / totalWidth.toFloat()
        mouseWidthFraction = (mouseWidthFraction + deltaFraction).coerceIn(
            Constants.HID_MIN_MOUSE_PANEL_WIDTH_FRACTION,
            Constants.HID_MAX_MOUSE_PANEL_WIDTH_FRACTION
        )
        updateSplitContainerOrderAndSizes()
    }

    private fun syncMetaVisualState() {
        val isShiftHeld = (currentModifierMask and (HidKeyTable.MOD_LEFT_SHIFT or HidKeyTable.MOD_RIGHT_SHIFT)) != 0
        val isCtrlHeld = (currentModifierMask and (HidKeyTable.MOD_LEFT_CTRL or HidKeyTable.MOD_RIGHT_CTRL)) != 0
        val isAltHeld = (currentModifierMask and (HidKeyTable.MOD_LEFT_ALT or HidKeyTable.MOD_RIGHT_ALT)) != 0
        hidKeyboardView.updateMetaState(isShiftHeld, isCtrlHeld, isAltHeld, isHostCapsLockOn)
    }

    private fun updateClipboardMap() {
        val text = try {
            clipboardManager.primaryClip?.getItemAt(0)?.text?.toString()
        } catch (_: Exception) {
            null
        }
        if (text != null && !CustomKeyboardClipboard.containsValue(text)) {
            CustomKeyboardClipboard.addClipboardEntry(text)
        }
        synchronizeClipboardKeys()
    }

    private fun synchronizeClipboardKeys() {
        val allKeys = hidKeyboardView.keyboard?.getAllKeys() ?: return
        var changed = false
        allKeys.forEach { key ->
            if (key.keyCodeHID == Constants.KEYCODE_HID_CLIPBOARD_ENTRY) {
                val newLabel = CustomKeyboardClipboard.getClipboardEntry(key.id) ?: ""
                if (key.label != newLabel) {
                    key.label = newLabel
                    changed = true
                }
            }
        }
        if (changed) {
            hidKeyboardView.invalidateAllKeys()
        }
    }

    private fun cancelAllInputs() {
        if (::asciiTyper.isInitialized) asciiTyper.stop()
        if (::hidServiceView.isInitialized) hidServiceView.cancelAllEvents()
        if (::hidKeyboardView.isInitialized) hidKeyboardView.cancelAllEvents()
        if (::hidMouseView.isInitialized) hidMouseView.cancelAllEvents()
        if (::hidMouseButtonsView.isInitialized) hidMouseButtonsView.cancelAllEvents()
        if (::stateAggregator.isInitialized) stateAggregator.clearAll()
        if (::hidController.isInitialized) hidController.releaseAll()
    }

    private fun showExitConfirmationDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_hid_exit_title)
            .setMessage(R.string.dialog_hid_exit_message)
            .setPositiveButton(R.string.dialog_hid_exit_confirm) { _, _ ->
                cancelAllInputs()
                finish()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showBluetoothConnectDialog() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityPermissionRequest.startPermissionRequest(this, Constants.PermissionTypes.BLUETOOTH)
            return
        }

        // Always verify HID registration when opening the dialog.
        hidController.ensureStarted()

        val sdpBadge = if (hidController.isSdpRegistered()) "SDP 0x1124: ACTIVE" else "SDP 0x1124: INACTIVE"
        val statusText = when (lastBtState) {
            BluetoothHidController.ConnectionState.CONNECTED ->
                "$sdpBadge | Connected: ${lastBtDeviceName ?: "host"}"
            BluetoothHidController.ConnectionState.CONNECTING ->
                "$sdpBadge | Connecting: ${lastBtDeviceName ?: "host"}…"
            BluetoothHidController.ConnectionState.READY ->
                "$sdpBadge | Ready (unpair stale entries before first pair)"
            BluetoothHidController.ConnectionState.REGISTERING ->
                "Registering Bluetooth HID 0x1124…"
            BluetoothHidController.ConnectionState.UNAVAILABLE ->
                "ERROR: ${hidController.getLastDiagnosticMessage() ?: "HID unavailable"}"
            BluetoothHidController.ConnectionState.IDLE ->
                "$sdpBadge | Idle"
        }

        val connectedAddr = hidController.getConnectedDeviceAddress()
        val paired = hidController.getPairedDevices()
        val items = mutableListOf<String>()
        paired.forEach { dev ->
            val suffix = if (dev.address == connectedAddr) " [HID CONNECTED]" else " (tap to connect HID)"
            items.add("${hidController.safeDeviceName(dev)}$suffix")
        }

        val reregisterIdx = if (!hidController.isSdpRegistered()) {
            items.size.also { items.add(getString(R.string.dialog_hid_bt_reregister)) }
        } else {
            -1
        }
        val scanInAppIdx = items.size.also { items.add(getString(R.string.dialog_hid_bt_scan_in_app)) }
        val makeDiscoverableIdx = items.size.also { items.add(getString(R.string.dialog_hid_bt_discoverable)) }
        val openSettingsIdx = items.size.also { items.add(getString(R.string.dialog_hid_bt_settings)) }
        val disconnectIdx = if (lastBtState == BluetoothHidController.ConnectionState.CONNECTED) {
            items.size.also { items.add(getString(R.string.dialog_hid_bt_disconnect)) }
        } else {
            -1
        }

        AlertDialog.Builder(this)
            .setTitle("${getString(R.string.dialog_hid_bt_title)} — $statusText")
            .setItems(items.toTypedArray()) { _, which ->
                when (which) {
                    in paired.indices -> hidController.connect(paired[which])
                    reregisterIdx -> hidController.ensureStarted()
                    scanInAppIdx -> startInAppScanAndPairDialog()
                    makeDiscoverableIdx -> requestDiscoverable()
                    openSettingsIdx -> startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                    disconnectIdx -> hidController.disconnect()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun startInAppScanAndPairDialog() {
        if (!hidController.hasScanPermission() || !hidController.hasConnectPermission()) {
            ActivityPermissionRequest.startPermissionRequest(this, Constants.PermissionTypes.BLUETOOTH)
            return
        }
        hidController.ensureStarted()
        val adapter = hidController.getAdapter() ?: return

        stopDiscoverySafe()
        discoveredDevices.clear()
        val listAdapter = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1)
        discoveryAdapter = listAdapter

        val started = try {
            adapter.startDiscovery()
        } catch (e: Exception) {
            Log.e(TAG, "startDiscovery failed: ${e.message}")
            false
        }

        if (!started) {
            Toast.makeText(this, getString(R.string.dialog_hid_scan_failed), Toast.LENGTH_LONG).show()
            return
        }

        discoveryDialog?.dismiss()
        discoveryDialog = AlertDialog.Builder(this)
            .setTitle(R.string.dialog_hid_scan_title)
            .setAdapter(listAdapter) { _, which ->
                stopDiscoverySafe()
                val target = discoveredDevices.getOrNull(which) ?: return@setAdapter
                if (target.bondState == BluetoothDevice.BOND_BONDED) {
                    hidController.connect(target)
                } else {
                    pendingBondAddress = target.address
                    val ok = try {
                        target.createBond()
                    } catch (e: Exception) {
                        Log.e(TAG, "createBond failed: ${e.message}")
                        false
                    }
                    if (!ok) {
                        pendingBondAddress = null
                        Toast.makeText(this, "createBond() rejected", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                stopDiscoverySafe()
            }
            .setOnDismissListener {
                stopDiscoverySafe()
            }
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun stopDiscoverySafe() {
        if (!::hidController.isInitialized || !hidController.hasScanPermission()) return
        try {
            val adapter = hidController.getAdapter()
            if (adapter?.isDiscovering == true) {
                adapter.cancelDiscovery()
            }
        } catch (_: Exception) {
        }
    }

    private fun requestDiscoverable() {
        if (!hidController.hasAdvertisePermission()) {
            ActivityPermissionRequest.startPermissionRequest(this, Constants.PermissionTypes.BLUETOOTH)
            return
        }
        hidController.ensureStarted()
        try {
            val intent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
                putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
            }
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, e.message ?: "Unable to make discoverable", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onStateChanged(
        state: BluetoothHidController.ConnectionState,
        deviceName: String?,
        message: String?
    ) {
        lastBtState = state
        lastBtDeviceName = deviceName
        updateBtKeyStatusBadge()

        val fgsStatus = when (state) {
            BluetoothHidController.ConnectionState.CONNECTED -> "HID connected to ${deviceName ?: "host"}"
            BluetoothHidController.ConnectionState.READY -> "HID ready (SDP 0x1124 active)"
            else -> null
        }
        if (fgsStatus != null && !isFinishing) {
            HidForegroundService.start(this, fgsStatus)
        }

        val toastText = when {
            !message.isNullOrBlank() -> message
            state == BluetoothHidController.ConnectionState.CONNECTED -> "HID Connected: ${deviceName ?: "device"}"
            else -> null
        }
        if (toastText != null && !isFinishing) {
            Toast.makeText(this, toastText, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onHostCapsLockChanged(isCapsLockOn: Boolean) {
        isHostCapsLockOn = isCapsLockOn
        syncMetaVisualState()
    }

    @Suppress("DEPRECATION")
    private fun applyImmersiveMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                )
        }
    }
}
