/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 3.4.8: thumbnails past the black opening, large thumbnails with a quality badge. */
class VaultViewTest {
    @Test
    fun theThumbnailIsTheFrameAtSixtySecondsOrTheStart() {
        // Owner's rule (3.5.3): 60 s in; a video of a minute or less, its start.
        assertEquals(listOf(60_000L, 0L), VaultImporter.thumbnailTimesMs(10 * 60_000L))
        assertEquals(listOf(60_000L, 0L), VaultImporter.thumbnailTimesMs(60_001L))
        assertEquals(listOf(0L), VaultImporter.thumbnailTimesMs(60_000L))
        assertEquals(listOf(0L), VaultImporter.thumbnailTimesMs(45_000L))
        assertEquals(listOf(0L), VaultImporter.thumbnailTimesMs(8_000L))
        // Unknown length: 60 s in, the start if the video is shorter.
        assertEquals(listOf(60_000L, 0L), VaultImporter.thumbnailTimesMs(0L))
    }

    @Test
    fun theThumbnailRuleIsKeptInTheMeta() {
        val meta = VaultMeta(name = "a.mp4", thumbRule = VaultImporter.THUMB_RULE)
        assertEquals(VaultImporter.THUMB_RULE, VaultMeta.parse(meta.toJson()).thumbRule)
        // Videos imported before 3.5.3 have no rule: their thumbnail is taken again.
        assertEquals(0, VaultMeta.parse("""{"name":"old.mp4"}""").thumbRule)
    }

    @Test
    fun thumbnailsAreSharpSixteenByNineCuts() {
        // Rule 3 (3.5.4): 960×540; older thumbnails (320 px, rule 2) are taken again.
        assertEquals(3, VaultImporter.THUMB_RULE)
        assertEquals(960, VaultImporter.THUMB_WIDTH)
        assertEquals(540, VaultImporter.THUMB_HEIGHT)
        // A Short (1080×1920) decodes at 960 wide, so its 16:9 middle is still 960×540.
        assertEquals(960 to 1707, VaultImporter.decodeSizeFor(1080, 1920))
        // 4K landscape decodes at 540 high (not 33 MB), 1080p at 960×540; small ones whole.
        assertEquals(960 to 540, VaultImporter.decodeSizeFor(3840, 2160))
        assertEquals(960 to 540, VaultImporter.decodeSizeFor(1920, 1080))
        assertNull(VaultImporter.decodeSizeFor(720, 1280))
        assertNull(VaultImporter.decodeSizeFor(0, 0))
        // The cut is the middle, 16:9, of any frame.
        assertEquals(listOf(0, 656, 1080, 607), VaultImporter.cut169(1080, 1920).toList())
        assertEquals(listOf(0, 0, 1920, 1080), VaultImporter.cut169(1920, 1080).toList())
        assertEquals(listOf(400, 0, 1440, 810), VaultImporter.cut169(2240, 810).toList())
        assertEquals(listOf(0, 437, 720, 405), VaultImporter.cut169(720, 1280).toList())
    }

    @Test
    fun thumbnailsAreDecodedForTheCellNotBigger() {
        // A 960 px thumbnail is never decoded smaller than its cell: whole in a large cell or a
        // 540 px grid cell, halved for a 96 dp list row at 3× (288 px).
        assertEquals(1, VaultConfig.thumbSampleSize(960, 1080))
        assertEquals(1, VaultConfig.thumbSampleSize(960, 540))
        assertEquals(2, VaultConfig.thumbSampleSize(960, 288))
        assertEquals(4, VaultConfig.thumbSampleSize(960, 200))
        assertEquals(1, VaultConfig.thumbSampleSize(960, 0))
    }

    @Test
    fun theQualityBadgeComesFromTheShortSide() {
        assertEquals("4K", VaultConfig.qualityLabel(3840, 2160))
        assertEquals("4K", VaultConfig.qualityLabel(2160, 3840))
        assertEquals("8K", VaultConfig.qualityLabel(7680, 4320))
        assertEquals("2K", VaultConfig.qualityLabel(2560, 1440))
        assertEquals("FHD", VaultConfig.qualityLabel(1920, 1080))
        assertEquals("HD", VaultConfig.qualityLabel(1280, 720))
        assertEquals("SD", VaultConfig.qualityLabel(854, 480))
        assertNull(VaultConfig.qualityLabel(0, 0))
    }

    @Test
    fun theViewButtonCyclesListThumbnailsLarge() {
        assertEquals(VaultConfig.VIEW_GRID, VaultConfig.nextViewMode(VaultConfig.VIEW_LIST))
        assertEquals(VaultConfig.VIEW_LARGE, VaultConfig.nextViewMode(VaultConfig.VIEW_GRID))
        assertEquals(VaultConfig.VIEW_LIST, VaultConfig.nextViewMode(VaultConfig.VIEW_LARGE))
    }

    @Test
    fun theThumbnailCacheIsAShareOfTheHeap() {
        val mb = 1024L * 1024
        // About a sixth of the heap (15-20 %).
        val normal = VaultConfig.thumbCacheBytes(512 * mb, ultraRam = false).toLong()
        assertTrue(normal in (512 * mb * 15 / 100)..(512 * mb * 20 / 100))
        // Ultra RAM: much smaller, never past 8 MB.
        assertEquals(8 * mb, VaultConfig.thumbCacheBytes(512 * mb, ultraRam = true).toLong())
        assertTrue(VaultConfig.thumbCacheBytes(128 * mb, ultraRam = true) < VaultConfig.thumbCacheBytes(128 * mb, ultraRam = false))
        // A tiny heap still keeps a screenful.
        assertEquals(4 * mb, VaultConfig.thumbCacheBytes(16 * mb, ultraRam = true).toLong())
    }
}
