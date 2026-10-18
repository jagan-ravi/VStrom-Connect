package com.ridelink.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Trip(
    val startedAt: Long,
    val endedAt: Long,
    val startOdometerKm: Int,
    val endOdometerKm: Int,
    val maxSpeedKmh: Int,
    val avgSpeedKmh: Int,
    val fuelUsed: Double,
) {
    val distanceKm: Int get() = endOdometerKm - startOdometerKm
    val economy: Double? get() = if (fuelUsed > 0.01 && distanceKm > 0) distanceKm / fuelUsed else null
}

/** Append-only trip history stored as a small JSON file; no database needed. */
class TripLog(context: Context) {
    private val file = File(context.filesDir, "trips.json")

    @Synchronized
    fun all(): List<Trip> {
        if (!file.exists()) return emptyList()
        val arr = runCatching { JSONArray(file.readText()) }.getOrElse { return emptyList() }
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Trip(
                o.getLong("start"), o.getLong("end"), o.getInt("odoStart"), o.getInt("odoEnd"),
                o.getInt("maxSpeed"), o.getInt("avgSpeed"), o.optDouble("fuel", 0.0),
            )
        }.sortedByDescending { it.startedAt }
    }

    @Synchronized
    fun add(t: Trip) {
        val arr = if (file.exists()) runCatching { JSONArray(file.readText()) }.getOrDefault(JSONArray()) else JSONArray()
        arr.put(
            JSONObject()
                .put("start", t.startedAt).put("end", t.endedAt)
                .put("odoStart", t.startOdometerKm).put("odoEnd", t.endOdometerKm)
                .put("maxSpeed", t.maxSpeedKmh).put("avgSpeed", t.avgSpeedKmh)
                .put("fuel", t.fuelUsed)
        )
        file.writeText(arr.toString())
    }

    private fun samplesFile(startedAt: Long) = File(File(file.parentFile, "rides").apply { mkdirs() }, "$startedAt.csv")

    /** Per-ride time series as compact CSV: t_ms,speed,odometer,level,fuel_used. */
    fun saveSamples(startedAt: Long, samples: List<RideStore.Sample>) {
        if (samples.isEmpty()) return
        samplesFile(startedAt).writeText(samples.joinToString("\n") { "${it.tMs},${it.speedKmh},${it.odometerKm},${it.levelPercent},${it.fuelUsed}" })
    }

    fun loadSamples(startedAt: Long): List<RideStore.Sample> {
        val f = samplesFile(startedAt)
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { line ->
            val c = line.split(',')
            if (c.size < 5) null
            else RideStore.Sample(c[0].toLong(), c[1].toInt(), c[2].toInt(), c[3].toInt(), c[4].toDouble())
        }
    }

    fun toCsv(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        return buildString {
            appendLine("start,end,odometer_start_km,odometer_end_km,distance_km,max_speed_kmh,avg_speed_kmh,fuel_used,economy")
            all().forEach {
                appendLine(
                    listOf(
                        fmt.format(Date(it.startedAt)), fmt.format(Date(it.endedAt)), it.startOdometerKm, it.endOdometerKm,
                        it.distanceKm, it.maxSpeedKmh, it.avgSpeedKmh, "%.3f".format(Locale.US, it.fuelUsed),
                        it.economy?.let { e -> "%.1f".format(Locale.US, e) } ?: "",
                    ).joinToString(",")
                )
            }
        }
    }
}
