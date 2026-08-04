package io.github.megajava505.androidport.detection

import java.util.Locale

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

data class RecipeViolation(
    val path: String,
    val code: String,
    val detail: String,
)

sealed interface AdapterOperation {
    data class DisablePlugin(val relativePath: String) : AdapterOperation
    data class SetRuntimeOption(val key: String, val value: String) : AdapterOperation
    data class AddLaunchArgument(val value: String) : AdapterOperation
    data class MapSavePath(val relativePath: String) : AdapterOperation
}

object CompatibilityRecipeValidator {
    const val SCHEMA_VERSION = 1

    private val identifier = Regex("^[a-z0-9]+(?:[._-][a-z0-9]+)*$")
    private val fingerprintAlgorithm = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")
    private val fingerprintKey = Regex("^[A-Za-z0-9][A-Za-z0-9._:/-]{0,511}$")
    private val fingerprintValue = Regex("^[0-9a-f]{64}$")
    private val optionKey = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")

    fun validate(recipe: CompatibilityRecipe): List<RecipeViolation> = buildList {
        if (recipe.schemaVersion != SCHEMA_VERSION) {
            add("schemaVersion", "unsupported-version", "expected $SCHEMA_VERSION")
        }
        validateIdentifier("adapterId", recipe.adapterId)
        validateIdentifier("runtimeId", recipe.runtimeId)
        recipe.fallbackRuntimeId?.let { fallback ->
            validateIdentifier("fallbackRuntimeId", fallback)
            if (fallback == recipe.runtimeId) {
                add("fallbackRuntimeId", "same-as-primary", "fallback must select a different runtime")
            }
        }
        recipe.inputProfileId?.let { validateIdentifier("inputProfileId", it) }

        if (recipe.runtimeVersionConstraint?.let { it.isBlank() || it.length > 128 || '\u0000' in it } == true) {
            add("runtimeVersionConstraint", "invalid-constraint", "must contain 1 to 128 characters without NUL")
        }
        if (recipe.fingerprints.isEmpty() || recipe.fingerprints.size > MAX_FINGERPRINTS) {
            add("fingerprints", "invalid-count", "must contain 1 to $MAX_FINGERPRINTS entries")
        }
        recipe.fingerprints.forEachIndexed { index, fingerprint ->
            val prefix = "fingerprints[$index]"
            if (!fingerprintAlgorithm.matches(fingerprint.algorithm)) {
                add("$prefix.algorithm", "invalid-algorithm", "invalid fingerprint algorithm identifier")
            }
            if (fingerprint.values.isEmpty() || fingerprint.values.size > MAX_FINGERPRINT_VALUES) {
                add("$prefix.values", "invalid-count", "must contain 1 to $MAX_FINGERPRINT_VALUES values")
            }
            fingerprint.values.forEach { (key, value) ->
                if (!fingerprintKey.matches(key)) {
                    add("$prefix.values", "invalid-key", key)
                }
                if (!fingerprintValue.matches(value)) {
                    add("$prefix.values.$key", "invalid-value", "expected a lowercase SHA-256 value")
                }
            }
        }

        if (recipe.operations.size > MAX_OPERATIONS) {
            add("operations", "too-many", "at most $MAX_OPERATIONS operations are allowed")
        }
        recipe.operations.forEachIndexed { index, operation ->
            val prefix = "operations[$index]"
            when (operation) {
                is AdapterOperation.DisablePlugin -> validatePath("$prefix.relativePath", operation.relativePath)
                is AdapterOperation.MapSavePath -> validatePath("$prefix.relativePath", operation.relativePath)
                is AdapterOperation.SetRuntimeOption -> {
                    if (!optionKey.matches(operation.key)) {
                        add("$prefix.key", "invalid-option", "invalid runtime option name")
                    }
                    validateText("$prefix.value", operation.value, MAX_OPTION_VALUE_LENGTH, allowBlank = true)
                }
                is AdapterOperation.AddLaunchArgument ->
                    validateText("$prefix.value", operation.value, MAX_ARGUMENT_LENGTH, allowBlank = false)
            }
        }
        val optionKeys = recipe.operations.filterIsInstance<AdapterOperation.SetRuntimeOption>().map { it.key }
        if (optionKeys.distinct().size != optionKeys.size) {
            add("operations", "duplicate-option", "a runtime option may be assigned only once")
        }
        val disabledPaths = recipe.operations.filterIsInstance<AdapterOperation.DisablePlugin>()
            .map { it.relativePath.lowercase(Locale.ROOT) }
        if (disabledPaths.distinct().size != disabledPaths.size) {
            add("operations", "duplicate-disabled-path", "a plugin path may be disabled only once")
        }
        recipe.savePaths.forEachIndexed { index, path -> validatePath("savePaths[$index]", path) }
        if (recipe.savePaths.distinctBy(String::lowercase).size != recipe.savePaths.size) {
            add("savePaths", "duplicate", "paths must be unique ignoring case")
        }
    }

    private fun MutableList<RecipeViolation>.validateIdentifier(path: String, value: String) {
        if (!identifier.matches(value)) add(path, "invalid-id", "invalid identifier")
    }

    private fun MutableList<RecipeViolation>.validatePath(path: String, value: String) {
        when (val result = SafeRelativePath.normalize(value)) {
            is PathResult.Invalid -> add(path, "unsafe-path", result.reason)
            is PathResult.Valid -> if (result.path != value) {
                add(path, "non-canonical-path", "store a normalized relative path")
            }
        }
    }

    private fun MutableList<RecipeViolation>.validateText(
        path: String,
        value: String,
        maxLength: Int,
        allowBlank: Boolean,
    ) {
        if ('\u0000' in value || value.length > maxLength || (!allowBlank && value.isBlank())) {
            add(path, "invalid-value", "invalid or oversized text value")
        }
    }

    private fun MutableList<RecipeViolation>.add(path: String, code: String, detail: String) {
        add(RecipeViolation(path, code, detail))
    }

    private const val MAX_FINGERPRINTS = 32
    private const val MAX_FINGERPRINT_VALUES = 64
    private const val MAX_OPERATIONS = 128
    private const val MAX_OPTION_VALUE_LENGTH = 4_096
    private const val MAX_ARGUMENT_LENGTH = 1_024
}
