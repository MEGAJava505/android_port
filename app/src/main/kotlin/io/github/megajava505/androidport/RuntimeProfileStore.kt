package io.github.megajava505.androidport

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Persists only a user's preferred runtime ID; game content and payloads never enter this file. */
internal class RuntimeProfileStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, FILE_NAME))

    @Synchronized
    fun load(): Map<String, String> {
        if (!file.baseFile.isFile || file.baseFile.length() !in 1..MAX_BYTES) return emptyMap()
        return runCatching {
            val root = JSONObject(file.openRead().bufferedReader().use { it.readText() })
            if (root.optInt("schemaVersion") != SCHEMA_VERSION) return emptyMap()
            val profiles = root.optJSONArray("profiles") ?: return emptyMap()
            buildMap {
                for (index in 0 until profiles.length().coerceAtMost(MAX_PROFILES)) {
                    val profile = profiles.optJSONObject(index) ?: continue
                    val gameId = profile.optString("gameId")
                    val runtimeId = profile.optString("runtimeId")
                    if (IDENTIFIER.matches(gameId) && IDENTIFIER.matches(runtimeId)) {
                        put(gameId, runtimeId)
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    @Synchronized
    fun setPreferredRuntime(gameId: String, runtimeId: String?) {
        require(IDENTIFIER.matches(gameId)) { "invalid game ID" }
        runtimeId?.let { require(IDENTIFIER.matches(it)) { "invalid runtime ID" } }
        val profiles = load().toMutableMap()
        if (runtimeId == null) profiles.remove(gameId) else profiles[gameId] = runtimeId
        save(profiles)
    }

    private fun save(profiles: Map<String, String>) {
        val root = JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("profiles", JSONArray().apply {
                profiles.entries
                    .sortedBy(Map.Entry<String, String>::key)
                    .take(MAX_PROFILES)
                    .forEach { (gameId, runtimeId) ->
                        put(JSONObject().put("gameId", gameId).put("runtimeId", runtimeId))
                    }
            })
        val output = file.startWrite()
        try {
            output.bufferedWriter().use { writer ->
                writer.write(root.toString())
            }
            file.finishWrite(output)
        } catch (error: Throwable) {
            file.failWrite(output)
            throw error
        }
    }

    private companion object {
        const val FILE_NAME = "runtime-profiles.json"
        const val SCHEMA_VERSION = 1
        const val MAX_PROFILES = 4_096
        const val MAX_BYTES = 512L * 1024
        val IDENTIFIER = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
    }
}
