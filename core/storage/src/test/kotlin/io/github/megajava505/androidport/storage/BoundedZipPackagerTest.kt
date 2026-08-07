package io.github.megajava505.androidport.storage

import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BoundedZipPackagerTest {
    @Test
    fun `creates deterministic root package and strips project directory`() {
        val root = createTempDirectory("love-source-")
        val destination = root.resolveSibling("love-package-${System.nanoTime()}.love")
        try {
            root.resolve("Project/main.lua").parent.toFile().mkdirs()
            root.resolve("Project/main.lua").writeText("print('ok')")
            root.resolve("Project/assets/image.png").parent.toFile().mkdirs()
            root.resolve("Project/assets/image.png").writeText("asset")
            val report = BoundedZipPackager().packageDirectory(
                source = root,
                destination = destination,
                requiredFiles = setOf("main.lua"),
                stripPrefix = "Project",
            )

            assertEquals(2, report.files)
            ZipFile(destination.toFile()).use { zip ->
                assertEquals(listOf("assets/image.png", "main.lua"), zip.entries().asSequence().map { it.name }.toList())
                assertEquals("print('ok')", zip.getInputStream(zip.getEntry("main.lua")).bufferedReader().readText())
            }
        } finally {
            Files.deleteIfExists(destination)
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `rejects missing required file without replacing destination`() {
        val root = createTempDirectory("love-source-")
        val destination = root.resolveSibling("love-package-${System.nanoTime()}.love")
        try {
            root.resolve("readme.txt").writeText("no entry")
            destination.writeText("old package")

            assertFailsWith<ZipPackageException> {
                BoundedZipPackager().packageDirectory(
                    source = root,
                    destination = destination,
                    requiredFiles = setOf("main.lua"),
                )
            }
            assertEquals("old package", destination.readText())
        } finally {
            Files.deleteIfExists(destination)
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `rejects file size limits before writing an incomplete package`() {
        val root = createTempDirectory("love-source-")
        val destination = root.resolveSibling("love-package-${System.nanoTime()}.love")
        try {
            root.resolve("main.lua").writeText("12345")
            assertFailsWith<ZipPackageException> {
                BoundedZipPackager(
                    ZipPackageLimits(maxFiles = 2, maxPathDepth = 2, maxFileBytes = 4, maxTotalBytes = 4),
                ).packageDirectory(root, destination, requiredFiles = setOf("main.lua"))
            }
            assertTrue(!destination.toFile().exists())
        } finally {
            Files.deleteIfExists(destination)
            root.toFile().deleteRecursively()
        }
    }
}
