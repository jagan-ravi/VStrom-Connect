package com.ridelink.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class HealthMetric(val label: String, val unit: String) {
    BATTERY_VOLTAGE("Battery voltage", "V"),
    ENGINE_TEMP("Engine temp", "°C"),
}

data class HealthCheckLog(
    val id: String = UUID.randomUUID().toString(),
    val type: HealthMetric,
    val value: Double,
    val odometerKm: Int,
    val timestamp: Long = System.currentTimeMillis(),
    val notes: String = "",
    val isDemo: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
)

class HealthLogStore private constructor(context: Context) {
    private val file = File(context.filesDir, "health_logs.json")
    private val _logs = MutableStateFlow<List<HealthCheckLog>>(emptyList())
    val logs: StateFlow<List<HealthCheckLog>> = _logs.asStateFlow()
    private var allLogs: List<HealthCheckLog> = emptyList()

    init {
        load()
    }

    @Synchronized
    private fun load() {
        if (!file.exists()) {
            allLogs = emptyList()
            emit()
            return
        }
        val arr = runCatching { JSONArray(file.readText()) }.getOrElse {
            allLogs = emptyList()
            emit()
            return
        }
        allLogs = (0 until arr.length()).map { i -> decode(arr.getJSONObject(i)) }
        emit()
    }

    private fun emit() {
        _logs.value = allLogs.filter { !it.deleted }.sortedByDescending { it.timestamp }
    }

    @Synchronized
    private fun save() {
        val arr = JSONArray()
        allLogs.forEach { arr.put(encode(it)) }
        file.writeText(arr.toString())
    }

    @Synchronized
    fun allIncludingDeleted(): List<HealthCheckLog> = allLogs.toList()

    @Synchronized
    fun add(
        type: HealthMetric,
        value: Double,
        odometerKm: Int,
        notes: String = "",
        timestamp: Long = System.currentTimeMillis(),
        isDemo: Boolean = false,
    ) {
        val log = HealthCheckLog(
            type = type,
            value = value,
            odometerKm = odometerKm,
            timestamp = timestamp,
            notes = notes.trim(),
            isDemo = isDemo,
            updatedAt = System.currentTimeMillis(),
        )
        allLogs = allLogs + log
        save()
        emit()
        if (!isDemo) onChanged?.invoke()
    }

    @Synchronized
    fun delete(id: String) {
        val now = System.currentTimeMillis()
        allLogs = allLogs.map { if (it.id == id) it.copy(deleted = true, updatedAt = now) else it }
        save()
        emit()
        onChanged?.invoke()
    }

    fun latest(type: HealthMetric): HealthCheckLog? = _logs.value.firstOrNull { it.type == type }

    @Synchronized
    fun mergeRemote(remote: List<HealthCheckLog>) {
        val map = allLogs.associateBy { it.id }.toMutableMap()
        remote.forEach { r ->
            val local = map[r.id]
            if (local == null || r.updatedAt > local.updatedAt) map[r.id] = r
        }
        allLogs = map.values.toList()
        save()
        emit()
    }

    private fun encode(l: HealthCheckLog) = JSONObject()
        .put("id", l.id)
        .put("type", l.type.name)
        .put("value", l.value)
        .put("odometerKm", l.odometerKm)
        .put("timestamp", l.timestamp)
        .put("notes", l.notes)
        .put("isDemo", l.isDemo)
        .put("updatedAt", l.updatedAt)
        .put("deleted", l.deleted)

    private fun decode(o: JSONObject) = HealthCheckLog(
        id = o.getString("id"),
        type = runCatching { HealthMetric.valueOf(o.getString("type")) }.getOrDefault(HealthMetric.BATTERY_VOLTAGE),
        value = o.getDouble("value"),
        odometerKm = o.getInt("odometerKm"),
        timestamp = o.getLong("timestamp"),
        notes = o.optString("notes", ""),
        isDemo = o.optBoolean("isDemo", false),
        updatedAt = o.optLong("updatedAt", o.getLong("timestamp")),
        deleted = o.optBoolean("deleted", false),
    )

    companion object {
        @Volatile private var instance: HealthLogStore? = null
        var onChanged: (() -> Unit)? = null

        fun get(context: Context): HealthLogStore =
            instance ?: synchronized(this) {
                instance ?: HealthLogStore(context.applicationContext).also { instance = it }
            }
    }
}
