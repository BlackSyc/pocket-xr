package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Test

/** Fork: a quick turn of the head and back turns the window carousel ([HeadFlick]). */
class HeadFlickTest {
    /** Feeds yaw samples every [stepMs] from [path] (yaw at time t ms); returns the flicks seen, with their times. */
    private fun run(f: HeadFlick, endMs: Long, stepMs: Long = 11L, path: (Long) -> Float): List<Pair<Long, Int>> {
        val out = mutableListOf<Pair<Long, Int>>()
        var t = 0L
        while (t <= endMs) {
            val r = f.feed(1000L + t, path(t))
            if (r != 0) out += t to r
            t += stepMs
        }
        return out
    }

    /** Out to [deg] over [outMs] and back over [backMs], starting at 200 ms. */
    private fun flick(deg: Float, outMs: Long, backMs: Long): (Long) -> Float = { t ->
        val s = t - 200L
        when {
            s < 0L -> 0f
            s < outMs -> deg * s / outMs
            s < outMs + backMs -> deg * (1f - (s - outMs).toFloat() / backMs)
            else -> 0f
        }
    }

    @Test
    fun `a quick turn right and back is one flick right`() {
        val seen = run(HeadFlick(), 1500L, path = flick(20f, 100L, 150L))
        assertEquals(listOf(1), seen.map { it.second })
    }

    @Test
    fun `a quick turn left and back is one flick left`() {
        val seen = run(HeadFlick(), 1500L, path = flick(-18f, 90L, 120L))
        assertEquals(listOf(-1), seen.map { it.second })
    }

    @Test
    fun `it counts while the head comes back, not after`() {
        val seen = run(HeadFlick(), 1500L, path = flick(20f, 100L, 200L))
        val t = seen.single().first
        assertEquals(true, t in 300L..420L)
    }

    @Test
    fun `looking round at an ordinary speed is not a flick`() {
        // 40 degrees over a second and back.
        assertEquals(emptyList<Pair<Long, Int>>(), run(HeadFlick(), 3000L, path = flick(40f, 1000L, 1000L)))
    }

    @Test
    fun `a fast turn that stays there is not a flick`() {
        val seen = run(HeadFlick(), 2000L) { t -> if (t < 200L) 0f else (30f * (t - 200L) / 120f).coerceAtMost(30f) }
        assertEquals(emptyList<Pair<Long, Int>>(), seen)
    }

    @Test
    fun `a long fast turn to well beside is not a flick`() {
        assertEquals(emptyList<Pair<Long, Int>>(), run(HeadFlick(), 3000L, path = flick(90f, 400L, 900L)))
    }

    @Test
    fun `two flicks in a row are two flicks`() {
        val one = flick(20f, 100L, 150L)
        val seen = run(HeadFlick(), 2500L) { t -> if (t < 1000L) one(t) else one(t - 1000L) }
        assertEquals(listOf(1, 1), seen.map { it.second })
    }
}
