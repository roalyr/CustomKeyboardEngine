package com.roalyr.customkeyboardengine

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

/**
 * Thread-safe relative mouse delta accumulator that coalesces high-frequency touch deltas,
 * extracts `[-127..127]` HID steps, and preserves unsent deltas if L2CAP is momentarily congested.
 */
internal class HidMouseMoveCoalescer {
    private val lock = Any()
    private var pendingDx = 0
    private var pendingDy = 0

    fun accumulate(dx: Int, dy: Int): Boolean {
        if (dx == 0 && dy == 0) return false
        synchronized(lock) {
            pendingDx += dx
            pendingDy += dy
            return pendingDx != 0 || pendingDy != 0
        }
    }

    fun pollNextStep(): Pair<Int, Int>? {
        synchronized(lock) {
            if (pendingDx == 0 && pendingDy == 0) return null
            val stepX = pendingDx.coerceIn(-127, 127)
            val stepY = pendingDy.coerceIn(-127, 127)
            pendingDx -= stepX
            pendingDy -= stepY
            return stepX to stepY
        }
    }

    fun requeueFront(stepX: Int, stepY: Int) {
        if (stepX == 0 && stepY == 0) return
        synchronized(lock) {
            pendingDx += stepX
            pendingDy += stepY
        }
    }

    fun hasPending(): Boolean {
        synchronized(lock) {
            return pendingDx != 0 || pendingDy != 0
        }
    }

    fun clear() {
        synchronized(lock) {
            pendingDx = 0
            pendingDy = 0
        }
    }
}

/**
 * Pure Kotlin helper that converts printable ASCII strings into sequential HID keyboard reports
 * (modifier mask + 6KRO usage list), inserting explicit key-up reports between every character so
 * repeated characters (e.g. "ll") are typed reliably by the host.
 */
internal class HidAsciiTyper(
    private val sendKeyboardReport: (modifierMask: Int, pressedUsages: List<Int>) -> Unit,
    private val scheduler: TouchScheduler,
    private val stepDelayMs: Long = 10L
) {
    data class EncodingResult(
        val reports: List<Pair<Int, List<Int>>>,
        val skippedCount: Int
    )

    companion object {
        fun encode(text: String): EncodingResult {
            val reports = mutableListOf<Pair<Int, List<Int>>>()
            var skipped = 0
            for (ch in text) {
                val stroke = HidKeyTable.asciiToHidKeyStroke(ch)
                if (stroke == null) {
                    skipped++
                    continue
                }
                val (mod, usage) = stroke
                reports.add(mod to listOf(usage))
                reports.add(0 to emptyList())
            }
            return EncodingResult(reports, skipped)
        }
    }

    private var activeRunnable: Runnable? = null

    fun typeText(text: String, onFinished: ((skippedCount: Int) -> Unit)? = null) {
        stop()
        val encoded = encode(text)
        if (encoded.reports.isEmpty()) {
            onFinished?.invoke(encoded.skippedCount)
            return
        }

        var index = 0
        val runnable = object : Runnable {
            override fun run() {
                if (activeRunnable !== this) return
                if (index >= encoded.reports.size) {
                    activeRunnable = null
                    onFinished?.invoke(encoded.skippedCount)
                    return
                }
                val (mod, usages) = encoded.reports[index++]
                sendKeyboardReport(mod, usages)
                scheduler.postAtUptime(this, scheduler.nowUptimeMillis() + stepDelayMs)
            }
        }
        activeRunnable = runnable
        scheduler.postAtUptime(runnable, scheduler.nowUptimeMillis())
    }

    fun stop() {
        val current = activeRunnable ?: return
        activeRunnable = null
        scheduler.removeCallbacks(current)
        sendKeyboardReport(0, emptyList())
    }
}

/**
 * Manages a composite Bluetooth HID Device (Report ID 1: 8-byte Keyboard + 1-byte LED output;
 * Report ID 2: 3-byte Relative Mouse). Requires Android 9 (API 28) or higher.
 */
@RequiresApi(Build.VERSION_CODES.P)
class BluetoothHidController(
    private val context: Context,
    private val listener: Listener
) {
    enum class ConnectionState {
        UNAVAILABLE,
        IDLE,
        REGISTERING,
        READY,
        CONNECTING,
        CONNECTED
    }

    interface Listener {
        fun onStateChanged(state: ConnectionState, deviceName: String?, message: String? = null)
        fun onHostCapsLockChanged(isCapsLockOn: Boolean)
    }

    companion object {
        private const val TAG = "BluetoothHidController"
        private const val PREFS_NAME = "cke_hid_prefs"
        private const val KEY_LAST_DEVICE_ADDRESS = "last_device_address"
        private const val PROXY_BIND_TIMEOUT_MS = 4000L

        const val REPORT_ID_KEYBOARD = 1
        const val REPORT_ID_MOUSE = 2

        /**
         * Composite USB HID Report Descriptor:
         * - Report ID 1: Boot/6KRO Keyboard (1-byte modifier, 1-byte reserved, 6-byte keys)
         *                + 1-byte LED Output Report (Num/Caps/Scroll/Compose/Kana)
         * - Report ID 2: Relative Mouse (3 buttons + 5 padding bits, signed X [-127..127], signed Y [-127..127])
         */
        val COMPOSITE_HID_DESCRIPTOR: ByteArray = byteArrayOf(
            // Keyboard (Report ID 1)
            0x05.toByte(), 0x01.toByte(), // USAGE_PAGE (Generic Desktop)
            0x09.toByte(), 0x06.toByte(), // USAGE (Keyboard)
            0xA1.toByte(), 0x01.toByte(), // COLLECTION (Application)
            0x85.toByte(), REPORT_ID_KEYBOARD.toByte(), // REPORT_ID (1)
            // Modifier byte (0xE0..0xE7)
            0x05.toByte(), 0x07.toByte(), // USAGE_PAGE (Keyboard)
            0x19.toByte(), 0xE0.toByte(), // USAGE_MINIMUM (Keyboard LeftControl)
            0x29.toByte(), 0xE7.toByte(), // USAGE_MAXIMUM (Keyboard Right GUI)
            0x15.toByte(), 0x00.toByte(), // LOGICAL_MINIMUM (0)
            0x25.toByte(), 0x01.toByte(), // LOGICAL_MAXIMUM (1)
            0x75.toByte(), 0x01.toByte(), // REPORT_SIZE (1)
            0x95.toByte(), 0x08.toByte(), // REPORT_COUNT (8)
            0x81.toByte(), 0x02.toByte(), // INPUT (Data,Var,Abs)
            // Reserved byte
            0x95.toByte(), 0x01.toByte(), // REPORT_COUNT (1)
            0x75.toByte(), 0x08.toByte(), // REPORT_SIZE (8)
            0x81.toByte(), 0x03.toByte(), // INPUT (Cnst,Var,Abs)
            // LED Output Report (5 bits + 3 bits padding)
            0x95.toByte(), 0x05.toByte(), // REPORT_COUNT (5)
            0x75.toByte(), 0x01.toByte(), // REPORT_SIZE (1)
            0x05.toByte(), 0x08.toByte(), // USAGE_PAGE (LEDs)
            0x19.toByte(), 0x01.toByte(), // USAGE_MINIMUM (Num Lock)
            0x29.toByte(), 0x05.toByte(), // USAGE_MAXIMUM (Kana)
            0x91.toByte(), 0x02.toByte(), // OUTPUT (Data,Var,Abs)
            0x95.toByte(), 0x01.toByte(), // REPORT_COUNT (1)
            0x75.toByte(), 0x03.toByte(), // REPORT_SIZE (3)
            0x91.toByte(), 0x03.toByte(), // OUTPUT (Cnst,Var,Abs)
            // 6-key rollover array
            0x95.toByte(), 0x06.toByte(), // REPORT_COUNT (6)
            0x75.toByte(), 0x08.toByte(), // REPORT_SIZE (8)
            0x15.toByte(), 0x00.toByte(), // LOGICAL_MINIMUM (0)
            0x25.toByte(), 0x65.toByte(), // LOGICAL_MAXIMUM (101)
            0x05.toByte(), 0x07.toByte(), // USAGE_PAGE (Keyboard)
            0x19.toByte(), 0x00.toByte(), // USAGE_MINIMUM (Reserved)
            0x29.toByte(), 0x65.toByte(), // USAGE_MAXIMUM (Keyboard Application)
            0x81.toByte(), 0x00.toByte(), // INPUT (Data,Ary,Abs)
            0xC0.toByte(),                // END_COLLECTION

            // Relative Mouse (Report ID 2)
            0x05.toByte(), 0x01.toByte(), // USAGE_PAGE (Generic Desktop)
            0x09.toByte(), 0x02.toByte(), // USAGE (Mouse)
            0xA1.toByte(), 0x01.toByte(), // COLLECTION (Application)
            0x85.toByte(), REPORT_ID_MOUSE.toByte(), // REPORT_ID (2)
            0x09.toByte(), 0x01.toByte(), // USAGE (Pointer)
            0xA1.toByte(), 0x00.toByte(), // COLLECTION (Physical)
            // 3 buttons (LMB, RMB, MMB) + 5 padding bits
            0x05.toByte(), 0x09.toByte(), // USAGE_PAGE (Button)
            0x19.toByte(), 0x01.toByte(), // USAGE_MINIMUM (Button 1)
            0x29.toByte(), 0x03.toByte(), // USAGE_MAXIMUM (Button 3)
            0x15.toByte(), 0x00.toByte(), // LOGICAL_MINIMUM (0)
            0x25.toByte(), 0x01.toByte(), // LOGICAL_MAXIMUM (1)
            0x95.toByte(), 0x03.toByte(), // REPORT_COUNT (3)
            0x75.toByte(), 0x01.toByte(), // REPORT_SIZE (1)
            0x81.toByte(), 0x02.toByte(), // INPUT (Data,Var,Abs)
            0x95.toByte(), 0x01.toByte(), // REPORT_COUNT (1)
            0x75.toByte(), 0x05.toByte(), // REPORT_SIZE (5)
            0x81.toByte(), 0x03.toByte(), // INPUT (Cnst,Var,Abs)
            // Relative X, Y (-127..127)
            0x05.toByte(), 0x01.toByte(), // USAGE_PAGE (Generic Desktop)
            0x09.toByte(), 0x30.toByte(), // USAGE (X)
            0x09.toByte(), 0x31.toByte(), // USAGE (Y)
            0x15.toByte(), 0x81.toByte(), // LOGICAL_MINIMUM (-127)
            0x25.toByte(), 0x7F.toByte(), // LOGICAL_MAXIMUM (127)
            0x75.toByte(), 0x08.toByte(), // REPORT_SIZE (8)
            0x95.toByte(), 0x02.toByte(), // REPORT_COUNT (2)
            0x81.toByte(), 0x06.toByte(), // INPUT (Data,Var,Rel)
            0xC0.toByte(),                // END_COLLECTION
            0xC0.toByte()                 // END_COLLECTION
        )
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val callbackExecutor = Executors.newSingleThreadExecutor()
    private val reportSenderThread = HandlerThread(
        "CkeHidReportSender",
        Process.THREAD_PRIORITY_URGENT_DISPLAY
    ).apply { start() }
    private val reportSenderHandler = Handler(reportSenderThread.looper)
    private val mouseCoalescer = HidMouseMoveCoalescer()
    private val keyboardReportBuffer = ByteArray(8)
    private val mouseReportBuffer = ByteArray(3)
    private var lastReportSentUptimeMs = 0L

    @Volatile
    private var isMouseDrainScheduled = false

    @Volatile
    private var keepAliveEnabled = Constants.DEFAULT_HID_KEEP_ALIVE

    private val keepAliveRunnable = object : Runnable {
        override fun run() {
            if (isStopping) return
            if (keepAliveEnabled && connectedDevice != null) {
                val idleMs = SystemClock.uptimeMillis() - lastReportSentUptimeMs
                if (idleMs >= Constants.HID_KEEP_ALIVE_INTERVAL_MS - 100L && !mouseCoalescer.hasPending()) {
                    sendMouseReportOnSenderThread(currentMouseButtons, 0, 0)
                    lastReportSentUptimeMs = SystemClock.uptimeMillis()
                }
                reportSenderHandler.postDelayed(this, Constants.HID_KEEP_ALIVE_INTERVAL_MS)
            }
        }
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter

    @Volatile
    private var hidDevice: BluetoothHidDevice? = null

    @Volatile
    private var connectedDevice: BluetoothDevice? = null

    @Volatile
    private var pendingConnectDevice: BluetoothDevice? = null

    @Volatile
    private var isBindingProxy = false

    @Volatile
    private var isRegisteringApp = false

    @Volatile
    private var isRegistered = false

    @Volatile
    private var isStopping = false

    @Volatile
    private var currentMouseButtons: Int = 0

    private var state: ConnectionState = ConnectionState.IDLE
    private var lastDiagnosticMessage: String? = null

    private val proxyBindWatchdog = Runnable {
        if (hidDevice == null && isBindingProxy && !isStopping) {
            isBindingProxy = false
            updateState(
                ConnectionState.UNAVAILABLE,
                null,
                "Timed out binding HID_DEVICE profile (ROM may disable Bluetooth HID peripheral role)"
            )
        }
    }

    private val serviceListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            mainHandler.removeCallbacks(proxyBindWatchdog)
            isBindingProxy = false
            if (isStopping) {
                bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, proxy)
                return
            }
            hidDevice = proxy as BluetoothHidDevice
            registerHidApp()
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            mainHandler.removeCallbacks(proxyBindWatchdog)
            isBindingProxy = false
            isRegisteringApp = false
            hidDevice = null
            connectedDevice = null
            isRegistered = false
            if (!isStopping) {
                updateState(ConnectionState.IDLE, null, "Bluetooth HID service disconnected")
            }
        }
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        @SuppressLint("MissingPermission")
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            isRegisteringApp = false
            isRegistered = registered
            if (registered) {
                val pending = pendingConnectDevice
                if (pending != null) {
                    pendingConnectDevice = null
                    updateState(ConnectionState.READY, null)
                    connect(pending)
                    return
                }

                val isAlreadyConnected = pluggedDevice != null &&
                    hasConnectPermission() &&
                    try {
                        hidDevice?.getConnectionState(pluggedDevice) == BluetoothProfile.STATE_CONNECTED
                    } catch (_: Exception) {
                        false
                    }

                if (isAlreadyConnected && pluggedDevice != null) {
                    connectedDevice = pluggedDevice
                    saveLastDeviceAddress(pluggedDevice.address)
                    scheduleKeepAlive()
                    updateState(ConnectionState.CONNECTED, safeDeviceName(pluggedDevice))
                } else {
                    updateState(ConnectionState.READY, null)
                    tryAutoConnectLastDevice()
                }
            } else {
                connectedDevice = null
                if (!isStopping) {
                    updateState(ConnectionState.IDLE, null, "HID SDP record unregistered")
                    // Attempt one automatic re-registration if ForegroundService keeps our UID eligible.
                    mainHandler.postDelayed({
                        if (!isStopping && !isRegistered && !isRegisteringApp) {
                            ensureStarted()
                        }
                    }, 750L)
                }
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, newState: Int) {
            val name = safeDeviceName(device)
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    connectedDevice = device
                    saveLastDeviceAddress(device.address)
                    scheduleKeepAlive()
                    updateState(ConnectionState.CONNECTED, name)
                }
                BluetoothProfile.STATE_CONNECTING -> {
                    updateState(ConnectionState.CONNECTING, name)
                }
                BluetoothProfile.STATE_DISCONNECTED, BluetoothProfile.STATE_DISCONNECTING -> {
                    if (connectedDevice?.address == device.address) {
                        connectedDevice = null
                    }
                    reportSenderHandler.removeCallbacks(keepAliveRunnable)
                    updateState(if (isRegistered) ConnectionState.READY else ConnectionState.IDLE, null)
                }
            }
        }

        override fun onInterruptData(device: BluetoothDevice, reportId: Byte, data: ByteArray) {
            handleOutputReport(reportId, data)
        }

        override fun onSetReport(device: BluetoothDevice, type: Byte, id: Byte, data: ByteArray) {
            handleOutputReport(id, data)
            if (hasConnectPermission()) {
                try {
                    hidDevice?.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
                } catch (_: SecurityException) {
                }
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            if (!hasConnectPermission()) return
            val empty = if (id.toInt() == REPORT_ID_KEYBOARD) ByteArray(8) else ByteArray(3)
            try {
                hidDevice?.replyReport(device, type, id, empty)
            } catch (_: SecurityException) {
            }
        }
    }

    private fun handleOutputReport(reportId: Byte, data: ByteArray) {
        if (reportId.toInt() == REPORT_ID_KEYBOARD && data.isNotEmpty()) {
            val isCapsLockOn = (data[0].toInt() and 0x02) != 0
            mainHandler.post { listener.onHostCapsLockChanged(isCapsLockOn) }
        }
    }

    fun hasConnectPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun hasScanPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_SCAN
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun hasAdvertisePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_ADVERTISE
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true
    fun isSdpRegistered(): Boolean = isRegistered
    fun getAdapter(): BluetoothAdapter? = bluetoothAdapter
    fun getLastDiagnosticMessage(): String? = lastDiagnosticMessage

    fun start() = ensureStarted()

    /**
     * Idempotently ensures the `HID_DEVICE` proxy is bound and the `0x1124` SDP record is registered.
     * Safe to call in `onCreate()`, `onResume()`, and before `connect()`.
     */
    fun ensureStarted() {
        if (isStopping) return
        val adapter = bluetoothAdapter
        if (adapter == null) {
            updateState(ConnectionState.UNAVAILABLE, null, "Bluetooth adapter unavailable")
            return
        }
        if (!hasConnectPermission()) {
            updateState(ConnectionState.UNAVAILABLE, null, "Bluetooth permission required")
            return
        }
        if (!adapter.isEnabled) {
            updateState(ConnectionState.UNAVAILABLE, null, "Bluetooth is turned off")
            return
        }

        if (hidDevice == null) {
            if (isBindingProxy) return
            isBindingProxy = true
            updateState(ConnectionState.REGISTERING, null)
            mainHandler.removeCallbacks(proxyBindWatchdog)
            val bound = try {
                adapter.getProfileProxy(context, serviceListener, BluetoothProfile.HID_DEVICE)
            } catch (e: Exception) {
                Log.e(TAG, "getProfileProxy threw: ${e.message}")
                false
            }
            if (!bound) {
                isBindingProxy = false
                updateState(
                    ConnectionState.UNAVAILABLE,
                    null,
                    "Bluetooth HID_DEVICE profile is disabled or unsupported on this ROM"
                )
            } else {
                mainHandler.postDelayed(proxyBindWatchdog, PROXY_BIND_TIMEOUT_MS)
            }
            return
        }

        if (!isRegistered && !isRegisteringApp) {
            registerHidApp()
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerHidApp() {
        val device = hidDevice ?: return
        if (!hasConnectPermission()) {
            updateState(ConnectionState.UNAVAILABLE, null, "Bluetooth permission required")
            return
        }
        if (isRegistered || isRegisteringApp) return

        val sdp = BluetoothHidDeviceAppSdpSettings(
            "CustomKeyboardEngine HID",
            "Composite Bluetooth HID Keyboard & Trackpad",
            "CustomKeyboardEngine",
            BluetoothHidDevice.SUBCLASS1_COMBO,
            COMPOSITE_HID_DESCRIPTOR
        )
        // Explicit 11.25 ms (11250 us) low-latency HID Out-QoS prevents Unisoc/MediaTek controllers
        // (e.g. Moto g06) from negotiating sluggish best-effort / deep-sniff polling intervals.
        val outQos = BluetoothHidDeviceAppQosSettings(
            BluetoothHidDeviceAppQosSettings.SERVICE_BEST_EFFORT,
            800,
            9,
            0,
            11250,
            BluetoothHidDeviceAppQosSettings.MAX
        )
        isRegisteringApp = true
        updateState(ConnectionState.REGISTERING, null)
        try {
            var ok = device.registerApp(sdp, null, outQos, callbackExecutor, hidCallback)
            if (!ok) {
                ok = device.registerApp(sdp, null, null, callbackExecutor, hidCallback)
            }
            if (!ok) {
                isRegisteringApp = false
                updateState(
                    ConnectionState.UNAVAILABLE,
                    null,
                    "Failed to register HID SDP record (ensure app is in foreground)"
                )
            }
        } catch (e: Exception) {
            isRegisteringApp = false
            Log.e(TAG, "registerApp failed: ${e.message}")
            updateState(ConnectionState.UNAVAILABLE, null, "Failed to register HID: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun getPairedDevices(): List<BluetoothDevice> {
        val adapter = bluetoothAdapter ?: return emptyList()
        if (!hasConnectPermission()) return emptyList()
        return try {
            adapter.bondedDevices?.sortedBy { safeDeviceName(it).lowercase() } ?: emptyList()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    fun getLastDeviceAddress(): String? = prefs.getString(KEY_LAST_DEVICE_ADDRESS, null)

    private fun saveLastDeviceAddress(address: String) {
        prefs.edit().putString(KEY_LAST_DEVICE_ADDRESS, address).apply()
    }

    private fun tryAutoConnectLastDevice() {
        val lastAddress = getLastDeviceAddress() ?: return
        val device = getPairedDevices().firstOrNull { it.address == lastAddress } ?: return
        connect(device)
    }

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        if (!hasConnectPermission()) {
            updateState(ConnectionState.UNAVAILABLE, null, "Bluetooth permission required")
            return
        }
        val proxy = hidDevice
        if (proxy == null || !isRegistered) {
            pendingConnectDevice = device
            updateState(
                ConnectionState.REGISTERING,
                safeDeviceName(device),
                "Re-registering HID profile before connecting…"
            )
            ensureStarted()
            return
        }
        try {
            try {
                device.fetchUuidsWithSdp()
            } catch (_: Exception) {
            }
            updateState(ConnectionState.CONNECTING, safeDeviceName(device))
            val ok = proxy.connect(device)
            if (!ok) {
                updateState(
                    ConnectionState.READY,
                    null,
                    "HID connect rejected — Forget/Unpair on BOTH phones first, ensure BT:RDY shows, then pair"
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "connect failed: ${e.message}")
            updateState(ConnectionState.READY, null, "Connect failed: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        val proxy = hidDevice ?: return
        val target = connectedDevice ?: return
        if (!hasConnectPermission()) return
        try {
            releaseAll()
            proxy.disconnect(target)
        } catch (e: Exception) {
            Log.e(TAG, "disconnect failed: ${e.message}")
        }
    }

    fun setKeepAliveEnabled(enabled: Boolean) {
        keepAliveEnabled = enabled
        scheduleKeepAlive()
    }

    private fun scheduleKeepAlive() {
        reportSenderHandler.removeCallbacks(keepAliveRunnable)
        if (!isStopping && keepAliveEnabled && connectedDevice != null) {
            reportSenderHandler.postDelayed(keepAliveRunnable, Constants.HID_KEEP_ALIVE_INTERVAL_MS)
        }
    }

    /**
     * Immediate zero-delta wake report on finger-down so a Bluetooth controller in Sniff Mode
     * wakes up before the user's finger even starts sliding.
     */
    fun sendWakePing() {
        if (isStopping || connectedDevice == null) return
        reportSenderHandler.post {
            if (!isStopping && !mouseCoalescer.hasPending()) {
                val now = SystemClock.uptimeMillis()
                if (now - lastReportSentUptimeMs >= 40L) {
                    sendMouseReportOnSenderThread(currentMouseButtons, 0, 0)
                    lastReportSentUptimeMs = now
                }
            }
        }
    }

    /**
     * Simple, zero-delay drain: sends queued deltas immediately without artificial timer delays
     * or congestion-retry backlogs (preventing rubber-band lag on slower Bluetooth chips).
     */
    private val drainMouseMoveRunnable = object : Runnable {
        override fun run() {
            isMouseDrainScheduled = false
            if (isStopping) {
                mouseCoalescer.clear()
                return
            }
            var step = mouseCoalescer.pollNextStep()
            while (step != null && !isStopping) {
                sendMouseReportOnSenderThread(currentMouseButtons, step.first, step.second)
                lastReportSentUptimeMs = SystemClock.uptimeMillis()
                step = mouseCoalescer.pollNextStep()
            }
        }
    }

    fun sendKeyboardReport(modifierMask: Int, pressedUsages: List<Int>) {
        if (isStopping) return
        val usagesSnapshot = if (pressedUsages.isEmpty()) {
            IntArray(0)
        } else {
            IntArray(minOf(pressedUsages.size, HidKeyTable.MAX_6KRO_KEYS)) { pressedUsages[it] }
        }
        reportSenderHandler.post {
            if (!isStopping) {
                sendKeyboardReportOnSenderThread(modifierMask, usagesSnapshot)
                lastReportSentUptimeMs = SystemClock.uptimeMillis()
            }
        }
    }

    fun sendMouseButtons(buttonsMask: Int) {
        if (isStopping) return
        val masked = buttonsMask and 0x07
        currentMouseButtons = masked
        reportSenderHandler.post {
            if (isStopping) return@post
            currentMouseButtons = masked
            val step = mouseCoalescer.pollNextStep()
            val dx = step?.first ?: 0
            val dy = step?.second ?: 0
            sendMouseReportOnSenderThread(masked, dx, dy)
            lastReportSentUptimeMs = SystemClock.uptimeMillis()
            if (mouseCoalescer.hasPending() && !isMouseDrainScheduled) {
                isMouseDrainScheduled = true
                reportSenderHandler.post(drainMouseMoveRunnable)
            }
        }
    }

    fun sendMouseMove(dx: Int, dy: Int) {
        if (isStopping || (dx == 0 && dy == 0)) return
        val hasPending = mouseCoalescer.accumulate(dx, dy)
        if (hasPending && !isMouseDrainScheduled) {
            isMouseDrainScheduled = true
            reportSenderHandler.post(drainMouseMoveRunnable)
        }
    }

    fun sendMouseReport(buttonsMask: Int, dx: Int, dy: Int) {
        if (isStopping) return
        val masked = buttonsMask and 0x07
        reportSenderHandler.post {
            if (!isStopping) {
                sendMouseReportOnSenderThread(masked, dx, dy)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendKeyboardReportOnSenderThread(modifierMask: Int, usages: IntArray) {
        val proxy = hidDevice ?: return
        val target = connectedDevice ?: return
        if (!hasConnectPermission()) return
        keyboardReportBuffer.fill(0)
        keyboardReportBuffer[0] = (modifierMask and 0xFF).toByte()
        for (i in usages.indices) {
            keyboardReportBuffer[2 + i] = (usages[i] and 0xFF).toByte()
        }
        try {
            proxy.sendReport(target, REPORT_ID_KEYBOARD, keyboardReportBuffer)
        } catch (_: SecurityException) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendMouseReportOnSenderThread(buttonsMask: Int, dx: Int, dy: Int): Boolean {
        val proxy = hidDevice ?: return false
        val target = connectedDevice ?: return false
        if (!hasConnectPermission()) return false
        mouseReportBuffer[0] = (buttonsMask and 0x07).toByte()
        mouseReportBuffer[1] = dx.coerceIn(-127, 127).toByte()
        mouseReportBuffer[2] = dy.coerceIn(-127, 127).toByte()
        return try {
            proxy.sendReport(target, REPORT_ID_MOUSE, mouseReportBuffer)
        } catch (_: SecurityException) {
            false
        }
    }

    fun releaseAll() {
        currentMouseButtons = 0
        mouseCoalescer.clear()
        if (isStopping) return
        reportSenderHandler.post {
            mouseCoalescer.clear()
            sendKeyboardReportOnSenderThread(0, IntArray(0))
            sendMouseReportOnSenderThread(0, 0, 0)
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        isStopping = true
        mainHandler.removeCallbacksAndMessages(null)
        reportSenderHandler.removeCallbacksAndMessages(null)
        mouseCoalescer.clear()
        currentMouseButtons = 0
        // Synchronously send final release before tearing down proxy.
        sendKeyboardReportOnSenderThread(0, IntArray(0))
        sendMouseReportOnSenderThread(0, 0, 0)
        reportSenderThread.quitSafely()
        val proxy = hidDevice
        if (proxy != null && hasConnectPermission()) {
            try {
                if (isRegistered) {
                    proxy.unregisterApp()
                }
                bluetoothAdapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, proxy)
            } catch (_: Exception) {
            }
        }
        hidDevice = null
        connectedDevice = null
        pendingConnectDevice = null
        isBindingProxy = false
        isRegisteringApp = false
        isRegistered = false
        callbackExecutor.shutdownNow()
    }

    @SuppressLint("MissingPermission")
    fun safeDeviceName(device: BluetoothDevice): String {
        return try {
            if (hasConnectPermission()) device.name ?: device.address else device.address
        } catch (_: SecurityException) {
            device.address
        }
    }

    private fun updateState(newState: ConnectionState, deviceName: String?, message: String? = null) {
        state = newState
        if (!message.isNullOrBlank()) {
            lastDiagnosticMessage = message
        }
        mainHandler.post {
            listener.onStateChanged(newState, deviceName, message)
        }
    }

    fun getCurrentState(): ConnectionState = state
    fun getConnectedDeviceAddress(): String? = connectedDevice?.address
    fun getConnectedDeviceName(): String? = connectedDevice?.let { safeDeviceName(it) }
}
