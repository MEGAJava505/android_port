package io.github.megajava505.androidport.detection

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RpgMakerRuntimeProbeTest {
    @Test
    fun detectsRgss301AndMissingRtpDeclaration() {
        val assessment = assess(
            "Game.ini",
            "[Game]\nLibrary=System\\\\RGSS301.dll\nScripts=Data\\\\Scripts.rvdata2\nRTP=\n",
            EngineKind.RPG_MAKER_VX_ACE,
        )

        assertEquals("rgss301.dll", assessment.rgssLibrary)
        assertEquals(301, assessment.rgssVersion)
        assertEquals(false, assessment.rtpDeclared)
        assertTrue(assessment.runtimeCandidate().reason.contains("rgss301.dll"))
    }

    @Test
    fun detectsEasyRpgRouteWithoutInventingRtpPresence() {
        val assessment = assess(
            "RPG_RT.exe",
            "",
            EngineKind.RPG_MAKER_2000_2003,
        )

        assertNull(assessment.metadataPath)
        assertNull(assessment.rtpDeclared)
        assertEquals("easyrpg", assessment.runtimeCandidate().runtimeId)
        assertTrue(assessment.runtimeCandidate().reason.contains("user-supplied"))
    }

    @Test
    fun boundsGameIniReads() {
        val index = GameFileIndex.fromFiles(listOf(GameFile("Game.ini")))
        val assessment = RpgMakerRuntimeProbe.assess(
            index,
            EngineKind.RPG_MAKER_XP,
            GameContentReader { ByteArrayInputStream(ByteArray(17)) },
            maxMetadataBytes = 16,
        )

        assertEquals("rpgmaker-runtime-unreadable", assessment.warnings.single().code)
    }

    private fun assess(path: String, contents: String, engine: EngineKind): RpgMakerRuntimeAssessment {
        val index = GameFileIndex.fromFiles(listOf(GameFile(path, contents.length.toLong())))
        return RpgMakerRuntimeProbe.assess(
            index,
            engine,
            GameContentReader { requested ->
                contents.takeIf { requested == path }?.toByteArray()?.inputStream()
            },
        )
    }
}
