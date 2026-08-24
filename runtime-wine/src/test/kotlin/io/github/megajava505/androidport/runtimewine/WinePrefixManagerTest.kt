package io.github.megajava505.androidport.runtimewine

import io.github.megajava505.androidport.detection.FingerprintComputer
import io.github.megajava505.androidport.detection.GameFingerprint
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WinePrefixManagerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun prefixPersistsAndReopensForExactGameBuild() {
        val manager = WinePrefixManager(temporary.newFolder().toPath().resolve("prefixes"))
        val first = manager.acquire("game-one", fingerprint("1"))
        assertTrue(first.detail, first.acquired)
        val firstPaths = requireNotNull(first.lease).paths
        Files.write(firstPaths.prefix.resolve("user.reg"), "state".toByteArray(StandardCharsets.UTF_8))
        first.lease.close()

        val second = manager.acquire("game-one", fingerprint("1"))

        assertTrue(second.detail, second.acquired)
        val secondLease = requireNotNull(second.lease)
        assertEquals(firstPaths.namespaceRoot, secondLease.paths.namespaceRoot)
        assertEquals("state", String(Files.readAllBytes(secondLease.paths.prefix.resolve("user.reg"))))
        secondLease.close()
    }

    @Test
    fun activePrefixCannotBeAcquiredTwice() {
        val manager = WinePrefixManager(temporary.newFolder().toPath().resolve("prefixes"))
        val first = manager.acquire("game-one", fingerprint("1"))
        assertTrue(first.acquired)

        val second = manager.acquire("game-one", fingerprint("1"))

        assertFalse(second.acquired)
        assertEquals("wine-prefix-busy", second.code)
        first.lease?.close()
    }

    @Test
    fun changedFingerprintGetsIndependentNamespace() {
        val manager = WinePrefixManager(temporary.newFolder().toPath().resolve("prefixes"))
        val first = manager.acquire("game-one", fingerprint("1"))
        val second = manager.acquire("game-one", fingerprint("2"))

        assertTrue(first.acquired)
        assertTrue(second.acquired)
        assertNotEquals(first.lease?.paths?.namespaceRoot, second.lease?.paths?.namespaceRoot)
        first.lease?.close()
        second.lease?.close()
    }

    @Test
    fun tamperedIdentityIsRejectedWithoutReplacement() {
        val root = temporary.newFolder().toPath().resolve("prefixes")
        val manager = WinePrefixManager(root)
        val fingerprint = fingerprint("1")
        val first = manager.acquire("game-one", fingerprint)
        assertTrue(first.acquired)
        val namespace = requireNotNull(first.lease).paths.namespaceRoot
        first.lease.close()
        Files.write(namespace.resolve("prefix.identity"), "tampered".toByteArray(StandardCharsets.UTF_8))

        val second = manager.acquire("game-one", fingerprint)

        assertFalse(second.acquired)
        assertEquals("wine-prefix-io-error", second.code)
        assertEquals("tampered", String(Files.readAllBytes(namespace.resolve("prefix.identity"))))
    }

    @Test
    fun invalidIdentityNeverCreatesStorage() {
        val root = temporary.newFolder().toPath().resolve("prefixes")
        val result = WinePrefixManager(root).acquire("../escape", fingerprint("1"))

        assertFalse(result.acquired)
        assertEquals("wine-prefix-identity-invalid", result.code)
        assertFalse(Files.exists(root))
    }

    private fun fingerprint(value: String): GameFingerprint = GameFingerprint(
        algorithm = "android-port-sha256-v1",
        values = mapOf("structure.v1" to value.repeat(64)),
    ).also { fingerprint ->
        assertEquals(64, FingerprintComputer.contentVersionId(fingerprint).length)
    }
}
