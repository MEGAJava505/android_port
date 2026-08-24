package io.github.megajava505.androidport.runtimemkxp

import io.github.megajava505.androidport.detection.EngineKind
import org.junit.Assert.assertEquals
import org.junit.Test

class MkxpLaunchPlanDefaultsTest {
    @Test
    fun selectsGenerationSpecificArchive() {
        val cases = listOf(
            Triple("RGSS104E.dll", EngineKind.RPG_MAKER_XP, "Data/Scripts.rxdata"),
            Triple("RGSS202E.dll", EngineKind.RPG_MAKER_VX, "Data/Scripts.rvdata"),
            Triple("RGSS301.dll", EngineKind.RPG_MAKER_VX_ACE, "Data/Scripts.rvdata2"),
        )
        cases.forEach { (library, engine, archive) ->
            val plan = MkxpLaunchPlanParser.parse(
                "[Game]\nLibrary=$library\n".toByteArray(),
                engine,
                emptyMap(),
                emptyList(),
            )
            assertEquals(archive, plan.scriptsArchive)
        }
    }
}
