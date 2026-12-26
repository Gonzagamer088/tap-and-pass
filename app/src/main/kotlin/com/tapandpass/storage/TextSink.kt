package com.tapandpass.storage

import com.tapandpass.core.FileInfo
import com.tapandpass.core.FileSink
import com.tapandpass.core.IncomingFile
import java.io.ByteArrayOutputStream

/** Keeps texts in memory, to show them to the person, and leaves everything else to [files]. */
class TextSink(private val files: FileSink, private val onText: (String) -> Unit) : FileSink {
    override fun hasRoom(files: List<FileInfo>) = this.files.hasRoom(files)

    override fun create(index: Int, info: FileInfo): IncomingFile {
        if (!info.isText) return files.create(index, info)
        return object : IncomingFile {
            private val out = ByteArrayOutputStream()
            override fun write(data: ByteArray, offset: Int, size: Int) = out.write(data, offset, size)
            override fun commit() = onText(out.toByteArray().decodeToString())
            override fun abort() = Unit
        }
    }
}
