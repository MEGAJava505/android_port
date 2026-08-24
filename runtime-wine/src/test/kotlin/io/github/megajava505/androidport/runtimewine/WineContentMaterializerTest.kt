package io.github.megajava505.androidport.runtimewine

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WineContentMaterializerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun materializesPagedNestedTreeAtomically() {
        val source = FakeSource(
            files = mapOf(
                "Game.exe" to "launcher".bytes(),
                "Data/System.rvdata2" to "database".bytes(),
                "Data/Map001.rvdata2" to "map".bytes(),
            ),
            pageSize = 1,
        )
        val destination = temporary.root.toPath().resolve("payload/game")

        val result = WineContentMaterializer().materialize(source, destination)

        assertEquals(destination.toAbsolutePath(), result.root)
        assertEquals(3, result.files)
        assertEquals(1, result.directories)
        assertEquals(19L, result.bytes)
        assertEquals(0, result.skippedEntries)
        assertEquals("launcher", Files.readAllBytes(destination.resolve("Game.exe")).text())
        assertEquals("database", Files.readAllBytes(destination.resolve("Data/System.rvdata2")).text())
        assertEquals("map", Files.readAllBytes(destination.resolve("Data/Map001.rvdata2")).text())
        assertFalse(stagingDirectories(destination).any())
    }

    @Test
    fun disabledDirectoryIsSkippedWithoutOpeningItsChildren() {
        val source = FakeSource(
            files = mapOf(
                "Game.exe" to "launcher".bytes(),
                "Plugins/Unsafe.dll" to "plugin".bytes(),
                "Plugins/Nested/AlsoUnsafe.dll" to "nested".bytes(),
            ),
        )
        val destination = temporary.root.toPath().resolve("game")

        val result = WineContentMaterializer().materialize(
            source,
            destination,
            disabledPaths = listOf("plugins"),
        )

        assertEquals(1, result.files)
        assertEquals(0, result.directories)
        assertEquals(1, result.skippedEntries)
        assertFalse(Files.exists(destination.resolve("Plugins")))
        assertFalse(source.listedDirectories.any { it.equals("Plugins", ignoreCase = true) })
    }

    @Test
    fun rejectsCaseCollidingPathsAndPublishesNothing() {
        val source = object : WineContentSource {
            override fun list(relativeDirectory: String, offset: Int): WineContentPage = when {
                relativeDirectory.isEmpty() && offset == 0 -> WineContentPage(
                    entries = listOf(
                        WineContentEntry("Game.exe", 1, directory = false),
                        WineContentEntry("GAME.EXE", 1, directory = false),
                    ),
                    hasMore = false,
                )
                else -> WineContentPage(emptyList(), hasMore = false)
            }

            override fun open(relativeFile: String): InputStream = ByteArrayInputStream(byteArrayOf(1))
        }
        val destination = temporary.root.toPath().resolve("game")

        expectIOException("case-colliding") {
            WineContentMaterializer().materialize(source, destination)
        }

        assertFalse(Files.exists(destination))
        assertFalse(stagingDirectories(destination).any())
    }

    @Test
    fun rejectsFileChangedDuringCopyAndPublishesNothing() {
        val source = object : WineContentSource {
            override fun list(relativeDirectory: String, offset: Int) = WineContentPage(
                entries = if (offset == 0) {
                    listOf(WineContentEntry("Game.exe", declaredBytes = 3, directory = false))
                } else {
                    emptyList()
                },
                hasMore = false,
            )

            override fun open(relativeFile: String): InputStream = ByteArrayInputStream("changed".bytes())
        }
        val destination = temporary.root.toPath().resolve("game")

        expectIOException("size changed") {
            WineContentMaterializer().materialize(source, destination)
        }

        assertFalse(Files.exists(destination))
        assertFalse(stagingDirectories(destination).any())
    }

    @Test
    fun rejectsEmptyNonTerminalPage() {
        val source = object : WineContentSource {
            override fun list(relativeDirectory: String, offset: Int) =
                WineContentPage(emptyList(), hasMore = true)

            override fun open(relativeFile: String): InputStream = error("not reached")
        }
        val destination = temporary.root.toPath().resolve("game")

        expectIOException("empty non-terminal page") {
            WineContentMaterializer().materialize(source, destination)
        }

        assertFalse(Files.exists(destination))
        assertFalse(stagingDirectories(destination).any())
    }

    @Test
    fun enforcesEntryAndTotalByteLimits() {
        val entriesDestination = temporary.root.toPath().resolve("too-many")
        expectIOException("entry limit") {
            WineContentMaterializer(maxEntries = 1).materialize(
                FakeSource(files = mapOf("a" to byteArrayOf(1), "b" to byteArrayOf(2))),
                entriesDestination,
            )
        }
        assertFalse(Files.exists(entriesDestination))

        val bytesDestination = temporary.root.toPath().resolve("too-large")
        expectIOException("total size limit") {
            WineContentMaterializer(maxFileBytes = 4, maxTotalBytes = 3).materialize(
                FakeSource(files = mapOf("game.exe" to byteArrayOf(1, 2, 3, 4))),
                bytesDestination,
            )
        }
        assertFalse(Files.exists(bytesDestination))
    }

    @Test
    fun refusesExistingDestinationWithoutChangingIt() {
        val destination = temporary.newFolder("existing").toPath()
        val marker = destination.resolve("owner.txt")
        Files.write(marker, "keep".bytes())

        expectIOException("already exists") {
            WineContentMaterializer().materialize(
                FakeSource(files = mapOf("Game.exe" to "new".bytes())),
                destination,
            )
        }

        assertArrayEquals("keep".bytes(), Files.readAllBytes(marker))
    }

    private fun stagingDirectories(destination: java.nio.file.Path): Sequence<java.nio.file.Path> {
        val parent = destination.toAbsolutePath().parent
        if (!Files.isDirectory(parent)) return emptySequence()
        val prefix = ".${destination.fileName}.staging-"
        return Files.newDirectoryStream(parent).use { stream ->
            stream.filter { it.fileName.toString().startsWith(prefix) }.toList().asSequence()
        }
    }

    private fun expectIOException(messageFragment: String, action: () -> Unit) {
        val error = runCatching(action).exceptionOrNull()
        assertTrue("expected IOException, got $error", error is IOException)
        assertTrue(error?.message.orEmpty(), error?.message.orEmpty().contains(messageFragment))
    }

    private class FakeSource(
        private val files: Map<String, ByteArray>,
        private val pageSize: Int = 256,
    ) : WineContentSource {
        val listedDirectories = mutableListOf<String>()
        private val directories = buildSet {
            add("")
            files.keys.forEach { path ->
                val segments = path.split('/').dropLast(1)
                segments.indices.forEach { index -> add(segments.take(index + 1).joinToString("/")) }
            }
        }

        override fun list(relativeDirectory: String, offset: Int): WineContentPage {
            listedDirectories += relativeDirectory
            val prefix = relativeDirectory.takeIf(String::isNotEmpty)?.plus("/").orEmpty()
            val childNames = (directories + files.keys)
                .asSequence()
                .filter { it.startsWith(prefix) && it != relativeDirectory }
                .map { it.removePrefix(prefix).substringBefore('/') }
                .distinct()
                .sortedWith(String.CASE_INSENSITIVE_ORDER.thenComparing(Comparator.naturalOrder()))
                .toList()
            val pageNames = childNames.drop(offset).take(pageSize)
            return WineContentPage(
                entries = pageNames.map { name ->
                    val path = if (relativeDirectory.isEmpty()) name else "$relativeDirectory/$name"
                    WineContentEntry(
                        name = name,
                        declaredBytes = files[path]?.size?.toLong(),
                        directory = path in directories,
                    )
                },
                hasMore = offset.toLong() + pageNames.size.toLong() < childNames.size.toLong(),
            )
        }

        override fun open(relativeFile: String): InputStream =
            ByteArrayInputStream(requireNotNull(files[relativeFile]))
    }

    private fun String.bytes(): ByteArray = toByteArray(StandardCharsets.UTF_8)
    private fun ByteArray.text(): String = String(this, StandardCharsets.UTF_8)
}
