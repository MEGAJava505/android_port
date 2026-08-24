package io.github.megajava505.androidport.runtimemkxp

import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MkxpCompatibilityModuleInstallerTest {
    @Test
    fun installsAuditedScriptsAndRemovesInternalOption() {
        val root = Files.createTempDirectory("mkxp-module-test")
        try {
            val installed = MkxpCompatibilityModuleInstaller.install(
                root,
                mapOf(
                    MkxpCompatibilityModuleInstaller.OPTION_KEY to "lona-rpg-0.8.8",
                    "preloadScript" to "game-preload.rb",
                    "postloadScript" to "game-postload.rb",
                    "fullscreen" to "true",
                ),
            ) { asset -> ByteArrayInputStream("asset:$asset".toByteArray()) }

            assertFalse(installed.containsKey(MkxpCompatibilityModuleInstaller.OPTION_KEY))
            assertEquals("true", installed["fullscreen"])
            assertTrue(installed.getValue("preloadScript").startsWith(".android-port-runtime/00-lona-policy.rb"))
            assertTrue(installed.getValue("preloadScript").endsWith("game-preload.rb"))
            assertTrue(installed.getValue("postloadScript").startsWith("game-postload.rb"))
            assertTrue(installed.getValue("postloadScript").endsWith(".android-port-runtime/90-lona-postload.rb"))
            assertEquals(
                "asset:win32_wrap.rb",
                String(
                    Files.readAllBytes(root.resolve(".android-port-runtime/win32_wrap.rb")),
                    StandardCharsets.UTF_8,
                ),
            )
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnknownModulesClosed() {
        val root = Files.createTempDirectory("mkxp-module-test")
        try {
            MkxpCompatibilityModuleInstaller.install(
                root,
                mapOf(MkxpCompatibilityModuleInstaller.OPTION_KEY to "unknown-module"),
            ) { ByteArrayInputStream(ByteArray(0)) }
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
