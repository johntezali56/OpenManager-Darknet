/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The folder's videos in the player: order, Next/Previous at the ends and Shuffle (a770, a858). */
class VideoPlaylistTest {

    private val videos = listOf("a.mp4", "b.mkv", "c.webm", "d.mp4")

    @Test
    fun keepsTheListOrderAndStartsAtTheTappedVideo() {
        val list = VideoPlaylist(videos, 2)
        assertEquals(videos, list.items)
        assertEquals(2, list.currentIndex)
        assertEquals("c.webm", list.current)
        assertEquals("d.mp4", list.next())
        assertEquals("c.webm", list.previous())
        assertEquals("b.mkv", list.previous())
    }

    @Test
    fun nextAndPreviousWrapAround() {
        val list = VideoPlaylist(videos, 3)
        assertFalse(list.hasNext)
        assertEquals("a.mp4", list.next())
        assertFalse(list.hasPrevious)
        assertEquals("d.mp4", list.previous())
        assertEquals(3, list.currentIndex)
    }

    @Test
    fun withoutWrapTheEndsStay() {
        // The end of the last video does not start the first one again.
        val last = VideoPlaylist(videos, 3)
        assertNull(last.next(wrap = false))
        assertEquals(3, last.currentIndex)
        val first = VideoPlaylist(videos, 0)
        assertNull(first.previous(wrap = false))
        assertEquals(0, first.currentIndex)
        assertTrue(first.hasNext)
        assertEquals("b.mkv", first.next(wrap = false))
    }

    @Test
    fun startIndexOutOfBoundsIsClamped() {
        assertEquals(3, VideoPlaylist(videos, 99).currentIndex)
        assertEquals(0, VideoPlaylist(videos, -5).currentIndex)
    }

    @Test
    fun singleVideoAndEmptyListHaveNoNeighbours() {
        val one = VideoPlaylist(listOf("only.mp4"), 0)
        assertNull(one.next())
        assertNull(one.previous())
        assertEquals("only.mp4", one.current)
        val none = VideoPlaylist(emptyList<String>(), 0)
        assertNull(none.current)
        assertEquals(-1, none.currentIndex)
        assertNull(none.next())
        none.setShuffled(true)
        assertNull(none.current)
    }

    @Test
    fun shuffleKeepsTheCurrentVideoAndPlaysEachOnce() {
        val many = (1..30).map { "v$it.mp4" }
        val list = VideoPlaylist(many, 7, Random(42))
        list.setShuffled(true)
        assertTrue(list.isShuffled)
        assertEquals("v8.mp4", list.current)
        val played = mutableListOf(list.current!!)
        repeat(many.size - 1) { played += list.next()!! }
        // Every video exactly once, starting with the one playing.
        assertEquals(many.toSet(), played.toSet())
        assertEquals(many.size, played.size)
        assertTrue("not shuffled: $played", played != many.drop(7) + many.take(7))
        // Then it wraps around the same order.
        assertFalse(list.hasNext)
        assertEquals("v8.mp4", list.next())
        assertEquals(played.last(), list.previous())
    }

    @Test
    fun shuffleOffReturnsToTheListOrderFromTheCurrentVideo() {
        val list = VideoPlaylist(videos, 0, Random(7))
        list.setShuffled(true)
        val now = list.next()!!
        list.setShuffled(false)
        assertFalse(list.isShuffled)
        assertEquals(now, list.current)
        assertEquals(videos.indexOf(now), list.currentIndex)
        val expectedNext = videos[(videos.indexOf(now) + 1) % videos.size]
        assertEquals(expectedNext, list.next())
    }

    @Test
    fun selectJumpsWithinTheOrder() {
        val list = VideoPlaylist(videos, 0)
        assertEquals("c.webm", list.select(2))
        assertEquals("d.mp4", list.next())
        assertNull(list.select(10))
        assertEquals(3, list.currentIndex)
    }

    @Test
    fun removingTheCurrentGoesToTheNextOrThePreviousAfterTheLast() {
        val list = VideoPlaylist(listOf("a", "b", "c"), 1)
        assertEquals("c", list.removeCurrent())
        assertEquals(listOf("a", "c"), list.items)
        assertEquals(1, list.currentIndex)
        // The last one: back to the one before.
        assertEquals("a", list.removeCurrent())
        assertEquals(0, list.currentIndex)
        assertNull(list.next())
        // The only one: nothing left.
        assertNull(list.removeCurrent())
        assertEquals(0, list.size)
        assertEquals(-1, list.currentIndex)
        assertNull(list.removeCurrent())
    }

    @Test
    fun removingWhileShuffledKeepsTheRestOfTheOrder() {
        val all = (0 until 8).map { "v$it" }
        val order = VideoPlaylist(all, 3, Random(7)).run {
            setShuffled(true)
            listOf(current!!) + (1 until size).map { next()!! }
        }
        val list = VideoPlaylist(all, 3, Random(7)).apply { setShuffled(true) }
        assertEquals(order[1], list.next())
        assertEquals(order[2], list.removeCurrent())
        assertEquals(order.drop(3), generateSequence { list.next(wrap = false) }.toList())
        assertEquals(all - order[1], list.items)
        // Shuffle off afterwards: the list's order, on the same video.
        val now = list.current
        list.setShuffled(false)
        assertEquals(now, list.current)
    }

    @Test
    fun naturalOrderSortsNumbersByValue() {
        val names = listOf("Episode 10.mp4", "episode 2.mp4", "Episode 1.mp4", "clip.mp4", "Episode 02b.mp4")
        assertEquals(
            listOf("clip.mp4", "Episode 1.mp4", "episode 2.mp4", "Episode 02b.mp4", "Episode 10.mp4"),
            names.sortedWith(VideoPlaylist.NATURAL_ORDER)
        )
        assertTrue(VideoPlaylist.naturalCompare("a2", "a10") < 0)
        assertTrue(VideoPlaylist.naturalCompare("A", "a") != 0)
        assertEquals(0, VideoPlaylist.naturalCompare("same.mp4", "same.mp4"))
    }

    @Test
    fun windowKeepsTheIntentSmallAroundTheCurrentVideo() {
        val many = (0 until 2500).map { "v$it" }
        val (window, index) = VideoPlaylist.window(many, "v2000", 1000)
        assertEquals(1000, window.size)
        assertEquals("v2000", window[index])
        // Near the end: the last 1000.
        val (tail, tailIndex) = VideoPlaylist.window(many, "v2499", 1000)
        assertEquals("v1500", tail.first())
        assertEquals("v2499", tail[tailIndex])
        // Small lists whole; an unknown video alone.
        assertEquals(videos to 1, VideoPlaylist.window(videos, "b.mkv", 1000))
        assertEquals(listOf("x.mp4") to 0, VideoPlaylist.window(videos, "x.mp4", 1000))
    }
}
