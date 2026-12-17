package com.music.myusiq.utils

/**
 * Maps the player's controller window to the full logical queue.
 *
 * This is pure Kotlin so a plain JVM test covers queues larger than 1000.
 */
object QueueWindow {
    const val MAX_SIZE = 1000

    data class Window<T>(val items: List<T>, val startIndex: Int, val currentIndex: Int)

    fun <T> around(list: List<T>, index: Int, maxSize: Int = MAX_SIZE): Window<T> {
        if (list.isEmpty()) return Window(emptyList(), 0, if (index < 0) index else 0)
        val safeMax = maxSize.coerceAtLeast(1)
        val safeIndex = index.coerceIn(0, list.lastIndex)
        if (list.size <= safeMax) return Window(list, 0, safeIndex)
        val half = safeMax / 2
        val start = (safeIndex - half).coerceIn(0, (list.size - safeMax).coerceAtLeast(0))
        val end = (start + safeMax).coerceAtMost(list.size)
        return Window(list.subList(start, end), start, safeIndex - start)
    }

    fun <T> windowStart(logical: List<T>, window: List<T>): Int? {
        if (window.isEmpty() || window.size > logical.size) return null
        for (start in 0..(logical.size - window.size)) {
            var same = true
            for (i in window.indices) {
                if (logical[start + i] != window[i]) {
                    same = false
                    break
                }
            }
            if (same) return start
        }
        return null
    }

    fun logicalIndex(windowStart: Int, controllerIndex: Int): Int =
        if (controllerIndex < 0) controllerIndex else windowStart + controllerIndex
}
