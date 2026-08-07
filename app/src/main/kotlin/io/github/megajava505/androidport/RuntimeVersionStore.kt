package io.github.megajava505.androidport

import android.content.Context
import android.util.AtomicFile
import io.github.megajava505.androidport.runtimeapi.RuntimeVersionPins
import io.github.megajava505.androidport.runtimeapi.RuntimeVersionPinsCodec
import java.io.File

/** Persists only global runtime-version rollback selections. */
internal class RuntimeVersionStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, FILE_NAME))

    @Synchronized
    fun load(): Map<String, String> {
        if (!file.baseFile.isFile || file.baseFile.length() !in 1..MAX_BYTES) return emptyMap()
        return runCatching {
            file.openRead().use { input -> RuntimeVersionPinsCodec.read(input).versionsByRuntimeId }
        }.getOrDefault(emptyMap())
    }

    @Synchronized
    fun set(runtimeId: String, version: String?) {
        require(RUNTIME_ID.matches(runtimeId) && runtimeId.length <= MAX_RUNTIME_ID_LENGTH) {
            "invalid runtime ID"
        }
        version?.let {
            require(SEMANTIC_VERSION.matches(it) && it.length <= MAX_VERSION_LENGTH) {
                "invalid runtime version"
            }
        }
        val pins = load().toMutableMap()
        if (version == null) pins.remove(runtimeId) else pins[runtimeId] = version
        val output = file.startWrite()
        try {
            RuntimeVersionPinsCodec.write(output, RuntimeVersionPins(pins))
            file.finishWrite(output)
        } catch (error: Throwable) {
            file.failWrite(output)
            throw error
        }
    }

    private companion object {
        const val FILE_NAME = "runtime-version-pins-v1.bin"
        const val MAX_BYTES = 64L * 1024
        const val MAX_RUNTIME_ID_LENGTH = 128
        const val MAX_VERSION_LENGTH = 64
        val RUNTIME_ID = Regex("^[a-z0-9]+(?:[._-][a-z0-9]+)*$")
        val SEMANTIC_VERSION = Regex("^[0-9]+\\.[0-9]+\\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?$")
    }
}
