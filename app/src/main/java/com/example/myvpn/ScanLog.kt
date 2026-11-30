package com.example.myvpn

import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Export only fixed categories and numbers; never record exception messages or profile strings. */
internal class ScanLog(private val sdk: Int, private val kind: Kind, private val capacity: Int = 2000, private val versionCode: Int = 0) {
    enum class Kind { FULL_HOME, FULL_NODE, AUTO_HOME, AUTO_NODE }
    enum class Stage { OPERATION, PING, NODE_SPEED, WIREGUARD_SPEED, CACHED_NODE, CACHED_WIREGUARD, ROUTE }
    enum class Outcome { START, FINISHED, OK, UNAVAILABLE, DEADLINE, SLOT_BUSY, CLEANUP_PENDING, CLEANUP_RETRY, IO_ERROR, ERROR, INTERRUPTED, NO_ROUTE, KEPT_ROUTE, CANDIDATE, UPLOAD_START }

    private val started = System.nanoTime()
    private val rows = ArrayDeque<String>()
    private var omitted = 0
    private var stage = Stage.OPERATION
    private var node: Int? = null

    private fun add(stage: Stage, node: Int?, outcome: Outcome, elapsed: Long?, speed: NodeSpeed?, ping: Long?) {
        if (rows.size == capacity) { rows.removeFirst(); omitted++ }
        rows.addLast(buildString {
            append("+").append(msSince(started)).append("ms ").append(stage)
            node?.let { append(" node=").append(it) }
            append(' ').append(outcome)
            elapsed?.let { append(" elapsed_ms=").append(it) }
            ping?.let { append(" ping_ms=").append(it) }
            if (speed != null) {
                append(" down_mbps=").append(String.format(Locale.ROOT, "%.2f", speed.downloadMbps))
                append(" ttfb_ms=").append(speed.latencyMs)
                speed.uploadMbps?.let { append(" up_mbps=").append(String.format(Locale.ROOT, "%.2f", it)) }
            }
        })
    }

    fun render(): String = buildString {
        append("ouVPN test log v1 android_api=").append(sdk).append(" mode=").append(kind)
            .append(" app_version_code=").append(versionCode).append(" omitted=").append(omitted).append('\n')
        rows.forEach { append(it).append('\n') }
    }

    companion object {
        private val active = ThreadLocal<ScanLog>()
        private fun msSince(start: Long) = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)

        fun capture(log: ScanLog, run: () -> Unit) {
            val previous = active.get()
            active.set(log)
            try { run() } finally { if (previous == null) active.remove() else active.set(previous) }
        }

        fun record(stage: Stage, node: Int?, outcome: Outcome, ping: Long? = null) {
            active.get()?.add(stage, node, outcome, null, null, ping)
        }

        fun signal(outcome: Outcome) {
            val log = active.get() ?: return
            log.add(log.stage, log.node, outcome, null, null, null)
        }

        fun measure(stage: Stage, node: Int?, run: () -> NodeSpeed?): NodeSpeed? {
            val log = active.get() ?: return run()
            val oldStage = log.stage
            val oldNode = log.node
            log.stage = stage
            log.node = node
            val start = System.nanoTime()
            try {
                val speed = run()
                log.add(stage, node, if (speed == null) Outcome.UNAVAILABLE else Outcome.OK, msSince(start), speed, null)
                return speed
            } catch (e: Exception) {
                val outcome = when (e) {
                    is InterruptedException -> Outcome.INTERRUPTED
                    is IOException -> Outcome.IO_ERROR
                    else -> Outcome.ERROR
                }
                log.add(stage, node, outcome, msSince(start), null, null)
                throw e
            } finally {
                log.stage = oldStage
                log.node = oldNode
            }
        }
    }
}
