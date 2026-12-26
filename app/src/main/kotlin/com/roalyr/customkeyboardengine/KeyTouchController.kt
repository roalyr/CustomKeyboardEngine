package com.roalyr.customkeyboardengine

/**
 * Abstracts monotonic uptime scheduling so [KeyTouchController] can be tested deterministically on the JVM.
 */
internal interface TouchScheduler {
    fun nowUptimeMillis(): Long
    fun postAtUptime(runnable: Runnable, uptimeMillis: Long)
    fun removeCallbacks(runnable: Runnable)
}

/**
 * Manages per-pointer touch state for key presses, long-press timers, and repeatable keys.
 *
 * Guarantees:
 * - Each active pointer owns independent repeat / long-press runnables so multi-touch chords
 *   (e.g., WASD) never orphan or cross-cancel another pointer's repeat loop.
 * - Any key defining a long-press action is treated as non-repeatable.
 * - Effectively repeatable keys and non-long-press keys fire immediately on pointer down so fast
 *   two-thumb rollover (e.g., letter + Space) always commits in strict press order.
 * - Any pending key with a long-press action is flushed before a subsequent pointer down fires,
 *   preserving press order when rolling from punctuation/Shift onto Space or a letter.
 */
internal class KeyTouchController(
    private val scheduler: TouchScheduler,
    private val onKeyAction: (code: Int?, label: CharSequence?) -> Unit,
    private val longPressTimeoutMs: Long = Constants.LONGPRESS_TIMEOUT_MS,
    private val repeatStartDelayMs: Long = Constants.REPEAT_START_DELAY_MS,
    private val repeatIntervalMs: Long = Constants.REPEAT_INTERVAL_MS
) {
    private class PointerState(
        val pointerId: Int,
        val key: Key,
        var triggeredOnDown: Boolean = false,
        var isLongPressHandled: Boolean = false,
        var repeatRunnable: Runnable? = null,
        var longPressRunnable: Runnable? = null
    )

    private val activePointers = mutableMapOf<Int, PointerState>()

    internal val activePointerCount: Int
        get() = activePointers.size

    fun onPointerDown(pointerId: Int, key: Key?, pointerDownUptimeMillis: Long) {
        cancelPointer(pointerId)
        if (key == null) return

        // Flush any earlier pending long-press key so rollover preserves strict press order
        // (e.g., rolling from `,` / `.` / `shf` onto Space or a letter before releasing).
        val pendingStates = activePointers.values.toList()
        for (existing in pendingStates) {
            if (!existing.triggeredOnDown && !existing.isLongPressHandled) {
                clearRunnables(existing)
                existing.triggeredOnDown = true
                onKeyAction(existing.key.keyCode, existing.key.label)
            }
        }

        val state = PointerState(pointerId, key)
        activePointers[pointerId] = state

        if (key.isEffectivelyRepeatable) {
            state.triggeredOnDown = true
            onKeyAction(key.keyCode, key.label)
            if (activePointers[pointerId] !== state) return

            val now = scheduler.nowUptimeMillis()
            var nextTick = maxOf(now + repeatIntervalMs, pointerDownUptimeMillis + repeatStartDelayMs)

            val repeatRunnable = object : Runnable {
                override fun run() {
                    if (activePointers[pointerId] !== state) return
                    onKeyAction(key.keyCode, key.label)
                    if (activePointers[pointerId] !== state) return
                    nextTick = maxOf(scheduler.nowUptimeMillis() + 1L, nextTick + repeatIntervalMs)
                    scheduler.postAtUptime(this, nextTick)
                }
            }
            state.repeatRunnable = repeatRunnable
            scheduler.postAtUptime(repeatRunnable, nextTick)
        } else if (!key.hasLongPress) {
            state.triggeredOnDown = true
            onKeyAction(key.keyCode, key.label)
        } else {
            val targetTime = maxOf(scheduler.nowUptimeMillis(), pointerDownUptimeMillis + longPressTimeoutMs)
            val longPressRunnable = object : Runnable {
                override fun run() {
                    if (activePointers[pointerId] !== state || state.isLongPressHandled) return
                    state.isLongPressHandled = true
                    onKeyAction(key.keyCodeLongPress, key.labelLongPress)
                }
            }
            state.longPressRunnable = longPressRunnable
            scheduler.postAtUptime(longPressRunnable, targetTime)
        }
    }

    fun onPointerUp(pointerId: Int) {
        val state = activePointers.remove(pointerId) ?: return
        clearRunnables(state)

        if (!state.isLongPressHandled && !state.triggeredOnDown) {
            onKeyAction(state.key.keyCode, state.key.label)
        }
    }

    fun cancelAll() {
        val states = activePointers.values.toList()
        activePointers.clear()
        states.forEach { clearRunnables(it) }
    }

    private fun cancelPointer(pointerId: Int) {
        val state = activePointers.remove(pointerId) ?: return
        clearRunnables(state)
    }

    private fun clearRunnables(state: PointerState) {
        state.repeatRunnable?.let { scheduler.removeCallbacks(it) }
        state.repeatRunnable = null
        state.longPressRunnable?.let { scheduler.removeCallbacks(it) }
        state.longPressRunnable = null
    }
}
