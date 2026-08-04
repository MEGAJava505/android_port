package io.github.megajava505.androidport.detection

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CompatibilityRecipeValidatorTest {
    @Test
    fun `accepts a bounded reversible recipe`() {
        val recipe = validRecipe().copy(
            operations = listOf(
                AdapterOperation.DisablePlugin("www/js/plugins/unsupported.js"),
                AdapterOperation.SetRuntimeOption("web.mediaFallback", "enabled"),
                AdapterOperation.AddLaunchArgument("--safe-mode"),
                AdapterOperation.MapSavePath("www/save"),
            ),
            savePaths = listOf("www/save"),
            fallbackRuntimeId = "wine.box64",
        )

        assertEquals(emptyList(), CompatibilityRecipeValidator.validate(recipe))
    }

    @Test
    fun `rejects traversal and an unbound recipe`() {
        val recipe = validRecipe().copy(
            fingerprints = emptyList(),
            operations = listOf(
                AdapterOperation.DisablePlugin("../../outside.dll"),
                AdapterOperation.AddLaunchArgument(""),
            ),
            runtimeId = "Runtime With Spaces",
        )

        val codes = CompatibilityRecipeValidator.validate(recipe).map { it.code }.toSet()

        assertTrue("invalid-count" in codes)
        assertTrue("unsafe-path" in codes)
        assertTrue("invalid-value" in codes)
        assertTrue("invalid-id" in codes)
    }

    @Test
    fun `rejects a fingerprint that is not a sha256 value`() {
        val recipe = validRecipe().copy(
            fingerprints = listOf(GameFingerprint("android-port-sha256-v1", mapOf("structure.v1" to "abc"))),
        )

        assertEquals("invalid-value", CompatibilityRecipeValidator.validate(recipe).single().code)
    }

    private fun validRecipe() = CompatibilityRecipe(
        adapterId = "rpg-maker.example-fix",
        schemaVersion = CompatibilityRecipeValidator.SCHEMA_VERSION,
        fingerprints = listOf(
            GameFingerprint(
                algorithm = "android-port-sha256-v1",
                values = mapOf("structure.v1" to "0".repeat(64)),
            ),
        ),
        runtimeId = "builtin.web",
        runtimeVersionConstraint = ">=1.0.0 <2.0.0",
    )
}
