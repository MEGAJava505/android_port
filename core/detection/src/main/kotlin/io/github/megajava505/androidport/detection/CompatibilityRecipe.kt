package io.github.megajava505.androidport.detection

data class GameFingerprint(
    val algorithm: String,
    val values: Map<String, String>,
)

data class CompatibilityRecipe(
    val adapterId: String,
    val schemaVersion: Int,
    val fingerprints: List<GameFingerprint>,
    val runtimeId: String,
    val runtimeVersionConstraint: String? = null,
    val operations: List<AdapterOperation> = emptyList(),
    val inputProfileId: String? = null,
    val savePaths: List<String> = emptyList(),
    val fallbackRuntimeId: String? = null,
)

sealed interface AdapterOperation {
    data class DisablePlugin(val relativePath: String) : AdapterOperation
    data class SetRuntimeOption(val key: String, val value: String) : AdapterOperation
    data class AddLaunchArgument(val value: String) : AdapterOperation
    data class MapSavePath(val relativePath: String) : AdapterOperation
}
