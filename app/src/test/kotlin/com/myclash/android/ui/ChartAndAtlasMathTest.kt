package com.myclash.android.ui

import com.myclash.android.ui.components.AtlasProjectionMath
import com.myclash.android.ui.components.ChartMath
import com.myclash.android.common.model.TrafficBucket
import com.myclash.android.ui.screens.dashboardElapsedSeconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartAndAtlasMathTest {
    @Test
    fun elapsedUsesLatestVisibleSampleAndGuardsReconnect() {
        assertEquals(0L, dashboardElapsedSeconds(false, 10, 10_000))
        assertEquals(0L, dashboardElapsedSeconds(true, 5_000, null))
        assertEquals(0L, dashboardElapsedSeconds(true, 5_000, 4_000))
        assertEquals(0L, dashboardElapsedSeconds(true, 0, 4_000))
        assertEquals(61L, dashboardElapsedSeconds(true, 5_000, 66_399))
    }

    @Test
    fun bucketScaleCoversBothDirectionsWithoutFlattening() {
        val points = listOf(TrafficBucket("", 1, 10, 500), TrafficBucket("", 2, 8_000, 1))
        assertEquals(1024f, ChartMath.bucketCeiling(emptyList()), 0f)
        assertEquals(570f, ChartMath.bucketCeiling(points.take(1)), 0.1f)
        assertEquals(9120f, ChartMath.bucketCeiling(points), 0.1f)
    }


    @Test
    fun `AtlasProjectionMath projects equirectangular coordinates and computes curved flight arc`() {
        // Hong Kong (lon 114, lat 22) -> [(114 + 179)*1.55, (80 - 22)*1.55] = [454.15, 89.9]
        val (hkX, hkY) = AtlasProjectionMath.projectLonLat(lon = 114f, lat = 22f)
        assertEquals(454.15f, hkX, 0.2f)
        assertEquals(89.9f, hkY, 0.2f)

        val arc = AtlasProjectionMath.computeFlightArc(destLon = 114f, destLat = 22f)
        // Destination east of -55 originates from West Coast (-122, 38) -> x1 < x2
        assertTrue("Origin should be west of Hong Kong", arc.startX < arc.endX)
        assertTrue("Bezier control point arches upward (smaller Y)", arc.controlY < minOf(arc.startY, arc.endY))
        assertTrue("Plane position at t=0.6 lies between origin and destination X", arc.planeX in arc.startX..arc.endX)
        assertTrue("Plane angle is finite", arc.planeAngleDeg.isFinite())
    }

    @Test
    fun `ChartMath scrubs touch X safely into bucket bounds and computes non-zero Y ceiling`() {
        assertEquals(0, ChartMath.scrubBucketIndex(touchX = -25f, plotWidth = 300f, bucketCount = 24))
        assertEquals(23, ChartMath.scrubBucketIndex(touchX = 420f, plotWidth = 300f, bucketCount = 24))
        assertEquals(12, ChartMath.scrubBucketIndex(touchX = 156f, plotWidth = 300f, bucketCount = 24))
        assertEquals(0, ChartMath.scrubBucketIndex(touchX = 100f, plotWidth = 300f, bucketCount = 1))

        assertTrue(ChartMath.computeYCeiling(emptyList()) >= 1024f)
        val ceiling = ChartMath.computeYCeiling(listOf(1000L, 5000L, 2000L))
        assertTrue("Ceiling adds headroom above peak", ceiling >= 5500f)
    }
}
