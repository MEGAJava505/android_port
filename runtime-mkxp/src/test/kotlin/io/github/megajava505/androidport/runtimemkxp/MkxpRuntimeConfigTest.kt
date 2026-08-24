package io.github.megajava505.androidport.runtimemkxp

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.junit.Assert.assertTrue
import org.junit.Test

class MkxpRuntimeConfigTest {
    @Test
    fun writesTypedOverlayWithoutTreatingValuesAsJson() {
        val root = Files.createTempDirectory("mkxp-config-test")
        try {
            val output = MkxpRuntimeConfig.write(
                root,
                mapOf(
                    "fullscreen" to "true",
                    "fixedFramerate" to "60",
                    "encoding" to "SHIFT_JIS",
                    "windowTitle" to "A \"safe\" title",
                    "RTP" to "RTP/Standard;RTP/Extra",
                ),
            )!!
            val json = String(Files.readAllBytes(output), StandardCharsets.UTF_8)
            assertTrue("fullscreen must be a JSON boolean", json.contains("\"fullscreen\": true"))
            assertTrue("integer must not be quoted", json.contains("\"fixedFramerate\": 60"))
            assertTrue("strings must be escaped", json.contains("A \\\"safe\\\" title"))
            assertTrue("arrays must be emitted", json.contains("\"RTP\": [\"RTP/Standard\", \"RTP/Extra\"]"))
            assertTrue("encoding is handled by the launch plan", !json.contains("encoding"))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test(expected = IllegalStateException::class)
    fun rejectsUnknownOptionsClosed() {
        val root = Files.createTempDirectory("mkxp-config-test")
        try {
            MkxpRuntimeConfig.write(root, mapOf("execCommand" to "rm -rf"))
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
