package io.github.megajava505.androidport

import io.github.megajava505.androidport.detection.AdapterOperation
import io.github.megajava505.androidport.detection.CompatibilityRecipe
import io.github.megajava505.androidport.detection.GameFingerprint

/** APK-authenticated recipes for exact game builds that need audited compatibility code. */
internal object BuiltinCompatibilityRecipeRegistry {
    val recipes: List<CompatibilityRecipe> = listOf(
        CompatibilityRecipe(
            adapterId = "lona-rpg-rgss3-0.8.8.3.2",
            schemaVersion = 1,
            fingerprints = listOf(
                GameFingerprint(
                    algorithm = "android-port-sha256-v1",
                    values = mapOf(
                        "file:data/scripts.rvdata2" to "08710c285c50c4fc741c571cefa45270a422f4346fd1bf951d29633c2a57ba60",
                        "file:game.ini" to "294e8a1b4946e1f136eeca842bca654455edf77e39cea822921374f1845ff860",
                    ),
                ),
            ),
            runtimeId = "mkxp-rgss",
            operations = listOf(
                AdapterOperation.DisablePlugin("Data/Scripts/Frames/RVscript/490_F1AltEnterF12.rb"),
                AdapterOperation.SetRuntimeOption("androidPortCompatibilityModules", "lona-rpg-0.8.8"),
            ),
            savePaths = buildList {
                (1..42).forEach { slot -> add("Save${slot.toString().padStart(2, '0')}.rvdata2") }
                add("SavAuto.rvdata2")
                add("SavDoomMode.rvdata2")
                add("GameLona.ini")
                add("GameMods.ini")
            },
            fallbackRuntimeId = "wine-safe",
        ),
    )
}
