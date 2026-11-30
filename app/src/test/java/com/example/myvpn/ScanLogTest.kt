package com.example.myvpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanLogTest {
    @Test fun exportContainsStagesAndMetricsButNotExceptionDetails() {
        val log = ScanLog(35, ScanLog.Kind.FULL_HOME)
        ScanLog.capture(log) {
            ScanLog.measure(ScanLog.Stage.NODE_SPEED, 3) {
                ScanLog.signal(ScanLog.Outcome.DEADLINE)
                NodeSpeed(12.5, null, 42)
            }
            runCatching {
                ScanLog.measure(ScanLog.Stage.WIREGUARD_SPEED, 3) {
                    throw IllegalStateException("vless://MY_PRIVATE_TOKEN@my.private.host")
                }
            }
        }
        val text = log.render()
        assertTrue(text.contains("NODE_SPEED node=3 DEADLINE"))
        assertTrue(text.contains("NODE_SPEED node=3 OK"))
        assertTrue(text.contains("down_mbps=12.50 ttfb_ms=42"))
        assertTrue(text.contains("WIREGUARD_SPEED node=3 ERROR"))
        assertFalse(text.contains("MY_PRIVATE_TOKEN"))
        assertFalse(text.contains("my.private.host"))
    }

    @Test fun oversizedExportRetainsLatestEventsAndReportsDroppedRows() {
        val log = ScanLog(34, ScanLog.Kind.AUTO_HOME, capacity = 2)
        ScanLog.capture(log) {
            for (node in 1..3) ScanLog.record(ScanLog.Stage.PING, node, ScanLog.Outcome.OK)
        }
        val text = log.render()
        assertTrue(text.contains("omitted=1"))
        assertFalse(text.contains("node=1"))
        assertEquals(2, text.lineSequence().count { it.contains("PING node=") })
    }
}
