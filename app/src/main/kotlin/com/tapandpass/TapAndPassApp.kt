package com.tapandpass

import android.app.Application
import android.content.Context
import android.os.Build
import android.provider.Settings
import com.tapandpass.storage.FolderSink
import com.tapandpass.storage.TextSink
import com.tapandpass.transport.BleL2capTransport
import com.tapandpass.transport.WifiDirectTransport

class TapAndPassApp : Application() {
    val options by lazy {
        OptionsStore(this, Settings.Global.getString(contentResolver, Settings.Global.DEVICE_NAME)?.ifBlank { null } ?: Build.MODEL)
    }

    /** Lives in the application because Android may recreate the screen when opening it over NFC. */
    val controller: TransferController by lazy {
        TransferController(
            packageName = packageName,
            deviceName = { options.deviceName },
            transport = BleL2capTransport(this),
            sink = TextSink(
                FolderSink(this, { controller.state.value.destinations[it] ?: options.state.value.folder }) { controller.onSaved(it) },
            ) { controller.onText(it) },
            wifi = { WifiDirectTransport.create(this) },
            onConnected = { TransferService.start(this) },
        )
    }
}

val Context.controller get() = (applicationContext as TapAndPassApp).controller
val Context.options get() = (applicationContext as TapAndPassApp).options
