package io.github.megajava505.androidport.detection

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WebRuntimeProbeTest {
    @Test
    fun `accepts a normal RPG Maker web export`() {
        val files = mapOf(
            "www/index.html" to "<canvas></canvas>",
            "www/js/rmmz_core.js" to "window.Graphics = {};",
            "www/js/plugins.js" to "var plugins = [];",
        )

        val assessment = assess(files, EngineKind.RPG_MAKER_MZ, "www/index.html")

        assertEquals(WebRuntimeDecision.COMPATIBLE, assessment.decision)
        assertTrue(assessment.issues.isEmpty())
    }

    @Test
    fun `routes an enabled desktop-only plugin to Windows fallback`() {
        val files = mapOf(
            "www/index.html" to "<canvas></canvas>",
            "www/js/rpg_core.js" to "window.Graphics = {};",
            "www/js/plugins.js" to
                """var plugins = [{"name":"DesktopSave","status":true,"parameters":{}}];""",
            "www/js/plugins/DesktopSave.js" to "const fs = require('fs');",
        )

        val assessment = assess(files, EngineKind.RPG_MAKER_MV, "www/index.html")

        assertEquals(WebRuntimeDecision.WINDOWS_FALLBACK, assessment.decision)
        assertEquals("enabled-plugin-needs-node", assessment.issues.single().code)
    }

    @Test
    fun `ignores a disabled desktop-only plugin`() {
        val files = mapOf(
            "www/index.html" to "<canvas></canvas>",
            "www/js/rpg_core.js" to "window.Graphics = {};",
            "www/js/plugins.js" to
                """var plugins = [{"name":"DesktopSave","status":false,"parameters":{}}];""",
            "www/js/plugins/DesktopSave.js" to "const fs = require('fs');",
        )

        assertEquals(
            WebRuntimeDecision.COMPATIBLE,
            assess(files, EngineKind.RPG_MAKER_MV, "www/index.html").decision,
        )
    }

    @Test
    fun `routes native Node modules to Windows without reading them`() {
        val files = mapOf(
            "index.html" to "<canvas></canvas>",
            "native/addon.node" to "binary",
        )

        val assessment = assess(files, EngineKind.HTML5, "index.html")

        assertEquals(WebRuntimeDecision.WINDOWS_FALLBACK, assessment.decision)
        assertEquals("native-node-module", assessment.issues.single().code)
    }

    private fun assess(
        files: Map<String, String>,
        engine: EngineKind,
        entryPoint: String,
    ): WebRuntimeAssessment {
        val index = GameFileIndex.fromFiles(
            files.map { (path, content) -> GameFile(path, content.toByteArray().size.toLong()) },
        )
        return WebRuntimeProbe.assess(
            index = index,
            engine = engine,
            entryPoint = entryPoint,
            reader = GameContentReader { path -> files[path]?.toByteArray()?.let(::ByteArrayInputStream) },
        )
    }
}
