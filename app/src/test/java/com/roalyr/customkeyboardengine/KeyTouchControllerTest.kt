package com.roalyr.customkeyboardengine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.PriorityQueue

private class FakeTouchScheduler(startTimeMs: Long = 0L) : TouchScheduler {
    private class ScheduledTask(val atMillis: Long, val seq: Long, val runnable: Runnable) :
        Comparable<ScheduledTask> {
        override fun compareTo(other: ScheduledTask): Int {
            val timeCmp = atMillis.compareTo(other.atMillis)
            return if (timeCmp != 0) timeCmp else seq.compareTo(other.seq)
        }
    }

    var currentTimeMs: Long = startTimeMs
        private set

    private var seqCounter = 0L
    private val queue = PriorityQueue<ScheduledTask>()
    private val active = mutableSetOf<Runnable>()

    override fun nowUptimeMillis(): Long = currentTimeMs

    override fun postAtUptime(runnable: Runnable, uptimeMillis: Long) {
        active.add(runnable)
        queue.add(ScheduledTask(uptimeMillis, seqCounter++, runnable))
    }

    override fun removeCallbacks(runnable: Runnable) {
        active.remove(runnable)
        queue.removeAll { it.runnable === runnable }
    }

    val pendingTaskCount: Int
        get() = queue.size

    fun advanceTo(targetTimeMs: Long) {
        while (true) {
            val next = queue.peek() ?: break
            if (next.atMillis > targetTimeMs) break
            queue.poll()
            if (active.remove(next.runnable)) {
                currentTimeMs = next.atMillis
                next.runnable.run()
            }
        }
        currentTimeMs = maxOf(currentTimeMs, targetTimeMs)
    }
}

class KeyTouchControllerTest {

    @Test
    fun repeatableKey_firesImmediatelyOnDown_andDoesNotDoubleFireOnQuickUp() {
        val scheduler = FakeTouchScheduler(startTimeMs = 1000L)
        val events = mutableListOf<Pair<Long, String>>()
        val controller = KeyTouchController(scheduler, { _, label ->
            events.add(scheduler.currentTimeMs to (label?.toString() ?: ""))
        })

        val upArrow = Key(keyCode = 19, label = "UP", isRepeatable = true)
        controller.onPointerDown(pointerId = 0, key = upArrow, pointerDownUptimeMillis = 1000L)

        assertEquals(listOf(1000L to "UP"), events)

        scheduler.advanceTo(1120L)
        controller.onPointerUp(pointerId = 0)

        assertEquals(listOf(1000L to "UP"), events)
        assertEquals(0, scheduler.pendingTaskCount)
        assertEquals(0, controller.activePointerCount)
    }

    @Test
    fun repeatableKey_repeatsAtExactCadenceAfterStartDelay() {
        val scheduler = FakeTouchScheduler(startTimeMs = 0L)
        val timestamps = mutableListOf<Long>()
        val controller = KeyTouchController(scheduler, { _, _ ->
            timestamps.add(scheduler.currentTimeMs)
        })

        val backspace = Key(keyCode = 67, label = "BS", isRepeatable = true)
        controller.onPointerDown(pointerId = 0, key = backspace, pointerDownUptimeMillis = 0L)

        scheduler.advanceTo(350L)
        assertEquals(listOf(0L, 250L, 300L, 350L), timestamps)

        scheduler.advanceTo(360L)
        controller.onPointerUp(pointerId = 0)
        scheduler.advanceTo(1000L)

        assertEquals(listOf(0L, 250L, 300L, 350L), timestamps)
        assertEquals(0, scheduler.pendingTaskCount)
    }

    @Test
    fun arrowKeyEdgeLagCompensation_firstRepeatAlignedToDownTime() {
        val schedulerA = FakeTouchScheduler(startTimeMs = 1005L)
        val eventsA = mutableListOf<Long>()
        val controllerA = KeyTouchController(schedulerA, { _, _ -> eventsA.add(schedulerA.currentTimeMs) })

        val schedulerB = FakeTouchScheduler(startTimeMs = 1130L)
        val eventsB = mutableListOf<Long>()
        val controllerB = KeyTouchController(schedulerB, { _, _ -> eventsB.add(schedulerB.currentTimeMs) })

        val keyUp = Key(keyCode = 19, label = "UP", isRepeatable = true)
        val keyRight = Key(keyCode = 22, label = "RIGHT", isRepeatable = true)

        // Both touched at downTime=1000ms, delivered with different OS gesture-zone lag.
        controllerA.onPointerDown(0, keyUp, pointerDownUptimeMillis = 1000L)
        controllerB.onPointerDown(0, keyRight, pointerDownUptimeMillis = 1000L)

        schedulerA.advanceTo(1300L)
        schedulerB.advanceTo(1300L)

        assertEquals(listOf(1005L, 1250L, 1300L), eventsA)
        assertEquals(listOf(1130L, 1250L, 1300L), eventsB)
    }

    @Test
    fun wasdMultiTouch_releaseFirstKey_doesNotStickOrCancelSecondKey() {
        val scheduler = FakeTouchScheduler(startTimeMs = 0L)
        val events = mutableListOf<String>()
        val controller = KeyTouchController(scheduler, { _, label ->
            events.add("${label}@${scheduler.currentTimeMs}")
        })

        val keyW = Key(keyCode = 51, label = "w", isRepeatable = true)
        val keyD = Key(keyCode = 32, label = "d", isRepeatable = true)

        controller.onPointerDown(pointerId = 0, key = keyW, pointerDownUptimeMillis = 0L)
        scheduler.advanceTo(100L)
        controller.onPointerDown(pointerId = 1, key = keyD, pointerDownUptimeMillis = 100L)

        // Release W before either repeats.
        scheduler.advanceTo(150L)
        controller.onPointerUp(pointerId = 0)

        // Advance past D's repeat window; W must NOT fire again, D MUST repeat.
        scheduler.advanceTo(400L)
        assertFalse(events.any { it.startsWith("w@") && it != "w@0" })
        assertTrue(events.contains("d@350"))
        assertTrue(events.contains("d@400"))

        controller.onPointerUp(pointerId = 1)
        scheduler.advanceTo(1000L)
        assertEquals(0, scheduler.pendingTaskCount)
        assertEquals(0, controller.activePointerCount)
    }

    @Test
    fun wasdMultiTouch_reverseReleaseOrder_keepsFirstKeyRepeatingUntilReleased() {
        val scheduler = FakeTouchScheduler(startTimeMs = 0L)
        val events = mutableListOf<String>()
        val controller = KeyTouchController(scheduler, { _, label ->
            events.add("${label}@${scheduler.currentTimeMs}")
        })

        val keyW = Key(keyCode = 51, label = "w", isRepeatable = true)
        val keyD = Key(keyCode = 32, label = "d", isRepeatable = true)

        controller.onPointerDown(pointerId = 0, key = keyW, pointerDownUptimeMillis = 0L)
        scheduler.advanceTo(50L)
        controller.onPointerDown(pointerId = 1, key = keyD, pointerDownUptimeMillis = 50L)

        // Release D first.
        scheduler.advanceTo(100L)
        controller.onPointerUp(pointerId = 1)

        // Advance; W must keep repeating, D must stop.
        scheduler.advanceTo(350L)
        assertFalse(events.any { it.startsWith("d@") && it != "d@50" })
        assertTrue(events.contains("w@250"))
        assertTrue(events.contains("w@300"))
        assertTrue(events.contains("w@350"))

        controller.onPointerUp(pointerId = 0)
        scheduler.advanceTo(1000L)
        assertEquals(0, scheduler.pendingTaskCount)
        assertEquals(0, controller.activePointerCount)
    }

    @Test
    fun cancelAll_clearsAllActivePointersAndRepeats() {
        val scheduler = FakeTouchScheduler(startTimeMs = 0L)
        val events = mutableListOf<String>()
        val controller = KeyTouchController(scheduler, { _, label ->
            events.add("${label}@${scheduler.currentTimeMs}")
        })

        controller.onPointerDown(0, Key(label = "w", isRepeatable = true), 0L)
        controller.onPointerDown(1, Key(label = "a", isRepeatable = true), 0L)
        controller.onPointerDown(2, Key(label = " ", isRepeatable = true), 0L)

        assertEquals(3, controller.activePointerCount)
        assertEquals(3, scheduler.pendingTaskCount)

        controller.cancelAll()
        scheduler.advanceTo(1000L)

        assertEquals(0, controller.activePointerCount)
        assertEquals(0, scheduler.pendingTaskCount)
        assertEquals(3, events.size)
    }

    @Test
    fun duplicatePointerDown_cancelsPreviousRunnableBeforeReplacing() {
        val scheduler = FakeTouchScheduler(startTimeMs = 0L)
        val events = mutableListOf<String>()
        val controller = KeyTouchController(scheduler, { _, label ->
            events.add("${label}@${scheduler.currentTimeMs}")
        })

        controller.onPointerDown(0, Key(label = "w", isRepeatable = true), 0L)
        scheduler.advanceTo(50L)
        // Missing UP for pointer 0, then new DOWN on pointer 0 with key S.
        controller.onPointerDown(0, Key(label = "s", isRepeatable = true), 50L)

        scheduler.advanceTo(350L)
        assertFalse(events.any { it.startsWith("w@") && it != "w@0" })
        assertTrue(events.contains("s@300"))
        assertTrue(events.contains("s@350"))

        controller.onPointerUp(0)
        assertEquals(0, scheduler.pendingTaskCount)
    }

    @Test
    fun longPressDefined_overridesIsRepeatable_forLabelAndKeyCode() {
        val variants = listOf(
            Key(label = "1", labelLongPress = "!", isRepeatable = true),
            Key(label = "shf", keyCode = 59, keyCodeLongPress = 115, isRepeatable = true),
            Key(label = "en", keyCode = -21, keyCodeLongPress = -1, isRepeatable = true)
        )

        variants.forEach { key ->
            val scheduler = FakeTouchScheduler(startTimeMs = 0L)
            val events = mutableListOf<Pair<Int?, String?>>()
            val controller = KeyTouchController(scheduler, { code, label ->
                events.add(code to label?.toString())
            })

            // Down must NOT fire immediately or repeat.
            controller.onPointerDown(0, key, 0L)
            assertTrue("Expected no immediate trigger for $key", events.isEmpty())

            // Short tap fires primary action once.
            scheduler.advanceTo(100L)
            controller.onPointerUp(0)
            assertEquals(listOf(key.keyCode to key.label), events)

            // Long press fires long-press action once and does NOT repeat.
            events.clear()
            controller.onPointerDown(0, key, 200L)
            scheduler.advanceTo(600L)
            assertEquals(listOf(key.keyCodeLongPress to key.labelLongPress), events)

            // Releasing after long press must NOT fire primary action.
            controller.onPointerUp(0)
            assertEquals(listOf(key.keyCodeLongPress to key.labelLongPress), events)
            assertEquals(0, scheduler.pendingTaskCount)
        }
    }

    @Test
    fun fastTwoThumbRollover_letterThenSpace_preservesPressOrder() {
        val scheduler = FakeTouchScheduler(startTimeMs = 0L)
        val emitted = mutableListOf<String>()
        val controller = KeyTouchController(scheduler, { _, label ->
            emitted.add(label?.toString() ?: "")
        })

        val keyE = Key(label = "e", isRepeatable = false)
        val keySpace = Key(keyCode = 62, label = " ", isRepeatable = true)

        controller.onPointerDown(pointerId = 0, key = keyE, pointerDownUptimeMillis = 0L)
        scheduler.advanceTo(20L)
        controller.onPointerDown(pointerId = 1, key = keySpace, pointerDownUptimeMillis = 20L)
        scheduler.advanceTo(35L)
        controller.onPointerUp(pointerId = 0)
        scheduler.advanceTo(60L)
        controller.onPointerUp(pointerId = 1)

        assertEquals(listOf("e", " "), emitted)
        assertEquals(0, scheduler.pendingTaskCount)
        assertEquals(0, controller.activePointerCount)
    }

    @Test
    fun fastTwoThumbRollover_longPressKeyThenSpace_flushesFirstKeyInOrder() {
        val scheduler = FakeTouchScheduler(startTimeMs = 0L)
        val emitted = mutableListOf<String>()
        val controller = KeyTouchController(scheduler, { _, label ->
            emitted.add(label?.toString() ?: "")
        })

        val keyComma = Key(label = ",", labelLongPress = "<", isRepeatable = false)
        val keySpace = Key(keyCode = 62, label = " ", isRepeatable = true)

        controller.onPointerDown(pointerId = 0, key = keyComma, pointerDownUptimeMillis = 0L)
        scheduler.advanceTo(25L)
        controller.onPointerDown(pointerId = 1, key = keySpace, pointerDownUptimeMillis = 25L)
        scheduler.advanceTo(40L)
        controller.onPointerUp(pointerId = 0)
        scheduler.advanceTo(60L)
        controller.onPointerUp(pointerId = 1)

        // Advance well past long-press timeout to verify `<` timer was cancelled.
        scheduler.advanceTo(500L)
        assertEquals(listOf(",", " "), emitted)
        assertEquals(0, scheduler.pendingTaskCount)
        assertEquals(0, controller.activePointerCount)
    }

    @Test
    fun nonRepeatableKeyWithoutLongPress_firesOnceOnDown_notTwiceOnUp() {
        val scheduler = FakeTouchScheduler(startTimeMs = 0L)
        val events = mutableListOf<Pair<Long, String>>()
        val controller = KeyTouchController(scheduler, { _, label ->
            events.add(scheduler.currentTimeMs to (label?.toString() ?: ""))
        })

        val keyA = Key(label = "a", isRepeatable = false)
        controller.onPointerDown(pointerId = 0, key = keyA, pointerDownUptimeMillis = 0L)
        assertEquals(listOf(0L to "a"), events)

        scheduler.advanceTo(80L)
        controller.onPointerUp(pointerId = 0)
        assertEquals(listOf(0L to "a"), events)
        assertEquals(0, scheduler.pendingTaskCount)
    }
}
