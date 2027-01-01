package com.ridelink.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure Kotlin formatters for saving/sharing rich trip telemetry, refill logs, and full
 * analysis bundles (CSV & JSON) compatible with Excel, Google Sheets, and pandas.
 */
object TripExporter {
    private fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date(ms))

    private fun csvCell(v: String): String =
        if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"${v.replace("\"", "\"\"")}\""
        else v

    private fun jsonStr(v: String): String = buildString {
        append('"')
        for (c in v) when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> append(c)
        }
        append('"')
    }

    private fun f(v: Double, digits: Int = 2): String = "%.${digits}f".format(Locale.US, v)

    /** Exports one trip (or combined ride) with metadata header and per-sample telemetry. */
    fun singleTripCsv(
        title: String,
        startedAt: Long,
        endedAt: Long,
        distanceKm: Double,
        durationMs: Long,
        maxSpeedKmh: Int,
        avgSpeedKmh: Int,
        fuelUsed: Double,
        fuelEstimated: Boolean,
        fuelSource: String,
        samples: List<RideStore.Sample>,
        refills: List<FuelRefillEvent> = emptyList(),
        exportedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val econ = if (fuelUsed > 0.01 && distanceKm > 0.05) f(distanceKm / fuelUsed, 1) else ""
        val tripRefills = refills.filter { it.timestamp in (startedAt - 60_000L)..(endedAt + 60_000L) }
            .sortedBy { it.timestamp }
        val refillBySampleIdx = mutableMapOf<Int, String>()
        if (samples.isNotEmpty()) {
            tripRefills.forEach { r ->
                val targetT = (r.timestamp - startedAt).coerceAtLeast(0L)
                val idx = samples.indices.minByOrNull { abs(samples[it].tMs - targetT) } ?: return@forEach
                val tag = "${if (r.barsBefore >= 0) "${r.barsBefore}" else "?"}->${r.barsAfter} (+${f(r.actualLitresAdded ?: r.estimatedLitresAdded, 1)}L)"
                refillBySampleIdx[idx] = tag
            }
        }

        return buildString {
            appendLine("# Stromrider V-Strom SX Trip Telemetry")
            appendLine("# title=${title.replace('\n', ' ')}")
            appendLine("# start_iso=${iso(startedAt)}")
            appendLine("# end_iso=${iso(endedAt)}")
            appendLine("# distance_km=${f(distanceKm, 2)}")
            appendLine("# duration_s=${durationMs / 1000L}")
            appendLine("# max_speed_kmh=$maxSpeedKmh")
            appendLine("# avg_speed_kmh=$avgSpeedKmh")
            appendLine("# fuel_used_l=${f(fuelUsed, 4)}")
            appendLine("# fuel_estimated=$fuelEstimated")
            appendLine("# fuel_source=${fuelSource.ifBlank { if (fuelEstimated) "est." else "cluster" }}")
            if (econ.isNotEmpty()) appendLine("# economy_kmpl=$econ")
            appendLine("# refills_in_trip=${tripRefills.size}")
            appendLine("# exported_at=${iso(exportedAtMs)}")
            appendLine("timestamp_iso,elapsed_s,speed_kmh,odometer_km,distance_km,fuel_level_pct,fuel_bars_est,fuel_used_l,engine_temp_c,refill_event")
            samples.forEachIndexed { i, s ->
                val bars = ((s.levelPercent.coerceIn(0, 100) * 6.0) / 100.0).roundToInt()
                appendLine(
                    listOf(
                        iso(startedAt + s.tMs),
                        f(s.tMs / 1000.0, 1),
                        s.speedKmh.toString(),
                        s.odometerKm.toString(),
                        f(s.distanceKm, 3),
                        s.levelPercent.toString(),
                        bars.toString(),
                        f(s.fuelUsed, 4),
                        s.engineTempC?.toString() ?: "",
                        csvCell(refillBySampleIdx[i] ?: ""),
                    ).joinToString(",")
                )
            }
        }
    }

    /** Flattens all trips and all recorded 2 s samples into one analysis-ready CSV. */
    fun allTripsTelemetryCsv(
        trips: List<Trip>,
        loadSamples: (Long) -> List<RideStore.Sample>,
    ): String = buildString {
        appendLine("trip_id,trip_start_iso,timestamp_iso,elapsed_s,speed_kmh,odometer_km,distance_km,fuel_level_pct,fuel_used_l,fuel_estimated,fuel_source,engine_temp_c")
        trips.sortedBy { it.startedAt }.forEach { t ->
            val src = t.fuelSource.ifBlank { if (t.fuelEstimated) "est." else "cluster" }
            val samples = loadSamples(t.startedAt)
            if (samples.isEmpty()) {
                appendLine(
                    listOf(
                        csvCell(t.id),
                        iso(t.startedAt),
                        iso(t.endedAt),
                        f(t.durationMs / 1000.0, 1),
                        t.avgSpeedKmh.toString(),
                        t.endOdometerKm.toString(),
                        f(t.distanceKm, 3),
                        "",
                        f(t.fuelUsed, 4),
                        t.fuelEstimated.toString(),
                        csvCell(src),
                        "",
                    ).joinToString(",")
                )
            } else {
                samples.forEach { s ->
                    appendLine(
                        listOf(
                            csvCell(t.id),
                            iso(t.startedAt),
                            iso(t.startedAt + s.tMs),
                            f(s.tMs / 1000.0, 1),
                            s.speedKmh.toString(),
                            s.odometerKm.toString(),
                            f(s.distanceKm, 3),
                            s.levelPercent.toString(),
                            f(s.fuelUsed, 4),
                            t.fuelEstimated.toString(),
                            csvCell(src),
                            s.engineTempC?.toString() ?: "",
                        ).joinToString(",")
                    )
                }
            }
        }
    }

    /** Exports all auto-detected and manually logged fuel refills as CSV. */
    fun refillsCsv(refills: List<FuelRefillEvent>): String = buildString {
        appendLine("id,timestamp_iso,odometer_km,bars_before,bars_after,est_litres_added,actual_litres_added,dist_since_prev_km,est_fuel_since_prev_l,tank_to_tank_kmpl,full_tank,auto_detected,notes")
        refills.sortedByDescending { it.timestamp }.forEach { r ->
            appendLine(
                listOf(
                    csvCell(r.id),
                    iso(r.timestamp),
                    r.odometerKm.toString(),
                    r.barsBefore.toString(),
                    r.barsAfter.toString(),
                    f(r.estimatedLitresAdded, 2),
                    r.actualLitresAdded?.let { f(it, 2) } ?: "",
                    f(r.distanceSincePrevAnchorKm, 2),
                    f(r.estimatedFuelSincePrevAnchorL, 3),
                    r.tankToTankKmpl?.let { f(it, 1) } ?: "",
                    r.isFullTank.toString(),
                    r.autoDetected.toString(),
                    csvCell(r.notes),
                ).joinToString(",")
            )
        }
    }

    /** Full structured JSON bundle for Python / notebook analysis (trips + samples + refills + calibration). */
    fun analysisJson(
        trips: List<Trip>,
        combinedTrips: List<CombinedTrip>,
        loadSamples: (Long) -> List<RideStore.Sample>,
        refills: List<FuelRefillEvent>,
        calibration: FuelEstimator.CalibrationState,
        exportedAtMs: Long = System.currentTimeMillis(),
    ): String = buildString {
        appendLine("{")
        appendLine("  \"schemaVersion\": 1,")
        appendLine("  \"bike\": \"V-STROM SX\",")
        appendLine("  \"exportedAt\": ${jsonStr(iso(exportedAtMs))},")
        appendLine("  \"fuelCalibration\": {")
        appendLine("    \"factor\": ${f(calibration.factor, 4)},")
        appendLine("    \"verifiedDrops\": ${calibration.verifiedDrops},")
        appendLine("    \"anchorBars\": ${calibration.anchorBars},")
        appendLine("    \"anchorRawModelFuelL\": ${f(calibration.anchorRawModelFuelL, 4)},")
        appendLine("    \"anchorDistanceKm\": ${f(calibration.anchorDistanceKm, 2)},")
        appendLine("    \"lastStatus\": ${jsonStr(calibration.lastStatus.name)},")
        appendLine("    \"lastErrorPct\": ${f(calibration.lastErrorPct, 2)}")
        appendLine("  },")
        append("  \"refills\": [")
        refills.sortedByDescending { it.timestamp }.forEachIndexed { idx, r ->
            if (idx > 0) append(",")
            appendLine()
            append("    {")
            append("\"id\": ${jsonStr(r.id)}, ")
            append("\"timestamp\": ${r.timestamp}, ")
            append("\"timestampIso\": ${jsonStr(iso(r.timestamp))}, ")
            append("\"odometerKm\": ${r.odometerKm}, ")
            append("\"barsBefore\": ${r.barsBefore}, ")
            append("\"barsAfter\": ${r.barsAfter}, ")
            append("\"estimatedLitresAdded\": ${f(r.estimatedLitresAdded, 2)}, ")
            append("\"actualLitresAdded\": ${r.actualLitresAdded?.let { f(it, 2) } ?: "null"}, ")
            append("\"distanceSincePrevAnchorKm\": ${f(r.distanceSincePrevAnchorKm, 2)}, ")
            append("\"estimatedFuelSincePrevAnchorL\": ${f(r.estimatedFuelSincePrevAnchorL, 3)}, ")
            append("\"tankToTankKmpl\": ${r.tankToTankKmpl?.let { f(it, 1) } ?: "null"}, ")
            append("\"isFullTank\": ${r.isFullTank}, ")
            append("\"autoDetected\": ${r.autoDetected}, ")
            append("\"notes\": ${jsonStr(r.notes)}")
            append("}")
        }
        if (refills.isNotEmpty()) appendLine()
        appendLine("  ],")
        append("  \"combinedTrips\": [")
        combinedTrips.forEachIndexed { idx, c ->
            if (idx > 0) append(",")
            appendLine()
            val ids = c.tripIds.joinToString(", ") { jsonStr(it) }
            append("    {\"id\": ${jsonStr(c.id)}, \"name\": ${jsonStr(c.name)}, \"tripIds\": [$ids], \"notes\": ${jsonStr(c.notes)}}")
        }
        if (combinedTrips.isNotEmpty()) appendLine()
        appendLine("  ],")
        append("  \"trips\": [")
        trips.sortedBy { it.startedAt }.forEachIndexed { tIdx, t ->
            if (tIdx > 0) append(",")
            appendLine()
            val samples = loadSamples(t.startedAt)
            val src = t.fuelSource.ifBlank { if (t.fuelEstimated) "est." else "cluster" }
            appendLine("    {")
            appendLine("      \"id\": ${jsonStr(t.id)},")
            appendLine("      \"startedAt\": ${t.startedAt},")
            appendLine("      \"startedAtIso\": ${jsonStr(iso(t.startedAt))},")
            appendLine("      \"endedAt\": ${t.endedAt},")
            appendLine("      \"startOdometerKm\": ${t.startOdometerKm},")
            appendLine("      \"endOdometerKm\": ${t.endOdometerKm},")
            appendLine("      \"distanceKm\": ${f(t.distanceKm, 3)},")
            appendLine("      \"durationMs\": ${t.durationMs},")
            appendLine("      \"maxSpeedKmh\": ${t.maxSpeedKmh},")
            appendLine("      \"avgSpeedKmh\": ${t.avgSpeedKmh},")
            appendLine("      \"fuelUsedL\": ${f(t.fuelUsed, 4)},")
            appendLine("      \"fuelEstimated\": ${t.fuelEstimated},")
            appendLine("      \"fuelSource\": ${jsonStr(src)},")
            appendLine("      \"notes\": ${jsonStr(t.notes)},")
            append("      \"samples\": [")
            samples.forEachIndexed { sIdx, s ->
                if (sIdx > 0) append(",")
                append("{\"tMs\":${s.tMs},\"speedKmh\":${s.speedKmh},\"odoKm\":${s.odometerKm},\"distKm\":${f(s.distanceKm, 3)},\"fuelPct\":${s.levelPercent},\"fuelUsedL\":${f(s.fuelUsed, 4)},\"tempC\":${s.engineTempC ?: "null"}}")
            }
            appendLine("]")
            append("    }")
        }
        if (trips.isNotEmpty()) appendLine()
        appendLine("  ]")
        append("}")
    }
}
