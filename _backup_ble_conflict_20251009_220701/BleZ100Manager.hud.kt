package com.clearframe.app

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.util.UUID
import kotlin.math.min

/**
 * BLE manager for Z100-style glasses (TX-only path).
 * TODO: Replace SERVICE_UUID and TX_CHAR_UUID with the device's actual GATT IDs.
 *
 * - API 33+: writeCharacteristic(...) returns Int (BluetoothStatusCodes), not Boolean.
 * - < API 33: legacy setValue()+writeCharacteristic() (Boolean) is used.
 * - Chunks payloads to (MTU - 3) bytes.
 */
class Blez100Manager(
    private val context: Context,
    private val onConnected: (BluetoothDevice) -> Unit,   // <-- keep this exact name
    private val onDisconnected: () -> Unit,
    private val onLog: (String) -> Unit,
    private val onError: (String) -> Unit
) {

    companion object {
        // ====== REPLACE THESE WITH REAL UUIDs ======
        val SERVICE_UUID: UUID = UUID.fromString("0000xxxx-0000-1000-8000-00805f9b34fb")
        val TX_CHAR_UUID: UUID = UUID.fromString("0000yyyy-0000-1000-8000-00805f9b34fb")
        // ===========================================
        const val DESIRED_MTU = 517 // (~512 payload)
        private const val WRITE_RETRY_MS = 60L
        private const val CONNECT_DISCOVER_FALLBACK_MS = 400L
        private const val OP_TIMEOUT_MS = 10_000L
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private var gatt: BluetoothGatt? = null
    private var txChar: BluetoothGattCharacteristic? = null
    private var mtu: Int = 23
    private var sending = false
    private val outQueue: ArrayDeque<ByteArray> = ArrayDeque()

    private var connectTime: Long = 0L
    private var lastActivityTime: Long = 0L

    fun isReady(): Boolean = (gatt != null && txChar != null)

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        close()
        onLog("Connecting GATT to ${device.address}…")
        connectTime = System.currentTimeMillis()
        lastActivityTime = connectTime
        gatt = if (Build.VERSION.SDK_INT >= 23) {
            device.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
        } else {
            @Suppress("DEPRECATION")
            device.connectGatt(context, false, cb)
        }
    }

    fun close() {
        sending = false
        outQueue.clear()
        txChar = null
        gatt?.let {
            try { it.disconnect() } catch (_: Exception) {}
            try { it.close() } catch (_: Exception) {}
        }
        gatt = null
    }

    /** Queue data and start chunked send. */
    fun sendBytes(data: ByteArray) {
        val g = gatt
        val c = txChar
        if (g == null || c == null) {
            onError("Not connected or TX characteristic missing.")
            return
        }

        val maxChunk = (mtu - 3).coerceAtLeast(20)
        outQueue.clear()
        var i = 0
        while (i < data.size) {
            val end = min(i + maxChunk, data.size)
            outQueue.addLast(data.copyOfRange(i, end))
            i = end
        }
        onLog("Prepared ${outQueue.size} chunk(s) (mtu=$mtu, maxChunk=$maxChunk). Starting write…")

        if (!sending) {
            sending = true
            writeNext()
        }
    }

    // ---- Internal ----

    @SuppressLint("MissingPermission")
    private fun writeNext() {
        val g = gatt ?: return
        val c = txChar ?: return

        val next = outQueue.removeFirstOrNull()
        if (next == null) {
            sending = false
            onLog("All chunks sent.")
            return
        }

        val ok = writeCompat(g, c, next)
        lastActivityTime = System.currentTimeMillis()

        if (!ok) {
            onError("writeCharacteristic() did not return success; will retry…")
            outQueue.addFirst(next)
            mainHandler.postDelayed({ if (sending) writeNext() }, WRITE_RETRY_MS)
        }
    }

    /**
     * API 33+: returns Int status (BluetoothStatusCodes.SUCCESS == 0).
     * Older: returns Boolean.
     */
    @SuppressLint("MissingPermission")
    private fun writeCompat(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= 33) {
            val status = gatt.writeCharacteristic(
                characteristic,
                value,
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            )
            status == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                characteristic.value = value
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                gatt.writeCharacteristic(characteristic) // Boolean
            }
        }
    }

    // ---- Callback ----

    private val cb = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    onLog("Connected (status=$status). Requesting MTU=$DESIRED_MTU…")
                    lastActivityTime = System.currentTimeMillis()
                    gatt.requestMtu(DESIRED_MTU)
                    // Fallback discovery in case MTU callback is delayed
                    mainHandler.postDelayed({
                        safeDiscover(gatt, "fallback after connect")
                    }, CONNECT_DISCOVER_FALLBACK_MS)
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    onLog("Disconnected (status=$status).")
                    onDisconnected()
                    close()
                }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            lastActivityTime = System.currentTimeMillis()
            if (status == BluetoothGatt.GATT_SUCCESS) {
                this@Blez100Manager.mtu = mtu
                onLog("MTU negotiated: $mtu")
            } else {
                onLog("MTU request failed ($status). Continuing with $mtu.")
                this@Blez100Manager.mtu = mtu
            }
            safeDiscover(gatt, "after MTU change")
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            lastActivityTime = System.currentTimeMillis()
            if (status != BluetoothGatt.GATT_SUCCESS) {
                onError("Service discovery failed: $status")
                return
            }

            val svc = gatt.getService(SERVICE_UUID)
            if (svc == null) {
                onError("Service $SERVICE_UUID not found. Replace UUIDs with your device's.")
                return
            }
            val tx = svc.getCharacteristic(TX_CHAR_UUID)
            if (tx == null) {
                onError("TX characteristic $TX_CHAR_UUID not found. Check UUIDs.")
                return
            }

            txChar = tx
            onLog("TX characteristic ready: ${tx.uuid}")
            onConnected(gatt.device)   // <-- uses the parameter name above
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            lastActivityTime = System.currentTimeMillis()
            if (status != BluetoothGatt.GATT_SUCCESS) {
                onError("Write failed (status=$status). Continuing…")
            }
            if (sending) writeNext()
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDiscover(gatt: BluetoothGatt, reason: String) {
        try {
            onLog("Discovering services ($reason)…")
            gatt.discoverServices()
        } catch (t: Throwable) {
            onError("discoverServices() threw: ${t.message}")
        }
    }

    // Optional: watchdog for stalls (call periodically from app)
    fun checkHealth() {
        val now = System.currentTimeMillis()
        val g = gatt ?: return
        if (now - lastActivityTime > OP_TIMEOUT_MS) {
            onError("BLE timeout (> ${OP_TIMEOUT_MS}ms). Resetting connection.")
            try { g.disconnect() } catch (_: Exception) {}
            try { g.close() } catch (_: Exception) {}
            this.gatt = null
            txChar = null
            sending = false
            outQueue.clear()
        }
    }
}
