package io.github.megajava505.androidport.storage

import java.io.InputStream
import java.nio.file.Path
import java.util.zip.ZipInputStream

object ZipPayloadExtractor {
    fun extract(
        input: InputStream,
        destination: Path,
        limits: PayloadCopyLimits = PayloadCopyLimits(),
    ): PayloadCopyReport {
        val writer = BoundedPayloadWriter(destination, limits)
        ZipInputStream(input.buffered()).use { archive ->
            while (true) {
                val entry = archive.nextEntry ?: break
                if (entry.isDirectory) {
                    writer.addDirectory(entry.name)
                } else {
                    writer.addFile(entry.name, entry.size.takeIf { it >= 0 }) { NonClosingInputStream(archive) }
                }
                archive.closeEntry()
            }
        }
        return writer.report()
    }

    private class NonClosingInputStream(input: InputStream) : java.io.FilterInputStream(input) {
        override fun close() = Unit
    }
}
