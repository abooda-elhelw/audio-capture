package com.abooda.audiocapture

import java.util.concurrent.CopyOnWriteArrayList

/** Shared live state between the capture service, the overlay and the UI. */
object Level {
    const val BARS = 16

    @Volatile var running = false
    @Volatile var paused = false
    @Volatile var elapsedMs = 0L
    @Volatile var level = 0f

    val history = FloatArray(BARS)
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun push(value: Float) {
        synchronized(history) {
            for (i in 0 until BARS - 1) history[i] = history[i + 1]
            history[BARS - 1] = value.coerceIn(0f, 1f)
        }
    }

    fun snapshot(): FloatArray = synchronized(history) { history.copyOf() }

    fun reset() {
        synchronized(history) { for (i in 0 until BARS) history[i] = 0f }
        elapsedMs = 0L
        level = 0f
    }

    fun addListener(l: () -> Unit) { listeners.addIfAbsent(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    fun notifyChanged() { for (l in listeners) runCatching { l() } }
}
