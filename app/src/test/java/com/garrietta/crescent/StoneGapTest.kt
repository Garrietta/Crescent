package com.garrietta.crescent

import com.garrietta.crescent.keyboard.StoneGap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** The Pebble gap guard: rotated rounded caps keep >= 5dp edge to edge without moving. */
class StoneGapTest {

    private val gap = 5f

    /** One cap per cell, pulled in by [inset] (px, view frame, y down). */
    private fun cap(cx: Float, cy: Float, rotDeg: Float, w: Float, h: Float, inset: Float, r: Float = 15f) =
        StoneGap.Cap(cx, cy, rotDeg, w / 2 - inset, h / 2 - inset, r, 0.8f, (w / 2 - inset) * 0.7f, (h / 2 - inset) * 0.7f)

    /** A row of [n] cells of width [w] along an arc of radius [radius] whose centre is below the keys. */
    private fun arcRow(n: Int, w: Float, h: Float, radius: Float, inset: Float): List<StoneGap.Cap> {
        val step = w / radius
        return (0 until n).map { i ->
            val a = (i - (n - 1) / 2f) * step
            cap(radius * sin(a), 400f - radius * cos(a), Math.toDegrees(a.toDouble()).toFloat(), w, h, inset)
        }
    }

    @Test
    fun faceToFaceDistanceIsTheGapBetweenTheEdges() {
        val a = cap(0f, 0f, 0f, 60f, 44f, 2.5f)
        val b = cap(60f, 0f, 0f, 60f, 44f, 2.5f)
        assertEquals(5f, StoneGap.distance(a, b), 1e-3f)
        assertEquals(StoneGap.distance(a, b), StoneGap.distance(b, a), 1e-4f)
    }

    @Test
    fun aStraightRowAlreadyApartIsLeftAlone() {
        val row = (0 until 5).map { cap(it * 60f, 0f, 0f, 60f, 44f, 2.5f) }
        val before = row.map { it.hw to it.hh }
        val least = StoneGap.enforce(row, gap)
        assertTrue("least $least", least >= gap - 1e-3f)
        assertEquals(before, row.map { it.hw to it.hh })
    }

    @Test
    fun tightArcPinchesUntilTheGuardRuns() {
        // 60px cells on a 150px arc: the inner corners of neighbouring caps meet
        val row = arcRow(5, 60f, 44f, 150f, 2.5f)
        val before = StoneGap.smallestGap(row, gap)
        assertTrue("arc should pinch below the gap first ($before)", before < gap)
        val centres = row.map { it.cx to it.cy }
        val least = StoneGap.enforce(row, gap)
        assertTrue("after the guard the gap holds ($least)", least >= gap - 1e-3f)
        // caps only shrink, never move
        assertEquals(centres, row.map { it.cx to it.cy })
        for (c in row) {
            assertTrue(c.hw <= 27.5f && c.hh <= 19.5f)
            assertTrue(c.hw >= c.minHw && c.hh >= c.minHh)
        }
    }

    @Test
    fun overlappingCoresAreSeparated() {
        // two keys turned towards each other so their cells overlap at the bottom
        val a = cap(0f, 0f, 20f, 60f, 44f, 2.5f)
        val b = cap(56f, 0f, -20f, 60f, 44f, 2.5f)
        assertTrue(StoneGap.distance(a, b) < 0f)
        val least = StoneGap.enforce(listOf(a, b), gap)
        assertTrue("least $least", least >= gap - 1e-3f)
    }

    @Test
    fun radiusFollowsTheShrunkCap() {
        val c = cap(0f, 0f, 0f, 30f, 30f, 2.5f, r = 15f)
        // 12.5px half size: 15px corners are capped at 80% of it
        assertEquals(10f, c.r, 1e-4f)
    }
}
