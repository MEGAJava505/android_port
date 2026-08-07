package io.github.megajava505.androidport

import io.github.megajava505.androidport.detection.FingerprintComputer
import io.github.megajava505.androidport.runtimeapi.RuntimeDeviceProfile
import io.github.megajava505.androidport.runtimeapi.RuntimeRoutePlan
import io.github.megajava505.androidport.trust.InstalledRuntimeArtifact
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets

/** Writes a bounded, local-only report without source URIs, file paths or save data. */
internal object CompatibilityReportWriter {
    fun write(
        output: OutputStream,
        appVersion: String,
        game: ImportedGame,
        route: RuntimeRoutePlan?,
        session: WebRuntimeSessionSummary?,
        device: RuntimeDeviceProfile,
        installedRuntimes: List<InstalledRuntimeArtifact>,
        generatedAtEpochMillis: Long = System.currentTimeMillis(),
    ) {
        require(generatedAtEpochMillis >= 0) { "report timestamp cannot be negative" }
        val detection = game.detection.primary
        val root = JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("appVersion", bounded(appVersion, MAX_TEXT_LENGTH))
            .put("generatedAtEpochMillis", generatedAtEpochMillis)
            .put(
                "game",
                JSONObject()
                    .put("id", bounded(game.id, MAX_ID_LENGTH))
                    .put("title", bounded(game.title, MAX_TEXT_LENGTH))
                    .put("buildId", FingerprintComputer.contentVersionId(game.fingerprint))
                    .put("indexedFiles", game.indexedFiles.coerceAtLeast(0))
                    .put("engine", detection.engine.name)
                    .put("confidence", detection.confidence.coerceIn(0, 100))
                    .put("architecture", detection.architecture.name)
                    .put("entryPointPresent", detection.entryPoint != null)
                    .put("evidenceCount", detection.evidence.size.coerceAtLeast(0))
                    .put(
                        "runtimeCandidates",
                        JSONArray(detection.runtimeCandidates.take(MAX_LIST_ITEMS).map { candidate ->
                            JSONObject()
                                .put("runtimeId", candidate.runtimeId.take(MAX_ID_LENGTH))
                                .put("score", candidate.score)
                                .put("reason", candidate.reason.take(MAX_TEXT_LENGTH))
                        }),
                    )
                    .put(
                        "warningCodes",
                        JSONArray(game.detection.indexWarnings.take(MAX_LIST_ITEMS).map { it.code.take(MAX_ID_LENGTH) }),
                    ),
            )
            .put(
                "device",
                JSONObject()
                    .put("androidApi", device.androidApi)
                    .put("abi", device.abi?.wireValue)
                    .put("nativePageSize", device.nativePageSize),
            )
            .put("route", routeJson(route))
            .put(
                "installedRuntimes",
                JSONArray(installedRuntimes.take(MAX_LIST_ITEMS).map { runtime ->
                    JSONObject()
                        .put("runtimeId", runtime.manifest.runtimeId)
                        .put("runtimeVersion", runtime.manifest.runtimeVersion)
                        .put("verified", runtime.verification.trusted)
                }),
            )
        session?.let { value ->
            root.put(
                "lastWebSession",
                JSONObject()
                    .put("state", value.state.name)
                    .put("diagnosticCount", value.diagnosticCount)
                    .put("updatedAtEpochMillis", value.updatedAtEpochMillis)
                    .apply { value.failureCode?.let { put("failureCode", it.take(MAX_ID_LENGTH)) } },
            )
        }

        val payload = root.toString().toByteArray(StandardCharsets.UTF_8)
        if (payload.isEmpty() || payload.size > MAX_REPORT_BYTES) {
            throw IOException("compatibility report exceeds the configured size limit")
        }
        output.write(payload)
    }

    private fun routeJson(route: RuntimeRoutePlan?): JSONObject = JSONObject().apply {
        route?.selected?.let { selected ->
            put(
                "selected",
                JSONObject()
                    .put("runtimeId", selected.runtime.manifest.runtimeId)
                    .put("runtimeVersion", selected.runtime.manifest.runtimeVersion)
                    .put("candidateScore", selected.candidate.score),
            )
        }
        put(
            "rejections",
            JSONArray(
                route?.rejections.orEmpty().take(MAX_LIST_ITEMS).map { rejection ->
                    JSONObject()
                        .put("runtimeId", rejection.runtimeId)
                        .put("code", rejection.code.name)
                        .put("detail", rejection.detail.take(MAX_TEXT_LENGTH))
                },
            ),
        )
    }

    private fun bounded(value: String, maxLength: Int): String = value.take(maxLength)

    private const val SCHEMA_VERSION = 1
    private const val MAX_ID_LENGTH = 128
    private const val MAX_TEXT_LENGTH = 256
    private const val MAX_LIST_ITEMS = 32
    private const val MAX_REPORT_BYTES = 256 * 1024
}
