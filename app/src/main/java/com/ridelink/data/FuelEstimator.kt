package com.ridelink.data

import kotlin.math.abs

/**
 * Fuel usage estimator + fuel-gauge verification engine for the Suzuki V-Strom SX.
 *
 * The V-Strom SX cluster sends `0xFF 0xFF` in bytes 26..27 of frame `0x37` (no native fuel
 * counter). This model estimates instantaneous consumption from speed, acceleration,
 * live engine temperature (byte 25), and idle burn — then continuously verifies and
 * calibrates itself against debounced fuel-gauge bar drops across both single long rides
 * and multi-trip commutes.
 */
object FuelEstimator {
    const val IDLE_FUEL_L_PER_HOUR = 0.17
    const val IDLE_FUEL_L_PER_SEC = IDLE_FUEL_L_PER_HOUR / 3600.0
    const val STABLE_BAR_SAMPLES = 4
    const val MAX_FRAME_DT_SEC = 10.0

    const val MIN_CAL_FACTOR = 0.70
    const val MAX_CAL_FACTOR = 1.35
    const val VERIFY_TOLERANCE_PCT = 12.0
    const val MIN_GAUGE_KMPL = 24.0
    const val MAX_GAUGE_KMPL = 55.0
    const val MIN_ANCHOR_FUEL_L = 0.35

    enum class VerifyStatus(val label: String) {
        NONE("Uncalibrated"),
        VERIFIED("Verified"),
        OVER_ESTIMATED("Adjusted down"),
        UNDER_ESTIMATED("Adjusted up"),
        REFUEL_RESET("Refuel reset"),
        IGNORED_OUTLIER("Outlier ignored"),
    }

    /** Slosh-debounced fuel-bar tracker for a single trip. */
    data class BarDropState(
        val stableBars: Int? = null,
        val candidateBars: Int? = null,
        val candidateCount: Int = 0,
        val totalBarsConsumed: Int = 0,
        val totalBarDropLitres: Double = 0.0,
    )

    /** Persistent cross-trip fuel-gauge calibration & verification checkpoint. */
    data class CalibrationState(
        val factor: Double = 1.0,
        val verifiedDrops: Int = 0,
        val anchorBars: Int = -1,
        val anchorRawModelFuelL: Double = 0.0,
        val anchorDistanceKm: Double = 0.0,
        val lastStatus: VerifyStatus = VerifyStatus.NONE,
        val lastErrorPct: Double = 0.0,
        val lastVerifiedAt: Long = 0L,
    )

    /** Mutable-by-copy state for one active BLE ride session. */
    data class SessionState(
        val calibration: CalibrationState = CalibrationState(),
        val barDrop: BarDropState = BarDropState(),
        val movingDistKm: Double = 0.0,
        val movingRawFuelL: Double = 0.0,
        val idleRawFuelL: Double = 0.0,
        val prevSpeedKmh: Int? = null,
        val lastFrameMs: Long? = null,
    )

    data class TripFuelResult(
        val fuelLitres: Double,
        val avgKmpl: Double?,
        val barsConsumed: Int,
        val barDropLitres: Double,
        val sourceLabel: String,
        val calibration: CalibrationState,
    )

    data class RefillDetection(
        val timestamp: Long,
        val barsBefore: Int,
        val barsAfter: Int,
        val estimatedLitresAdded: Double,
        val distanceSincePrevAnchorKm: Double,
        val estimatedFuelSincePrevAnchorL: Double,
        val isFullTank: Boolean,
    )

    data class GaugeCheckResult(
        val calibration: CalibrationState,
        val refill: RefillDetection? = null,
    )

    data class StepResult(
        val state: SessionState,
        val calibratedFuelDeltaL: Double,
        val refill: RefillDetection? = null,
    )

    /** Non-linear V-Strom SX 6-bar fuel tank curve (12 L nominal capacity). */
    fun estimateTankLitres(bars: Int): Double = when (bars.coerceIn(0, 6)) {
        0 -> 0.5
        1 -> 1.8
        2 -> 3.8
        3 -> 5.8
        4 -> 7.8
        5 -> 9.8
        else -> 11.8
    }

    /** Piecewise linear baseline speed → km/l curve with accel and cold-engine multipliers. */
    fun estimateInstantKmL(
        speedKmh: Int,
        engineTempC: Int?,
        accelKmhPerSec: Double = 0.0,
    ): Double {
        val v = speedKmh.coerceAtLeast(0).toDouble()
        val base = when {
            v <= 12.0 -> 26.0 + v * 0.35
            v <= 30.0 -> 30.2 + (v - 12.0) * 0.35
            v <= 50.0 -> 36.5 + (v - 30.0) * 0.275
            v <= 72.0 -> 42.0 + (v - 50.0) * 0.114
            v <= 85.0 -> 44.5 - (v - 72.0) * 0.26
            v <= 105.0 -> 41.1 - (v - 85.0) * 0.33
            v <= 125.0 -> 34.5 - (v - 105.0) * 0.225
            else -> 29.0
        }
        val accelMult = when {
            accelKmhPerSec >= 4.0 -> 0.85
            accelKmhPerSec >= 1.8 -> 0.93
            accelKmhPerSec <= -2.0 && v >= 15.0 -> 1.28
            abs(accelKmhPerSec) <= 1.2 && v >= 45.0 -> 1.03
            else -> 1.0
        }
        val tempMult = when {
            engineTempC == null -> 1.0
            engineTempC < 45 -> 0.96
            engineTempC < 60 -> 0.985
            else -> 1.0
        }
        return (base * accelMult * tempMult).coerceIn(22.0, 60.0)
    }

    /** Debounces noisy fuel-bar samples; requires [STABLE_BAR_SAMPLES] consecutive readings. */
    fun onBarSample(prev: BarDropState, bars: Int?): BarDropState {
        if (bars == null || bars < 0) return prev
        val b = bars.coerceIn(0, 6)
        val stable = prev.stableBars
        if (stable == null) {
            val count = if (prev.candidateBars == b) prev.candidateCount + 1 else 1
            return if (count < STABLE_BAR_SAMPLES) {
                prev.copy(candidateBars = b, candidateCount = count)
            } else {
                prev.copy(stableBars = b, candidateBars = null, candidateCount = 0)
            }
        }
        if (b == stable) {
            return if (prev.candidateBars == null && prev.candidateCount == 0) prev
            else prev.copy(candidateBars = null, candidateCount = 0)
        }
        val count = if (prev.candidateBars == b) prev.candidateCount + 1 else 1
        if (count < STABLE_BAR_SAMPLES) {
            return prev.copy(candidateBars = b, candidateCount = count)
        }
        return if (b < stable) {
            val dropL = (estimateTankLitres(stable) - estimateTankLitres(b)).coerceAtLeast(0.0)
            prev.copy(
                stableBars = b,
                candidateBars = null,
                candidateCount = 0,
                totalBarsConsumed = prev.totalBarsConsumed + (stable - b),
                totalBarDropLitres = prev.totalBarDropLitres + dropL,
            )
        } else {
            // Refuel detected: reset current trip bar-drop totals.
            BarDropState(stableBars = b)
        }
    }

    /**
     * Checks a newly confirmed stable bar reading against the persistent cross-trip
     * fuel-gauge checkpoint and updates the calibration factor conservatively when plausible.
     */
    fun verifyAgainstGauge(
        calibration: CalibrationState,
        newStableBars: Int,
        nowMs: Long,
    ): CalibrationState = verifyAgainstGaugeDetailed(calibration, newStableBars, nowMs).calibration

    /**
     * Checks a newly confirmed stable bar reading against the persistent cross-trip
     * fuel-gauge checkpoint, updates the calibration factor conservatively when plausible,
     * and returns a [RefillDetection] when a real upward fuel jump occurs.
     */
    fun verifyAgainstGaugeDetailed(
        calibration: CalibrationState,
        newStableBars: Int,
        nowMs: Long,
    ): GaugeCheckResult {
        val b = newStableBars.coerceIn(0, 6)
        val anchor = calibration.anchorBars
        if (anchor < 0) {
            return GaugeCheckResult(
                calibration.copy(
                    anchorBars = b,
                    anchorRawModelFuelL = 0.0,
                    anchorDistanceKm = 0.0,
                )
            )
        }
        if (b == anchor) return GaugeCheckResult(calibration)
        if (b > anchor) {
            // Refuel detected: record event and re-anchor cleanly without distorting the factor.
            val addedL = (estimateTankLitres(b) - estimateTankLitres(anchor)).coerceAtLeast(0.0)
            val refill = RefillDetection(
                timestamp = nowMs,
                barsBefore = anchor,
                barsAfter = b,
                estimatedLitresAdded = addedL,
                distanceSincePrevAnchorKm = calibration.anchorDistanceKm,
                estimatedFuelSincePrevAnchorL = calibration.anchorRawModelFuelL * calibration.factor,
                isFullTank = b == 6,
            )
            return GaugeCheckResult(
                calibration = calibration.copy(
                    anchorBars = b,
                    anchorRawModelFuelL = 0.0,
                    anchorDistanceKm = 0.0,
                    lastStatus = VerifyStatus.REFUEL_RESET,
                    lastVerifiedAt = nowMs,
                ),
                refill = refill,
            )
        }

        val droppedBars = anchor - b
        val gaugeDeltaL = (estimateTankLitres(anchor) - estimateTankLitres(b)).coerceAtLeast(0.0)
        val minDistKm = if (droppedBars >= 2) 50.0 else 25.0
        val gaugeKmpl = if (gaugeDeltaL > 0.01) calibration.anchorDistanceKm / gaugeDeltaL else 0.0
        val plausible = calibration.anchorDistanceKm >= minDistKm &&
            calibration.anchorRawModelFuelL >= MIN_ANCHOR_FUEL_L &&
            gaugeKmpl in MIN_GAUGE_KMPL..MAX_GAUGE_KMPL

        if (!plausible) {
            // Ignore obvious side-stand / slosh / tiny-distance anomalies; only re-anchor
            // when the drop is large or the anchor has gone stale.
            val reanchor = droppedBars >= 2 || calibration.anchorDistanceKm > 250.0
            return GaugeCheckResult(
                calibration.copy(
                    anchorBars = if (reanchor) b else anchor,
                    anchorRawModelFuelL = if (reanchor) 0.0 else calibration.anchorRawModelFuelL,
                    anchorDistanceKm = if (reanchor) 0.0 else calibration.anchorDistanceKm,
                    lastStatus = VerifyStatus.IGNORED_OUTLIER,
                    lastVerifiedAt = nowMs,
                )
            )
        }

        val predictedL = calibration.anchorRawModelFuelL * calibration.factor
        val errorPct = ((predictedL - gaugeDeltaL) / gaugeDeltaL) * 100.0
        val status = when {
            abs(errorPct) <= VERIFY_TOLERANCE_PCT -> VerifyStatus.VERIFIED
            errorPct > VERIFY_TOLERANCE_PCT -> VerifyStatus.OVER_ESTIMATED
            else -> VerifyStatus.UNDER_ESTIMATED
        }
        val clampedRatio = (gaugeDeltaL / calibration.anchorRawModelFuelL).coerceIn(MIN_CAL_FACTOR, MAX_CAL_FACTOR)
        val weight = if (droppedBars >= 2) 0.50 else 0.35
        val newFactor = (calibration.factor * (1.0 - weight) + clampedRatio * weight)
            .coerceIn(MIN_CAL_FACTOR, MAX_CAL_FACTOR)

        return GaugeCheckResult(
            calibration.copy(
                factor = newFactor,
                verifiedDrops = calibration.verifiedDrops + 1,
                anchorBars = b,
                anchorRawModelFuelL = 0.0,
                anchorDistanceKm = 0.0,
                lastStatus = status,
                lastErrorPct = errorPct,
                lastVerifiedAt = nowMs,
            )
        )
    }

    /**
     * Advances the estimator by one BLE frame.
     * Returns the updated [SessionState] and the calibrated fuel delta (litres) for this step.
     */
    fun stepFrame(
        state: SessionState,
        speedKmh: Int,
        engineTempC: Int?,
        fuelBars: Int?,
        nowMs: Long,
    ): Pair<SessionState, Double> {
        val r = stepFrameDetailed(state, speedKmh, engineTempC, fuelBars, nowMs)
        return r.state to r.calibratedFuelDeltaL
    }

    /** Same as [stepFrame] but also reports any newly confirmed fuel refill event. */
    fun stepFrameDetailed(
        state: SessionState,
        speedKmh: Int,
        engineTempC: Int?,
        fuelBars: Int?,
        nowMs: Long,
    ): StepResult {
        val dtSec = state.lastFrameMs?.let { ((nowMs - it) / 1000.0).coerceIn(0.0, MAX_FRAME_DT_SEC) } ?: 0.0
        var rawMovingDelta = 0.0
        var rawIdleDelta = 0.0
        var segDistKm = 0.0

        if (dtSec > 0.0) {
            if (speedKmh <= 0) {
                rawIdleDelta = IDLE_FUEL_L_PER_SEC * dtSec
            } else {
                val accel = if (state.prevSpeedKmh != null && dtSec >= 0.5) {
                    ((speedKmh - state.prevSpeedKmh) / dtSec).coerceIn(-15.0, 15.0)
                } else 0.0
                val kmpl = estimateInstantKmL(speedKmh, engineTempC, accel)
                segDistKm = (speedKmh * dtSec) / 3600.0
                rawMovingDelta = segDistKm / kmpl
            }
        }

        val rawTotalDelta = rawMovingDelta + rawIdleDelta
        val calibratedDelta = rawTotalDelta * state.calibration.factor

        var cal = state.calibration
        if (cal.anchorBars >= 0 && rawTotalDelta > 0.0) {
            cal = cal.copy(
                anchorRawModelFuelL = cal.anchorRawModelFuelL + rawTotalDelta,
                anchorDistanceKm = cal.anchorDistanceKm + segDistKm,
            )
        }

        val prevStable = state.barDrop.stableBars
        val nextBarDrop = onBarSample(state.barDrop, fuelBars)
        val nextStable = nextBarDrop.stableBars
        var detectedRefill: RefillDetection? = null
        if (nextStable != null && nextStable != prevStable) {
            val check = verifyAgainstGaugeDetailed(cal, nextStable, nowMs)
            cal = check.calibration
            detectedRefill = check.refill
        }

        val nextState = state.copy(
            calibration = cal,
            barDrop = nextBarDrop,
            movingDistKm = state.movingDistKm + segDistKm,
            movingRawFuelL = state.movingRawFuelL + rawMovingDelta,
            idleRawFuelL = state.idleRawFuelL + rawIdleDelta,
            prevSpeedKmh = speedKmh,
            lastFrameMs = nowMs,
        )
        return StepResult(nextState, calibratedDelta, detectedRefill)
    }

    /**
     * Reconciles a completed trip's total fuel estimate using the authoritative cluster
     * distance and any debounced in-trip bar drops.
     */
    fun finishTrip(state: SessionState, tripDistanceKm: Double): TripFuelResult {
        val factor = state.calibration.factor
        val movingCalL = state.movingRawFuelL * factor
        val idleCalL = state.idleRawFuelL * factor
        val movingKmpl = if (state.movingDistKm >= 0.01 && movingCalL > 1e-4) {
            (state.movingDistKm / movingCalL).coerceIn(15.0, 65.0)
        } else null

        var fuel = if (tripDistanceKm >= 0.05 && movingKmpl != null) {
            (tripDistanceKm / movingKmpl) + idleCalL
        } else {
            (movingCalL + idleCalL).coerceAtLeast(0.0)
        }

        val bars = state.barDrop.totalBarsConsumed
        val dropL = state.barDrop.totalBarDropLitres
        val minTripKm = if (bars >= 2) 80.0 else 50.0
        var sourceLabel = if (state.calibration.verifiedDrops > 0) "est. (cal)" else "est."

        if (bars >= 1 && dropL >= 1.3 && tripDistanceKm >= minTripKm) {
            val gaugeKmpl = tripDistanceKm / dropL
            if (gaugeKmpl in MIN_GAUGE_KMPL..MAX_GAUGE_KMPL) {
                val weight = if (bars >= 2) 0.55 else 0.25
                fuel = if (fuel > 0.01) fuel * (1.0 - weight) + dropL * weight else dropL
                sourceLabel = "gauge-verified"
            }
        }

        val finalFuel = fuel.coerceAtLeast(0.0)
        val avgKmpl = when {
            tripDistanceKm >= 0.05 && finalFuel > 5e-4 -> (tripDistanceKm / finalFuel).coerceIn(15.0, 65.0)
            movingKmpl != null -> movingKmpl
            else -> null
        }

        return TripFuelResult(
            fuelLitres = finalFuel,
            avgKmpl = avgKmpl,
            barsConsumed = bars,
            barDropLitres = dropL,
            sourceLabel = sourceLabel,
            calibration = state.calibration,
        )
    }
}
