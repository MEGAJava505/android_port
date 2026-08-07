package io.github.megajava505.androidport.saves

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

data class WebSaveEnvelope(
    val gameId: String,
    val buildId: String,
    val storageJson: String,
)

object WebSaveEnvelopeCodec {
    fun write(output: OutputStream, envelope: WebSaveEnvelope) {
        validateIdentity(envelope.gameId, envelope.buildId)
        val payload = envelope.storageJson.toByteArray(Charsets.UTF_8)
        if (payload.size !in 1..MAX_PAYLOAD_BYTES) throw IOException("web save payload has an invalid size")
        DataOutputStream(output.buffered()).use { data ->
            data.writeInt(MAGIC)
            data.writeInt(SCHEMA_VERSION)
            data.writeUTF(envelope.gameId)
            data.writeUTF(envelope.buildId)
            data.writeInt(payload.size)
            data.write(payload)
        }
    }

    fun read(input: InputStream): WebSaveEnvelope {
        return DataInputStream(input.buffered()).use { data ->
            if (data.readInt() != MAGIC) throw IOException("invalid web save magic")
            if (data.readInt() != SCHEMA_VERSION) throw IOException("unsupported web save schema")
            val gameId = data.readUTF()
            val buildId = data.readUTF()
            validateIdentity(gameId, buildId)
            val payloadSize = data.readInt()
            if (payloadSize !in 1..MAX_PAYLOAD_BYTES) throw IOException("web save payload has an invalid size")
            val payload = ByteArray(payloadSize)
            data.readFully(payload)
            if (data.read() != -1) throw IOException("web save contains trailing data")
            WebSaveEnvelope(gameId, buildId, payload.toString(Charsets.UTF_8))
        }
    }

    private fun validateIdentity(gameId: String, buildId: String) {
        if (!ID.matches(gameId)) throw IOException("web save game ID is invalid")
        if (!BUILD_ID.matches(buildId)) throw IOException("web save build ID is invalid")
    }

    private const val MAGIC = 0x41505356
    private const val SCHEMA_VERSION = 1
    const val MAX_PAYLOAD_BYTES = 8 * 1024 * 1024
    private val ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
    private val BUILD_ID = Regex("^[0-9a-f]{64}$")
}
