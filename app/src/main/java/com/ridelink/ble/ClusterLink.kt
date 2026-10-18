package com.ridelink.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import java.util.ArrayDeque
import java.util.UUID

/**
 * One GATT connection to the instrument cluster.
 *
 * Fixes vs. the original app:
 *  - characteristics are chosen by property (notify / write), not by list index;
 *  - every write goes through one queue, so only one GATT operation is in flight;
 *  - notify payloads are copied in the callback (no re-reading a mutable characteristic later).
 */
@SuppressLint("MissingPermission")
class ClusterLink(
    private val context: Context,
    private val device: BluetoothDevice,
    private val listener: Listener,
) {
    interface Listener {
        fun onReady()
        fun onFrame(bytes: ByteArray)
        fun onDisconnected(status: Int)
    }

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private val queue = ArrayDeque<ByteArray>()
    private var writing = false
    @Volatile var ready = false
        private set

    fun connect() {
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    fun close() {
        ready = false
        synchronized(queue) { queue.clear(); writing = false }
        gatt?.disconnect()
        gatt?.close()
        gatt = null
    }

    /** Queues a 30-byte frame. Frames beyond a small backlog are dropped oldest-first. */
    fun send(frame: ByteArray) {
        if (!ready) return
        synchronized(queue) {
            while (queue.size > 20) queue.poll()
            queue.add(frame)
        }
        pump()
    }

    private fun pump() {
        val g = gatt ?: return
        val c = writeChar ?: return
        val next: ByteArray
        synchronized(queue) {
            if (writing) return
            next = queue.poll() ?: return
            writing = true
        }
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val ok = if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(c, next, type) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run { c.writeType = type; c.value = next; g.writeCharacteristic(c) }
        }
        if (!ok) {
            Log.w(TAG, "write rejected, retrying next tick")
            synchronized(queue) { queue.addFirst(next); writing = false }
        }
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED)
                if (!g.requestMtu(247)) g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                ready = false
                g.close()
                if (gatt === g) gatt = null
                listener.onDisconnected(status)
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            Log.i(TAG, "mtu=$mtu status=$status")
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val pair = pickCharacteristics(g.services)
            if (pair == null) {
                Log.e(TAG, "no notify+write characteristic pair found")
                g.disconnect()
                return
            }
            val (notify, write) = pair
            writeChar = write
            g.setCharacteristicNotification(notify, true)
            val cccd = notify.getDescriptor(CCCD)
            if (cccd == null) {
                markReady()
                return
            }
            val value = if (notify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(cccd, value)
            } else {
                @Suppress("DEPRECATION")
                run { cccd.value = value; g.writeDescriptor(cccd) }
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (d.uuid == CCCD) markReady()
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            synchronized(queue) { writing = false }
            pump()
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            listener.onFrame(value.copyOf())
        }

        @Deprecated("API < 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) {
                @Suppress("DEPRECATION")
                listener.onFrame(c.value.copyOf())
            }
        }
    }

    private fun markReady() {
        if (ready) return
        ready = true
        listener.onReady()
        pump()
    }

    companion object {
        private const val TAG = "ClusterLink"
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private val STANDARD = setOf(0x1800, 0x1801, 0x180A, 0x180F)

        private fun BluetoothGattService.shortId(): Int? {
            val s = uuid.toString()
            return if (s.endsWith("-0000-1000-8000-00805f9b34fb")) s.substring(4, 8).toInt(16) else null
        }

        /**
         * Finds the cluster's data service: a non-standard service with one notify/indicate
         * characteristic and one writable characteristic. The original app always used
         * services[3] with chars [1]=notify, [0]=write; that layout is preferred when present.
         */
        fun pickCharacteristics(services: List<BluetoothGattService>): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
            fun BluetoothGattCharacteristic.canNotify() =
                properties and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0
            fun BluetoothGattCharacteristic.canWrite() =
                properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0

            val legacy = services.getOrNull(3)?.characteristics
            if (legacy != null && legacy.size >= 2 && legacy[1].canNotify() && legacy[0].canWrite()) return legacy[1] to legacy[0]

            for (svc in services.filter { it.shortId() !in STANDARD }) {
                val n = svc.characteristics.firstOrNull { it.canNotify() } ?: continue
                val w = svc.characteristics.firstOrNull { it.canWrite() && it !== n } ?: svc.characteristics.firstOrNull { it.canWrite() } ?: continue
                return n to w
            }
            return null
        }
    }
}
