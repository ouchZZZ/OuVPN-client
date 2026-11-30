package com.example.myvpn

import org.junit.Assert.assertEquals
import org.junit.Test

class RoutePauseTest {
    @Test fun unsuccessfulScanReattachesTheSameTransport() {
        val route = Any()
        val attached = mutableListOf<Any?>()
        val guard = RoutePause({ route }, { attached.add(it) })
        guard.run { pause -> pause(); pause() }
        assertEquals(listOf(null, route), attached)
    }

    @Test fun exceptionalScanAlsoReattachesTheOriginalTransport() {
        val route = Any()
        val attached = mutableListOf<Any?>()
        assertEquals("test failed", runCatching {
            RoutePause({ route }, { attached.add(it) }).run<Unit> { pause -> pause(); error("test failed") }
        }.exceptionOrNull()?.message)
        assertEquals(listOf(null, route), attached)
    }

    @Test fun interruptedScanReattachesTheOriginalTransport() {
        val route = Any()
        val attached = mutableListOf<Any?>()
        try {
            RoutePause({ route }, { attached.add(it) }).run { pause ->
                pause()
                Thread.currentThread().interrupt()
            }
        } finally { Thread.interrupted() }
        assertEquals(listOf(null, route), attached)
    }

    @Test fun scanDoesNotReattachWhenServiceIsStopping() {
        val route = Any()
        val attached = mutableListOf<Any?>()
        var stopping = false
        RoutePause({ route }, { attached.add(it) }, canResume = { !stopping }).run { pause -> pause(); stopping = true }
        assertEquals(listOf<Any?>(null), attached)
    }

    @Test fun successfulSwitchNeverReattachesOldTransport() {
        var route = Any()
        val attached = mutableListOf<Any?>()
        RoutePause({ route }, { attached.add(it) }).run { pause -> pause(); route = Any() }
        assertEquals(listOf<Any?>(null), attached)
    }
}
