package com.ridelink.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelEstimatorTest {

    @Test
    fun tankCurveMatchesNonLinearSixBarLevels() {
        assertEquals(0.5, FuelEstimator.estimateTankLitres(0), 1e-6)
        assertEquals(1.8, FuelEstimator.estimateTankLitres(1), 1e-6)
        assertEquals(3.8, FuelEstimator.estimateTankLitres(2), 1e-6)
        assertEquals(5.8, FuelEstimator.estimateTankLitres(3), 1e-6)
        assertEquals(7.8, FuelEstimator.estimateTankLitres(4), 1e-6)
        assertEquals(9.8, FuelEstimator.estimateTankLitres(5), 1e-6)
        assertEquals(11.8, FuelEstimator.estimateTankLitres(6), 1e-6)
        assertEquals(11.8, FuelEstimator.estimateTankLitres(9), 1e-6)
        assertEquals(0.5, FuelEstimator.estimateTankLitres(-2), 1e-6)
    }

    @Test
    fun speedCurveAndMultipliersBehaveProperly() {
        // Peak baseline around 72 km/h cruise (with steady cruise x1.03 multiplier).
        val cruise72 = FuelEstimator.estimateInstantKmL(speedKmh = 72, engineTempC = 75, accelKmhPerSec = 0.0)
        val hardAccel72 = FuelEstimator.estimateInstantKmL(speedKmh = 72, engineTempC = 75, accelKmhPerSec = 5.0)
        val cold72 = FuelEstimator.estimateInstantKmL(speedKmh = 72, engineTempC = 30, accelKmhPerSec = 0.0)
        val highSpeed = FuelEstimator.estimateInstantKmL(speedKmh = 130, engineTempC = 80, accelKmhPerSec = 0.0)

        assertTrue("Cruise 72 should beat hard accel", cruise72 > hardAccel72)
        assertTrue("Warm engine should beat cold engine", cruise72 > cold72)
        assertTrue("Cruise 72 should beat 130 km/h", cruise72 > highSpeed)
        assertEquals(29.0 * 1.03, highSpeed, 0.01)

        // Clamped within 22..60 km/l even on extreme decel.
        val coast = FuelEstimator.estimateInstantKmL(speedKmh = 72, engineTempC = 80, accelKmhPerSec = -5.0)
        assertTrue(coast in 22.0..60.0)
    }

    @Test
    fun idleBurnAndGapClampingWork() {
        var state = FuelEstimator.SessionState()
        val (s1, d1) = FuelEstimator.stepFrame(state, speedKmh = 0, engineTempC = 65, fuelBars = 5, nowMs = 0L)
        assertEquals(0.0, d1, 1e-9)

        // Simulate a 60 s disconnect gap — must be clamped to MAX_FRAME_DT_SEC (10 s).
        val (s2, d2) = FuelEstimator.stepFrame(s1, speedKmh = 0, engineTempC = 65, fuelBars = 5, nowMs = 60_000L)
        assertEquals(FuelEstimator.IDLE_FUEL_L_PER_SEC * FuelEstimator.MAX_FRAME_DT_SEC, d2, 1e-9)
        assertNull(s2.barDrop.stableBars)
        assertEquals(5, s2.barDrop.candidateBars)
        assertEquals(2, s2.barDrop.candidateCount)
    }

    @Test
    fun debouncesSloshAndCountsConfirmedDropsOnly() {
        var bd = FuelEstimator.BarDropState()
        repeat(3) { bd = FuelEstimator.onBarSample(bd, 5) }
        assertNull(bd.stableBars) // Initial bar also requires 4 stable samples.
        bd = FuelEstimator.onBarSample(bd, 5)
        assertEquals(5, bd.stableBars)

        // 3 samples of 4 must NOT confirm a drop yet.
        repeat(3) { bd = FuelEstimator.onBarSample(bd, 4) }
        assertEquals(5, bd.stableBars)
        assertEquals(0, bd.totalBarsConsumed)

        // A single bounce back to 5 clears the candidate.
        bd = FuelEstimator.onBarSample(bd, 5)
        assertNull(bd.candidateBars)
        assertEquals(0, bd.candidateCount)

        // 4 consecutive samples of 4 confirm the 2.0 L drop (9.8 -> 7.8 L).
        repeat(4) { bd = FuelEstimator.onBarSample(bd, 4) }
        assertEquals(4, bd.stableBars)
        assertEquals(1, bd.totalBarsConsumed)
        assertEquals(2.0, bd.totalBarDropLitres, 1e-6)

        // 4 consecutive samples of 6 = refuel; resets trip bar-drop totals.
        repeat(4) { bd = FuelEstimator.onBarSample(bd, 6) }
        assertEquals(6, bd.stableBars)
        assertEquals(0, bd.totalBarsConsumed)
        assertEquals(0.0, bd.totalBarDropLitres, 1e-6)
    }

    @Test
    fun verifiesGaugeDropAndCalibratesConservatively() {
        // Case 1: Model predicted ~2.0 L across 75 km, gauge dropped 1 bar (2.0 L) -> VERIFIED.
        val matched = FuelEstimator.CalibrationState(
            factor = 1.0,
            anchorBars = 5,
            anchorRawModelFuelL = 1.95,
            anchorDistanceKm = 75.0,
        )
        val resMatched = FuelEstimator.verifyAgainstGauge(matched, newStableBars = 4, nowMs = 1000L)
        assertEquals(FuelEstimator.VerifyStatus.VERIFIED, resMatched.lastStatus)
        assertEquals(1, resMatched.verifiedDrops)
        assertEquals(4, resMatched.anchorBars)
        assertEquals(0.0, resMatched.anchorRawModelFuelL, 1e-9)

        // Case 2: Model predicted 1.5 L but gauge dropped 2.0 L -> UNDER_ESTIMATED, factor increases smoothly.
        val under = FuelEstimator.CalibrationState(
            factor = 1.0,
            anchorBars = 5,
            anchorRawModelFuelL = 1.50,
            anchorDistanceKm = 70.0,
        )
        val resUnder = FuelEstimator.verifyAgainstGauge(under, newStableBars = 4, nowMs = 2000L)
        assertEquals(FuelEstimator.VerifyStatus.UNDER_ESTIMATED, resUnder.lastStatus)
        assertTrue(resUnder.factor > 1.0 && resUnder.factor <= FuelEstimator.MAX_CAL_FACTOR)

        // Case 3: Refuel resets anchor without changing factor or drop count.
        val refuel = FuelEstimator.verifyAgainstGauge(resUnder, newStableBars = 6, nowMs = 3000L)
        assertEquals(FuelEstimator.VerifyStatus.REFUEL_RESET, refuel.lastStatus)
        assertEquals(resUnder.factor, refuel.factor, 1e-9)
        assertEquals(resUnder.verifiedDrops, refuel.verifiedDrops)
        assertEquals(6, refuel.anchorBars)

        // Case 4: Implausible side-stand drop after only 5 km -> IGNORED_OUTLIER.
        val outlier = FuelEstimator.CalibrationState(
            factor = 1.0,
            anchorBars = 6,
            anchorRawModelFuelL = 0.15,
            anchorDistanceKm = 5.0,
        )
        val resOutlier = FuelEstimator.verifyAgainstGauge(outlier, newStableBars = 5, nowMs = 4000L)
        assertEquals(FuelEstimator.VerifyStatus.IGNORED_OUTLIER, resOutlier.lastStatus)
        assertEquals(1.0, resOutlier.factor, 1e-9)
        assertEquals(6, resOutlier.anchorBars)
    }

    @Test
    fun finishTripBlendsGaugeDropOnLongRides() {
        val state = FuelEstimator.SessionState(
            calibration = FuelEstimator.CalibrationState(factor = 1.0, verifiedDrops = 1),
            barDrop = FuelEstimator.BarDropState(
                stableBars = 4,
                totalBarsConsumed = 1,
                totalBarDropLitres = 2.0,
            ),
            movingDistKm = 70.0,
            movingRawFuelL = 1.60, // model says 1.60 L (43.75 km/l)
            idleRawFuelL = 0.0,
        )
        val result = FuelEstimator.finishTrip(state, tripDistanceKm = 70.0)
        assertEquals("gauge-verified", result.sourceLabel)
        // 75% model (1.60) + 25% gauge (2.00) = 1.70 L
        assertEquals(1.70, result.fuelLitres, 1e-6)

        // Short ride without bar drop stays labeled as calibrated estimate.
        val shortState = FuelEstimator.SessionState(
            calibration = FuelEstimator.CalibrationState(factor = 1.0, verifiedDrops = 1),
            movingDistKm = 5.0,
            movingRawFuelL = 0.125,
        )
        val shortResult = FuelEstimator.finishTrip(shortState, tripDistanceKm = 5.0)
        assertEquals("est. (cal)", shortResult.sourceLabel)
        assertEquals(0.125, shortResult.fuelLitres, 1e-6)
    }

    @Test
    fun detectsRefillWithPreviousTripStatsAndIgnoresSloshBounce() {
        val anchored = FuelEstimator.CalibrationState(
            factor = 1.0,
            anchorBars = 1,
            anchorRawModelFuelL = 8.9,
            anchorDistanceKm = 340.0,
        )
        var state = FuelEstimator.SessionState(calibration = anchored)
        var detected: FuelEstimator.RefillDetection? = null

        // First 3 frames at 6 bars must NOT fire refill yet.
        repeat(3) { i ->
            val step = FuelEstimator.stepFrameDetailed(state, speedKmh = 0, engineTempC = 60, fuelBars = 6, nowMs = i * 2000L)
            state = step.state
            if (step.refill != null) detected = step.refill
        }
        assertNull(detected)

        // 4th consecutive frame at 6 bars confirms the refill event.
        val confirmed = FuelEstimator.stepFrameDetailed(state, speedKmh = 0, engineTempC = 60, fuelBars = 6, nowMs = 6000L)
        val rf = confirmed.refill!!
        assertEquals(1, rf.barsBefore)
        assertEquals(6, rf.barsAfter)
        assertEquals(10.0, rf.estimatedLitresAdded, 1e-6) // 11.8 - 1.8 L
        assertTrue(rf.isFullTank)
        assertTrue(rf.distanceSincePrevAnchorKm >= 340.0)
        assertTrue(rf.estimatedFuelSincePrevAnchorL >= 8.9)

        // Slosh outlier drop (4->3 after 0 km) then bounce back to 4 must NOT emit a refill.
        val stable4 = FuelEstimator.CalibrationState(anchorBars = 4, anchorRawModelFuelL = 0.05, anchorDistanceKm = 1.0)
        val dropOutlier = FuelEstimator.verifyAgainstGaugeDetailed(stable4, newStableBars = 3, nowMs = 10_000L)
        assertNull(dropOutlier.refill)
        assertEquals(FuelEstimator.VerifyStatus.IGNORED_OUTLIER, dropOutlier.calibration.lastStatus)
        val bounceBack = FuelEstimator.verifyAgainstGaugeDetailed(dropOutlier.calibration, newStableBars = 4, nowMs = 12_000L)
        assertNull(bounceBack.refill)
    }
}
