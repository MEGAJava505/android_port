package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.detection.AdapterOperation
import io.github.megajava505.androidport.detection.CompatibilityRecipe
import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.runtimeapi.RuntimeManifest
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalog
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** Stable, domain-separated binary representation signed by schema-v1 publishers. */
object ManifestCanonicalizer {
    fun runtime(manifest: RuntimeManifest): ByteArray = encode(RUNTIME_DOMAIN) {
        putInt(manifest.schemaVersion)
        putString(manifest.runtimeId)
        putString(manifest.displayName)
        putString(manifest.runtimeVersion)
        putInt(manifest.pluginApiVersion)
        putString(manifest.kind.wireValue)
        putInt(manifest.minAndroidApi)
        putStrings(manifest.supportedAbis.map { it.wireValue }.sorted())
        putStrings(manifest.supportedEngines.map { it.name }.sorted())
        putString(manifest.entryPointService)
        putStrings(manifest.capabilities.map { it.wireValue }.sorted())
        putInts(manifest.nativePageSizes.sorted())
        putString(manifest.artifactSha256)
    }

    fun catalog(catalog: RuntimeCatalog): ByteArray = encode(CATALOG_DOMAIN) {
        putInt(catalog.schemaVersion)
        putString(catalog.catalogId)
        putLong(catalog.generatedAtEpochMillis)
        putLong(catalog.expiresAtEpochMillis)
        val entries = catalog.entries.sortedWith(compareBy({ it.runtimeId }, { it.runtimeVersion }))
        putInt(entries.size)
        entries.forEach { entry ->
            putString(entry.runtimeId)
            putString(entry.runtimeVersion)
            putString(entry.packageSha256)
            putLong(entry.packageBytes)
            putString(entry.packageUrl)
            putNullableString(entry.releaseNotes)
        }
    }

    fun recipe(recipe: CompatibilityRecipe): ByteArray = encode(RECIPE_DOMAIN) {
        putInt(recipe.schemaVersion)
        putString(recipe.adapterId)
        putInt(recipe.fingerprints.size)
        recipe.fingerprints.forEach(::putFingerprint)
        putString(recipe.runtimeId)
        putNullableString(recipe.runtimeVersionConstraint)
        putInt(recipe.operations.size)
        recipe.operations.forEach(::putOperation)
        putNullableString(recipe.inputProfileId)
        putStrings(recipe.savePaths)
        putNullableString(recipe.fallbackRuntimeId)
    }

    private fun encode(domain: String, block: CanonicalOutput.() -> Unit): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            CanonicalOutput(output).apply {
                putString(domain)
                block()
            }
        }
        return bytes.toByteArray()
    }

    private class CanonicalOutput(private val output: DataOutputStream) {
        fun putInt(value: Int) = output.writeInt(value)

        fun putLong(value: Long) = output.writeLong(value)

        fun putString(value: String) {
            val bytes = value.toByteArray(Charsets.UTF_8)
            output.writeInt(bytes.size)
            output.write(bytes)
        }

        fun putNullableString(value: String?) {
            output.writeBoolean(value != null)
            value?.let(::putString)
        }

        fun putStrings(values: Collection<String>) {
            putInt(values.size)
            values.forEach(::putString)
        }

        fun putInts(values: Collection<Int>) {
            putInt(values.size)
            values.forEach(::putInt)
        }

        fun putFingerprint(fingerprint: GameFingerprint) {
            putString(fingerprint.algorithm)
            putInt(fingerprint.values.size)
            fingerprint.values.toSortedMap().forEach { (key, value) ->
                putString(key)
                putString(value)
            }
        }

        fun putOperation(operation: AdapterOperation) {
            when (operation) {
                is AdapterOperation.DisablePlugin -> {
                    putString("disable-plugin")
                    putString(operation.relativePath)
                }

                is AdapterOperation.SetRuntimeOption -> {
                    putString("set-runtime-option")
                    putString(operation.key)
                    putString(operation.value)
                }

                is AdapterOperation.AddLaunchArgument -> {
                    putString("add-launch-argument")
                    putString(operation.value)
                }

                is AdapterOperation.MapSavePath -> {
                    putString("map-save-path")
                    putString(operation.relativePath)
                }
            }
        }
    }

    private const val RUNTIME_DOMAIN = "android-port/runtime-manifest/v1"
    private const val RECIPE_DOMAIN = "android-port/compatibility-recipe/v1"
    private const val CATALOG_DOMAIN = "android-port/runtime-catalog/v1"
}
