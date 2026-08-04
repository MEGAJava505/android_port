package io.github.megajava505.androidport.adapter

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

object CompatibilityOverlayCodec {
    fun write(path: Path, overlay: CompatibilityOverlay) {
        DataOutputStream(
            Files.newOutputStream(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).buffered(),
        ).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(FORMAT_VERSION)
            output.writeUTF(overlay.adapterId)
            output.writeInt(overlay.schemaVersion)
            output.writeUTF(overlay.recipeDigest)
            output.writeUTF(overlay.runtimeId)
            output.writeNullableUtf(overlay.runtimeVersionConstraint)
            output.writeNullableUtf(overlay.fallbackRuntimeId)
            output.writeNullableUtf(overlay.inputProfileId)
            output.writeStrings(overlay.disabledPluginPaths)
            output.writeInt(overlay.runtimeOptions.size)
            overlay.runtimeOptions.forEach { (key, value) ->
                output.writeUTF(key)
                output.writeUTF(value)
            }
            output.writeStrings(overlay.launchArguments)
            output.writeStrings(overlay.savePaths)
        }
    }

    fun read(path: Path): CompatibilityOverlay = DataInputStream(Files.newInputStream(path).buffered()).use { input ->
        if (input.readInt() != MAGIC) throw IOException("invalid compatibility overlay magic")
        if (input.readInt() != FORMAT_VERSION) throw IOException("unsupported compatibility overlay format")
        CompatibilityOverlay(
            adapterId = input.readUTF(),
            schemaVersion = input.readInt(),
            recipeDigest = input.readUTF(),
            runtimeId = input.readUTF(),
            runtimeVersionConstraint = input.readNullableUtf(),
            fallbackRuntimeId = input.readNullableUtf(),
            inputProfileId = input.readNullableUtf(),
            disabledPluginPaths = input.readStrings().toSet(),
            runtimeOptions = buildMap {
                repeat(input.readCount()) { put(input.readUTF(), input.readUTF()) }
            },
            launchArguments = input.readStrings(),
            savePaths = input.readStrings(),
        ).also {
            if (input.read() != -1) throw IOException("trailing compatibility overlay data")
        }
    }

    private fun DataOutputStream.writeNullableUtf(value: String?) {
        writeBoolean(value != null)
        value?.let(::writeUTF)
    }

    private fun DataInputStream.readNullableUtf(): String? = if (readBoolean()) readUTF() else null

    private fun DataOutputStream.writeStrings(values: Collection<String>) {
        writeInt(values.size)
        values.forEach(::writeUTF)
    }

    private fun DataInputStream.readStrings(): List<String> = List(readCount()) { readUTF() }

    private fun DataInputStream.readCount(): Int {
        val count = readInt()
        if (count !in 0..MAX_COLLECTION_ENTRIES) throw IOException("invalid overlay collection size")
        return count
    }

    private const val MAGIC = 0x41504f56
    private const val FORMAT_VERSION = 1
    private const val MAX_COLLECTION_ENTRIES = 512
}
