/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.video

import kotlin.random.Random

/**
 * The videos of the folder the player was opened from, in the list's order, with Next/Previous
 * and Shuffle (a770, a858). Pure: the player keeps one and asks it what to play.
 *
 * Next and Previous wrap around (the buttons); playback ending only goes on while there is a next
 * one ([hasNext]). Shuffle plays every video once in a random order starting from the current one,
 * then wraps around that same order.
 */
class VideoPlaylist<T>(
    items: List<T>,
    startIndex: Int,
    private val random: Random = Random.Default
) {
    var items: List<T> = items.toList()
        private set

    /** The play order: indexes of [items]; [position] points into it. */
    private var order = IntArray(this.items.size) { it }
    private var position = startIndex.coerceIn(0, (this.items.size - 1).coerceAtLeast(0))

    var isShuffled = false
        private set

    val size: Int
        get() = items.size

    val currentIndex: Int
        get() = if (items.isEmpty()) -1 else order[position]

    val current: T?
        get() = items.getOrNull(currentIndex)

    /** There is a video after the current one without wrapping around. */
    val hasNext: Boolean
        get() = position < order.size - 1

    val hasPrevious: Boolean
        get() = position > 0

    /** Moves to the next video; at the end wraps to the first one, or stays and returns null. */
    fun next(wrap: Boolean = true): T? {
        if (items.size < 2) return null
        position = when {
            hasNext -> position + 1
            wrap -> 0
            else -> return null
        }
        return current
    }

    /** Moves to the previous video; at the start wraps to the last one, or stays and returns null. */
    fun previous(wrap: Boolean = true): T? {
        if (items.size < 2) return null
        position = when {
            hasPrevious -> position - 1
            wrap -> order.size - 1
            else -> return null
        }
        return current
    }

    /** Plays [index] of [items] next (a tap on it); the order is kept. */
    fun select(index: Int): T? {
        if (index !in items.indices) return null
        position = order.indexOf(index)
        return current
    }

    /**
     * Drops the current video (deleted) and moves to the one after it in the play order, or to the
     * one before when it was the last; null when none is left.
     */
    fun removeCurrent(): T? {
        val removed = currentIndex
        if (removed < 0) return null
        items = items.filterIndexed { index, _ -> index != removed }
        order = order.filter { it != removed }.map { if (it > removed) it - 1 else it }.toIntArray()
        position = position.coerceAtMost((order.size - 1).coerceAtLeast(0))
        return current
    }

    /** Turns Shuffle on (a new random order from the current video) or off (the list's order). */
    fun setShuffled(shuffled: Boolean) {
        if (items.isEmpty()) return
        val now = currentIndex
        isShuffled = shuffled
        if (shuffled) {
            val rest = items.indices.filter { it != now }.shuffled(random)
            order = (listOf(now) + rest).toIntArray()
            position = 0
        } else {
            order = IntArray(items.size) { it }
            position = now
        }
    }

    companion object {
        /**
         * File names compared as people read them: case-insensitive, and digit runs by value, so
         * "Episode 2" comes before "Episode 10" (the folder scan when no list order was given).
         */
        val NATURAL_ORDER: Comparator<String> = Comparator { a, b -> naturalCompare(a, b) }

        fun naturalCompare(a: String, b: String): Int {
            var i = 0
            var j = 0
            while (i < a.length && j < b.length) {
                val ca = a[i]
                val cb = b[j]
                if (ca.isDigit() && cb.isDigit()) {
                    val si = i
                    val sj = j
                    while (i < a.length && a[i].isDigit()) i++
                    while (j < b.length && b[j].isDigit()) j++
                    val na = a.substring(si, i).trimStart('0')
                    val nb = b.substring(sj, j).trimStart('0')
                    if (na.length != nb.length) return na.length - nb.length
                    val c = na.compareTo(nb)
                    if (c != 0) return c
                } else {
                    val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                    if (c != 0) return c
                    i++
                    j++
                }
            }
            val rest = (a.length - i) - (b.length - j)
            return if (rest != 0) rest else a.compareTo(b)
        }

        /**
         * At most [max] of [items] around [current] (so the intent stays small), and where
         * [current] is in them; [current] alone when it is not in [items].
         */
        fun <T> window(items: List<T>, current: T, max: Int): Pair<List<T>, Int> {
            val index = items.indexOf(current)
            if (index < 0) return listOf(current) to 0
            if (items.size <= max) return items to index
            val start = (index - max / 2).coerceIn(0, items.size - max)
            return items.subList(start, start + max) to index - start
        }
    }
}
