package io.github.megajava505.androidport.runtimewine

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackagedBox64VerifierTest {
    @get:Rule val temporary = TemporaryFolder()
    private val verifier = PackagedBox64Verifier()

    @Test
    fun exactPackagedDigestIsAccepted() {
        val binary = temporary.newFile("libbox64.so").toPath()
        val bytes = "box64".toByteArray(StandardCharsets.UTF_8)
        Files.write(binary, bytes)

        val status = verifier.verify(binary, sha256(bytes))

        assertTrue(status.detail, status.ready)
        assertEquals("box64-apk-ready", status.code)
    }

    @Test
    fun modifiedPackagedArtifactIsRejected() {
        val binary = temporary.newFile("libbox64.so").toPath()
        Files.write(binary, "modified".toByteArray(StandardCharsets.UTF_8))

        assertEquals("box64-apk-digest-mismatch", verifier.verify(binary, sha256("expected".toByteArray())).code)
    }

    @Test
    fun absentPackagedArtifactIsRejected() {
        val binary = temporary.root.toPath().resolve("missing.so")

        assertEquals("box64-apk-artifact-missing", verifier.verify(binary, "0".repeat(64)).code)
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
