package com.ridelink.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

data class Trip(
    val startedAt: Long,
    val endedAt: Long,
    val startOdometerKm: Int,
    val endOdometerKm: Int,
    val maxSpeedKmh: Int,
    val avgSpeedKmh: Int,
    val fuelUsed: Double,
    val id: String = startedAt.toString(),
    val distanceKm: Double = (endOdometerKm - startOdometerKm).coerceAtLeast(0).toDouble(),
    val notes: String = "",
    val isDemo: Boolean = false,
    val updatedAt: Long = endedAt,
    val deleted: Boolean = false,
    val fuelEstimated: Boolean = false,
    val fuelSource: String = "",
) {
    val durationMs: Long get() = (endedAt - startedAt).coerceAtLeast(0L)
    val economy: Double? get() = if (fuelUsed > 0.01 && distanceKm > 0.05) distanceKm / fuelUsed else null
}

data class CombinedTrip(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val tripIds: List<String>,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
)

data class CombinedTripSummary(
    val combined: CombinedTrip,
    val legs: List<Trip>,
    val distanceKm: Double,
    val durationMs: Long,
    val maxSpeedKmh: Int,
    val avgSpeedKmh: Int,
    val fuelUsed: Double,
) {
    val economy: Double? get() = if (fuelUsed > 0.01 && distanceKm > 0.05) distanceKm / fuelUsed else null
}

data class RangeEstimate(
    val estimatedKm: Int,
    val fuelLitres: Double,
    val mileageKmpl: Double,
    val isBaselineEstimate: Boolean,
    val sourceLabel: String = if (isBaselineEstimate) "est." else "avg",
)

object RangeCalculator {
    const val TANK_LITRES = 12.0
    const val DEFAULT_MILEAGE_KMPL = 34.0
    const val ROLLING_WINDOW_KM = 1.0

    /**
     * Computes dynamic fuel economy over the last [ROLLING_WINDOW_KM] (1 km) of [samples].
     * Uses fractional `distanceKm` when populated, falling back to `odometerKm` for legacy 5-column CSVs.
     */
    fun last1KmMileage(samples: List<RideStore.Sample>): Double? {
        if (samples.size < 2) return null
        val useFractional = samples.last().distanceKm > 0.0
        fun distAt(i: Int) = if (useFractional) samples[i].distanceKm else samples[i].odometerKm.toDouble()

        val endIdx = samples.lastIndex
        val endDist = distAt(endIdx)
        val endFuel = samples[endIdx].fuelUsed
        var startIdx = -1
        for (i in endIdx - 1 downTo 0) {
            if (endDist - distAt(i) >= ROLLING_WINDOW_KM) {
                startIdx = i
                break
            }
        }
        if (startIdx < 0) return null
        val dKm = endDist - distAt(startIdx)
        val dFuel = endFuel - samples[startIdx].fuelUsed
        if (dKm < ROLLING_WINDOW_KM || dFuel <= 0.002) return null
        return (dKm / dFuel).coerceIn(10.0, 80.0)
    }

    fun averageMileage(trips: List<Trip>): Pair<Double, Boolean> {
        val valid = trips.filter { !it.deleted && it.distanceKm > 0.5 && it.fuelUsed > 0.01 }
        val totalKm = valid.sumOf { it.distanceKm }
        val totalFuel = valid.sumOf { it.fuelUsed }
        return if (totalKm > 1.0 && totalFuel > 0.05) {
            (totalKm / totalFuel).coerceIn(10.0, 80.0) to false
        } else {
            DEFAULT_MILEAGE_KMPL to true
        }
    }

    /**
     * Estimates remaining range using (in priority order):
     * 1. Live ride's last 1 km rolling average
     * 2. Most recent completed ride's last 1 km rolling average
     * 3. Overall average from saved trips
     * 4. V-Strom SX 34 km/l baseline
     */
    fun estimate(
        fuelBars: Int,
        trips: List<Trip>,
        liveSamples: List<RideStore.Sample> = emptyList(),
        recentTripSamples: List<RideStore.Sample> = emptyList(),
    ): RangeEstimate? {
        if (fuelBars < 0) return null
        val litres = FuelEstimator.estimateTankLitres(fuelBars)
        val liveLast1Km = last1KmMileage(liveSamples)
        val recentLast1Km = if (liveLast1Km == null) last1KmMileage(recentTripSamples) else null
        val (mileage, isBaseline, sourceLabel) = when {
            liveLast1Km != null -> Triple(liveLast1Km, false, "last 1 km")
            recentLast1Km != null -> Triple(recentLast1Km, false, "last 1 km")
            else -> {
                val (avg, baseline) = averageMileage(trips)
                Triple(avg, baseline, if (baseline) "est." else "avg")
            }
        }
        return RangeEstimate(
            estimatedKm = (litres * mileage).roundToInt(),
            fuelLitres = litres,
            mileageKmpl = mileage,
            isBaselineEstimate = isBaseline,
            sourceLabel = sourceLabel,
        )
    }
}

fun aggregateCombinedTrip(combined: CombinedTrip, tripsById: Map<String, Trip>): CombinedTripSummary {
    val legs = combined.tripIds.mapNotNull { tripsById[it] }.filter { !it.deleted }.sortedBy { it.startedAt }
    val distance = legs.sumOf { it.distanceKm }
    val duration = legs.sumOf { it.durationMs }
    val maxSpeed = legs.maxOfOrNull { it.maxSpeedKmh } ?: 0
    val fuel = legs.sumOf { it.fuelUsed }
    val weightedAvg = if (duration > 0L) {
        (legs.sumOf { it.avgSpeedKmh * it.durationMs } / duration).toInt()
    } else {
        legs.map { it.avgSpeedKmh }.average().takeIf { !it.isNaN() }?.toInt() ?: 0
    }
    return CombinedTripSummary(
        combined = combined,
        legs = legs,
        distanceKm = distance,
        durationMs = duration,
        maxSpeedKmh = maxSpeed,
        avgSpeedKmh = weightedAvg,
        fuelUsed = fuel,
    )
}

/** Reactive, offline-first JSON storage for individual trips, combined trips, and 2s ride samples. */
class TripLog(context: Context) {
    private val appContext = context.applicationContext
    private val file = File(appContext.filesDir, "trips.json")
    private val combinedFile = File(appContext.filesDir, "combined_trips.json")

    init {
        ensureLoaded(appContext, file, combinedFile)
    }

    val tripsFlow: StateFlow<List<Trip>> get() = _trips
    val combinedFlow: StateFlow<List<CombinedTrip>> get() = _combined

    fun all(): List<Trip> = _trips.value

    fun allIncludingDeleted(): List<Trip> = synchronized(lock) { allTripsCache.toList() }

    fun allCombined(): List<CombinedTrip> = _combined.value

    fun allCombinedIncludingDeleted(): List<CombinedTrip> = synchronized(lock) { allCombinedCache.toList() }

    fun add(t: Trip) {
        synchronized(lock) {
            val map = allTripsCache.associateBy { it.id }.toMutableMap()
            map[t.id] = t
            allTripsCache = map.values.toList()
            saveTrips(file)
            emitAll()
        }
        if (!t.isDemo) onChanged?.invoke()
    }

    /** Tombstones a trip and shrinks/tombstones any CombinedTrip containing it. */
    fun deleteTrip(tripId: String) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            allTripsCache = allTripsCache.map {
                if (it.id == tripId) it.copy(deleted = true, updatedAt = now) else it
            }
            allCombinedCache = allCombinedCache.map { ct ->
                if (!ct.deleted && tripId in ct.tripIds) {
                    val remaining = ct.tripIds.filterNot { it == tripId }
                    ct.copy(tripIds = remaining, deleted = remaining.isEmpty(), updatedAt = now)
                } else ct
            }
            saveTrips(file)
            saveCombined(combinedFile)
            emitAll()
        }
        onChanged?.invoke()
    }

    fun combineTrips(name: String, tripIds: List<String>, notes: String = ""): CombinedTrip? {
        val cleanIds = tripIds.distinct()
        if (cleanIds.size < 2) return null
        val now = System.currentTimeMillis()
        val combined = CombinedTrip(
            name = name.trim().ifEmpty { "Combined ride" },
            tripIds = cleanIds,
            notes = notes.trim(),
            createdAt = now,
            updatedAt = now,
        )
        synchronized(lock) {
            // Each leg belongs to at most one CombinedTrip.
            allCombinedCache = allCombinedCache.map { ct ->
                if (!ct.deleted && ct.tripIds.any { it in cleanIds }) {
                    val remaining = ct.tripIds.filterNot { it in cleanIds }
                    ct.copy(tripIds = remaining, deleted = remaining.isEmpty(), updatedAt = now)
                } else ct
            } + combined
            saveCombined(combinedFile)
            emitAll()
        }
        onChanged?.invoke()
        return combined
    }

    fun renameCombinedTrip(id: String, name: String, notes: String = "") {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            allCombinedCache = allCombinedCache.map {
                if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }, notes = notes.trim(), updatedAt = now) else it
            }
            saveCombined(combinedFile)
            emitAll()
        }
        onChanged?.invoke()
    }

    /** Deletes the CombinedTrip wrapper while keeping all member trip legs intact. */
    fun uncombineTrip(id: String) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            allCombinedCache = allCombinedCache.map {
                if (it.id == id) it.copy(deleted = true, updatedAt = now) else it
            }
            saveCombined(combinedFile)
            emitAll()
        }
        onChanged?.invoke()
    }

    fun mergeRemote(remoteTrips: List<Trip>, remoteCombined: List<CombinedTrip>) {
        synchronized(lock) {
            val tMap = allTripsCache.associateBy { it.id }.toMutableMap()
            remoteTrips.forEach { r ->
                val local = tMap[r.id]
                if (local == null || r.updatedAt > local.updatedAt) tMap[r.id] = r
            }
            allTripsCache = tMap.values.toList()

            val cMap = allCombinedCache.associateBy { it.id }.toMutableMap()
            remoteCombined.forEach { r ->
                val local = cMap[r.id]
                if (local == null || r.updatedAt > local.updatedAt) cMap[r.id] = r
            }
            allCombinedCache = cMap.values.toList()
            saveTrips(file)
            saveCombined(combinedFile)
            emitAll()
        }
    }

    private fun samplesFile(startedAt: Long) =
        File(File(file.parentFile, "rides").apply { mkdirs() }, "$startedAt.csv")

    /** Per-ride time series as compact CSV: t_ms,speed,odometer,level,fuel_used,distance_km,engine_temp_c. */
    fun saveSamples(startedAt: Long, samples: List<RideStore.Sample>) {
        if (samples.isEmpty()) return
        samplesFile(startedAt).writeText(
            samples.joinToString("\n") {
                "${it.tMs},${it.speedKmh},${it.odometerKm},${it.levelPercent},${it.fuelUsed},${it.distanceKm},${it.engineTempC ?: ""}"
            }
        )
    }

    fun loadSamples(startedAt: Long): List<RideStore.Sample> {
        val f = samplesFile(startedAt)
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { line ->
            val c = line.split(',')
            if (c.size < 5) null
            else RideStore.Sample(
                tMs = c[0].toLong(),
                speedKmh = c[1].toInt(),
                odometerKm = c[2].toInt(),
                levelPercent = c[3].toInt(),
                fuelUsed = c[4].toDouble(),
                distanceKm = c.getOrNull(5)?.toDoubleOrNull() ?: 0.0,
                engineTempC = c.getOrNull(6)?.toIntOrNull(),
            )
        }
    }

    fun toCsv(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        return buildString {
            appendLine("id,start,end,odometer_start_km,odometer_end_km,distance_km,max_speed_kmh,avg_speed_kmh,fuel_used,economy,notes")
            all().forEach {
                appendLine(
                    listOf(
                        it.id,
                        fmt.format(Date(it.startedAt)),
                        fmt.format(Date(it.endedAt)),
                        it.startOdometerKm,
                        it.endOdometerKm,
                        "%.1f".format(Locale.US, it.distanceKm),
                        it.maxSpeedKmh,
                        it.avgSpeedKmh,
                        "%.3f".format(Locale.US, it.fuelUsed),
                        it.economy?.let { e -> "%.1f".format(Locale.US, e) } ?: "",
                        it.notes.replace(',', ' '),
                    ).joinToString(",")
                )
            }
        }
    }

    companion object {
        private val lock = Any()
        private var loaded = false
        private var allTripsCache: List<Trip> = emptyList()
        private var allCombinedCache: List<CombinedTrip> = emptyList()
        private val _trips = MutableStateFlow<List<Trip>>(emptyList())
        private val _combined = MutableStateFlow<List<CombinedTrip>>(emptyList())
        var onChanged: (() -> Unit)? = null

        private fun ensureLoaded(context: Context, file: File, combinedFile: File) {
            synchronized(lock) {
                if (loaded) return
                allTripsCache = if (file.exists()) {
                    runCatching { JSONArray(file.readText()) }.getOrNull()?.let { arr ->
                        (0 until arr.length()).map { i -> decodeTrip(arr.getJSONObject(i)) }
                    } ?: emptyList()
                } else emptyList()
                allCombinedCache = if (combinedFile.exists()) {
                    runCatching { JSONArray(combinedFile.readText()) }.getOrNull()?.let { arr ->
                        (0 until arr.length()).map { i -> decodeCombined(arr.getJSONObject(i)) }
                    } ?: emptyList()
                } else emptyList()
                loaded = true
                emitAll()
            }
        }

        private fun emitAll() {
            _trips.value = allTripsCache.filter { !it.deleted }.sortedByDescending { it.startedAt }
            _combined.value = allCombinedCache.filter { !it.deleted }.sortedByDescending { it.createdAt }
        }

        private fun saveTrips(file: File) {
            val arr = JSONArray()
            allTripsCache.forEach { t ->
                arr.put(
                    JSONObject()
                        .put("id", t.id)
                        .put("start", t.startedAt)
                        .put("end", t.endedAt)
                        .put("odoStart", t.startOdometerKm)
                        .put("odoEnd", t.endOdometerKm)
                        .put("distanceKm", t.distanceKm)
                        .put("maxSpeed", t.maxSpeedKmh)
                        .put("avgSpeed", t.avgSpeedKmh)
                        .put("fuel", t.fuelUsed)
                        .put("notes", t.notes)
                        .put("isDemo", t.isDemo)
                        .put("updatedAt", t.updatedAt)
                        .put("deleted", t.deleted)
                        .put("fuelEstimated", t.fuelEstimated)
                        .put("fuelSource", t.fuelSource)
                )
            }
            file.writeText(arr.toString())
        }

        private fun saveCombined(file: File) {
            val arr = JSONArray()
            allCombinedCache.forEach { c ->
                val ids = JSONArray()
                c.tripIds.forEach { ids.put(it) }
                arr.put(
                    JSONObject()
                        .put("id", c.id)
                        .put("name", c.name)
                        .put("tripIds", ids)
                        .put("notes", c.notes)
                        .put("createdAt", c.createdAt)
                        .put("updatedAt", c.updatedAt)
                        .put("deleted", c.deleted)
                )
            }
            file.writeText(arr.toString())
        }

        private fun decodeTrip(o: JSONObject): Trip {
            val start = o.getLong("start")
            val end = o.getLong("end")
            val odoStart = o.getInt("odoStart")
            val odoEnd = o.getInt("odoEnd")
            return Trip(
                id = o.optString("id", start.toString()).ifEmpty { start.toString() },
                startedAt = start,
                endedAt = end,
                startOdometerKm = odoStart,
                endOdometerKm = odoEnd,
                distanceKm = if (o.has("distanceKm")) o.optDouble("distanceKm", 0.0) else (odoEnd - odoStart).coerceAtLeast(0).toDouble(),
                maxSpeedKmh = o.getInt("maxSpeed"),
                avgSpeedKmh = o.getInt("avgSpeed"),
                fuelUsed = o.optDouble("fuel", 0.0),
                notes = o.optString("notes", ""),
                isDemo = o.optBoolean("isDemo", false),
                updatedAt = o.optLong("updatedAt", end),
                deleted = o.optBoolean("deleted", false),
                fuelEstimated = o.optBoolean("fuelEstimated", false),
                fuelSource = o.optString("fuelSource", ""),
            )
        }

        private fun decodeCombined(o: JSONObject): CombinedTrip {
            val ids = o.optJSONArray("tripIds") ?: JSONArray()
            return CombinedTrip(
                id = o.getString("id"),
                name = o.getString("name"),
                tripIds = (0 until ids.length()).map { ids.getString(it) },
                notes = o.optString("notes", ""),
                createdAt = o.getLong("createdAt"),
                updatedAt = o.optLong("updatedAt", o.getLong("createdAt")),
                deleted = o.optBoolean("deleted", false),
            )
        }
    }
}
