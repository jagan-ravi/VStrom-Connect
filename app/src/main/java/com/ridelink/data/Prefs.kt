package com.ridelink.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

class Prefs(context: Context) {
    private val p: SharedPreferences = context.getSharedPreferences("ridelink", Context.MODE_PRIVATE)

    var riderName: String
        get() = p.getString("rider_name", "Rider")!!
        set(v) = p.edit { putString("rider_name", v) }

    /** 0 disables the cluster's over-speed warning. */
    var speedAlertKmh: Int
        get() = p.getInt("speed_alert", 0)
        set(v) = p.edit { putInt("speed_alert", v) }

    var deviceAddress: String?
        get() = p.getString("device_address", null)
        set(v) = p.edit { putString("device_address", v) }

    var deviceName: String?
        get() = p.getString("device_name", null)
        set(v) = p.edit { putString("device_name", v) }

    /** Address of the last cluster we sent a rider-name 'F' (first pairing) frame to. */
    var pairedAddress: String?
        get() = p.getString("paired_address", null)
        set(v) = p.edit { putString("paired_address", v) }

    var forwardCalls: Boolean
        get() = p.getBoolean("forward_calls", true)
        set(v) = p.edit { putBoolean("forward_calls", v) }

    var forwardMessages: Boolean
        get() = p.getBoolean("forward_messages", true)
        set(v) = p.edit { putBoolean("forward_messages", v) }

    var forwardNavigation: Boolean
        get() = p.getBoolean("forward_navigation", true)
        set(v) = p.edit { putBoolean("forward_navigation", v) }

    var voiceAlerts: Boolean
        get() = p.getBoolean("voice_alerts", true)
        set(v) = p.edit { putBoolean("voice_alerts", v) }

    var nextServiceKm: Int
        get() = p.getInt("next_service_km", 0)
        set(v) = p.edit { putInt("next_service_km", v) }

    var lastOdometerKm: Int
        get() = p.getInt("last_odometer", 0)
        set(v) = p.edit { putInt("last_odometer", v) }

    /** -1 = no cluster reading received yet. */
    var lastFuelBars: Int
        get() = p.getInt("last_fuel_bars", -1)
        set(v) = p.edit { putInt("last_fuel_bars", v) }

    /** -1 = no live cluster engine temp received yet. */
    var lastEngineTempC: Int
        get() = p.getInt("last_engine_temp_c", -1)
        set(v) = p.edit { putInt("last_engine_temp_c", v) }

    var parkedLat: Double?
        get() = p.getString("parked_lat", null)?.toDoubleOrNull()
        set(v) = p.edit { putString("parked_lat", v?.toString()) }

    var parkedLon: Double?
        get() = p.getString("parked_lon", null)?.toDoubleOrNull()
        set(v) = p.edit { putString("parked_lon", v?.toString()) }

    var parkedAt: Long
        get() = p.getLong("parked_at", 0)
        set(v) = p.edit { putLong("parked_at", v) }

    var lastSyncedAt: Long
        get() = p.getLong("last_synced_at", 0)
        set(v) = p.edit { putLong("last_synced_at", v) }

    var profileUpdatedAt: Long
        get() = p.getLong("profile_updated_at", 0)
        set(v) = p.edit { putLong("profile_updated_at", v) }

    fun touchProfile() {
        profileUpdatedAt = System.currentTimeMillis()
    }

    fun getNotifiedLevel(itemId: String): String? = p.getString("notified_$itemId", null)

    fun setNotifiedLevel(itemId: String, level: String) = p.edit { putString("notified_$itemId", level) }

    fun clearNotifiedLevel(itemId: String) = p.edit { remove("notified_$itemId") }
}
