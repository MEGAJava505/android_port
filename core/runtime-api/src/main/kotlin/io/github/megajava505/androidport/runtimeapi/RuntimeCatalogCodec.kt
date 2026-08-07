package io.github.megajava505.androidport.runtimeapi

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** Bounded binary catalog transport; it carries metadata only, never runtime bytes. */
object RuntimeCatalogCodec {
    fun write(path: Path, catalog: RuntimeCatalog) {
        val violations = RuntimeCatalogValidator.validate(catalog)
        if (violations.isNotEmpty()) {
            throw IOException("invalid runtime catalog: ${violations.first().path}:${violations.first().code}")
        }
        path.parent?.let(Files::createDirectories)
        Files.newOutputStream(
            path,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        ).use { output -> write(output, catalog) }
    }

    fun write(output: OutputStream, catalog: RuntimeCatalog) {
        val violations = RuntimeCatalogValidator.validate(catalog)
        if (violations.isNotEmpty()) {
            throw IOException("invalid runtime catalog: ${violations.first().path}:${violations.first().code}")
        }
        val bytes = ByteArrayOutputStream().also { buffer ->
            DataOutputStream(buffer).use { data ->
                data.writeInt(MAGIC)
                data.writeInt(CODEC_VERSION)
                data.writeInt(catalog.schemaVersion)
                data.writeUTF(catalog.catalogId)
                data.writeLong(catalog.generatedAtEpochMillis)
                data.writeLong(catalog.expiresAtEpochMillis)
                data.writeInt(catalog.entries.size)
                catalog.entries.sortedWith(compareBy(RuntimeCatalogEntry::runtimeId, RuntimeCatalogEntry::runtimeVersion))
                    .forEach { entry ->
                        data.writeUTF(entry.runtimeId)
                        data.writeUTF(entry.runtimeVersion)
                        data.writeUTF(entry.packageSha256)
                        data.writeLong(entry.packageBytes)
                        data.writeUTF(entry.packageUrl)
                        data.writeBoolean(entry.releaseNotes != null)
                        entry.releaseNotes?.let(data::writeUTF)
                    }
                data.writeBoolean(catalog.signature != null)
                catalog.signature?.let { signature ->
                    data.writeUTF(signature.keyId)
                    data.writeUTF(signature.algorithm)
                    data.writeUTF(signature.valueBase64)
                }
            }
        }.toByteArray()
        if (bytes.size > MAX_CATALOG_BYTES) throw IOException("runtime catalog exceeds the size limit")
        output.write(bytes)
    }

    fun read(path: Path): RuntimeCatalog {
        val size = Files.size(path)
        if (size !in 1..MAX_CATALOG_BYTES.toLong()) throw IOException("runtime catalog has an invalid size")
        return Files.newInputStream(path).use { input -> read(input) }
    }

    fun read(input: InputStream): RuntimeCatalog {
        val bytes = readBounded(input)
        return DataInputStream(ByteArrayInputStream(bytes)).use { data ->
            if (data.readInt() != MAGIC) throw IOException("invalid runtime catalog magic")
            if (data.readInt() != CODEC_VERSION) throw IOException("unsupported runtime catalog codec version")
            val schemaVersion = data.readInt()
            val catalogId = data.readUTF()
            val generatedAt = data.readLong()
            val expiresAt = data.readLong()
            val count = data.readInt()
            if (count !in 0..MAX_RUNTIME_CATALOG_ENTRIES) throw IOException("runtime catalog has too many entries")
            val entries = List(count) {
                RuntimeCatalogEntry(
                    runtimeId = data.readUTF(),
                    runtimeVersion = data.readUTF(),
                    packageSha256 = data.readUTF(),
                    packageBytes = data.readLong(),
                    packageUrl = data.readUTF(),
                    releaseNotes = if (data.readBoolean()) data.readUTF() else null,
                )
            }
            val signature = if (data.readBoolean()) {
                ManifestSignature(data.readUTF(), data.readUTF(), data.readUTF())
            } else {
                null
            }
            if (data.read() != -1) throw IOException("runtime catalog has trailing data")
            val catalog = RuntimeCatalog(schemaVersion, catalogId, generatedAt, expiresAt, entries, signature)
            val violations = RuntimeCatalogValidator.validate(catalog)
            if (violations.isNotEmpty()) {
                throw IOException("invalid runtime catalog: ${violations.first().path}:${violations.first().code}")
            }
            catalog
        }
    }

    private fun readBounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total = Math.addExact(total, read)
            if (total > MAX_CATALOG_BYTES) throw IOException("runtime catalog exceeds the size limit")
            output.write(buffer, 0, read)
        }
        if (total == 0) throw IOException("runtime catalog is empty")
        return output.toByteArray()
    }

    private const val MAGIC = 0x41504354
    private const val CODEC_VERSION = 1
    private const val MAX_CATALOG_BYTES = 512 * 1024
}
