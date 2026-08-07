package io.github.megajava505.androidport.detection

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RenPyVersionProbeTest {
    @Test
    fun selectsPython3ChannelFromVersionTuple() {
        val assessment = assess(
            "renpy/__init__.py",
            "version_tuple = (8, 3, 2, 24090902)\n",
        )

        assertEquals(RenPyEngineVersion(8, 3, 2), assessment.version)
        assertEquals(3, assessment.pythonMajor)
        assertEquals("renpy-8", assessment.runtimeCandidate().runtimeId)
        assertTrue(assessment.warnings.isEmpty())
    }

    @Test
    fun selectsPython2ChannelFromVersionStringInsidePrefixedGame() {
        val assessment = assess(
            "Novel/renpy/_version.py",
            "version = \"Ren'Py 7.4.11.2266\"\n",
        )

        assertEquals(RenPyEngineVersion(7, 4, 11), assessment.version)
        assertEquals(2, assessment.pythonMajor)
        assertEquals("renpy-7", assessment.runtimeId)
    }

    @Test
    fun keepsGenericChannelWhenMetadataCannotProveAVersion() {
        val assessment = assess("renpy/__init__.py", "version = development\n")

        assertNull(assessment.version)
        assertEquals("renpy-compatible", assessment.runtimeId)
        assertEquals("renpy-version-unknown", assessment.warnings.single().code)
    }

    @Test
    fun rejectsMetadataBeyondTheReadBound() {
        val index = GameFileIndex.fromFiles(listOf(GameFile("renpy/__init__.py")))
        val assessment = RenPyVersionProbe.assess(
            index = index,
            reader = GameContentReader { ByteArrayInputStream(ByteArray(17)) },
            maxMetadataBytes = 16,
        )

        assertNull(assessment.version)
        assertEquals("renpy-version-unreadable", assessment.warnings.single().code)
    }

    private fun assess(path: String, contents: String): RenPyVersionAssessment {
        val index = GameFileIndex.fromFiles(listOf(GameFile(path, contents.length.toLong())))
        return RenPyVersionProbe.assess(
            index,
            GameContentReader { requested ->
                contents.takeIf { requested == path }?.toByteArray()?.inputStream()
            },
        )
    }
}
