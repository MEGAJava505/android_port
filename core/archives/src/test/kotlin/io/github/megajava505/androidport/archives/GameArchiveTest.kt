package io.github.megajava505.androidport.archives

import io.github.megajava505.androidport.detection.ArchiveLimits
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GameArchiveTest {
    @Test
    fun `zip seven-z tar and compressed tar share safe indexing and extraction`() {
        val root = createTempDirectory("archives-")
        try {
            val fixtures = listOf(
                ArchiveFixture(root.resolve("game.zip"), GameArchiveFormat.ZIP, ::writeZip),
                ArchiveFixture(root.resolve("game.7z"), GameArchiveFormat.SEVEN_Z, ::writeSevenZ),
                ArchiveFixture(root.resolve("game.tar"), GameArchiveFormat.TAR, ::writeTar),
                ArchiveFixture(root.resolve("game.tar.gz"), GameArchiveFormat.TAR, ::writeTarGzip),
            )
            fixtures.forEach { fixture ->
                fixture.write(fixture.path)
                GameArchiveContainer.open(fixture.path, root, fixture.path.fileName.toString()).use { archive ->
                    assertEquals(fixture.format, archive.format)
                    val index = ArchiveGameIndexer.index(archive, ArchiveLimits())
                    assertTrue(index.hasExact("www/index.html"))
                    assertTrue(index.hasExact("www/js/rpg_core.js"))
                    assertFalse(index.hasExact("escape.txt"))
                    assertTrue(index.warnings.any { it.code == "unsafe-archive-path" })

                    val reader = ArchiveGameIndexer.contentReader(archive)
                    assertEquals(
                        "<html>game</html>",
                        reader.open("www/index.html")?.bufferedReader()?.use { it.readText() },
                    )

                    val destination = root.resolve("extract-${fixture.path.fileName}")
                    val report = ArchivePayloadExtractor.extract(archive, destination)
                    assertEquals(3, report.files)
                    assertEquals("<html>game</html>", destination.resolve("www/index.html").readText())
                    assertEquals(0L, Files.size(destination.resolve("empty.dat")))
                    assertFalse(root.resolve("escape.txt").exists())
                }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `archive suffixes are removed without changing ordinary titles`() {
        assertEquals("Game", GameArchiveContainer.titleWithoutArchiveSuffix("Game.tar.gz"))
        assertEquals("Game", GameArchiveContainer.titleWithoutArchiveSuffix("Game.7z"))
        assertEquals("Game.exe", GameArchiveContainer.titleWithoutArchiveSuffix("Game.exe"))
    }

    @Test
    fun `content signature takes precedence over a misleading extension`() {
        val root = createTempDirectory("archives-")
        try {
            val disguised = root.resolve("actually-seven-z.zip")
            writeSevenZ(disguised)

            GameArchiveContainer.open(disguised, root, disguised.fileName.toString()).use { archive ->
                assertEquals(GameArchiveFormat.SEVEN_Z, archive.format)
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun writeZip(path: Path) {
        ZipOutputStream(Files.newOutputStream(path)).use { output ->
            CONTENT.forEach { (name, bytes) ->
                output.putNextEntry(ZipEntry(name))
                output.write(bytes)
                output.closeEntry()
            }
        }
    }

    private fun writeSevenZ(path: Path) {
        SevenZOutputFile(path.toFile()).use { output ->
            CONTENT.forEach { (name, bytes) ->
                val entry = SevenZArchiveEntry().apply {
                    this.name = name
                    size = bytes.size.toLong()
                }
                output.putArchiveEntry(entry)
                output.write(bytes)
                output.closeArchiveEntry()
            }
        }
    }

    private fun writeTar(path: Path) {
        Files.newOutputStream(path).use { raw -> writeTarTo(raw) }
    }

    private fun writeTarGzip(path: Path) {
        val tarBytes = ByteArrayOutputStream().also(::writeTarTo).toByteArray()
        GZIPOutputStream(Files.newOutputStream(path)).use { output -> output.write(tarBytes) }
    }

    private fun writeTarTo(output: java.io.OutputStream) {
        TarArchiveOutputStream(output).use { archive ->
            CONTENT.forEach { (name, bytes) ->
                val entry = TarArchiveEntry(name).apply { size = bytes.size.toLong() }
                archive.putArchiveEntry(entry)
                archive.write(bytes)
                archive.closeArchiveEntry()
            }
            archive.finish()
        }
    }

    private data class ArchiveFixture(
        val path: Path,
        val format: GameArchiveFormat,
        val write: (Path) -> Unit,
    )

    private companion object {
        val CONTENT = linkedMapOf(
            "www/index.html" to "<html>game</html>".toByteArray(),
            "www/js/rpg_core.js" to "// RPG Maker MV".toByteArray(),
            "empty.dat" to ByteArray(0),
            "../escape.txt" to "unsafe".toByteArray(),
        )
    }
}
