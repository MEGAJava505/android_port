package io.github.megajava505.androidport.adapter

import io.github.megajava505.androidport.detection.AdapterOperation
import io.github.megajava505.androidport.detection.CompatibilityRecipe
import io.github.megajava505.androidport.detection.CompatibilityRecipeValidator
import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.detection.RecipeViolation
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale

data class CompatibilityOverlay(
    val adapterId: String,
    val schemaVersion: Int,
    val recipeDigest: String,
    val runtimeId: String,
    val runtimeVersionConstraint: String?,
    val fallbackRuntimeId: String?,
    val inputProfileId: String?,
    val disabledPluginPaths: Set<String>,
    val runtimeOptions: Map<String, String>,
    val launchArguments: List<String>,
    val savePaths: List<String>,
)

data class RecipeMatch(
    val recipe: CompatibilityRecipe,
    val matchedFingerprint: GameFingerprint,
    val specificity: Int,
)

data class RejectedRecipe(
    val adapterId: String,
    val violations: List<RecipeViolation>,
)

data class RecipeRegistryReport(
    val matches: List<RecipeMatch>,
    val rejected: List<RejectedRecipe>,
)

object CompatibilityRecipeRegistry {
    fun match(
        gameFingerprint: GameFingerprint,
        recipes: Iterable<CompatibilityRecipe>,
    ): RecipeRegistryReport {
        val matches = mutableListOf<RecipeMatch>()
        val rejected = mutableListOf<RejectedRecipe>()
        val seenAdapters = hashSetOf<String>()

        recipes.forEach { recipe ->
            val violations = CompatibilityRecipeValidator.validate(recipe).toMutableList()
            if (!seenAdapters.add(recipe.adapterId)) {
                violations += RecipeViolation("adapterId", "duplicate-adapter", "adapter IDs must be unique")
            }
            if (violations.isNotEmpty()) {
                rejected += RejectedRecipe(recipe.adapterId, violations)
                return@forEach
            }
            recipe.fingerprints
                .filter { expected -> expected.matches(gameFingerprint) }
                .maxByOrNull { it.values.size }
                ?.let { fingerprint ->
                    matches += RecipeMatch(recipe, fingerprint, fingerprint.values.size)
                }
        }

        return RecipeRegistryReport(
            matches = matches.sortedWith(
                compareByDescending<RecipeMatch> { it.specificity }
                    .thenBy { it.recipe.adapterId },
            ),
            rejected = rejected,
        )
    }

    private fun GameFingerprint.matches(actual: GameFingerprint): Boolean =
        algorithm == actual.algorithm && values.all { (key, value) -> actual.values[key] == value }
}

object CompatibilityOverlayBuilder {
    fun build(recipe: CompatibilityRecipe): CompatibilityOverlay {
        val violations = CompatibilityRecipeValidator.validate(recipe)
        require(violations.isEmpty()) {
            violations.joinToString(prefix = "invalid compatibility recipe: ") { "${it.path}:${it.code}" }
        }

        val disabled = linkedSetOf<String>()
        val options = linkedMapOf<String, String>()
        val arguments = mutableListOf<String>()
        val saves = linkedSetOf<String>()
        saves += recipe.savePaths
        recipe.operations.forEach { operation ->
            when (operation) {
                is AdapterOperation.DisablePlugin -> disabled += operation.relativePath
                is AdapterOperation.SetRuntimeOption -> options[operation.key] = operation.value
                is AdapterOperation.AddLaunchArgument -> arguments += operation.value
                is AdapterOperation.MapSavePath -> saves += operation.relativePath
            }
        }

        return CompatibilityOverlay(
            adapterId = recipe.adapterId,
            schemaVersion = recipe.schemaVersion,
            recipeDigest = digest(recipe),
            runtimeId = recipe.runtimeId,
            runtimeVersionConstraint = recipe.runtimeVersionConstraint,
            fallbackRuntimeId = recipe.fallbackRuntimeId,
            inputProfileId = recipe.inputProfileId,
            disabledPluginPaths = disabled,
            runtimeOptions = options,
            launchArguments = arguments,
            savePaths = saves.toList(),
        )
    }

    fun digest(recipe: CompatibilityRecipe): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.putString(recipe.adapterId)
        digest.putInt(recipe.schemaVersion)
        recipe.fingerprints
            .sortedWith(compareBy<GameFingerprint> { it.algorithm }.thenBy { it.values.toSortedMap().toString() })
            .forEach { fingerprint ->
                digest.putString(fingerprint.algorithm)
                fingerprint.values.toSortedMap().forEach { (key, value) ->
                    digest.putString(key)
                    digest.putString(value)
                }
            }
        digest.putString(recipe.runtimeId)
        digest.putNullableString(recipe.runtimeVersionConstraint)
        recipe.operations.forEach { operation ->
            when (operation) {
                is AdapterOperation.DisablePlugin -> {
                    digest.putString("disable-plugin")
                    digest.putString(operation.relativePath)
                }
                is AdapterOperation.SetRuntimeOption -> {
                    digest.putString("set-runtime-option")
                    digest.putString(operation.key)
                    digest.putString(operation.value)
                }
                is AdapterOperation.AddLaunchArgument -> {
                    digest.putString("add-launch-argument")
                    digest.putString(operation.value)
                }
                is AdapterOperation.MapSavePath -> {
                    digest.putString("map-save-path")
                    digest.putString(operation.relativePath)
                }
            }
        }
        digest.putNullableString(recipe.inputProfileId)
        recipe.savePaths.forEach { path -> digest.putString(path) }
        digest.putNullableString(recipe.fallbackRuntimeId)
        return digest.digest().joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
    }

    private fun MessageDigest.putString(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        putInt(bytes.size)
        update(bytes)
    }

    private fun MessageDigest.putNullableString(value: String?) {
        update((if (value == null) 0 else 1).toByte())
        value?.let { present -> putString(present) }
    }

    private fun MessageDigest.putInt(value: Int) {
        update(ByteBuffer.allocate(Int.SIZE_BYTES).order(ByteOrder.BIG_ENDIAN).putInt(value).array())
    }
}
