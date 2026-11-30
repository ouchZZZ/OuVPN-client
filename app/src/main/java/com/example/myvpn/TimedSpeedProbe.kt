package com.example.myvpn

import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Bound blocking HTTP I/O as one attempt, including creation of its dedicated proxy. */
internal class TimedSpeedProbe(budgetMs: Long, ping: Boolean = false) {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(budgetMs)
    private val pool = if (ping) pings else bandwidth
    private var resource: AutoCloseable? = null
    private var closed = false


    @Synchronized fun own(value: AutoCloseable) {
        check(resource == null)
        resource = value
        if (closed) {
            closeResource()
            throw InterruptedException()
        }
    }

    fun <T> run(onTimeout: () -> T?, work: () -> T?): T? {
        val remaining = deadline - System.nanoTime()
        if (remaining <= 0) {
            ScanLog.signal(ScanLog.Outcome.DEADLINE)
            return onTimeout()
        }
        if (!pool.slots.tryAcquire(remaining, TimeUnit.NANOSECONDS)) {
            ScanLog.signal(ScanLog.Outcome.SLOT_BUSY)
            return onTimeout()
        }
        if (System.nanoTime() >= deadline) {
            pool.slots.release()
            ScanLog.signal(ScanLog.Outcome.DEADLINE)
            return onTimeout()
        }
        val exited = CountDownLatch(1)
        val task = FutureTask<T?> {
            try { work() } finally { closeResource() }
        }
        pool.workers.execute {
            try { task.run() } finally {
                // A failed close does not prove the process is gone. Retain its handle and
                // retry on the same worker, without admitting a second probe in the meantime.
                retryCleanup()
                pool.slots.release()
                exited.countDown()
            }
        }
        return try {
            val result = task.get((deadline - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS)
            if (System.nanoTime() >= deadline) { ScanLog.signal(ScanLog.Outcome.DEADLINE); onTimeout() } else result
        } catch (_: TimeoutException) {
            ScanLog.signal(ScanLog.Outcome.DEADLINE)
            onTimeout()
        } catch (error: ExecutionException) {
            throw error.cause ?: error
        } finally {
            task.cancel(true)
            try { closeResource() } catch (_: Exception) {
                ScanLog.signal(ScanLog.Outcome.CLEANUP_RETRY)
            } finally {
                if (!exited.await(CLEANUP_GRACE_MS, TimeUnit.MILLISECONDS)) ScanLog.signal(ScanLog.Outcome.CLEANUP_PENDING)
            }
        }
    }

    @Synchronized private fun closeResource() {
        closed = true
        resource?.close()
        resource = null
    }

    private fun retryCleanup() {
        // Probe cancellation must not cancel reaping its child process.
        var interrupted = Thread.interrupted()
        try {
            while (true) {
                try {
                    closeResource()
                    return
                } catch (_: Exception) {
                    try { Thread.sleep(CLEANUP_RETRY_MS) }
                    catch (_: InterruptedException) { interrupted = true }
                }
            }
        } finally { if (interrupted) Thread.currentThread().interrupt() }
    }

    private class ProbePool(capacity: Int) {
        // At most capacity pending/running tasks, including cancelled work still unwinding.
        val slots = Semaphore(capacity)
        val workers = Executors.newFixedThreadPool(capacity) { job ->
            Thread(job, "ouvpn-speed-probe").apply { isDaemon = true }
        }
    }

    companion object {
        private const val CLEANUP_GRACE_MS = 500L
        private const val CLEANUP_RETRY_MS = 250L
        internal const val PARALLEL_PINGS = 5
        private val pings = ProbePool(PARALLEL_PINGS)
        private val bandwidth = ProbePool(1)
    }
}

internal class DownloadWindow(private val requestStart: Long, private val deadline: Long) {
    private var firstByte: Long? = null
    private var bytes = 0

    @Synchronized fun record(count: Int, now: Long) {
        if (count <= 0 || now >= deadline) return
        if (firstByte == null) firstByte = now
        bytes += count
    }

    @Synchronized fun sample(now: Long, complete: Boolean): NodeSpeed? {
        val first = firstByte ?: return null
        val elapsed = minOf(now, deadline) - first
        if (bytes < 16 * 1024 || (!complete && elapsed < TimeUnit.MILLISECONDS.toNanos(100))) return null
        val speed = bytes * 8000.0 / elapsed.coerceAtLeast(1_000_000)
        return NodeSpeed(speed, null, TimeUnit.NANOSECONDS.toMillis(first - requestStart))
    }
}
