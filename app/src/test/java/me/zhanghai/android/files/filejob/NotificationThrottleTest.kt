/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filejob

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationThrottleTest {
    @Test
    fun aHugeFolderPostsByTimeAndNotByFileCount() {
        val throttle = NotificationThrottle()
        val start = 1_000_000L
        // 200,000 files scanned in two seconds: one post per 100 files would be 2,000.
        val posts = (0 until 200_000).count { throttle.shouldPost(start + it / 100) }
        assertEquals(4, posts)
    }

    @Test
    fun theFirstPostIsImmediate() {
        val throttle = NotificationThrottle()
        assertTrue(throttle.shouldPost(1_000_000L))
        assertFalse(throttle.shouldPost(1_000_500L))
        assertTrue(throttle.shouldPost(1_000_501L))
    }
}
