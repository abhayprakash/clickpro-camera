package com.daylight.camera

import com.daylight.camera.capture.CaptureQueue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CaptureQueueTest {

    @Test
    fun `rapid shutter taps enqueue without blocking and process in fifo order`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val processed = mutableListOf<Int>()
        val gate = CompletableDeferred<Unit>()

        val queue = CaptureQueue<Int>(
            scope = backgroundScope,
            workerDispatcher = dispatcher,
            maxQueued = 4,
            processor = { id ->
                if (id == 1) gate.await()
                processed += id
            },
        )

        assertTrue(queue.enqueue(1))
        assertTrue(queue.enqueue(2))
        assertTrue(queue.enqueue(3))
        assertEquals(3, queue.pendingCount.value)

        // Start worker; item 1 suspends at gate while items 2 & 3 stay queued safely.
        runCurrent()
        assertTrue(processed.isEmpty())

        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf(1, 2, 3), processed)
        assertEquals(0, queue.pendingCount.value)
        queue.close()
    }

    @Test
    fun `queue survives processor failure and continues processing subsequent captures`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val processed = mutableListOf<String>()
        val errors = mutableListOf<Throwable>()

        val queue = CaptureQueue<String>(
            scope = backgroundScope,
            workerDispatcher = dispatcher,
            maxQueued = 4,
            processor = { id ->
                if (id == "bad") throw IllegalStateException("simulated I/O failure")
                processed += id
            },
            onFailure = { errors += it },
        )

        assertTrue(queue.enqueue("first"))
        assertTrue(queue.enqueue("bad"))
        assertTrue(queue.enqueue("third"))

        runCurrent()

        assertEquals(listOf("first", "third"), processed)
        assertEquals(1, errors.size)
        assertEquals(0, queue.pendingCount.value)
        queue.close()
    }

    @Test
    fun `bounded queue applies backpressure cleanly without throwing when full`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val blocker = CompletableDeferred<Unit>()

        val queue = CaptureQueue<Int>(
            scope = backgroundScope,
            workerDispatcher = dispatcher,
            maxQueued = 2,
            processor = { blocker.await() },
        )

        assertTrue(queue.enqueue(1))
        assertTrue(queue.enqueue(2))
        assertFalse(queue.enqueue(3))
        assertEquals(2, queue.pendingCount.value)

        blocker.complete(Unit)
        runCurrent()
        assertEquals(0, queue.pendingCount.value)
        queue.close()
    }
}
