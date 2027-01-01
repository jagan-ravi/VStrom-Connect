package com.ridelink.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TripExporterTest {

    private val sampleTrip = Trip(
        id = "trip-1",
        startedAt = 1_700_000_000_000L,
        endedAt = 1_700_000_060_000L,
        startOdometerKm = 1000,
        endOdometerKm = 1002,
        distanceKm = 1.5,
        maxSpeedKmh = 62,
        avgSpeedKmh = 41,
        fuelUsed = 0.04,
        fuelEstimated = true,
        fuelSource = "est. (cal)",
        notes = "Morning \"commute\", dry",
    )

    private val samples = listOf(
        RideStore.Sample(tMs = 0L, speedKmh = 0, odometerKm = 1000, levelPercent = 16, fuelUsed = 0.0, distanceKm = 0.0, engineTempC = 32),
        RideStore.Sample(tMs = 30_000L, speedKmh = 55, odometerKm = 1001, levelPercent = 100, fuelUsed = 0.02, distanceKm = 0.8, engineTempC = 58),
    )

    private val refill = FuelRefillEvent(
        id = "rf-1",
        timestamp = 1_700_000_029_000L,
        odometerKm = 1001,
        barsBefore = 1,
        barsAfter = 6,
        estimatedLitresAdded = 10.0,
        distanceSincePrevAnchorKm = 320.0,
        estimatedFuelSincePrevAnchorL = 8.4,
        isFullTank = true,
        autoDetected = true,
        actualLitresAdded = 9.5,
        notes = "HP pump, town",
    )

    @Test
    fun singleTripCsvIncludesHeaderSamplesAndRefillMarker() {
        val csv = TripExporter.singleTripCsv(
            title = "Test Ride",
            startedAt = sampleTrip.startedAt,
            endedAt = sampleTrip.endedAt,
            distanceKm = sampleTrip.distanceKm,
            durationMs = sampleTrip.durationMs,
            maxSpeedKmh = sampleTrip.maxSpeedKmh,
            avgSpeedKmh = sampleTrip.avgSpeedKmh,
            fuelUsed = sampleTrip.fuelUsed,
            fuelEstimated = sampleTrip.fuelEstimated,
            fuelSource = sampleTrip.fuelSource,
            samples = samples,
            refills = listOf(refill),
            exportedAtMs = 1_700_000_100_000L,
        )
        assertTrue(csv.contains("# title=Test Ride"))
        assertTrue(csv.contains("# fuel_source=est. (cal)"))
        assertTrue(csv.contains("# refills_in_trip=1"))
        assertTrue(csv.contains("timestamp_iso,elapsed_s,speed_kmh,odometer_km,distance_km,fuel_level_pct,fuel_bars_est,fuel_used_l,engine_temp_c,refill_event"))
        assertTrue(csv.contains("1->6 (+9.5L)"))
    }

    @Test
    fun allTripsTelemetryCsvIncludesFallbackRowForSamplelessTrip() {
        val noSamplesTrip = sampleTrip.copy(id = "trip-2", startedAt = 1_700_001_000_000L, endedAt = 1_700_001_030_000L)
        val csv = TripExporter.allTripsTelemetryCsv(
            trips = listOf(sampleTrip, noSamplesTrip),
            loadSamples = { if (it == sampleTrip.startedAt) samples else emptyList() },
        )
        val lines = csv.trim().lines()
        assertEquals(4, lines.size) // header + 2 samples + 1 fallback row
        assertTrue(lines[3].startsWith("trip-2,"))
    }

    @Test
    fun refillsCsvComputesTankToTankKmplAndEscapesNotes() {
        val csv = TripExporter.refillsCsv(listOf(refill))
        assertTrue(csv.contains("\"HP pump, town\""))
        assertTrue(csv.contains(",33.7,")) // 320 / 9.5 = 33.68 -> 33.7
    }

    @Test
    fun analysisJsonEscapesStringsAndIncludesCalibrationAndSamples() {
        val json = TripExporter.analysisJson(
            trips = listOf(sampleTrip),
            combinedTrips = listOf(CombinedTrip(id = "c1", name = "Loop", tripIds = listOf("trip-1"))),
            loadSamples = { samples },
            refills = listOf(refill),
            calibration = FuelEstimator.CalibrationState(factor = 0.96, verifiedDrops = 2, anchorBars = 6, lastStatus = FuelEstimator.VerifyStatus.VERIFIED),
            exportedAtMs = 1_700_000_100_000L,
        )
        assertTrue(json.contains("\"schemaVersion\": 1"))
        assertTrue(json.contains("\"factor\": 0.9600"))
        assertTrue(json.contains("\"notes\": \"Morning \\\"commute\\\", dry\""))
        assertTrue(json.contains("\"tankToTankKmpl\": 33.7"))
        assertTrue(json.contains("\"samples\": [{\"tMs\":0,"))
    }
}
