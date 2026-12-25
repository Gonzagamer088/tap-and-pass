package com.tapandpass

import android.app.Application
import android.content.Context
import android.os.Build
import android.provider.Settings
import com.tapandpass.storage.DownloadsSink
import com.tapandpass.transport.BleL2capTransport
import com.tapandpass.transport.WifiDirectTransport

class TapAndPassApp : Application() {
    /** Lives in the application because Android may recreate the screen when opening it over NFC. */
    val controller by lazy {
        TransferController(
            packageName = packageName,
            deviceName = Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)?.ifBlank { null } ?: Build.MODEL,
            transport = BleL2capTransport(this),
            sink = DownloadsSink(this),
            wifi = { WifiDirectTransport.create(this) },
            onConnected = { TransferService.start(this) },
        )
    }
}

val Context.controller get() = (applicationContext as TapAndPassApp).controller
