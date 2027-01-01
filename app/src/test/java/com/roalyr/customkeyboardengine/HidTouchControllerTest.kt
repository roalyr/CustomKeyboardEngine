package com.roalyr.customkeyboardengine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.PriorityQueue

private class HidFakeScheduler(startTimeMs: Long = 0L) : TouchScheduler {
    private class Task(val atMs: Long, val seq: Long, val runnable: Runnable) : Comparable<Task> {
        override fun compareTo(other: Task): Int {
            val cmp = atMs.compareTo(other.atMs)
            return if (cmp != 0) cmp else seq.compareTo(other.seq)
        }
    }

    var nowMs: Long = startTimeMs
    private var seq = 0L
    private val queue = PriorityQueue<Task>()
    private val active = mutableSetOf<Runnable>()

    override fun nowUptimeMillis(): Long = nowMs

    override fun postAtUptime(runnable: Runnable, uptimeMillis: Long) {
        active.add(runnable)
        queue.add(Task(uptimeMillis, seq++, runnable))
    }

    override fun removeCallbacks(runnable: Runnable) {
        active.remove(runnable)
        queue.removeAll { it.runnable === runnable }
    }

    fun advanceTo(targetMs: Long) {
        while (true) {
            val next = queue.peek() ?: break
            if (next.atMs > targetMs) break
            queue.poll()
            if (active.remove(next.runnable)) {
                nowMs = next.atMs
                next.runnable.run()
            }
        }
        nowMs = maxOf(nowMs, targetMs)
    }
}

private class RecordingHidListener : HidTouchListener {
    val keyboardReports = mutableListOf<Pair<Int, List<Int>>>()
    val mouseButtonReports = mutableListOf<Int>()
    val mouseMoves = mutableListOf<Pair<Int, Int>>()
    val serviceActions = mutableListOf<Pair<Int?, String?>>()

    override fun onHidKeyboardStateChanged(modifierMask: Int, pressedUsages: List<Int>) {
        keyboardReports.add(modifierMask to pressedUsages)
    }

    override fun onMouseButtonsChanged(buttonsMask: Int) {
        mouseButtonReports.add(buttonsMask)
    }

    override fun onMouseMove(dx: Int, dy: Int) {
        mouseMoves.add(dx to dy)
    }

    override fun onHidServiceAction(code: Int?, label: CharSequence?) {
        serviceActions.add(code to label?.toString())
    }
}

class HidTouchControllerTest {

    @Test
    fun hardwareChording_supportsModifierPlus6Kro_andRefCountsDuplicateFingers() {
        val scheduler = HidFakeScheduler()
        val listener = RecordingHidListener()
        val controller = HidTouchController(scheduler, listener)

        val lCtrl = Key(keyCodeHID = 0xE0)
        val keyA = Key(keyCodeHID = 0x04)

        controller.onPointerDown(0, lCtrl, 0f, 0f, 0L)
        controller.onPointerDown(1, keyA, 10f, 0f, 10L)
        // Second finger also holds A.
        controller.onPointerDown(2, keyA, 12f, 0f, 20L)

        // Releasing first A finger keeps A pressed.
        controller.onPointerUp(1)
        assertEquals(HidKeyTable.MOD_LEFT_CTRL to listOf(0x04), listener.keyboardReports.last())

        // Releasing second A finger releases A, Ctrl stays held.
        controller.onPointerUp(2)
        assertEquals(HidKeyTable.MOD_LEFT_CTRL to emptyList<Int>(), listener.keyboardReports.last())

        // Releasing Ctrl clears report.
        controller.onPointerUp(0)
        assertEquals(0 to emptyList<Int>(), listener.keyboardReports.last())

        // Verify 6KRO cap when 7 distinct non-modifier keys are held.
        listener.keyboardReports.clear()
        for (i in 0 until 7) {
            controller.onPointerDown(i, Key(keyCodeHID = 0x04 + i), 0f, 0f, i.toLong())
        }
        assertEquals(6, listener.keyboardReports.last().second.size)
        controller.cancelAll()
        assertEquals(0 to emptyList<Int>(), listener.keyboardReports.last())
    }

    @Test
    fun mouseButtons_holdAndReleaseIndependently() {
        val listener = RecordingHidListener()
        val controller = HidTouchController(HidFakeScheduler(), listener)

        val lmb = Key(keyCodeHID = Constants.KEYCODE_HID_MOUSE_LMB)
        val rmb = Key(keyCodeHID = Constants.KEYCODE_HID_MOUSE_RMB)
        val mmb = Key(keyCodeHID = Constants.KEYCODE_HID_MOUSE_MMB)

        controller.onPointerDown(0, lmb, 0f, 0f, 0L)
        controller.onPointerDown(1, rmb, 0f, 0f, 0L)
        controller.onPointerDown(2, mmb, 0f, 0f, 0L)

        assertEquals(
            listOf(
                HidKeyTable.MOUSE_BUTTON_LEFT,
                HidKeyTable.MOUSE_BUTTON_LEFT or HidKeyTable.MOUSE_BUTTON_RIGHT,
                HidKeyTable.MOUSE_BUTTON_LEFT or HidKeyTable.MOUSE_BUTTON_RIGHT or HidKeyTable.MOUSE_BUTTON_MIDDLE
            ),
            listener.mouseButtonReports
        )

        controller.onPointerUp(1)
        assertEquals(
            HidKeyTable.MOUSE_BUTTON_LEFT or HidKeyTable.MOUSE_BUTTON_MIDDLE,
            listener.mouseButtonReports.last()
        )
        controller.cancelAll()
        assertEquals(0, listener.mouseButtonReports.last())
    }

    @Test
    fun touchpad_tracksBeyondBounds_preservesSubPixels_andSplitsLargeDeltas() {
        val listener = RecordingHidListener()
        val controller = HidTouchController(HidFakeScheduler(), listener, sensitivityProvider = { 1.5f })

        val pad = Key(keyCodeHID = Constants.KEYCODE_HID_TOUCHPAD, x = 0f, y = 0f, keyWidth = 50f, keyHeight = 50f)
        controller.onPointerDown(0, pad, viewX = 10f, viewY = 10f, pointerDownUptimeMillis = 0L)

        // Sub-pixel accumulation with .toInt(): 0.5 * 1.5 = 0.75 (0 emitted, 0.75 kept), then +0.5 * 1.5 = 1.5 (1 emitted, 0.50 kept).
        controller.onPointerMove(0, viewX = 10.5f, viewY = 10f)
        assertTrue(listener.mouseMoves.isEmpty())
        controller.onPointerMove(0, viewX = 11.0f, viewY = 10f)
        assertEquals(listOf(1 to 0), listener.mouseMoves)

        // Move far outside button/view bounds: 200px * 1.5 + 0.50 = 300.5 -> 300 (split into 127, 127, 46).
        listener.mouseMoves.clear()
        controller.onPointerMove(0, viewX = 211.0f, viewY = -90.0f)
        val totalDx = listener.mouseMoves.sumOf { it.first }
        val totalDy = listener.mouseMoves.sumOf { it.second }
        assertEquals(300, totalDx)
        assertEquals(-150, totalDy)
        assertTrue(listener.mouseMoves.all { it.first in -127..127 && it.second in -127..127 })

        // Stops once released.
        listener.mouseMoves.clear()
        controller.onPointerUp(0)
        controller.onPointerMove(0, viewX = 500f, viewY = 500f)
        assertTrue(listener.mouseMoves.isEmpty())
    }

    @Test
    fun imeKeycodes_areFilteredOut_andHidServiceKeysSupportRepeatAndLongPress() {
        val scheduler = HidFakeScheduler()
        val listener = RecordingHidListener()
        val controller = HidTouchController(scheduler, listener)

        // IME-only keys must be ignored.
        controller.onPointerDown(0, Key(keyCode = -21, label = "en"), 0f, 0f, 0L)
        controller.onPointerDown(1, Key(keyCode = 66, label = "Ent"), 0f, 0f, 0L)
        controller.onPointerUp(0)
        controller.onPointerUp(1)
        assertTrue(listener.keyboardReports.isEmpty())
        assertTrue(listener.serviceActions.isEmpty())

        // Repeatable HID service key works as expected.
        val widen = Key(keyCodeHID = Constants.KEYCODE_HID_WIDEN_MOUSE_PANEL, isRepeatable = true)
        controller.onPointerDown(0, widen, 0f, 0f, 0L)
        scheduler.advanceTo(300L)
        controller.onPointerUp(0)
        assertTrue(listener.serviceActions.count { it.first == Constants.KEYCODE_HID_WIDEN_MOUSE_PANEL } >= 2)

        // Long-press HID service key works with KEYCODE_HID_IGNORE primary.
        listener.serviceActions.clear()
        val clear = Key(
            keyCodeHID = Constants.KEYCODE_HID_IGNORE,
            keyCodeLongPress = Constants.KEYCODE_HID_CLIPBOARD_ERASE,
            label = "clear",
            labelLongPress = "hold"
        )
        controller.onPointerDown(0, clear, 0f, 0f, 400L)
        scheduler.advanceTo(800L)
        controller.onPointerUp(0)
        assertEquals(
            listOf(Constants.KEYCODE_HID_CLIPBOARD_ERASE to "hold"),
            listener.serviceActions
        )
    }

    @Test
    fun stateAggregator_mergesIndependentViewPointerIds() {
        val kbReports = mutableListOf<Pair<Int, List<Int>>>()
        val btnReports = mutableListOf<Int>()
        val aggregator = HidStateAggregator(
            onKeyboardReport = { m, u -> kbReports.add(m to u) },
            onMouseButtonsReport = { b -> btnReports.add(b) },
            onMouseMoveReport = { _, _ -> },
            onServiceAction = { _, _ -> }
        )

        val scheduler = HidFakeScheduler()
        val kbController = HidTouchController(scheduler, aggregator.createListener("keyboard"))
        val mouseController = HidTouchController(scheduler, aggregator.createListener("mouse"))

        // Both views use pointerId = 0 simultaneously.
        kbController.onPointerDown(0, Key(keyCodeHID = 0xE0), 0f, 0f, 0L) // LCtrl
        mouseController.onPointerDown(0, Key(keyCodeHID = Constants.KEYCODE_HID_MOUSE_LMB), 0f, 0f, 0L)

        assertEquals(HidKeyTable.MOD_LEFT_CTRL to emptyList<Int>(), kbReports.last())
        assertEquals(HidKeyTable.MOUSE_BUTTON_LEFT, btnReports.last())

        mouseController.onPointerUp(0)
        assertEquals(HidKeyTable.MOD_LEFT_CTRL to emptyList<Int>(), kbReports.last())
        assertEquals(0, btnReports.last())

        aggregator.clearAll()
        assertEquals(0 to emptyList<Int>(), kbReports.last())
    }

    @Test
    fun touchpad_tapEmitsLmbClick_andDragDoesNotClick() {
        val scheduler = HidFakeScheduler(startTimeMs = 100L)
        val listener = RecordingHidListener()
        val controller = HidTouchController(
            scheduler = scheduler,
            listener = listener,
            sensitivityProvider = { 1.5f },
            tapToClickProvider = { true },
            tapTimeoutMs = 200L,
            tapSlopPx = 14f,
            tapClickDurationMs = 25L
        )
        val pad = Key(keyCodeHID = Constants.KEYCODE_HID_TOUCHPAD)

        // Quick tap within slop -> LMB down then LMB up after 25ms.
        controller.onPointerDown(0, pad, viewX = 20f, viewY = 20f, pointerDownUptimeMillis = 100L)
        scheduler.advanceTo(180L)
        controller.onPointerMove(0, viewX = 23f, viewY = 22f)
        controller.onPointerUp(0)
        assertEquals(listOf(HidKeyTable.MOUSE_BUTTON_LEFT), listener.mouseButtonReports)

        scheduler.advanceTo(210L)
        assertEquals(listOf(HidKeyTable.MOUSE_BUTTON_LEFT, 0), listener.mouseButtonReports)

        // Drag beyond slop well after double-tap window -> NO LMB click emitted.
        scheduler.advanceTo(600L)
        listener.mouseButtonReports.clear()
        controller.onPointerDown(0, pad, viewX = 20f, viewY = 20f, pointerDownUptimeMillis = 600L)
        scheduler.advanceTo(650L)
        controller.onPointerMove(0, viewX = 50f, viewY = 20f)
        controller.onPointerUp(0)
        scheduler.advanceTo(750L)
        assertTrue(listener.mouseButtonReports.isEmpty())
    }

    @Test
    fun touchpad_tapAndDrag_holdsLmbWhileDraggingAndReleasesOnUp() {
        val scheduler = HidFakeScheduler(startTimeMs = 100L)
        val listener = RecordingHidListener()
        val controller = HidTouchController(
            scheduler = scheduler,
            listener = listener,
            sensitivityProvider = { 1.0f },
            tapToClickProvider = { true },
            tapTimeoutMs = 200L,
            tapSlopPx = 14f,
            tapClickDurationMs = 25L,
            doubleTapWindowMs = 300L
        )
        val pad = Key(keyCodeHID = Constants.KEYCODE_HID_TOUCHPAD)

        // Tap #1 (down at 100, up at 150)
        controller.onPointerDown(0, pad, viewX = 10f, viewY = 10f, pointerDownUptimeMillis = 100L)
        scheduler.advanceTo(150L)
        controller.onPointerUp(0)
        assertEquals(listOf(HidKeyTable.MOUSE_BUTTON_LEFT), listener.mouseButtonReports)

        // Second touch down at 260ms (within 300ms window; tap #1 already released at 175ms) -> holds LMB while dragging.
        // First large move (10 -> 20) re-anchors hardware deadzone jump; second move (20 -> 70, 15 -> 35) streams (50, 20).
        scheduler.advanceTo(260L)
        listener.mouseButtonReports.clear()
        listener.mouseMoves.clear()
        controller.onPointerDown(0, pad, viewX = 10f, viewY = 10f, pointerDownUptimeMillis = 260L)
        scheduler.advanceTo(500L)
        controller.onPointerMove(0, viewX = 20f, viewY = 15f)
        assertTrue(listener.mouseMoves.isEmpty())
        controller.onPointerMove(0, viewX = 70f, viewY = 35f)
        assertEquals(listOf(50 to 20), listener.mouseMoves)
        assertEquals(listOf(HidKeyTable.MOUSE_BUTTON_LEFT), listener.mouseButtonReports)

        // Release finger -> LMB released
        controller.onPointerUp(0)
        assertEquals(listOf(HidKeyTable.MOUSE_BUTTON_LEFT, 0), listener.mouseButtonReports)
    }

    @Test
    fun touchpad_firstMoveReAnchor_suppressesInitialFirmwareJump_andConservesSubsequentMoves() {
        val listener = RecordingHidListener()
        val controller = HidTouchController(HidFakeScheduler(), listener, sensitivityProvider = { 1.0f })
        val pad = Key(keyCodeHID = Constants.KEYCODE_HID_TOUCHPAD)

        controller.onPointerDown(0, pad, viewX = 100f, viewY = 100f, pointerDownUptimeMillis = 0L)
        // Simulate hardware touch-IC dumping a 12px accumulated deadzone jump on very first ACTION_MOVE:
        controller.onPointerMove(0, viewX = 112f, viewY = 108f)
        assertTrue(listener.mouseMoves.isEmpty())

        // Subsequent fine 1px and sub-pixel moves stream smoothly from the new anchor (112, 108):
        controller.onPointerMove(0, viewX = 113f, viewY = 108f)
        assertEquals(listOf(1 to 0), listener.mouseMoves)

        listener.mouseMoves.clear()
        var x = 113.0f
        repeat(100) {
            x += 0.37f
            controller.onPointerMove(0, viewX = x, viewY = 108f)
        }
        assertEquals(36, listener.mouseMoves.sumOf { it.first })
    }

    @Test
    fun touchpad_ignoresStraySecondFingerWhilePrimaryFingerTracks() {
        val scheduler = HidFakeScheduler(startTimeMs = 0L)
        val listener = RecordingHidListener()
        val controller = HidTouchController(
            scheduler = scheduler,
            listener = listener,
            sensitivityProvider = { 1.0f },
            tapToClickProvider = { true }
        )
        val pad = Key(keyCodeHID = Constants.KEYCODE_HID_TOUCHPAD)

        controller.onPointerDown(0, pad, viewX = 50f, viewY = 50f, pointerDownUptimeMillis = 0L)
        controller.onPointerMove(0, viewX = 60f, viewY = 50f) // Re-anchors initial 10px jump
        controller.onPointerMove(0, viewX = 90f, viewY = 50f) // Smoothly moves 30px

        // Stray second finger touches and quickly lifts on touchpad -> must NOT move cursor or click LMB.
        scheduler.advanceTo(40L)
        controller.onPointerDown(1, pad, viewX = 10f, viewY = 10f, pointerDownUptimeMillis = 40L)
        controller.onPointerMove(1, viewX = 12f, viewY = 11f)
        scheduler.advanceTo(80L)
        controller.onPointerUp(1)
        scheduler.advanceTo(150L)

        assertEquals(listOf(30 to 0), listener.mouseMoves)
        assertTrue(listener.mouseButtonReports.isEmpty())
    }

    @Test
    fun mouseMoveCoalescer_coalescesHighRateDeltas_splitsOverflow_andPreservesCongestedSteps() {
        val coalescer = HidMouseMoveCoalescer()
        coalescer.accumulate(90, -40)
        coalescer.accumulate(90, -40)
        coalescer.accumulate(20, 10) // Total pending: (200, -70)

        val step1 = coalescer.pollNextStep()
        assertEquals(127 to -70, step1)
        assertTrue(coalescer.hasPending())

        // Simulate temporary L2CAP congestion on step2 -> requeueFront preserves exact remaining delta.
        val step2 = coalescer.pollNextStep()
        assertEquals(73 to 0, step2)
        coalescer.requeueFront(step2!!.first, step2.second)
        assertTrue(coalescer.hasPending())

        val retried = coalescer.pollNextStep()
        assertEquals(73 to 0, retried)
        assertEquals(null, coalescer.pollNextStep())
    }
}
