package io.github.megajava505.androidport.runtimewine

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WineRuntimeBundleVerifierTest {
    @get:Rule val temporary = TemporaryFolder()
    private val verifier = WineRuntimeBundleVerifier()

    @Test
    fun missingBundleIsRejected() {
        val status = verifier.verify(temporary.root.toPath().resolve("missing"))

        assertFalse(status.ready)
        assertEquals("runtime-bundle-missing", status.code)
    }

    @Test
    fun exactInventoryIsAccepted() {
        val root = createBundle()

        val status = verifier.verify(root)

        assertTrue(status.detail, status.ready)
        assertEquals("bundle-ready", status.code)
        assertEquals(3, status.manifest?.files?.size)
    }

    @Test
    fun sourcePinDriftIsRejected() {
        val root = createBundle(wineRevision = "0".repeat(40))

        assertEquals("bundle-pin-mismatch", verifier.verify(root).code)
    }

    @Test
    fun tamperedPayloadIsRejected() {
        val root = createBundle()
        Files.write(root.resolve("bin/box64"), "tampered".toByteArray(StandardCharsets.UTF_8))

        assertEquals("bundle-hash-mismatch", verifier.verify(root).code)
    }

    @Test
    fun unlistedPayloadIsRejected() {
        val root = createBundle()
        Files.write(root.resolve("extra.bin"), "extra".toByteArray(StandardCharsets.UTF_8))

        assertEquals("bundle-unlisted-file", verifier.verify(root).code)
    }

    @Test
    fun traversalPathIsRejectedBeforeFilesystemAccess() {
        val root = createBundle()
        val inventory = String(
            Files.readAllBytes(root.resolve(WineRuntimeBaseline.INVENTORY_NAME)),
            StandardCharsets.UTF_8,
        )
        Files.write(
            root.resolve(WineRuntimeBaseline.INVENTORY_NAME),
            (inventory + "file=${"0".repeat(64)}\tr\t../escape\n").toByteArray(StandardCharsets.UTF_8),
        )

        assertEquals("bundle-unsafe-path", verifier.verify(root).code)
    }

    @Test
    fun requiredExecutableModeIsEnforced() {
        val root = createBundle(box64Executable = false)

        assertEquals("bundle-required-entry-missing", verifier.verify(root).code)
    }

    private fun createBundle(
        wineRevision: String = WineRuntimeBaseline.WINE_REVISION,
        box64Executable: Boolean = true,
    ): Path {
        val root = temporary.newFolder().toPath()
        val payloads = linkedMapOf(
            "bin/box64" to "box64",
            "wine/bin/wine64" to "wine64",
            "wine/bin/wineserver" to "wineserver",
        )
        payloads.forEach { (relative, contents) ->
            val target = root.resolve(relative)
            Files.createDirectories(target.parent)
            Files.write(target, contents.toByteArray(StandardCharsets.UTF_8))
        }
        val inventory = buildString {
            appendLine(WineRuntimeBaseline.BUNDLE_MAGIC)
            appendLine("bundleId=${WineRuntimeBaseline.BUNDLE_ID}")
            appendLine("hostAbi=${WineRuntimeBaseline.HOST_ABI}")
            appendLine("guestArchitectures=${WineRuntimeBaseline.GUEST_ARCHITECTURES}")
            appendLine("wineRevision=$wineRevision")
            appendLine("box64Revision=${WineRuntimeBaseline.BOX64_REVISION}")
            appendLine("winlatorReferenceRevision=${WineRuntimeBaseline.WINLATOR_REFERENCE_REVISION}")
            payloads.forEach { (relative, contents) ->
                val mode = if (relative == "bin/box64" && !box64Executable) "r" else "x"
                appendLine("file=${sha256(contents)}\t$mode\t$relative")
            }
        }
        Files.write(
            root.resolve(WineRuntimeBaseline.INVENTORY_NAME),
            inventory.toByteArray(StandardCharsets.UTF_8),
        )
        return root
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(StandardCharsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}
