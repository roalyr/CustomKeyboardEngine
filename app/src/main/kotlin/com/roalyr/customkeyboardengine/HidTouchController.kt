package com.roalyr.customkeyboardengine

import kotlin.math.abs

/**
 * Listener receiving HID keyboard, mouse, touchpad, and local HID-service events.
 */
internal interface HidTouchListener {
    fun onHidKeyboardStateChanged(modifierMask: Int, pressedUsages: List<Int>)
    fun onMouseButtonsChanged(buttonsMask: Int)
    fun onMouseMove(dx: Int, dy: Int)
    fun onHidServiceAction(code: Int?, label: CharSequence?)
}

/**
 * Merges keyboard and mouse-button states across multiple [HidTouchController] instances
 * (e.g., separate Keyboard and Mouse [CustomKeyboardView] panes) so independent per-view
 * Android pointer IDs never collide and multi-pane chording (Ctrl + LMB + Trackpad) works cleanly.
 */
internal class HidStateAggregator(
    private val onKeyboardReport: (modifierMask: Int, pressedUsages: List<Int>) -> Unit,
    private val onMouseButtonsReport: (buttonsMask: Int) -> Unit,
    private val onMouseMoveReport: (dx: Int, dy: Int) -> Unit,
    private val onServiceAction: (code: Int?, label: CharSequence?) -> Unit
) {
    private data class SourceKeyboardState(
        var modifierMask: Int = 0,
        var pressedUsages: List<Int> = emptyList()
    )

    private val keyboardStates = mutableMapOf<String, SourceKeyboardState>()
    private val mouseButtonStates = mutableMapOf<String, Int>()

    private var lastEmittedModifiers = 0
    private var lastEmittedUsages: List<Int> = emptyList()
    private var lastEmittedButtons = 0

    fun createListener(sourceId: String): HidTouchListener = object : HidTouchListener {
        override fun onHidKeyboardStateChanged(modifierMask: Int, pressedUsages: List<Int>) {
            val state = keyboardStates.getOrPut(sourceId) { SourceKeyboardState() }
            state.modifierMask = modifierMask
            state.pressedUsages = pressedUsages
            emitMergedKeyboard()
        }

        override fun onMouseButtonsChanged(buttonsMask: Int) {
            mouseButtonStates[sourceId] = buttonsMask
            emitMergedMouseButtons()
        }

        override fun onMouseMove(dx: Int, dy: Int) {
            onMouseMoveReport(dx, dy)
        }

        override fun onHidServiceAction(code: Int?, label: CharSequence?) {
            onServiceAction(code, label)
        }
    }

    private fun emitMergedKeyboard() {
        var mod = 0
        val usages = LinkedHashSet<Int>()
        for (state in keyboardStates.values) {
            mod = mod or state.modifierMask
            for (u in state.pressedUsages) {
                if (usages.size < HidKeyTable.MAX_6KRO_KEYS) {
                    usages.add(u)
                }
            }
        }
        val usageList = usages.toList()
        if (mod != lastEmittedModifiers || usageList != lastEmittedUsages) {
            lastEmittedModifiers = mod
            lastEmittedUsages = usageList
            onKeyboardReport(mod, usageList)
        }
    }

    private fun emitMergedMouseButtons() {
        var buttons = 0
        for (mask in mouseButtonStates.values) {
            buttons = buttons or mask
        }
        if (buttons != lastEmittedButtons) {
            lastEmittedButtons = buttons
            onMouseButtonsReport(buttons)
        }
    }

    fun clearAll() {
        keyboardStates.clear()
        mouseButtonStates.clear()
        if (lastEmittedModifiers != 0 || lastEmittedUsages.isNotEmpty()) {
            lastEmittedModifiers = 0
            lastEmittedUsages = emptyList()
            onKeyboardReport(0, emptyList())
        }
        if (lastEmittedButtons != 0) {
            lastEmittedButtons = 0
            onMouseButtonsReport(0)
        }
    }
}

/**
 * Pure Kotlin touch controller for HID mode.
 *
 * Guarantees:
 * - Standard USB HID keys (`0x04..0x65`, `0xE0..0xE7`) are pointer-locked until lift (Option 1),
 *   supporting true multi-touch chording, reference counting for duplicate fingers, and 6KRO.
 * - Mouse buttons (`-1001`, `-1002`, `-1003`) are held on press and released on lift.
 * - Touchpad (`-1004`) captures its touching pointer and emits relative `(dx, dy)` movement
 *   even after the finger leaves the key/view bounds, preserving sub-pixel remainders and
 *   splitting deltas exceeding `[-127..127]` into sequential HID packets.
 * - HID service/clipboard keys (`<= -1010`, or `KEYCODE_HID_IGNORE` with a HID long-press code)
 *   delegate to an internal [KeyTouchController] so `isRepeatable` and `keyCodeLongPress` work
 *   just like IME service bars while filtering out all IME keycodes (`> -1000`).
 */
internal class HidTouchController(
    scheduler: TouchScheduler,
    private val listener: HidTouchListener,
    private val sensitivityProvider: () -> Float = { Constants.DEFAULT_TOUCHPAD_SENSITIVITY }
) {
    private sealed class ActivePointer {
        data class HardwareKey(val usage: Int) : ActivePointer()
        data class MouseButton(val buttonBit: Int) : ActivePointer()
        class Touchpad(var lastX: Float, var lastY: Float) : ActivePointer() {
            var remX: Float = 0f
            var remY: Float = 0f
        }
        object ServiceKey : ActivePointer()
    }

    private val activePointers = mutableMapOf<Int, ActivePointer>()
    private val usageRefCounts = LinkedHashMap<Int, Int>() // Preserves press order for 6KRO
    private val modifierRefCounts = mutableMapOf<Int, Int>()
    private val mouseButtonRefCounts = mutableMapOf<Int, Int>()

    private var lastModifierMask = 0
    private var lastPressedUsages: List<Int> = emptyList()
    private var lastMouseButtonsMask = 0

    private val serviceTouchController = KeyTouchController(
        scheduler = scheduler,
        onKeyAction = { code, label ->
            if (code != null && code <= Constants.KEYCODE_HID_IGNORE && code != Constants.KEYCODE_HID_IGNORE) {
                listener.onHidServiceAction(code, label)
            }
        }
    )

    internal val activePointerCount: Int
        get() = activePointers.size

    fun onPointerDown(
        pointerId: Int,
        key: Key?,
        viewX: Float,
        viewY: Float,
        pointerDownUptimeMillis: Long
    ) {
        releasePointer(pointerId)
        if (key == null) return

        val hidCode = key.keyCodeHID
        val hidLongPress = key.keyCodeLongPress?.takeIf { HidKeyTable.isHidServiceOrClipboardCode(it) }

        when {
            HidKeyTable.isStandardHardwareKey(hidCode) -> {
                val usage = hidCode!!
                activePointers[pointerId] = ActivePointer.HardwareKey(usage)
                if (HidKeyTable.isModifierUsage(usage)) {
                    val bit = HidKeyTable.modifierBitForUsage(usage)
                    modifierRefCounts[bit] = (modifierRefCounts[bit] ?: 0) + 1
                } else {
                    usageRefCounts[usage] = (usageRefCounts[usage] ?: 0) + 1
                }
                emitKeyboardStateIfChanged()
            }

            HidKeyTable.isMouseButtonCode(hidCode) -> {
                val bit = HidKeyTable.mouseButtonBitForCode(hidCode!!)
                activePointers[pointerId] = ActivePointer.MouseButton(bit)
                mouseButtonRefCounts[bit] = (mouseButtonRefCounts[bit] ?: 0) + 1
                emitMouseButtonsIfChanged()
            }

            HidKeyTable.isTouchpadCode(hidCode) -> {
                activePointers[pointerId] = ActivePointer.Touchpad(lastX = viewX, lastY = viewY)
            }

            HidKeyTable.isHidServiceOrClipboardCode(hidCode) ||
                (hidCode == Constants.KEYCODE_HID_IGNORE && hidLongPress != null) -> {
                activePointers[pointerId] = ActivePointer.ServiceKey
                val serviceKey = key.copy(
                    keyCode = hidCode,
                    keyCodeLongPress = hidLongPress,
                    labelLongPress = if (hidLongPress != null) key.labelLongPress else null
                )
                serviceTouchController.onPointerDown(pointerId, serviceKey, pointerDownUptimeMillis)
            }

            else -> {
                // Ignore keys without a valid HID code or carrying IME-only keycodes (> -1000).
            }
        }
    }

    fun onPointerMove(pointerId: Int, viewX: Float, viewY: Float) {
        val pad = activePointers[pointerId] as? ActivePointer.Touchpad ?: return

        val sensitivity = sensitivityProvider().coerceAtLeast(0.05f)
        val rawDx = (viewX - pad.lastX) * sensitivity + pad.remX
        val rawDy = (viewY - pad.lastY) * sensitivity + pad.remY
        pad.lastX = viewX
        pad.lastY = viewY

        val totalDx = rawDx.toInt()
        val totalDy = rawDy.toInt()
        pad.remX = rawDx - totalDx
        pad.remY = rawDy - totalDy

        if (totalDx != 0 || totalDy != 0) {
            emitSplitMouseMove(totalDx, totalDy)
        }
    }

    fun onPointerUp(pointerId: Int) {
        releasePointer(pointerId)
    }

    fun cancelAll() {
        activePointers.clear()
        usageRefCounts.clear()
        modifierRefCounts.clear()
        mouseButtonRefCounts.clear()
        serviceTouchController.cancelAll()
        emitKeyboardStateIfChanged()
        emitMouseButtonsIfChanged()
    }

    private fun releasePointer(pointerId: Int) {
        val pointer = activePointers.remove(pointerId) ?: return
        when (pointer) {
            is ActivePointer.HardwareKey -> {
                if (HidKeyTable.isModifierUsage(pointer.usage)) {
                    val bit = HidKeyTable.modifierBitForUsage(pointer.usage)
                    val remaining = (modifierRefCounts[bit] ?: 0) - 1
                    if (remaining <= 0) modifierRefCounts.remove(bit) else modifierRefCounts[bit] = remaining
                } else {
                    val remaining = (usageRefCounts[pointer.usage] ?: 0) - 1
                    if (remaining <= 0) usageRefCounts.remove(pointer.usage) else usageRefCounts[pointer.usage] = remaining
                }
                emitKeyboardStateIfChanged()
            }

            is ActivePointer.MouseButton -> {
                val remaining = (mouseButtonRefCounts[pointer.buttonBit] ?: 0) - 1
                if (remaining <= 0) {
                    mouseButtonRefCounts.remove(pointer.buttonBit)
                } else {
                    mouseButtonRefCounts[pointer.buttonBit] = remaining
                }
                emitMouseButtonsIfChanged()
            }

            is ActivePointer.Touchpad -> {
                // Nothing extra to release; stopping pointer tracking ends movement.
            }

            ActivePointer.ServiceKey -> {
                serviceTouchController.onPointerUp(pointerId)
            }
        }
    }

    private fun emitKeyboardStateIfChanged() {
        var modMask = 0
        for (bit in modifierRefCounts.keys) {
            modMask = modMask or bit
        }
        val usages = usageRefCounts.keys.take(HidKeyTable.MAX_6KRO_KEYS)
        if (modMask != lastModifierMask || usages != lastPressedUsages) {
            lastModifierMask = modMask
            lastPressedUsages = usages
            listener.onHidKeyboardStateChanged(modMask, usages)
        }
    }

    private fun emitMouseButtonsIfChanged() {
        var buttonsMask = 0
        for (bit in mouseButtonRefCounts.keys) {
            buttonsMask = buttonsMask or bit
        }
        if (buttonsMask != lastMouseButtonsMask) {
            lastMouseButtonsMask = buttonsMask
            listener.onMouseButtonsChanged(buttonsMask)
        }
    }

    private fun emitSplitMouseMove(totalDx: Int, totalDy: Int) {
        var remX = totalDx
        var remY = totalDy
        while (remX != 0 || remY != 0) {
            val stepX = remX.coerceIn(-127, 127)
            val stepY = remY.coerceIn(-127, 127)
            listener.onMouseMove(stepX, stepY)
            remX -= stepX
            remY -= stepY
        }
        if (abs(totalDx) == 0 && abs(totalDy) == 0) return
    }
}
