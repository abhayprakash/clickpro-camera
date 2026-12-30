package com.daylight.colorengine

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min

/**
 * Lightweight, deterministic row-stripe multi-core executor for full-resolution image passes.
 *
 * Uses a bounded pool of daemon threads (`min(8, cores)`) and falls back to inline single-threaded
 * execution for small images (`< 160k` pixels) so unit tests & 160px proxies incur zero dispatch
 * overhead while 8–13.5 MP phone photos scale linearly across all CPU cores with zero shared writes.
 */
internal object ParallelRows {

    private const val MIN_PARALLEL_PIXELS: Int = 160_000

    private val workerCount: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)

    private val threadId = AtomicInteger(1)

    private val executor by lazy {
        Executors.newFixedThreadPool(workerCount) { runnable ->
            Thread(runnable, "clickpro-engine-${threadId.getAndIncrement()}").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY
            }
        }
    }

    /**
     * Executes [block] across disjoint row ranges `[startY, endY)` covering `0 until height`.
     * Propagates any worker exception/error deterministically to the caller thread.
     */
    inline fun forRowStripes(
        width: Int,
        height: Int,
        crossinline block: (workerIndex: Int, startY: Int, endY: Int) -> Unit,
    ) {
        if (height <= 0 || width <= 0) return
        val totalPixels = width.toLong() * height.toLong()
        if (workerCount <= 1 || totalPixels < MIN_PARALLEL_PIXELS || height < workerCount * 4) {
            block(0, 0, height)
            return
        }

        val stripes = min(workerCount, height)
        val latch = CountDownLatch(stripes)
        val failure = AtomicReference<Throwable?>(null)
        val rowsPerStripe = (height + stripes - 1) / stripes

        // Run stripe 0 on the calling thread while workers 1..stripes-1 execute concurrently!
        for (s in 1 until stripes) {
            val y0 = s * rowsPerStripe
            val y1 = min(height, y0 + rowsPerStripe)
            if (y0 >= y1) {
                latch.countDown()
                continue
            }
            val workerIdx = s
            executor.execute {
                try {
                    if (failure.get() == null) {
                        block(workerIdx, y0, y1)
                    }
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                } finally {
                    latch.countDown()
                }
            }
        }

        try {
            val y1 = min(height, rowsPerStripe)
            if (y1 > 0) {
                block(0, 0, y1)
            }
        } catch (t: Throwable) {
            failure.compareAndSet(null, t)
        } finally {
            latch.countDown()
        }

        try {
            latch.await()
        } catch (ie: InterruptedException) {
            Thread.currentThread().interrupt()
            throw ie
        }

        failure.get()?.let { throw it }
    }
}
