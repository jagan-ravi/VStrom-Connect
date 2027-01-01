package com.ridelink.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MaintenanceAndTripsTest {
    private val dayMs = 86_400_000L

    @Test
    fun unsetBaselineDoesNotTriggerOverdue() {
        val item = ServiceDefaults.items().first { it.id == ServiceDefaults.ID_PERIODIC }
        val st = ServiceEvaluator.evaluate(item, currentOdoKm = 15_000, nowMs = 100 * dayMs)
        assertEquals(ServiceUrgency.NEEDS_BASELINE, st.urgency)
        assertNull(st.nextDueKm)
    }

    @Test
    fun evaluatesDueSoonAndOverdueByKmOrDays() {
        val now = 200 * dayMs
        val base = ServiceDefaults.items().first { it.id == ServiceDefaults.ID_ENGINE_OIL }
        val dueSoon = base.copy(lastDoneOdometerKm = 10_000, lastDoneAt = now - 30 * dayMs)
        assertEquals(ServiceUrgency.DUE_SOON, ServiceEvaluator.evaluate(dueSoon, 14_700, now).urgency)
        assertEquals(ServiceUrgency.OVERDUE, ServiceEvaluator.evaluate(dueSoon, 15_050, now).urgency)

        val overdueByTime = base.copy(lastDoneOdometerKm = 10_000, lastDoneAt = now - 185 * dayMs)
        assertEquals(ServiceUrgency.OVERDUE, ServiceEvaluator.evaluate(overdueByTime, 10_500, now).urgency)
    }

    @Test
    fun pendingWorkshopListExcludesChainLube() {
        val now = 200 * dayMs
        val items = ServiceDefaults.items(now).map { item ->
            when (item.id) {
                ServiceDefaults.ID_PERIODIC -> item.copy(lastDoneOdometerKm = 10_000, lastDoneAt = now - 100 * dayMs)
                ServiceDefaults.ID_ENGINE_OIL -> item.copy(lastDoneOdometerKm = 10_000, lastDoneAt = now - 100 * dayMs)
                ServiceDefaults.ID_CHAIN_LUBE -> item.copy(lastDoneOdometerKm = 10_000, lastDoneAt = now - 40 * dayMs)
                else -> item.copy(lastDoneOdometerKm = 12_000, lastDoneAt = now - 10 * dayMs)
            }
        }
        val statuses = items.map { ServiceEvaluator.evaluate(it, 14_800, now) }
        val pending = ServiceEvaluator.pendingForUpcomingService(statuses)
        assertTrue(pending.any { it.item.id == ServiceDefaults.ID_ENGINE_OIL })
        assertFalse(pending.any { it.item.id == ServiceDefaults.ID_CHAIN_LUBE })
        assertEquals(ServiceUrgency.OVERDUE, ServiceEvaluator.chainLubeStatus(statuses)?.urgency)
    }

    @Test
    fun rangeCalculatorUsesTripAverageOrFallbackBaseline() {
        val fallback = RangeCalculator.estimate(fuelBars = 3, trips = emptyList())
        assertNotNull(fallback)
        assertTrue(fallback!!.isBaselineEstimate)
        assertEquals(5.8, fallback.fuelLitres, 1e-6)
        assertEquals(197, fallback.estimatedKm) // 5.8 L * 34 km/l

        val trips = listOf(
            Trip(1000, 2000, 100, 140, 80, 40, fuelUsed = 1.0, distanceKm = 40.0),
        )
        val computed = RangeCalculator.estimate(fuelBars = 3, trips = trips)!!
        assertFalse(computed.isBaselineEstimate)
        assertEquals(40.0, computed.mileageKmpl, 1e-6)
        assertEquals("avg", computed.sourceLabel)
        assertEquals(232, computed.estimatedKm) // 5.8 L * 40 km/l
    }

    @Test
    fun rangeCalculatorUsesDynamicLast1KmAverage() {
        // First 2 km at 25 km/l (0.08 L), last 1 km at 50 km/l (0.02 L -> total 0.10 L).
        val samples = listOf(
            RideStore.Sample(tMs = 0L, speedKmh = 30, odometerKm = 100, levelPercent = 50, fuelUsed = 0.0, distanceKm = 0.0),
            RideStore.Sample(tMs = 100_000L, speedKmh = 35, odometerKm = 101, levelPercent = 50, fuelUsed = 0.04, distanceKm = 1.0),
            RideStore.Sample(tMs = 200_000L, speedKmh = 35, odometerKm = 102, levelPercent = 50, fuelUsed = 0.08, distanceKm = 2.0),
            RideStore.Sample(tMs = 270_000L, speedKmh = 60, odometerKm = 103, levelPercent = 50, fuelUsed = 0.10, distanceKm = 3.0),
        )
        val range = RangeCalculator.estimate(fuelBars = 3, trips = emptyList(), liveSamples = samples)!!
        assertEquals("last 1 km", range.sourceLabel)
        assertEquals(50.0, range.mileageKmpl, 1e-6)
        assertEquals(290, range.estimatedKm) // 5.8 L * 50 km/l
    }

    @Test
    fun rangeCalculatorFallsBackWhenUnder1Km() {
        val shortSamples = listOf(
            RideStore.Sample(tMs = 0L, speedKmh = 30, odometerKm = 100, levelPercent = 50, fuelUsed = 0.0, distanceKm = 0.0),
            RideStore.Sample(tMs = 30_000L, speedKmh = 35, odometerKm = 100, levelPercent = 50, fuelUsed = 0.02, distanceKm = 0.6),
        )
        assertNull(RangeCalculator.last1KmMileage(shortSamples))
        val trips = listOf(Trip(1000, 2000, 100, 130, 80, 40, fuelUsed = 1.0, distanceKm = 30.0))
        val range = RangeCalculator.estimate(fuelBars = 3, trips = trips, liveSamples = shortSamples)!!
        assertEquals("avg", range.sourceLabel)
        assertEquals(30.0, range.mileageKmpl, 1e-6)
    }

    @Test
    fun aggregatesCombinedTripCorrectly() {
        val t1 = Trip(0, 600_000, 100, 110, 70, 30, fuelUsed = 0.25, id = "t1", distanceKm = 10.0)
        val t2 = Trip(1_000_000, 2_200_000, 110, 130, 95, 60, fuelUsed = 0.5, id = "t2", distanceKm = 20.0)
        val deleted = Trip(3_000_000, 3_600_000, 130, 140, 120, 80, fuelUsed = 0.5, id = "t3", distanceKm = 10.0, deleted = true)
        val combined = CombinedTrip(id = "c1", name = "Loop", tripIds = listOf("t1", "t2", "t3"))

        val summary = aggregateCombinedTrip(combined, listOf(t1, t2, deleted).associateBy { it.id })
        assertEquals(2, summary.legs.size)
        assertEquals(30.0, summary.distanceKm, 1e-6)
        assertEquals(1_800_000L, summary.durationMs)
        assertEquals(95, summary.maxSpeedKmh)
        assertEquals(50, summary.avgSpeedKmh) // weighted: (30*1 + 60*2) / 3
        assertEquals(40.0, summary.economy!!, 1e-6)
    }
}
