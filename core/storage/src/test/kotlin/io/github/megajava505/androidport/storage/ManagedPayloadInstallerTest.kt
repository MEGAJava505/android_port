package io.github.megajava505.androidport.storage

import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ManagedPayloadInstallerTest {
    @Test
    fun `installs a zip once and reuses the immutable version`() {
        val root = createTempDirectory("payload-store-")
        try {
            val archive = zipOf("www/index.html" to "hello")
            val installer = ManagedPayloadInstaller(root)
            val version = "a".repeat(64)

            val first = installer.prepare("game-1", version) { destination ->
                ZipPayloadExtractor.extract(ByteArrayInputStream(archive), destination)
            }
            val second = installer.prepare("game-1", version) {
                error("an existing payload must not be copied again")
            }

            assertFalse(first.reused)
            assertEquals(1, first.report?.files)
            assertEquals("hello", first.directory.resolve("www/index.html").readText())
            assertTrue(second.reused)
            assertEquals(first.directory, second.directory)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `cleans staging data after a traversal attempt`() {
        val root = createTempDirectory("payload-store-")
        try {
            val installer = ManagedPayloadInstaller(root)
            assertFailsWith<PayloadCopyException> {
                installer.prepare("game-1", "b".repeat(64)) { destination ->
                    ZipPayloadExtractor.extract(
                        ByteArrayInputStream(zipOf("../outside.txt" to "bad")),
                        destination,
                    )
                }
            }

            assertFalse(root.resolve("outside.txt").exists())
            assertTrue(Files.list(root.resolve("game-1")).use { it.findAny().isEmpty })
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `rejects actual bytes beyond the configured limit`() {
        val root = createTempDirectory("payload-store-")
        try {
            assertFailsWith<PayloadCopyException> {
                ZipPayloadExtractor.extract(
                    ByteArrayInputStream(zipOf("large.bin" to "12345")),
                    root,
                    PayloadCopyLimits(maxEntries = 2, maxPathDepth = 2, maxFileBytes = 4, maxTotalBytes = 4),
                )
            }
            assertFalse(root.resolve("large.bin").exists())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun zipOf(vararg files: Pair<String, String>): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        ZipOutputStream(output).use { archive ->
            files.forEach { (path, content) ->
                archive.putNextEntry(ZipEntry(path))
                archive.write(content.toByteArray())
                archive.closeEntry()
            }
        }
        return output.toByteArray()
    }
}
