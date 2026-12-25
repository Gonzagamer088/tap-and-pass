package com.tapandpass.transport

import com.tapandpass.core.Link
import com.tapandpass.core.TagInfo
import java.io.Closeable

interface Transport {
    fun listen(): Listener
    fun connector(tag: TagInfo): Connector
}

interface Listener : Closeable {
    val psm: Int
    fun announce(sessionId: ByteArray, onResult: (Boolean) -> Unit)
    /** Blocks until someone connects; fails when closed. */
    fun accept(): Link
}

/** Connection attempt. [close] interrupts it. */
interface Connector : Closeable {
    fun connect(): Link
}
