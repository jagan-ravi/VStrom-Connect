package com.ridelink.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

enum class ServiceCategory(val label: String) {
    PERIODIC("Periodic"),
    FLUID_FILTER("Oil & Filters"),
    IGNITION("Ignition"),
    BRAKES("Brakes"),
    DRIVETRAIN("Chain & Drive"),
    CUSTOM("Part / Custom"),
}

data class ServiceItem(
    val id: String,
    val name: String,
    val category: ServiceCategory,
    val intervalKm: Int?,
    val intervalDays: Int?,
    val firstIntervalKm: Int? = null,
    val firstIntervalDays: Int? = null,
    val soonThresholdKm: Int = 500,
    val soonThresholdDays: Int = 14,
    val lastDoneOdometerKm: Int? = null,
    val lastDoneAt: Long? = null,
    val notes: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
)

data class ServiceRecord(
    val id: String = UUID.randomUUID().toString(),
    val itemId: String,
    val itemName: String,
    val category: ServiceCategory,
    val action: String,
    val odometerKm: Int,
    val timestamp: Long,
    val cost: Double? = null,
    val notes: String = "",
    val isDemo: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
)

enum class ServiceUrgency {
    NEEDS_BASELINE,
    OK,
    DUE_SOON,
    OVERDUE,
}

data class ServiceStatus(
    val item: ServiceItem,
    val nextDueKm: Int?,
    val nextDueAt: Long?,
    val kmRemaining: Int?,
    val daysRemaining: Int?,
    val urgency: ServiceUrgency,
    val progress: Float,
)

/** Official-aligned maintenance defaults for Suzuki V-Strom SX 250 (SOCS). */
object ServiceDefaults {
    const val ID_PERIODIC = "periodic"
    const val ID_ENGINE_OIL = "engine_oil"
    const val ID_OIL_FILTER = "oil_filter"
    const val ID_AIR_FILTER = "air_filter"
    const val ID_SPARK_PLUG = "spark_plug"
    const val ID_BRAKE_FRONT = "brake_pad_front"
    const val ID_BRAKE_REAR = "brake_pad_rear"
    const val ID_CHAIN_LUBE = "chain_lube"

    fun items(now: Long = System.currentTimeMillis()): List<ServiceItem> = listOf(
        ServiceItem(
            id = ID_PERIODIC,
            name = "Periodic Service",
            category = ServiceCategory.PERIODIC,
            intervalKm = 5_000,
            intervalDays = 180,
            firstIntervalKm = 1_000,
            firstIntervalDays = 30,
            soonThresholdKm = 500,
            soonThresholdDays = 14,
            notes = "General inspection, fasteners, cables, chain slack & brake check",
            updatedAt = now,
        ),
        ServiceItem(
            id = ID_ENGINE_OIL,
            name = "Engine Oil",
            category = ServiceCategory.FLUID_FILTER,
            intervalKm = 5_000,
            intervalDays = 180,
            firstIntervalKm = 1_000,
            firstIntervalDays = 30,
            soonThresholdKm = 500,
            soonThresholdDays = 14,
            notes = "Suzuki Ecstar 10W-40 JASO MA2 / API SN (~1.2 L)",
            updatedAt = now,
        ),
        ServiceItem(
            id = ID_OIL_FILTER,
            name = "Oil Filter",
            category = ServiceCategory.FLUID_FILTER,
            intervalKm = 10_000,
            intervalDays = 365,
            firstIntervalKm = 1_000,
            firstIntervalDays = 30,
            soonThresholdKm = 500,
            soonThresholdDays = 14,
            notes = "Replace at 1st service, then every alternate oil change",
            updatedAt = now,
        ),
        ServiceItem(
            id = ID_AIR_FILTER,
            name = "Air Filter",
            category = ServiceCategory.FLUID_FILTER,
            intervalKm = 12_000,
            intervalDays = 365,
            soonThresholdKm = 500,
            soonThresholdDays = 14,
            notes = "Clean every 5,000 km; replace earlier in dusty riding",
            updatedAt = now,
        ),
        ServiceItem(
            id = ID_SPARK_PLUG,
            name = "Spark Plug",
            category = ServiceCategory.IGNITION,
            intervalKm = 12_000,
            intervalDays = 365,
            soonThresholdKm = 500,
            soonThresholdDays = 14,
            notes = "Inspect electrode gap every 5,000 km",
            updatedAt = now,
        ),
        ServiceItem(
            id = ID_BRAKE_FRONT,
            name = "Brake Pads — Front",
            category = ServiceCategory.BRAKES,
            intervalKm = 15_000,
            intervalDays = null,
            soonThresholdKm = 1_000,
            soonThresholdDays = 14,
            notes = "Inspect wear indicator every 5,000 km; interval varies by riding style",
            updatedAt = now,
        ),
        ServiceItem(
            id = ID_BRAKE_REAR,
            name = "Brake Pads — Rear",
            category = ServiceCategory.BRAKES,
            intervalKm = 15_000,
            intervalDays = null,
            soonThresholdKm = 1_000,
            soonThresholdDays = 14,
            notes = "Inspect wear indicator every 5,000 km; interval varies by riding style",
            updatedAt = now,
        ),
        ServiceItem(
            id = ID_CHAIN_LUBE,
            name = "Chain Lube & Clean",
            category = ServiceCategory.DRIVETRAIN,
            intervalKm = 500,
            intervalDays = 30,
            soonThresholdKm = 50,
            soonThresholdDays = 3,
            notes = "Clean & lube every 400–500 km (sooner after rain or muddy trails)",
            updatedAt = now,
        ),
    )
}

object ServiceEvaluator {
    private const val DAY_MS = 86_400_000L

    fun evaluate(item: ServiceItem, currentOdoKm: Int, nowMs: Long): ServiceStatus {
        val lastKm = item.lastDoneOdometerKm
        val lastAt = item.lastDoneAt
        if (lastKm == null && lastAt == null) {
            return ServiceStatus(item, null, null, null, null, ServiceUrgency.NEEDS_BASELINE, 0f)
        }

        val useFirst = lastKm == 0 && item.firstIntervalKm != null
        val effectiveKm = if (useFirst) item.firstIntervalKm else item.intervalKm
        val effectiveDays = if (lastKm == 0 && item.firstIntervalDays != null) item.firstIntervalDays else item.intervalDays

        val nextDueKm = if (lastKm != null && effectiveKm != null) lastKm + effectiveKm else null
        val nextDueAt = if (lastAt != null && effectiveDays != null) lastAt + effectiveDays * DAY_MS else null

        val kmRemaining = if (nextDueKm != null && currentOdoKm > 0) nextDueKm - currentOdoKm else null
        val daysRemaining = if (nextDueAt != null) ((nextDueAt - nowMs) / DAY_MS).toInt() else null

        val kmProgress = if (nextDueKm != null && effectiveKm != null && effectiveKm > 0 && lastKm != null && currentOdoKm > 0) {
            ((currentOdoKm - lastKm).toFloat() / effectiveKm).coerceIn(0f, 1f)
        } else 0f
        val timeProgress = if (nextDueAt != null && effectiveDays != null && effectiveDays > 0 && lastAt != null) {
            ((nowMs - lastAt).toFloat() / (effectiveDays * DAY_MS)).coerceIn(0f, 1f)
        } else 0f

        val overdue = (kmRemaining != null && kmRemaining <= 0) || (daysRemaining != null && daysRemaining <= 0)
        val dueSoon = (kmRemaining != null && kmRemaining <= item.soonThresholdKm) ||
            (daysRemaining != null && daysRemaining <= item.soonThresholdDays)
        val urgency = when {
            overdue -> ServiceUrgency.OVERDUE
            dueSoon -> ServiceUrgency.DUE_SOON
            else -> ServiceUrgency.OK
        }

        return ServiceStatus(
            item = item,
            nextDueKm = nextDueKm,
            nextDueAt = nextDueAt,
            kmRemaining = kmRemaining,
            daysRemaining = daysRemaining,
            urgency = urgency,
            progress = maxOf(kmProgress, timeProgress),
        )
    }

    /** Primary workshop service milestone (Periodic Service, else most urgent non-drivetrain item). */
    fun nextWorkshopService(statuses: List<ServiceStatus>): ServiceStatus? {
        val workshop = statuses.filter { it.item.category != ServiceCategory.DRIVETRAIN }
        return workshop.firstOrNull { it.item.id == ServiceDefaults.ID_PERIODIC }
            ?: workshop.minByOrNull { urgencyRank(it.urgency) }
    }

    fun chainLubeStatus(statuses: List<ServiceStatus>): ServiceStatus? =
        statuses.firstOrNull { it.item.id == ServiceDefaults.ID_CHAIN_LUBE }

    /**
     * Workshop items (excluding short-cycle chain lube) that are overdue, due soon, or due
     * at/before the upcoming periodic service milestone.
     */
    fun pendingForUpcomingService(statuses: List<ServiceStatus>): List<ServiceStatus> {
        val periodic = statuses.firstOrNull { it.item.id == ServiceDefaults.ID_PERIODIC }
        val milestoneKm = periodic?.nextDueKm
        val milestoneAt = periodic?.nextDueAt
        return statuses.filter { st ->
            if (st.item.category == ServiceCategory.DRIVETRAIN) return@filter false
            if (st.item.id == ServiceDefaults.ID_PERIODIC) return@filter false
            if (st.urgency == ServiceUrgency.OVERDUE || st.urgency == ServiceUrgency.DUE_SOON) return@filter true
            val dueByKm = milestoneKm != null && st.nextDueKm != null && st.nextDueKm <= milestoneKm + 1_000
            val dueByTime = milestoneAt != null && st.nextDueAt != null && st.nextDueAt <= milestoneAt + 14 * DAY_MS
            dueByKm || dueByTime
        }.sortedWith(compareBy({ urgencyRank(it.urgency) }, { it.kmRemaining ?: Int.MAX_VALUE }))
    }

    private fun urgencyRank(u: ServiceUrgency) = when (u) {
        ServiceUrgency.OVERDUE -> 0
        ServiceUrgency.DUE_SOON -> 1
        ServiceUrgency.OK -> 2
        ServiceUrgency.NEEDS_BASELINE -> 3
    }
}

class MaintenanceStore private constructor(private val context: Context) {
    private val file = File(context.filesDir, "maintenance.json")
    private val _items = MutableStateFlow<List<ServiceItem>>(emptyList())
    val items: StateFlow<List<ServiceItem>> = _items.asStateFlow()

    private val _records = MutableStateFlow<List<ServiceRecord>>(emptyList())
    val records: StateFlow<List<ServiceRecord>> = _records.asStateFlow()

    private var allItems: List<ServiceItem> = emptyList()
    private var allRecords: List<ServiceRecord> = emptyList()

    init {
        load()
    }

    @Synchronized
    private fun load() {
        if (!file.exists()) {
            allItems = ServiceDefaults.items()
            allRecords = emptyList()
            // Migrate legacy single nextServiceKm preference if present.
            val prefs = Prefs(context)
            if (prefs.nextServiceKm > 0) {
                val periodic = allItems.first { it.id == ServiceDefaults.ID_PERIODIC }
                val inferredLast = (prefs.nextServiceKm - (periodic.intervalKm ?: 5_000)).coerceAtLeast(0)
                allItems = allItems.map {
                    if (it.id == ServiceDefaults.ID_PERIODIC) it.copy(lastDoneOdometerKm = inferredLast, lastDoneAt = System.currentTimeMillis())
                    else it
                }
            }
            save()
            emit()
            return
        }
        val root = runCatching { JSONObject(file.readText()) }.getOrElse {
            allItems = ServiceDefaults.items()
            allRecords = emptyList()
            emit()
            return
        }
        val itemArr = root.optJSONArray("items") ?: JSONArray()
        allItems = (0 until itemArr.length()).map { i -> decodeItem(itemArr.getJSONObject(i)) }
        if (allItems.isEmpty()) allItems = ServiceDefaults.items()

        val recArr = root.optJSONArray("records") ?: JSONArray()
        allRecords = (0 until recArr.length()).map { i -> decodeRecord(recArr.getJSONObject(i)) }
        emit()
    }

    private fun emit() {
        _items.value = allItems.filter { !it.deleted }.sortedBy { it.category.ordinal }
        _records.value = allRecords.filter { !it.deleted }.sortedByDescending { it.timestamp }
    }

    @Synchronized
    private fun save() {
        val root = JSONObject()
        val iArr = JSONArray()
        allItems.forEach { iArr.put(encodeItem(it)) }
        val rArr = JSONArray()
        allRecords.forEach { rArr.put(encodeRecord(it)) }
        root.put("items", iArr).put("records", rArr)
        file.writeText(root.toString())
    }

    @Synchronized
    fun allItemsIncludingDeleted(): List<ServiceItem> = allItems.toList()

    @Synchronized
    fun allRecordsIncludingDeleted(): List<ServiceRecord> = allRecords.toList()

    @Synchronized
    fun setBaselineForAll(odometerKm: Int, timestamp: Long = System.currentTimeMillis()) {
        val now = System.currentTimeMillis()
        allItems = allItems.map { item ->
            if (!item.deleted && item.lastDoneOdometerKm == null && item.lastDoneAt == null) {
                item.copy(lastDoneOdometerKm = odometerKm, lastDoneAt = timestamp, updatedAt = now)
            } else item
        }
        save()
        emit()
        onChanged?.invoke()
    }

    @Synchronized
    fun markDone(
        itemId: String,
        action: String,
        odometerKm: Int,
        timestamp: Long = System.currentTimeMillis(),
        cost: Double? = null,
        notes: String = "",
        isDemo: Boolean = false,
        updateItemBaseline: Boolean = true,
    ) {
        val item = allItems.firstOrNull { it.id == itemId } ?: return
        val now = System.currentTimeMillis()
        val record = ServiceRecord(
            itemId = item.id,
            itemName = item.name,
            category = item.category,
            action = action,
            odometerKm = odometerKm,
            timestamp = timestamp,
            cost = cost,
            notes = notes,
            isDemo = isDemo,
            updatedAt = now,
        )
        allRecords = allRecords + record
        if (updateItemBaseline) {
            allItems = allItems.map {
                if (it.id == itemId) {
                    it.copy(lastDoneOdometerKm = odometerKm, lastDoneAt = timestamp, updatedAt = now)
                } else it
            }
            Prefs(context).clearNotifiedLevel(itemId)
        }
        save()
        emit()
        if (!isDemo) onChanged?.invoke()
    }

    @Synchronized
    fun addCustomItem(
        name: String,
        category: ServiceCategory,
        intervalKm: Int?,
        intervalDays: Int?,
        notes: String,
        lastDoneOdometerKm: Int?,
        lastDoneAt: Long?,
    ): ServiceItem {
        val now = System.currentTimeMillis()
        val item = ServiceItem(
            id = UUID.randomUUID().toString(),
            name = name.trim(),
            category = category,
            intervalKm = intervalKm,
            intervalDays = intervalDays,
            soonThresholdKm = if (category == ServiceCategory.DRIVETRAIN) 50 else 500,
            soonThresholdDays = if (category == ServiceCategory.DRIVETRAIN) 3 else 14,
            lastDoneOdometerKm = lastDoneOdometerKm,
            lastDoneAt = lastDoneAt,
            notes = notes.trim(),
            updatedAt = now,
        )
        allItems = allItems + item
        save()
        emit()
        onChanged?.invoke()
        return item
    }

    @Synchronized
    fun updateItem(
        itemId: String,
        intervalKm: Int?,
        intervalDays: Int?,
        notes: String,
        lastDoneOdometerKm: Int?,
        lastDoneAt: Long?,
    ) {
        val now = System.currentTimeMillis()
        allItems = allItems.map {
            if (it.id == itemId) {
                it.copy(
                    intervalKm = intervalKm,
                    intervalDays = intervalDays,
                    notes = notes,
                    lastDoneOdometerKm = lastDoneOdometerKm,
                    lastDoneAt = lastDoneAt,
                    updatedAt = now,
                )
            } else it
        }
        Prefs(context).clearNotifiedLevel(itemId)
        save()
        emit()
        onChanged?.invoke()
    }

    @Synchronized
    fun deleteRecord(recordId: String) {
        val now = System.currentTimeMillis()
        allRecords = allRecords.map { if (it.id == recordId) it.copy(deleted = true, updatedAt = now) else it }
        save()
        emit()
        onChanged?.invoke()
    }

    @Synchronized
    fun mergeRemote(remoteItems: List<ServiceItem>, remoteRecords: List<ServiceRecord>) {
        val itemMap = allItems.associateBy { it.id }.toMutableMap()
        remoteItems.forEach { r ->
            val local = itemMap[r.id]
            if (local == null || r.updatedAt > local.updatedAt) itemMap[r.id] = r
        }
        allItems = itemMap.values.toList()

        val recMap = allRecords.associateBy { it.id }.toMutableMap()
        remoteRecords.forEach { r ->
            val local = recMap[r.id]
            if (local == null || r.updatedAt > local.updatedAt) recMap[r.id] = r
        }
        allRecords = recMap.values.toList()
        save()
        emit()
    }

    private fun encodeItem(i: ServiceItem) = JSONObject()
        .put("id", i.id)
        .put("name", i.name)
        .put("category", i.category.name)
        .put("intervalKm", i.intervalKm ?: JSONObject.NULL)
        .put("intervalDays", i.intervalDays ?: JSONObject.NULL)
        .put("firstIntervalKm", i.firstIntervalKm ?: JSONObject.NULL)
        .put("firstIntervalDays", i.firstIntervalDays ?: JSONObject.NULL)
        .put("soonThresholdKm", i.soonThresholdKm)
        .put("soonThresholdDays", i.soonThresholdDays)
        .put("lastDoneOdometerKm", i.lastDoneOdometerKm ?: JSONObject.NULL)
        .put("lastDoneAt", i.lastDoneAt ?: JSONObject.NULL)
        .put("notes", i.notes)
        .put("updatedAt", i.updatedAt)
        .put("deleted", i.deleted)

    private fun decodeItem(o: JSONObject) = ServiceItem(
        id = o.getString("id"),
        name = o.getString("name"),
        category = runCatching { ServiceCategory.valueOf(o.getString("category")) }.getOrDefault(ServiceCategory.CUSTOM),
        intervalKm = o.optIntOrNull("intervalKm"),
        intervalDays = o.optIntOrNull("intervalDays"),
        firstIntervalKm = o.optIntOrNull("firstIntervalKm"),
        firstIntervalDays = o.optIntOrNull("firstIntervalDays"),
        soonThresholdKm = o.optInt("soonThresholdKm", 500),
        soonThresholdDays = o.optInt("soonThresholdDays", 14),
        lastDoneOdometerKm = o.optIntOrNull("lastDoneOdometerKm"),
        lastDoneAt = o.optLongOrNull("lastDoneAt"),
        notes = o.optString("notes", ""),
        updatedAt = o.optLong("updatedAt", 0L),
        deleted = o.optBoolean("deleted", false),
    )

    private fun encodeRecord(r: ServiceRecord) = JSONObject()
        .put("id", r.id)
        .put("itemId", r.itemId)
        .put("itemName", r.itemName)
        .put("category", r.category.name)
        .put("action", r.action)
        .put("odometerKm", r.odometerKm)
        .put("timestamp", r.timestamp)
        .put("cost", r.cost ?: JSONObject.NULL)
        .put("notes", r.notes)
        .put("isDemo", r.isDemo)
        .put("updatedAt", r.updatedAt)
        .put("deleted", r.deleted)

    private fun decodeRecord(o: JSONObject) = ServiceRecord(
        id = o.getString("id"),
        itemId = o.getString("itemId"),
        itemName = o.getString("itemName"),
        category = runCatching { ServiceCategory.valueOf(o.getString("category")) }.getOrDefault(ServiceCategory.CUSTOM),
        action = o.optString("action", "Serviced"),
        odometerKm = o.getInt("odometerKm"),
        timestamp = o.getLong("timestamp"),
        cost = if (o.isNull("cost")) null else o.optDouble("cost"),
        notes = o.optString("notes", ""),
        isDemo = o.optBoolean("isDemo", false),
        updatedAt = o.optLong("updatedAt", o.getLong("timestamp")),
        deleted = o.optBoolean("deleted", false),
    )

    companion object {
        @Volatile private var instance: MaintenanceStore? = null
        var onChanged: (() -> Unit)? = null

        fun get(context: Context): MaintenanceStore =
            instance ?: synchronized(this) {
                instance ?: MaintenanceStore(context.applicationContext).also { instance = it }
            }
    }
}

private fun JSONObject.optIntOrNull(key: String): Int? = if (!has(key) || isNull(key)) null else optInt(key)
private fun JSONObject.optLongOrNull(key: String): Long? = if (!has(key) || isNull(key)) null else optLong(key)
