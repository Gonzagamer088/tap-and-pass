package com.tapandpass

import android.Manifest.permission
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.nfc.NfcAdapter
import android.os.Build
import androidx.core.content.ContextCompat

enum class Missing { NFC_HARDWARE, PERMISSIONS, NFC_OFF, BLUETOOTH_OFF, LOCATION_OFF }

/** What is missing before connecting, in the order the user is asked for it. */
object Requirements {
    private val required: List<String> = when {
        Build.VERSION.SDK_INT >= 31 -> listOf(permission.BLUETOOTH_SCAN, permission.BLUETOOTH_ADVERTISE, permission.BLUETOOTH_CONNECT)
        else -> listOf(permission.ACCESS_FINE_LOCATION)
    }
    /** Without these the app works, but without Wi-Fi Direct or notifications. */
    private val optional: List<String> = when {
        Build.VERSION.SDK_INT >= 33 -> listOf(permission.NEARBY_WIFI_DEVICES, permission.POST_NOTIFICATIONS)
        Build.VERSION.SDK_INT >= 31 -> listOf(permission.ACCESS_FINE_LOCATION, permission.ACCESS_COARSE_LOCATION)
        else -> listOf(permission.ACCESS_COARSE_LOCATION)
    }
    val toRequest = (required + optional).toTypedArray()

    fun missing(context: Context): Missing? {
        val nfc = NfcAdapter.getDefaultAdapter(context)
        return when {
            nfc == null -> Missing.NFC_HARDWARE
            !required.all { granted(context, it) } -> Missing.PERMISSIONS
            !nfc.isEnabled -> Missing.NFC_OFF
            context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled != true -> Missing.BLUETOOTH_OFF
            Build.VERSION.SDK_INT < 31 && !locationOn(context) -> Missing.LOCATION_OFF
            else -> null
        }
    }

    fun canUseWifiDirect(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 33) granted(context, permission.NEARBY_WIFI_DEVICES)
        else granted(context, permission.ACCESS_FINE_LOCATION) && locationOn(context)

    private fun locationOn(context: Context) = context.getSystemService(LocationManager::class.java)?.isLocationEnabled == true

    private fun granted(context: Context, name: String) =
        ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED
}
