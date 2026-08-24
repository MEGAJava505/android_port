package io.github.megajava505.androidport.runtimemkxp

import io.github.megajava505.androidport.detection.EngineKind
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class MkxpLaunchPlanParserTest {
    @Test
    fun parsesRgss3MetadataAndOptions() {
        val plan = MkxpLaunchPlanParser.parse(
            "[Game]\nLibrary=RGSS301.dll\nScripts=Data/Scripts.rvdata2\nTitle=Lona\nRTP1=RPGVXAce\nRTP2=Extra Pack\n".toByteArray(),
            EngineKind.RPG_MAKER_VX_ACE,
            mapOf("encoding" to "shift_jis"),
            listOf("--debug"),
        )
        assertEquals(RgssGeneration.RGSS3, plan.generation)
        assertEquals("Data/Scripts.rvdata2", plan.scriptsArchive)
        assertEquals("SHIFT_JIS", plan.encoding)
        assertEquals(listOf("RPGVXAce", "Extra Pack"), plan.rtpNames)
        assertEquals(listOf("--debug"), plan.launchArguments)
    }

    @Test
    fun rejectsEngineMismatch() {
        expectIllegalArgument {
            MkxpLaunchPlanParser.parse(
                "[Game]\nLibrary=RGSS301.dll\n".toByteArray(),
                EngineKind.RPG_MAKER_XP,
                emptyMap(),
                emptyList(),
            )
        }
    }

    @Test
    fun rejectsTraversalInScriptsArchive() {
        expectIllegalArgument {
            MkxpLaunchPlanParser.parse(
                "[Game]\nLibrary=RGSS301.dll\nScripts=../Scripts.rvdata2\n".toByteArray(),
                EngineKind.RPG_MAKER_VX_ACE,
                emptyMap(),
                emptyList(),
            )
        }
    }

    @Test
    fun rejectsRtpPathInsteadOfLogicalName() {
        expectIllegalArgument {
            MkxpLaunchPlanParser.parse(
                "[Game]\nLibrary=RGSS301.dll\nRTP1=../RPGVXAce\n".toByteArray(),
                EngineKind.RPG_MAKER_VX_ACE,
                emptyMap(),
                emptyList(),
            )
        }
    }

    private fun expectIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
