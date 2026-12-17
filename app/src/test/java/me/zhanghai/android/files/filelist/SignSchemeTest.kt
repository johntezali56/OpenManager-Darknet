/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import me.zhanghai.android.files.filelist.ApkSignerHelper.SignScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Issue #11: the signing dialog showed "V1 + V2" while the recommended option already applied v3.
 * These assertions pin which schemes each option enables, so the labels and behaviour stay in step.
 */
class SignSchemeTest {

    @Test
    fun recommendedAppliesV1V2AndV3() {
        val s = SignScheme.V1_AND_V2
        assertTrue(s.v1)
        assertTrue(s.v2)
        assertTrue(s.v3)
    }

    @Test
    fun modernDropsLegacyV1() {
        val s = SignScheme.V2_AND_V3
        assertFalse(s.v1)
        assertTrue(s.v2)
        assertTrue(s.v3)
    }

    @Test
    fun v1OnlyIsJarOnly() {
        val s = SignScheme.V1_ONLY
        assertTrue(s.v1)
        assertFalse(s.v2)
        assertFalse(s.v3)
    }

    @Test
    fun v2OnlyIsSchemeV2Only() {
        val s = SignScheme.V2_ONLY
        assertFalse(s.v1)
        assertTrue(s.v2)
        assertFalse(s.v3)
    }

    @Test
    fun everySchemeHasALabel() {
        for (s in SignScheme.entries) {
            assertEquals("labelRes must be set", true, s.labelRes != 0)
        }
    }
}
