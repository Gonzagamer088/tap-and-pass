package com.tapandpass.transport

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothSocket
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import com.tapandpass.core.Link
import com.tapandpass.core.TagInfo
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Bluetooth without pairing: one phone advertises over BLE the identifier it handed out over NFC and
 * the other opens an L2CAP channel to it. [com.tapandpass.core.SecureChannel] provides the encryption.
 *
 * Permissions are checked before getting here (see Requirements); if the user revokes them midway,
 * the SecurityException is treated like any other connection failure.
 */
@SuppressLint("MissingPermission")
class BleL2capTransport(private val context: Context) : Transport {
    private val adapter get() = context.getSystemService(BluetoothManager::class.java)?.adapter ?: throw IOException("No Bluetooth")

    override fun listen(): Listener = object : Listener {
        private val server = adapter.listenUsingInsecureL2capChannel()
        private val advertiser = adapter.bluetoothLeAdvertiser
        private var callback: AdvertiseCallback? = null
        override val psm = server.psm

        override fun announce(sessionId: ByteArray, onResult: (Boolean) -> Unit) {
            if (advertiser == null) return onResult(false)
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                .setConnectable(true)
                .build()
            val data = AdvertiseData.Builder().addServiceUuid(uuid(sessionId)).build()
            callback = object : AdvertiseCallback() {
                override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) = onResult(true)
                override fun onStartFailure(errorCode: Int) = onResult(false)
            }.also { advertiser.startAdvertising(settings, data, it) }
        }

        override fun accept(): Link = BluetoothLink(server.accept(), null)

        override fun close() {
            callback?.let { runCatching { advertiser?.stopAdvertising(it) } }
            server.close()
        }
    }

    override fun connector(tag: TagInfo): Connector = object : Connector {
        private val found = CompletableFuture<BluetoothDevice>()
        @Volatile private var closed = false
        @Volatile private var socket: BluetoothSocket? = null

        override fun connect(): Link {
            val device = find()
            var last: IOException? = null
            repeat(ATTEMPTS) {
                if (closed) throw IOException("Cancelled")
                val s = device.createInsecureL2capChannel(tag.psm)
                socket = s
                try {
                    s.connect()
                    return BluetoothLink(s, speedUp(device))
                } catch (e: IOException) {
                    last = e
                    runCatching { s.close() }
                    Thread.sleep(300)
                }
            }
            throw last ?: IOException("No connection")
        }

        private fun find(): BluetoothDevice {
            val scanner = adapter.bluetoothLeScanner ?: throw IOException("Bluetooth is off")
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) { found.complete(result.device) }
                override fun onScanFailed(errorCode: Int) { found.completeExceptionally(IOException("Scan failed: $errorCode")) }
            }
            scanner.startScan(
                listOf(ScanFilter.Builder().setServiceUuid(uuid(tag.sessionId)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                callback,
            )
            try {
                return found.get(SCAN_SECONDS, TimeUnit.SECONDS)
            } catch (e: TimeoutException) {
                throw IOException("Other phone not found", e)
            } catch (e: ExecutionException) {
                throw IOException(e)
            } finally {
                runCatching { scanner.stopScan(callback) }
            }
        }

        override fun close() {
            closed = true
            found.completeExceptionally(IOException("Cancelled"))
            runCatching { socket?.close() }
        }
    }

    /** Requests short intervals and the 2 Mbit/s radio. If the phone does not support them, it is just slower. */
    private fun speedUp(device: BluetoothDevice): BluetoothGatt? = runCatching {
        device.connectGatt(context, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (newState != BluetoothProfile.STATE_CONNECTED) return
                runCatching {
                    gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                    gatt.setPreferredPhy(BluetoothDevice.PHY_LE_2M_MASK, BluetoothDevice.PHY_LE_2M_MASK, BluetoothDevice.PHY_OPTION_NO_PREFERRED)
                }
            }
        }, BluetoothDevice.TRANSPORT_LE)
    }.getOrNull()

    private class BluetoothLink(private val socket: BluetoothSocket, private val gatt: BluetoothGatt?) : Link {
        override val input = socket.inputStream
        override val output = socket.outputStream
        override fun close() {
            runCatching { gatt?.disconnect(); gatt?.close() }
            socket.close()
        }
    }

    private companion object {
        const val ATTEMPTS = 3
        const val SCAN_SECONDS = 15L
        fun uuid(id: ByteArray): ParcelUuid = ByteBuffer.wrap(id).let { ParcelUuid(UUID(it.long, it.long)) }
    }
}
