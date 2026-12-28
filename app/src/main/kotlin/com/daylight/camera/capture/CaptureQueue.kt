package com.daylight.camera.capture

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Non-blocking bounded coroutine capture queue.
 * Shutter taps enqueue work immediately without blocking the UI thread, while
 * heavy color processing runs sequentially on [workerDispatcher] to prevent OOM.
 */
class CaptureQueue<T>(
    private val scope: CoroutineScope,
    private val workerDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val maxQueued: Int = 4,
    private val processor: suspend (T) -> Unit,
    private val onFailure: (Throwable) -> Unit = {},
) {
    private val channel = Channel<T>(capacity = maxQueued)
    private val pendingCounter = AtomicInteger(0)
    private val _pendingCount = MutableStateFlow(0)
    val pendingCount: StateFlow<Int> = _pendingCount.asStateFlow()

    private val workerJob: Job = scope.launch(workerDispatcher) {
        for (item in channel) {
            try {
                processor(item)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (t: Throwable) {
                onFailure(t)
            } finally {
                _pendingCount.value = pendingCounter.decrementAndGet().coerceAtLeast(0)
            }
        }
    }

    internal val isWorkerActive: Boolean
        get() = workerJob.isActive

    /**
     * Attempts to enqueue [item] without blocking.
     * Returns `true` if accepted, `false` if the bounded queue is full.
     */
    fun enqueue(item: T): Boolean {
        val accepted = channel.trySend(item).isSuccess
        if (accepted) {
            _pendingCount.value = pendingCounter.incrementAndGet()
        }
        return accepted
    }

    fun close() {
        channel.close()
        workerJob.cancel()
    }
}
