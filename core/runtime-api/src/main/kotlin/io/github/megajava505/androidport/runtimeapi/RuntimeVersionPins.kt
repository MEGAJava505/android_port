package io.github.megajava505.androidport.runtimeapi

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

data class RuntimeVersionPins(val versionsByRuntimeId: Map<String, String>)

object RuntimeVersionPinsCodec {
    fun write(output: OutputStream, pins: RuntimeVersionPins) {
        validate(pins)
        val bytes = ByteArrayOutputStream().also { buffer ->
            DataOutputStream(buffer).use { data ->
                data.writeInt(MAGIC)
                data.writeInt(CODEC_VERSION)
                data.writeInt(pins.versionsByRuntimeId.size)
                pins.versionsByRuntimeId.toSortedMap().forEach { (runtimeId, version) ->
                    data.writeUTF(runtimeId)
                    data.writeUTF(version)
                }
            }
        }.toByteArray()
        if (bytes.size > MAX_BYTES) throw IOException("runtime version pins exceed the size limit")
        output.write(bytes)
    }

    fun read(input: InputStream): RuntimeVersionPins {
        val bytes = readBounded(input)
        return DataInputStream(ByteArrayInputStream(bytes)).use { data ->
            if (data.readInt() != MAGIC) throw IOException("invalid runtime version pins magic")
            if (data.readInt() != CODEC_VERSION) throw IOException("unsupported runtime version pins version")
            val count = data.readInt()
            if (count !in 0..MAX_PINS) throw IOException("runtime version pin count is invalid")
            val values = linkedMapOf<String, String>()
            repeat(count) {
                val runtimeId = data.readUTF()
                val version = data.readUTF()
                if (values.put(runtimeId, version) != null) throw IOException("duplicate runtime version pin")
            }
            if (data.read() != -1) throw IOException("runtime version pins contain trailing data")
            RuntimeVersionPins(values).also(::validate)
        }
    }

    private fun validate(pins: RuntimeVersionPins) {
        if (pins.versionsByRuntimeId.size > MAX_PINS) throw IOException("too many runtime version pins")
        pins.versionsByRuntimeId.forEach { (runtimeId, version) ->
            if (!RUNTIME_ID.matches(runtimeId) || runtimeId.length > MAX_RUNTIME_ID_LENGTH) {
                throw IOException("invalid runtime ID in version pins")
            }
            if (!SEMANTIC_VERSION.matches(version) || version.length > MAX_VERSION_LENGTH) {
                throw IOException("invalid runtime version in version pins")
            }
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
            if (total > MAX_BYTES) throw IOException("runtime version pins exceed the size limit")
            output.write(buffer, 0, read)
        }
        if (total == 0) throw IOException("runtime version pins are empty")
        return output.toByteArray()
    }

    private const val MAGIC = 0x41505650
    private const val CODEC_VERSION = 1
    private const val MAX_PINS = 128
    private const val MAX_BYTES = 64 * 1024
    private const val MAX_RUNTIME_ID_LENGTH = 128
    private const val MAX_VERSION_LENGTH = 64
    private val RUNTIME_ID = Regex("^[a-z0-9]+(?:[._-][a-z0-9]+)*$")
    private val SEMANTIC_VERSION = Regex("^[0-9]+\\.[0-9]+\\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?$")
}
