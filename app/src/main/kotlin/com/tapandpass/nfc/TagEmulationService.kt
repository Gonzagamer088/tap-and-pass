package com.tapandpass.nfc

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import com.tapandpass.controller
import com.tapandpass.core.NdefMessageBuilder
import com.tapandpass.core.Type4Tag

/** Makes this phone look like an NFC tag while the app is visible. */
class TagEmulationService : HostApduService() {
    private val tag by lazy { Type4Tag({ controller.tagMessage ?: NdefMessageBuilder.busy(packageName) }, { controller.onTagRead() }) }

    override fun processCommandApdu(commandApdu: ByteArray, extras: Bundle?): ByteArray = tag.process(commandApdu)

    override fun onDeactivated(reason: Int) = tag.reset()
}
