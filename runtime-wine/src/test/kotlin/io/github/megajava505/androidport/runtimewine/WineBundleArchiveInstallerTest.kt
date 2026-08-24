package io.github.megajava505.androidport.runtimewine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WineBundleArchiveInstallerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun verifiedArchiveIsInstalledAndModesAreApplied() {
        val runtimeRoot = temporary.newFolder().toPath().resolve("wine-runtime")
        val permissions = RecordingPermissionSetter()
        val installer = installer(runtimeRoot, permissions)

        val result = installer.install(ByteArrayInputStream(createArchive()))

        assertTrue(result.detail, result.installed)
        assertEquals("bundle-installed", result.code)
        assertFalse(result.replacedExistingBundle)
        assertEquals("box64-a", readUtf8(runtimeRoot.resolve("bundle/bin/box64")))
        assertTrue(permissions.executables.any { it.endsWith("bin/box64") })
        assertTrue(permissions.executables.any { it.endsWith("wine/bin/wine64") })
        assertTrue(permissions.executables.any { it.endsWith("wine/bin/wineserver") })
        assertTrue(permissions.readOnlyFiles.any { it.endsWith("bundle.inventory") })
        assertTrue(WineRuntimeBundleVerifier().verify(runtimeRoot.resolve("bundle")).ready)
    }

    @Test
    fun invalidReplacementLeavesVerifiedPreviousBundleUntouched() {
        val runtimeRoot = temporary.newFolder().toPath().resolve("wine-runtime")
        val installer = installer(runtimeRoot)
        assertTrue(installer.install(ByteArrayInputStream(createArchive())).installed)

        val tampered = createArchive(
            payloads = baselinePayloads("box64-b"),
            inventoryPayloads = baselinePayloads("box64-a"),
        )
        val result = installer.install(ByteArrayInputStream(tampered))

        assertFalse(result.installed)
        assertEquals("bundle-hash-mismatch", result.code)
        assertEquals("box64-a", readUtf8(runtimeRoot.resolve("bundle/bin/box64")))
        assertTrue(WineRuntimeBundleVerifier().verify(runtimeRoot.resolve("bundle")).ready)
    }

    @Test
    fun validReplacementIsActivatedOnlyAfterVerification() {
        val runtimeRoot = temporary.newFolder().toPath().resolve("wine-runtime")
        val installer = installer(runtimeRoot)
        assertTrue(installer.install(ByteArrayInputStream(createArchive())).installed)

        val replacement = createArchive(payloads = baselinePayloads("box64-b"))
        val result = installer.install(ByteArrayInputStream(replacement))

        assertTrue(result.detail, result.installed)
        assertTrue(result.replacedExistingBundle)
        assertEquals("box64-b", readUtf8(runtimeRoot.resolve("bundle/bin/box64")))
        assertTrue(WineRuntimeBundleVerifier().verify(runtimeRoot.resolve("bundle")).ready)
    }

    @Test
    fun traversalEntryIsRejectedWithoutEscapingStagingRoot() {
        val parent = temporary.newFolder().toPath()
        val runtimeRoot = parent.resolve("wine-runtime")
        val archive = createArchive(extraEntries = listOf("../escape" to "escaped".toByteArray()))

        val result = installer(runtimeRoot).install(ByteArrayInputStream(archive))

        assertFalse(result.installed)
        assertEquals("bundle-archive-unsafe-path", result.code)
        assertFalse(Files.exists(parent.resolve("escape")))
        assertFalse(Files.exists(runtimeRoot.resolve("bundle")))
    }

    @Test
    fun inventoryMustBeTheFirstEntry() {
        val runtimeRoot = temporary.newFolder().toPath().resolve("wine-runtime")
        val archive = createArchive(inventoryFirst = false)

        val result = installer(runtimeRoot).install(ByteArrayInputStream(archive))

        assertFalse(result.installed)
        assertEquals("bundle-archive-order-invalid", result.code)
        assertFalse(Files.exists(runtimeRoot.resolve("bundle")))
    }

    @Test
    fun decompressedEntryLimitIsEnforced() {
        val runtimeRoot = temporary.newFolder().toPath().resolve("wine-runtime")
        val limits = WineBundleArchiveLimits(
            maxEntries = 32,
            maxInventoryBytes = 4096,
            maxFileBytes = 6,
            maxTotalBytes = 4096,
        )
        val installer = WineBundleArchiveInstaller(
            runtimeRoot = runtimeRoot,
            verifier = WineRuntimeBundleVerifier(),
            permissionSetter = RecordingPermissionSetter(),
            limits = limits,
        )

        val result = installer.install(ByteArrayInputStream(createArchive()))

        assertFalse(result.installed)
        assertEquals("bundle-archive-entry-too-large", result.code)
        assertFalse(Files.exists(runtimeRoot.resolve("bundle")))
    }

    private fun installer(
        runtimeRoot: Path,
        permissions: RecordingPermissionSetter = RecordingPermissionSetter(),
    ) = WineBundleArchiveInstaller(
        runtimeRoot = runtimeRoot,
        verifier = WineRuntimeBundleVerifier(),
        permissionSetter = permissions,
    )

    private fun createArchive(
        payloads: LinkedHashMap<String, ByteArray> = baselinePayloads("box64-a"),
        inventoryPayloads: LinkedHashMap<String, ByteArray> = payloads,
        extraEntries: List<Pair<String, ByteArray>> = emptyList(),
        inventoryFirst: Boolean = true,
    ): ByteArray {
        val inventory = createInventory(inventoryPayloads)
        val output = ByteArrayOutputStream()
        ZipOutputStream(output, StandardCharsets.UTF_8).use { zip ->
            if (inventoryFirst) writeEntry(zip, WineRuntimeBaseline.INVENTORY_NAME, inventory)
            payloads.forEach { (relativePath, contents) -> writeEntry(zip, relativePath, contents) }
            extraEntries.forEach { (relativePath, contents) -> writeEntry(zip, relativePath, contents) }
            if (!inventoryFirst) writeEntry(zip, WineRuntimeBaseline.INVENTORY_NAME, inventory)
        }
        return output.toByteArray()
    }

    private fun createInventory(payloads: LinkedHashMap<String, ByteArray>): ByteArray = buildString {
        appendLine(WineRuntimeBaseline.BUNDLE_MAGIC)
        appendLine("bundleId=${WineRuntimeBaseline.BUNDLE_ID}")
        appendLine("hostAbi=${WineRuntimeBaseline.HOST_ABI}")
        appendLine("guestArchitectures=${WineRuntimeBaseline.GUEST_ARCHITECTURES}")
        appendLine("wineRevision=${WineRuntimeBaseline.WINE_REVISION}")
        appendLine("box64Revision=${WineRuntimeBaseline.BOX64_REVISION}")
        appendLine("winlatorReferenceRevision=${WineRuntimeBaseline.WINLATOR_REFERENCE_REVISION}")
        payloads.forEach { (relativePath, contents) ->
            appendLine("file=${sha256(contents)}\tx\t$relativePath")
        }
    }.toByteArray(StandardCharsets.UTF_8)

    private fun baselinePayloads(box64: String) = linkedMapOf(
        "bin/box64" to box64.toByteArray(StandardCharsets.UTF_8),
        "wine/bin/wine64" to "wine64".toByteArray(StandardCharsets.UTF_8),
        "wine/bin/wineserver" to "wineserver".toByteArray(StandardCharsets.UTF_8),
    )

    private fun writeEntry(zip: ZipOutputStream, name: String, contents: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(contents)
        zip.closeEntry()
    }

    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value)
        .joinToString("") { "%02x".format(it) }

    private fun readUtf8(path: Path) = String(Files.readAllBytes(path), StandardCharsets.UTF_8)

    private class RecordingPermissionSetter : WineBundlePermissionSetter {
        val executables = mutableSetOf<Path>()
        val readOnlyFiles = mutableSetOf<Path>()

        override fun setFile(path: Path, executable: Boolean) {
            if (executable) executables.add(path) else readOnlyFiles.add(path)
        }

        override fun setDirectory(path: Path) = Unit
    }
}
