package io.github.megajava505.androidport

import io.github.megajava505.androidport.adapter.CompatibilityRecipeRegistry
import io.github.megajava505.androidport.detection.CompatibilityRecipeValidator
import io.github.megajava505.androidport.detection.GameFingerprint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinCompatibilityRecipeRegistryTest {
    @Test
    fun lonaRecipeIsValidAndMatchesExactBuildMarkers() {
        val recipe = BuiltinCompatibilityRecipeRegistry.recipes.single()
        assertTrue(CompatibilityRecipeValidator.validate(recipe).isEmpty())
        assertEquals("mkxp-rgss", recipe.runtimeId)
        val actual = GameFingerprint(
            "android-port-sha256-v1",
            recipe.fingerprints.single().values + ("structure.v1" to "0".repeat(64)),
        )
        assertEquals(
            recipe.adapterId,
            CompatibilityRecipeRegistry.match(actual, listOf(recipe)).matches.single().recipe.adapterId,
        )
        assertEquals(42, recipe.savePaths.count { it.startsWith("Save") })
        assertTrue("Save01.rvdata2" in recipe.savePaths)
        assertTrue("Save42.rvdata2" in recipe.savePaths)
        assertTrue("SavAuto.rvdata2" in recipe.savePaths)
        assertTrue("GameLona.ini" in recipe.savePaths)
        assertTrue("GameMods.ini" in recipe.savePaths)
    }
}
