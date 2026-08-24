package io.github.megajava505.androidport.detection

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RpgMakerNativeDependencyProbeTest {
    @Test
    fun `detects Win32 API native DLL and process dependencies without executing scripts`() {
        val files = mapOf(
            "Data/Scripts/fullscreen.rb" to "Win32API.new('user32', 'FindWindow', 'pp', 'i')",
            "ModScripts/palette.rb" to "Win32API.new(\"Mods/Palette_Optimization.dll\", \"run\", \"V\", \"V\")",
            "Data/Scripts/tool.rb" to "IO.popen('helper.exe')",
        )
        val assessment = assess(files)

        assertTrue(assessment.requiresCompatibilityAdapter)
        assertEquals(3, assessment.scannedFiles)
        assertTrue(assessment.findings.any { it.kind == RpgMakerNativeDependencyKind.WIN32_API })
        assertTrue(
            assessment.findings.any {
                it.kind == RpgMakerNativeDependencyKind.NATIVE_LIBRARY &&
                    it.reference == "palette_optimization.dll"
            },
        )
        assertTrue(assessment.findings.any { it.kind == RpgMakerNativeDependencyKind.EXTERNAL_PROCESS })
    }

    @Test
    fun `ignores ordinary Ruby scripts and bounds oversized input`() {
        val ordinary = assess(
            mapOf("Data/Scripts/game.rb" to "# Win32API.new('user32')\nclass Game; def run; true; end; end"),
        )
        assertFalse(ordinary.requiresCompatibilityAdapter)

        val oversizedBytes = ByteArray(17) { 'x'.code.toByte() }
        val index = GameFileIndex.fromFiles(listOf(GameFile("Data/Scripts/large.rb", oversizedBytes.size.toLong())))
        val bounded = RpgMakerNativeDependencyProbe.assess(
            index,
            GameContentReader { ByteArrayInputStream(oversizedBytes) },
            maxBytesPerFile = 16,
        )
        assertEquals("rpgmaker-native-script-skipped", bounded.warnings.single().code)
        assertEquals(0, bounded.scannedFiles)
    }

    private fun assess(files: Map<String, String>): RpgMakerNativeDependencyAssessment {
        val encoded = files.mapValues { it.value.toByteArray() }
        val index = GameFileIndex.fromFiles(
            encoded.map { (path, bytes) -> GameFile(path, bytes.size.toLong()) },
        )
        return RpgMakerNativeDependencyProbe.assess(
            index,
            GameContentReader { path -> encoded[path]?.let(::ByteArrayInputStream) },
        )
    }
}
