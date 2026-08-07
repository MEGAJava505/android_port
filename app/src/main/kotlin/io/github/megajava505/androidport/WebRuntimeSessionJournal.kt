package io.github.megajava505.androidport

import android.content.Context
import android.util.AtomicFile
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionState
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionStateMachine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal data class WebRuntimeSessionSummary(
    val state: RuntimeSessionState,
    val failureCode: String?,
    val diagnosticCount: Int,
    val updatedAtEpochMillis: Long,
)

internal class WebRuntimeSessionJournal(
    context: Context,
    private val gameId: String,
    private val buildId: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val file = AtomicFile(
        File(context.filesDir, "$SESSION_DIRECTORY/$gameId.json").apply { parentFile?.mkdirs() },
    )
    private val sessionId = UUID.randomUUID().toString()
    private var state = RuntimeSessionState.CREATED
    private var startedAt = clock()
    private var updatedAt = startedAt
    private var failureCode: String? = null
    private var diagnosticCount = 0
    private var lastDiagnosticCode: String? = null
    private val saveLocations = linkedSetOf<String>()

    init {
        require(ID.matches(gameId)) { "invalid game ID" }
        require(BUILD_ID.matches(buildId)) { "invalid build ID" }
        write()
    }

    @Synchronized
    fun transition(next: RuntimeSessionState, failure: String? = null) {
        if (next != state && !RuntimeSessionStateMachine.canTransition(state, next)) return
        state = next
        if (next == RuntimeSessionState.RUNNING && startedAt == 0L) startedAt = clock()
        failureCode = failure ?: failureCode
        updatedAt = clock()
        write()
    }

    @Synchronized
    fun diagnostic(code: String) {
        diagnosticCount = (diagnosticCount + 1).coerceAtMost(MAX_DIAGNOSTICS)
        lastDiagnosticCode = code.take(MAX_CODE_LENGTH)
        updatedAt = clock()
        write()
    }

    @Synchronized
    fun addSaveLocation(kind: String, relativePath: String, writable: Boolean) {
        saveLocations += "$kind|$relativePath|$writable"
        updatedAt = clock()
        write()
    }

    @Synchronized
    fun stop() {
        if (state == RuntimeSessionState.STOPPED) return
        if (state != RuntimeSessionState.STOPPING) {
            if (!RuntimeSessionStateMachine.canTransition(state, RuntimeSessionState.STOPPING)) return
            transition(RuntimeSessionState.STOPPING)
        }
        if (state == RuntimeSessionState.STOPPING) {
            state = RuntimeSessionState.STOPPED
            updatedAt = clock()
            write()
        }
    }

    private fun write() {
        val json = JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("gameId", gameId)
            .put("sessionId", sessionId)
            .put("buildId", buildId)
            .put("state", state.name)
            .put("startedAtEpochMillis", startedAt)
            .put("updatedAtEpochMillis", updatedAt)
            .put("failureCode", failureCode)
            .put("diagnosticCount", diagnosticCount)
            .put("lastDiagnosticCode", lastDiagnosticCode)
            .put("saveLocations", JSONArray(saveLocations.toList()))
        val output = file.startWrite()
        try {
            output.bufferedWriter().use { writer ->
                writer.write(json.toString())
            }
            file.finishWrite(output)
        } catch (error: Throwable) {
            file.failWrite(output)
            throw error
        }
    }

    companion object {
        private const val SESSION_DIRECTORY = "runtime-sessions"
        private const val SCHEMA_VERSION = 1
        private const val MAX_DIAGNOSTICS = 10_000
        private const val MAX_CODE_LENGTH = 128
        private val ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
        private val BUILD_ID = Regex("^[0-9a-f]{64}$")

        internal fun readLatest(context: Context, gameId: String): WebRuntimeSessionSummary? {
            if (!ID.matches(gameId)) return null
            val file = AtomicFile(File(context.filesDir, "$SESSION_DIRECTORY/$gameId.json"))
            if (!file.baseFile.isFile || file.baseFile.length() !in 1..MAX_REPORT_BYTES) return null
            return runCatching {
                val json = JSONObject(file.openRead().bufferedReader().use { it.readText() })
                if (json.optInt("schemaVersion") != SCHEMA_VERSION || json.optString("gameId") != gameId) {
                    return null
                }
                val state = RuntimeSessionState.entries.firstOrNull { it.name == json.optString("state") }
                    ?: return null
                val count = json.optInt("diagnosticCount", -1)
                val updated = json.optLong("updatedAtEpochMillis", -1)
                if (count !in 0..MAX_DIAGNOSTICS || updated < 0) return null
                WebRuntimeSessionSummary(
                    state = state,
                    failureCode = json.optString("failureCode").takeIf(String::isNotBlank),
                    diagnosticCount = count,
                    updatedAtEpochMillis = updated,
                )
            }.getOrNull()
        }

        private const val MAX_REPORT_BYTES = 64L * 1024
    }
}
