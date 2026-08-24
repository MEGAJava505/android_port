package io.github.megajava505.androidport.runtimemkxp

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MkxpRtpResolverTest {
    @Test
    fun resolvesDeclaredPayloadDirectoriesCaseInsensitivelyAndReportsMissing() {
        val root = Files.createTempDirectory("mkxp-rtp-test")
        try {
            Files.createDirectories(root.resolve("RTP/RPGVXAce"))
            val resolution = MkxpRtpResolver.resolve(root, listOf("rpgvxace", "Absent"))
            assertEquals(listOf("RTP/RPGVXAce"), resolution.paths)
            assertEquals(listOf("Absent"), resolution.missingNames)
            assertEquals(
                "RTP/Explicit;RTP/RPGVXAce",
                MkxpRtpResolver.mergeRuntimeOptions(
                    mapOf("RTP" to "RTP/Explicit"),
                    resolution,
                )["RTP"],
            )
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun leavesOptionsUntouchedWhenNoBundledRtpExists() {
        val root = Files.createTempDirectory("mkxp-rtp-test")
        try {
            val options = mapOf("fullscreen" to "true")
            val resolution = MkxpRtpResolver.resolve(root, listOf("RPGVXAce"))
            assertEquals(emptyList<String>(), resolution.paths)
            assertEquals(listOf("RPGVXAce"), resolution.missingNames)
            assertSame(options, MkxpRtpResolver.mergeRuntimeOptions(options, resolution))
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
