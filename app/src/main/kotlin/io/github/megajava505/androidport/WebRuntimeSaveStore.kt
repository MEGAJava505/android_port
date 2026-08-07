package io.github.megajava505.androidport

import android.content.Context
import android.util.AtomicFile
import io.github.megajava505.androidport.saves.WebSaveEnvelope
import io.github.megajava505.androidport.saves.WebSaveEnvelopeCodec
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.InputStream
import java.io.OutputStream

internal class WebRuntimeSaveStore(context: Context) {
    private val root = File(context.filesDir, DIRECTORY).apply { mkdirs() }

    fun read(gameId: String, buildId: String): String? {
        val file = AtomicFile(fileFor(gameId, buildId))
        if (!file.baseFile.exists()) return null
        return runCatching { file.openRead().bufferedReader().use { validate(it.readText()) } }.getOrNull()
    }

    fun write(gameId: String, buildId: String, rawJson: String): Boolean {
        val normalized = runCatching { validate(rawJson) }.getOrNull() ?: return false
        val file = AtomicFile(fileFor(gameId, buildId))
        val output = file.startWrite()
        return try {
            output.bufferedWriter().use { it.write(normalized) }
            file.finishWrite(output)
            true
        } catch (_: Throwable) {
            file.failWrite(output)
            false
        }
    }

    fun export(gameId: String, buildId: String, output: OutputStream): Boolean {
        val saved = read(gameId, buildId) ?: return false
        return runCatching {
            WebSaveEnvelopeCodec.write(output, WebSaveEnvelope(gameId, buildId, saved))
            true
        }.getOrDefault(false)
    }

    fun import(gameId: String, buildId: String, input: InputStream): Boolean {
        val envelope = runCatching { WebSaveEnvelopeCodec.read(input) }.getOrNull() ?: return false
        if (envelope.gameId != gameId || envelope.buildId != buildId) return false
        return write(gameId, buildId, envelope.storageJson)
    }

    private fun fileFor(gameId: String, buildId: String): File {
        require(ID.matches(gameId)) { "invalid game ID" }
        require(BUILD_ID.matches(buildId)) { "invalid build ID" }
        return File(root, "$gameId/$buildId.json").apply { parentFile?.mkdirs() }
    }

    private fun validate(rawJson: String): String {
        if (rawJson.toByteArray(Charsets.UTF_8).size > MAX_BYTES) throw IllegalArgumentException("web save is too large")
        val value = JSONTokener(rawJson).nextValue()
        if (value !is JSONObject || value.length() > MAX_KEYS) {
            throw IllegalArgumentException("web save must be a bounded object")
        }
        var total = 0
        value.keys().forEach { key ->
            if (key.length > MAX_KEY_LENGTH) throw IllegalArgumentException("web save key is too long")
            val item = value.opt(key)
            if (item !is String || item.length > MAX_VALUE_LENGTH) {
                throw IllegalArgumentException("web save values must be bounded strings")
            }
            total += key.toByteArray(Charsets.UTF_8).size + item.toByteArray(Charsets.UTF_8).size
            if (total > MAX_BYTES) throw IllegalArgumentException("web save is too large")
        }
        return value.toString()
    }

    private companion object {
        const val DIRECTORY = "web-saves"
        const val MAX_BYTES = 8 * 1024 * 1024
        const val MAX_KEYS = 4_096
        const val MAX_KEY_LENGTH = 512
        const val MAX_VALUE_LENGTH = 512 * 1024
        val ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
        val BUILD_ID = Regex("^[0-9a-f]{64}$")
    }
}
