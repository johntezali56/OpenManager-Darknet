/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.vault

/**
 * LIFO thumbnail request queue with in-flight deduplication so newly scrolled-into-view vault
 * items are decoded immediately instead of waiting behind scrolled-past rows.
 */
class VaultThumbScheduler<T> {

    data class Request<T>(
        val key: String,
        val payload: T,
        val generation: Int
    )

    private val lock = Any()
    private val pending = ArrayDeque<Request<T>>()
    private val pendingByKey = HashMap<String, Request<T>>()
    private val inFlight = HashSet<String>()

    /**
     * Queues or promotes [request] to the top of the LIFO stack.
     * Returns `true` when this key was newly added to the queue and a worker task should poll it.
     */
    fun enqueue(request: Request<T>): Boolean {
        synchronized(lock) {
            if (request.key in inFlight) {
                return false
            }
            val existing = pendingByKey.put(request.key, request)
            if (existing != null) {
                pending.remove(existing)
                pending.addLast(request)
                return false
            }
            pending.addLast(request)
            return true
        }
    }

    /** Pops the most recently requested item and marks it in-flight. */
    fun pollNext(): Request<T>? {
        synchronized(lock) {
            val next = pending.removeLastOrNull() ?: return null
            pendingByKey.remove(next.key)
            inFlight.add(next.key)
            return next
        }
    }

    /** Cancels a queued (not yet started) request so recycled rows do not hold stale work. */
    fun cancelPending(key: String): Boolean {
        synchronized(lock) {
            val removed = pendingByKey.remove(key) ?: return false
            pending.remove(removed)
            return true
        }
    }

    /** Marks an in-flight decode complete, allowing future re-requests on eviction. */
    fun complete(key: String) {
        synchronized(lock) {
            inFlight.remove(key)
        }
    }

    fun clear() {
        synchronized(lock) {
            pending.clear()
            pendingByKey.clear()
            inFlight.clear()
        }
    }

    fun isActive(key: String): Boolean =
        synchronized(lock) { key in inFlight || key in pendingByKey }
}
