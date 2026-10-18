package com.ridelink.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import com.ridelink.protocol.Model

data class FoundDevice(val address: String, val name: String, val rssi: Int, val isCluster: Boolean)

@SuppressLint("MissingPermission")
class Scanner(context: Context) {
    private val adapter = context.getSystemService(BluetoothManager::class.java).adapter
    private var callback: ScanCallback? = null

    val bluetoothOn: Boolean get() = adapter?.isEnabled == true

    fun start(onFound: (FoundDevice) -> Unit) {
        stop()
        val scanner = adapter?.bluetoothLeScanner ?: return
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: result.device.name ?: return
                onFound(FoundDevice(result.device.address, name, result.rssi, Model.looksLikeCluster(name)))
            }
        }
        callback = cb
        scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
    }

    fun stop() {
        callback?.let { adapter?.bluetoothLeScanner?.stopScan(it) }
        callback = null
    }
}
