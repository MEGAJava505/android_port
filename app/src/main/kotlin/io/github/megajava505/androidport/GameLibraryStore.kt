package io.github.megajava505.androidport

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import io.github.megajava505.androidport.detection.DetectionResult
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.EngineMatch
import io.github.megajava505.androidport.detection.GuestArchitecture
import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.detection.IndexWarning
import io.github.megajava505.androidport.detection.RuntimeCandidate
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class GameLibraryStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, FILE_NAME))

    @Synchronized
    fun load(): List<ImportedGame> {
        if (!file.baseFile.exists()) return emptyList()
        return runCatching {
            val root = JSONObject(file.openRead().bufferedReader().use { it.readText() })
            if (root.optInt("schemaVersion") != SCHEMA_VERSION) return emptyList()
            val games = root.getJSONArray("games")
            buildList {
                for (index in 0 until games.length()) {
                    decodeGame(games.getJSONObject(index))?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun save(games: List<ImportedGame>) {
        val root = JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("games", JSONArray().apply { games.forEach { put(encodeGame(it)) } })

        val output = file.startWrite()
        try {
            output.bufferedWriter().apply {
                write(root.toString())
                flush()
            }
            file.finishWrite(output)
        } catch (error: Throwable) {
            file.failWrite(output)
            throw error
        }
    }

    private fun encodeGame(game: ImportedGame): JSONObject {
        val primary = game.detection.primary
        return JSONObject()
            .put("id", game.id)
            .put("title", game.title)
            .put("sourceName", game.sourceName)
            .put("sourceUri", game.sourceUri.toString())
            .put("sourceKind", game.sourceKind.name)
            .put("indexedFiles", game.indexedFiles)
            .put("engine", primary.engine.name)
            .put("confidence", primary.confidence)
            .put("entryPoint", primary.entryPoint)
            .put("architecture", primary.architecture.name)
            .put("fingerprint", JSONObject().apply {
                put("algorithm", game.fingerprint.algorithm)
                put("values", JSONObject(game.fingerprint.values))
            })
            .put("runtimeCandidates", JSONArray().apply {
                primary.runtimeCandidates.forEach { candidate ->
                    put(
                        JSONObject()
                            .put("runtimeId", candidate.runtimeId)
                            .put("score", candidate.score)
                            .put("reason", candidate.reason),
                    )
                }
            })
            .put("warningCount", game.detection.indexWarnings.size)
    }

    private fun decodeGame(json: JSONObject): ImportedGame? = runCatching {
        val candidatesJson = json.optJSONArray("runtimeCandidates") ?: JSONArray()
        val candidates = buildList {
            for (index in 0 until candidatesJson.length()) {
                val candidate = candidatesJson.getJSONObject(index)
                add(
                    RuntimeCandidate(
                        runtimeId = candidate.getString("runtimeId"),
                        score = candidate.getInt("score"),
                        reason = candidate.optString("reason"),
                    ),
                )
            }
        }
        val primary = EngineMatch(
            engine = enumValueOrDefault(json.optString("engine"), EngineKind.UNKNOWN),
            confidence = json.optInt("confidence"),
            entryPoint = json.optString("entryPoint").takeIf(String::isNotEmpty),
            architecture = enumValueOrDefault(
                json.optString("architecture"),
                GuestArchitecture.UNKNOWN,
            ),
            evidence = emptyList(),
            runtimeCandidates = candidates,
        )
        val warningCount = json.optInt("warningCount").coerceAtLeast(0)
        val fingerprintJson = json.optJSONObject("fingerprint")
        val fingerprintValuesJson = fingerprintJson?.optJSONObject("values") ?: JSONObject()
        val fingerprintValues = buildMap {
            fingerprintValuesJson.keys().forEach { key -> put(key, fingerprintValuesJson.getString(key)) }
        }
        val sourceUri = Uri.parse(json.getString("sourceUri"))
        ImportedGame(
            id = json.getString("id"),
            title = json.getString("title"),
            sourceName = json.optString("sourceName").ifBlank { json.getString("title") },
            sourceUri = sourceUri,
            sourceKind = enumValueOrDefault(
                json.optString("sourceKind"),
                if (sourceUri.toString().endsWith(".zip", ignoreCase = true)) {
                    ImportSourceKind.ZIP_ARCHIVE
                } else {
                    ImportSourceKind.DOCUMENT_TREE
                },
            ),
            indexedFiles = json.optInt("indexedFiles"),
            detection = DetectionResult(
                primary,
                emptyList(),
                List(warningCount) { IndexWarning("persisted-warning", "details not persisted") },
            ),
            fingerprint = GameFingerprint(
                algorithm = fingerprintJson?.optString("algorithm").orEmpty(),
                values = fingerprintValues,
            ),
        )
    }.getOrNull()

    private inline fun <reified T : Enum<T>> enumValueOrDefault(value: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == value } ?: default

    private companion object {
        const val FILE_NAME = "game-library.json"
        const val SCHEMA_VERSION = 1
    }
}
