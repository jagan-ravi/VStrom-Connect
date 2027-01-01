package com.ridelink.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class FuelRefillEvent(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: Long,
    val odometerKm: Int,
    val barsBefore: Int,
    val barsAfter: Int,
    val estimatedLitresAdded: Double,
    val distanceSincePrevAnchorKm: Double = 0.0,
    val estimatedFuelSincePrevAnchorL: Double = 0.0,
    val isFullTank: Boolean = barsAfter == 6,
    val autoDetected: Boolean = true,
    val actualLitresAdded: Double? = null,
    val notes: String = "",
) {
    /** True tank-to-tank mileage when the rider enters exact pump litres filled. */
    val tankToTankKmpl: Double?
        get() {
            val actual = actualLitresAdded ?: return null
            return if (actual > 0.1 && distanceSincePrevAnchorKm > 5.0) {
                (distanceSincePrevAnchorKm / actual).coerceIn(10.0, 80.0)
            } else null
        }
}

/** Reactive, local JSON store for auto-detected and manually logged fuel refills. */
class FuelRefillStore private constructor(context: Context) {
    private val file = File(context.applicationContext.filesDir, "refills.json")
    private val _refills = MutableStateFlow<List<FuelRefillEvent>>(emptyList())
    val refills: StateFlow<List<FuelRefillEvent>> = _refills.asStateFlow()

    init {
        _refills.value = load()
    }

    fun all(): List<FuelRefillEvent> = _refills.value

    fun add(event: FuelRefillEvent) {
        synchronized(this) {
            val next = (listOf(event) + _refills.value.filterNot { it.id == event.id })
                .sortedByDescending { it.timestamp }
            _refills.value = next
            save(next)
        }
    }

    fun updateActualLitres(id: String, actualLitres: Double?, notes: String) {
        synchronized(this) {
            val next = _refills.value.map {
                if (it.id == id) it.copy(actualLitresAdded = actualLitres, notes = notes.trim()) else it
            }
            _refills.value = next
            save(next)
        }
    }

    fun delete(id: String) {
        synchronized(this) {
            val next = _refills.value.filterNot { it.id == id }
            _refills.value = next
            save(next)
        }
    }

    private fun load(): List<FuelRefillEvent> {
        if (!file.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { i -> decode(arr.getJSONObject(i)) }
                .sortedByDescending { it.timestamp }
        }.getOrDefault(emptyList())
    }

    private fun save(list: List<FuelRefillEvent>) {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("timestamp", e.timestamp)
                    .put("odometerKm", e.odometerKm)
                    .put("barsBefore", e.barsBefore)
                    .put("barsAfter", e.barsAfter)
                    .put("estLitres", e.estimatedLitresAdded)
                    .put("distSincePrevKm", e.distanceSincePrevAnchorKm)
                    .put("estFuelSincePrevL", e.estimatedFuelSincePrevAnchorL)
                    .put("isFullTank", e.isFullTank)
                    .put("autoDetected", e.autoDetected)
                    .apply { e.actualLitresAdded?.let { put("actualLitres", it) } }
                    .put("notes", e.notes)
            )
        }
        file.writeText(arr.toString())
    }

    private fun decode(o: JSONObject): FuelRefillEvent = FuelRefillEvent(
        id = o.getString("id"),
        timestamp = o.getLong("timestamp"),
        odometerKm = o.optInt("odometerKm", 0),
        barsBefore = o.optInt("barsBefore", -1),
        barsAfter = o.optInt("barsAfter", 0),
        estimatedLitresAdded = o.optDouble("estLitres", 0.0),
        distanceSincePrevAnchorKm = o.optDouble("distSincePrevKm", 0.0),
        estimatedFuelSincePrevAnchorL = o.optDouble("estFuelSincePrevL", 0.0),
        isFullTank = o.optBoolean("isFullTank", false),
        autoDetected = o.optBoolean("autoDetected", true),
        actualLitresAdded = if (o.has("actualLitres")) o.optDouble("actualLitres") else null,
        notes = o.optString("notes", ""),
    )

    companion object {
        @Volatile private var instance: FuelRefillStore? = null
        fun get(context: Context): FuelRefillStore =
            instance ?: synchronized(this) {
                instance ?: FuelRefillStore(context).also { instance = it }
            }
    }
}
