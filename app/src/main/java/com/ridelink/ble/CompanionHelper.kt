package com.ridelink.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.ObservingDevicePresenceRequest
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.ridelink.data.Prefs
import java.util.regex.Pattern

/**
 * Android 12+ (API 31–36) CompanionDeviceManager integration for low-battery,
 * OS-managed BLE presence observation of the V-Strom SX cluster.
 */
object CompanionHelper {
    private const val TAG = "CompanionHelper"

    /** Matches `Model.looksLikeCluster`: 12 chars where chars 1..4 are `"BM01"`. */
    val CLUSTER_NAME_REGEX: Regex = Regex("^.BM01.{7}$")
    private val CLUSTER_NAME_PATTERN: Pattern = Pattern.compile(CLUSTER_NAME_REGEX.pattern)

    data class AssociatedCluster(
        val associationId: Int,
        val address: String,
        val name: String,
    )

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    @RequiresApi(Build.VERSION_CODES.S)
    private fun manager(context: Context): CompanionDeviceManager? =
        context.getSystemService(CompanionDeviceManager::class.java)

    /** True when the OS is actively configured to wake Stromrider for the saved bike. */
    fun isObservingActive(context: Context): Boolean {
        if (!isSupported()) return false
        val prefs = Prefs(context)
        if (!prefs.autoConnectEnabled || prefs.deviceAddress == null) return false
        return isAssociated(context)
    }

    /** True when the saved bike already has a Companion Device association in Android OS. */
    fun isAssociated(context: Context): Boolean {
        if (!isSupported()) return false
        val prefs = Prefs(context)
        val mac = prefs.deviceAddress ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            resolveAssociation(context, prefs.companionAssociationId, mac) != null
        } else {
            hasLegacyAssociation(context, mac)
        }
    }

    /**
     * Launches the Android system Companion Device picker for a V-Strom SX cluster.
     * Pass [deviceAddress] to bind directly to an already-discovered bike, or `null` to scan.
     */
    fun associate(
        context: Context,
        deviceAddress: String? = null,
        onIntentSender: (IntentSender) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (!isSupported()) {
            onError("OS auto-connect requires Android 12 or newer.")
            return
        }
        val cdm = manager(context) ?: run {
            onError("Companion Device Manager unavailable on this device.")
            return
        }
        val filterBuilder = BluetoothLeDeviceFilter.Builder()
        if (deviceAddress != null) {
            runCatching {
                filterBuilder.setScanFilter(ScanFilter.Builder().setDeviceAddress(deviceAddress).build())
            }.onFailure {
                onError("Invalid Bluetooth address.")
                return
            }
        } else {
            filterBuilder.setNamePattern(CLUSTER_NAME_PATTERN)
        }
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filterBuilder.build())
            .setSingleDevice(deviceAddress != null)
            .build()

        val callback = object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) {
                onIntentSender(intentSender)
            }

            @Deprecated("API < 33")
            override fun onDeviceFound(chooserLauncher: IntentSender) {
                onIntentSender(chooserLauncher)
            }

            override fun onFailure(error: CharSequence?) {
                onError(error?.toString().orEmpty().ifBlank { "No matching cluster found." })
            }

            override fun onFailure(errorCode: Int, error: CharSequence?) {
                onError(error?.toString().orEmpty().ifBlank { "Association failed ($errorCode)." })
            }
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                cdm.associate(request, ContextCompat.getMainExecutor(context), callback)
            } else {
                cdm.associate(request, callback, Handler(Looper.getMainLooper()))
            }
        } catch (t: Throwable) {
            Log.w(TAG, "associate failed", t)
            onError(t.message ?: "Unable to start Companion Device pairing.")
        }
    }

    /**
     * Parses the activity result from [associate], persists the association into [Prefs],
     * and arms OS presence observation when auto-connect is enabled.
     */
    @SuppressLint("MissingPermission")
    fun handleAssociationResult(context: Context, data: Intent?): AssociatedCluster? {
        if (!isSupported() || data == null) return null
        val parsed: AssociatedCluster = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val info = data.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)
                ?: return null
            val mac = info.deviceMacAddress?.toString()?.uppercase() ?: return null
            val name = info.displayName?.toString()?.takeIf { it.isNotBlank() } ?: mac
            AssociatedCluster(info.id, mac, name)
        } else {
            @Suppress("DEPRECATION")
            val raw = data.getParcelableExtra<android.os.Parcelable>(CompanionDeviceManager.EXTRA_DEVICE)
                ?: return null
            val (mac, name) = when (raw) {
                is ScanResult -> raw.device.address.uppercase() to (raw.scanRecord?.deviceName ?: raw.device.name ?: raw.device.address)
                is BluetoothDevice -> raw.address.uppercase() to (raw.name ?: raw.address)
                else -> return null
            }
            AssociatedCluster(-1, mac, name)
        }

        val prefs = Prefs(context)
        val previousAddress = prefs.deviceAddress
        val previousId = prefs.companionAssociationId
        if (previousAddress != null && !previousAddress.equals(parsed.address, ignoreCase = true)) {
            disassociateInternal(context, previousId, previousAddress)
        }

        prefs.deviceAddress = parsed.address
        prefs.deviceName = parsed.name
        prefs.companionAssociationId = parsed.associationId
        prefs.autoConnectEnabled = true
        if (prefs.autoConnectEnabled) startObserving(context)
        return parsed
    }

    /**
     * Ensures OS presence observation matches [Prefs.autoConnectEnabled] and current associations.
     * Safe and idempotent to call on app launch.
     */
    fun syncObservation(context: Context) {
        if (!isSupported()) return
        val prefs = Prefs(context)
        if (!prefs.autoConnectEnabled || prefs.deviceAddress == null) {
            stopObserving(context)
            return
        }
        startObserving(context)
    }

    /** Starts OS-managed BLE presence watching for the currently associated bike. */
    fun startObserving(context: Context): Boolean {
        if (!isSupported()) return false
        val cdm = manager(context) ?: return false
        val prefs = Prefs(context)
        val mac = prefs.deviceAddress ?: return false
        if (!prefs.autoConnectEnabled) return false

        return try {
            if (Build.VERSION.SDK_INT >= 36) {
                val assoc = resolveAssociation(context, prefs.companionAssociationId, mac) ?: return false
                prefs.companionAssociationId = assoc.id
                val req = ObservingDevicePresenceRequest.Builder()
                    .setAssociationId(assoc.id)
                    .build()
                cdm.startObservingDevicePresence(req)
                Log.i(TAG, "Started observing presence (API 36+, assocId=${assoc.id})")
                true
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val assoc = resolveAssociation(context, prefs.companionAssociationId, mac) ?: return false
                prefs.companionAssociationId = assoc.id
                val assocMac = assoc.deviceMacAddress?.toString()?.uppercase() ?: mac
                @Suppress("DEPRECATION")
                cdm.startObservingDevicePresence(assocMac)
                Log.i(TAG, "Started observing presence (API 33-35, mac=$assocMac)")
                true
            } else {
                if (!hasLegacyAssociation(context, mac)) return false
                @Suppress("DEPRECATION")
                cdm.startObservingDevicePresence(mac)
                Log.i(TAG, "Started observing presence (API 31-32, mac=$mac)")
                true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "startObservingDevicePresence failed", t)
            false
        }
    }

    /** Stops OS-managed BLE presence watching without removing the association. */
    fun stopObserving(context: Context) {
        if (!isSupported()) return
        val cdm = manager(context) ?: return
        val prefs = Prefs(context)
        val mac = prefs.deviceAddress
        try {
            if (Build.VERSION.SDK_INT >= 36) {
                val assoc = resolveAssociation(context, prefs.companionAssociationId, mac)
                if (assoc != null) {
                    val req = ObservingDevicePresenceRequest.Builder()
                        .setAssociationId(assoc.id)
                        .build()
                    cdm.stopObservingDevicePresence(req)
                    Log.i(TAG, "Stopped observing presence (API 36+, assocId=${assoc.id})")
                }
            } else if (mac != null) {
                @Suppress("DEPRECATION")
                cdm.stopObservingDevicePresence(mac)
                Log.i(TAG, "Stopped observing presence (mac=$mac)")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "stopObservingDevicePresence failed", t)
        }
    }

    /** Stops observation, removes the Companion Device association, and clears saved bike prefs. */
    fun disassociateAndForget(context: Context) {
        val prefs = Prefs(context)
        if (isSupported()) {
            stopObserving(context)
            disassociateInternal(context, prefs.companionAssociationId, prefs.deviceAddress)
        }
        prefs.companionAssociationId = -1
        prefs.deviceAddress = null
        prefs.deviceName = null
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun disassociateInternal(context: Context, assocId: Int, mac: String?) {
        val cdm = manager(context) ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val assoc = resolveAssociation(context, assocId, mac)
                if (assoc != null) {
                    cdm.disassociate(assoc.id)
                    Log.i(TAG, "Disassociated assocId=${assoc.id}")
                }
            } else if (mac != null) {
                @Suppress("DEPRECATION")
                cdm.disassociate(mac)
                Log.i(TAG, "Disassociated mac=$mac")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "disassociate failed", t)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun hasLegacyAssociation(context: Context, mac: String?): Boolean {
        if (mac == null) return false
        val cdm = manager(context) ?: return false
        @Suppress("DEPRECATION")
        return runCatching { cdm.associations.any { it.equals(mac, ignoreCase = true) } }.getOrDefault(false)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun resolveAssociation(context: Context, assocId: Int, mac: String?): AssociationInfo? {
        val cdm = manager(context) ?: return null
        val all = runCatching { cdm.myAssociations }.getOrDefault(emptyList())
        return all.firstOrNull { assocId >= 0 && it.id == assocId }
            ?: mac?.let { m -> all.firstOrNull { it.deviceMacAddress?.toString().equals(m, ignoreCase = true) } }
    }
}
