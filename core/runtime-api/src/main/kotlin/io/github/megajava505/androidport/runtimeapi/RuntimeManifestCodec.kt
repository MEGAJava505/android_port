package io.github.megajava505.androidport.runtimeapi

import io.github.megajava505.androidport.detection.EngineKind
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

object RuntimeManifestCodec {
    fun write(path: Path, manifest: RuntimeManifest) {
        val violations = RuntimeManifestValidator.validate(manifest)
        if (violations.isNotEmpty()) {
            throw IOException("invalid runtime manifest: ${violations.first().path}:${violations.first().code}")
        }
        path.parent?.let(Files::createDirectories)
        DataOutputStream(
            Files.newOutputStream(
                path,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
            ).buffered(),
        ).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(CODEC_VERSION)
            output.writeInt(manifest.schemaVersion)
            output.writeUTF(manifest.runtimeId)
            output.writeUTF(manifest.displayName)
            output.writeUTF(manifest.runtimeVersion)
            output.writeInt(manifest.pluginApiVersion)
            output.writeUTF(manifest.kind.wireValue)
            output.writeInt(manifest.minAndroidApi)
            output.writeStrings(manifest.supportedAbis.map(RuntimeAbi::wireValue))
            output.writeStrings(manifest.supportedEngines.map(EngineKind::name))
            output.writeUTF(manifest.entryPointService)
            output.writeStrings(manifest.capabilities.map(RuntimeCapability::wireValue))
            output.writeIntSet(manifest.nativePageSizes)
            output.writeUTF(manifest.artifactSha256)
            output.writeBoolean(manifest.signature != null)
            manifest.signature?.let { signature ->
                output.writeUTF(signature.keyId)
                output.writeUTF(signature.algorithm)
                output.writeUTF(signature.valueBase64)
            }
        }
    }

    fun read(path: Path): RuntimeManifest {
        val size = Files.size(path)
        if (size !in 1..MAX_FILE_BYTES) throw IOException("runtime manifest metadata has an invalid size")
        return DataInputStream(Files.newInputStream(path).buffered()).use { input ->
            if (input.readInt() != MAGIC) throw IOException("invalid runtime manifest metadata magic")
            if (input.readInt() != CODEC_VERSION) throw IOException("unsupported runtime manifest metadata version")
            val manifest = RuntimeManifest(
                schemaVersion = input.readInt(),
                runtimeId = input.readUTF(),
                displayName = input.readUTF(),
                runtimeVersion = input.readUTF(),
                pluginApiVersion = input.readInt(),
                kind = input.readEnum(RuntimeKind.entries, RuntimeKind::wireValue, "runtime kind"),
                minAndroidApi = input.readInt(),
                supportedAbis = input.readEnumSet(RuntimeAbi.entries, RuntimeAbi::wireValue, "ABI"),
                supportedEngines = input.readEnumSet(EngineKind.entries, EngineKind::name, "engine"),
                entryPointService = input.readUTF(),
                capabilities = input.readEnumSet(
                    RuntimeCapability.entries,
                    RuntimeCapability::wireValue,
                    "capability",
                ),
                nativePageSizes = input.readIntSet(),
                artifactSha256 = input.readUTF(),
                signature = if (input.readBoolean()) {
                    ManifestSignature(input.readUTF(), input.readUTF(), input.readUTF())
                } else {
                    null
                },
            )
            if (input.read() != -1) throw IOException("runtime manifest metadata has trailing data")
            val violations = RuntimeManifestValidator.validate(manifest)
            if (violations.isNotEmpty()) {
                throw IOException("invalid runtime manifest metadata: ${violations.first().path}:${violations.first().code}")
            }
            manifest
        }
    }

    private fun DataOutputStream.writeStrings(values: Collection<String>) {
        if (values.size > MAX_COLLECTION_ENTRIES) throw IOException("runtime manifest collection is too large")
        writeInt(values.size)
        values.sorted().forEach(::writeUTF)
    }

    private fun DataOutputStream.writeIntSet(values: Set<Int>) {
        if (values.size > MAX_COLLECTION_ENTRIES) throw IOException("runtime manifest collection is too large")
        writeInt(values.size)
        values.sorted().forEach(::writeInt)
    }

    private fun DataInputStream.readStrings(): List<String> {
        val count = readInt()
        if (count !in 0..MAX_COLLECTION_ENTRIES) throw IOException("runtime manifest collection is too large")
        return List(count) { readUTF() }
    }

    private fun DataInputStream.readIntSet(): Set<Int> {
        val count = readInt()
        if (count !in 0..MAX_COLLECTION_ENTRIES) throw IOException("runtime manifest collection is too large")
        return List(count) { readInt() }.toSet()
    }

    private fun <T> DataInputStream.readEnum(
        entries: List<T>,
        wireValue: (T) -> String,
        label: String,
    ): T {
        val value = readUTF()
        return entries.firstOrNull { wireValue(it) == value }
            ?: throw IOException("unknown runtime manifest $label $value")
    }

    private fun <T> DataInputStream.readEnumSet(
        entries: List<T>,
        wireValue: (T) -> String,
        label: String,
    ): Set<T> = readStrings().map { value ->
        entries.firstOrNull { wireValue(it) == value }
            ?: throw IOException("unknown runtime manifest $label $value")
    }.toSet()

    private const val MAGIC = 0x4150524D
    private const val CODEC_VERSION = 1
    private const val MAX_COLLECTION_ENTRIES = 64
    private const val MAX_FILE_BYTES = 256L * 1024
}
