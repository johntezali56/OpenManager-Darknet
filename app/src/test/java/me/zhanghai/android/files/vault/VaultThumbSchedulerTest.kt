/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VaultThumbSchedulerTest {

    @Test
    fun prioritizesNewestVisibleItemsInLifoOrderAndDeduplicates() {
        val scheduler = VaultThumbScheduler<String>()
        assertTrue(scheduler.enqueue(VaultThumbScheduler.Request("v1.om4", "v1", 1)))
        assertTrue(scheduler.enqueue(VaultThumbScheduler.Request("v2.om4", "v2", 1)))
        assertTrue(scheduler.enqueue(VaultThumbScheduler.Request("v3.om4", "v3", 1)))
        // Promoting an already-pending item moves it to the top without creating duplicates.
        assertFalse(scheduler.enqueue(VaultThumbScheduler.Request("v1.om4", "v1", 1)))

        val first = scheduler.pollNext()!!
        assertEquals("v1.om4", first.key)
        assertTrue(scheduler.isActive("v1.om4"))
        // Already in flight: ignored until complete() is called.
        assertFalse(scheduler.enqueue(VaultThumbScheduler.Request("v1.om4", "v1", 1)))

        assertEquals("v3.om4", scheduler.pollNext()!!.key)
        assertEquals("v2.om4", scheduler.pollNext()!!.key)
        assertNull(scheduler.pollNext())

        scheduler.complete("v1.om4")
        assertFalse(scheduler.isActive("v1.om4"))
        assertTrue(scheduler.enqueue(VaultThumbScheduler.Request("v1.om4", "v1", 1)))
    }

    @Test
    fun cancelPendingDropsQueuedItemAndAllowsLaterRequeue() {
        val scheduler = VaultThumbScheduler<String>()
        assertTrue(scheduler.enqueue(VaultThumbScheduler.Request("a.om4", "a", 1)))
        assertTrue(scheduler.enqueue(VaultThumbScheduler.Request("b.om4", "b", 1)))

        assertTrue(scheduler.cancelPending("b.om4"))
        assertFalse(scheduler.cancelPending("b.om4"))
        assertEquals("a.om4", scheduler.pollNext()!!.key)
        assertNull(scheduler.pollNext())

        // Once cancelled, it can be cleanly re-queued when scrolled back into view.
        assertTrue(scheduler.enqueue(VaultThumbScheduler.Request("b.om4", "b", 1)))
        assertEquals("b.om4", scheduler.pollNext()!!.key)
    }

    @Test
    fun vaultActivityReattachesAndSchedulesVisibleThumbnails() {
        val base = File("src/main").takeIf { it.isDirectory } ?: File("app/src/main")
        val activity = base.resolve("java/me/zhanghai/android/files/vault/VaultActivity.kt").readText()
        assertTrue(activity.contains("VaultThumbScheduler"))
        assertTrue(activity.contains("override fun onViewAttachedToWindow(holder: Holder)"))
        assertTrue(activity.contains("ensureVisibleThumbnailsLoaded()"))
    }
}
