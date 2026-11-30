package com.example.myvpn

/** Temporarily silence packets to avoid concurrent WireGuard sessions using the same key. */
internal class RoutePause<T : Any>(
    private val current: () -> T?,
    private val attach: (T?) -> Unit,
    private val canResume: () -> Boolean = { true },
) {
    fun <R> run(action: (() -> Unit) -> R): R {
        val original = current()
        var paused = false
        try {
            return action {
                if (!paused && original != null) {
                    attach(null)
                    paused = true
                }
            }
        } finally {
            if (paused && current() === original && canResume()) attach(original)
        }
    }
}
