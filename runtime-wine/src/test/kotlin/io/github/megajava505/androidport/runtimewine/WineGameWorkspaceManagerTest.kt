package io.github.megajava505.androidport.runtimewine

import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SESSION_PROTOCOL_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeCompatibilityOverlay
import io.github.megajava505.androidport.runtimeapi.RuntimeLaunchRequest
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WineGameWorkspaceManagerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun preparesContentAndPersistentPrefixWithoutExecutingGuest() {
        val root = temporary.newFolder().toPath()
        val manager = manager(root)
        val result = manager.prepare(
            "session-one",
            request(
                overlay = RuntimeCompatibilityOverlay(
                    adapterId = "test-recipe",
                    recipeDigest = "2".repeat(64),
                    disabledPluginPaths = listOf("Plugins"),
                ),
            ),
            MapSource(
                mapOf(
                    "Game.exe" to pe(0x8664, subsystem = 2),
                    "Data/config.txt" to "config".encodeToByteArray(),
                    "Plugins/unsafe.dll" to byteArrayOf(1),
                ),
            ),
        )

        assertTrue(result.detail, result.ready)
        assertNotNull(result.lease)
        val lease = requireNotNull(result.lease)
        val workspace = lease.workspace
        assertEquals("Game.exe", workspace.entryPoint.fileName.toString())
        assertEquals(2, workspace.content.files)
        assertEquals(1, workspace.content.directories)
        assertEquals(1, workspace.content.skippedEntries)
        assertFalse(Files.exists(workspace.content.root.resolve("Plugins")))
        assertTrue(Files.isDirectory(workspace.prefix.prefix))
        val prefixRoot = workspace.prefix.namespaceRoot
        lease.close()

        assertFalse(Files.exists(workspace.sessionRoot))
        assertTrue("persistent prefix must survive ephemeral workspace cleanup", Files.isDirectory(prefixRoot))
    }

    @Test
    fun rejectsUnsupportedPeArchitectureAndReleasesPrefix() {
        val root = temporary.newFolder().toPath()
        val manager = manager(root)
        val request = request()

        val result = manager.prepare(
            "session-x86",
            request,
            MapSource(mapOf("Game.exe" to pe(0x014c, subsystem = 2))),
        )

        assertFalse(result.ready)
        assertEquals("wine-entry-architecture-unsupported", result.code)
        assertFalse(Files.exists(root.resolve("sessions/session-x86")))
        val reacquired = WinePrefixManager(root.resolve("prefixes")).acquire(request.gameId, request.fingerprint)
        assertTrue("failed workspace leaked its prefix lease", reacquired.acquired)
        reacquired.lease?.close()
    }

    @Test
    fun rejectsMissingOrNonPeEntryPointWithoutPublishingWorkspace() {
        val root = temporary.newFolder().toPath()
        val manager = manager(root)

        val missing = manager.prepare(
            "missing",
            request(),
            MapSource(mapOf("Other.exe" to pe(0x8664, subsystem = 2))),
        )
        assertFalse(missing.ready)
        assertEquals("wine-entry-point-missing", missing.code)
        assertFalse(Files.exists(root.resolve("sessions/missing")))

        val notPe = manager.prepare(
            "not-pe",
            request(),
            MapSource(mapOf("Game.exe" to "not a PE".encodeToByteArray())),
        )
        assertFalse(notPe.ready)
        assertEquals("wine-entry-point-not-pe", notPe.code)
        assertFalse(Files.exists(root.resolve("sessions/not-pe")))
    }

    @Test
    fun atomicallyRejectsDuplicateSessionReservation() {
        val root = temporary.newFolder().toPath()
        val manager = manager(root)
        val first = manager.prepare(
            "same-session",
            request(),
            MapSource(mapOf("Game.exe" to pe(0x8664, subsystem = 3))),
        )
        assertTrue(first.ready)

        val second = manager.prepare(
            "same-session",
            request(gameId = "another-game"),
            MapSource(mapOf("Game.exe" to pe(0x8664, subsystem = 3))),
        )

        assertFalse(second.ready)
        assertEquals("wine-workspace-session-exists", second.code)
        assertTrue(Files.isRegularFile(requireNotNull(first.lease).workspace.entryPoint))
        requireNotNull(first.lease).close()
    }

    @Test
    fun invalidRequestCreatesNoStorage() {
        val root = temporary.newFolder().toPath()
        val result = manager(root).prepare(
            "session",
            request().copy(entryPoint = "../Game.exe"),
            MapSource(mapOf("Game.exe" to pe(0x8664, subsystem = 2))),
        )

        assertFalse(result.ready)
        assertEquals("wine-workspace-request-invalid", result.code)
        assertFalse(Files.exists(root.resolve("sessions")))
        assertFalse(Files.exists(root.resolve("prefixes")))
    }

    private fun manager(root: java.nio.file.Path) = WineGameWorkspaceManager(
        sessionsRoot = root.resolve("sessions"),
        prefixManager = WinePrefixManager(root.resolve("prefixes")),
    )

    private fun request(
        gameId: String = "game-one",
        overlay: RuntimeCompatibilityOverlay? = null,
    ) = RuntimeLaunchRequest(
        protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
        gameId = gameId,
        fingerprint = GameFingerprint("sha256", mapOf("content" to "1".repeat(64))),
        contentUri = "content://io.github.megajava505.androidport.games/$gameId/${"1".repeat(64)}",
        entryPoint = "Game.exe",
        compatibilityOverlay = overlay,
    )

    private class MapSource(private val files: Map<String, ByteArray>) : WineContentSource {
        private val directories = buildSet {
            add("")
            files.keys.forEach { path ->
                val parents = path.split('/').dropLast(1)
                parents.indices.forEach { index -> add(parents.take(index + 1).joinToString("/")) }
            }
        }

        override fun list(relativeDirectory: String, offset: Int): WineContentPage {
            val prefix = relativeDirectory.takeIf(String::isNotEmpty)?.plus("/").orEmpty()
            val names = (directories + files.keys)
                .asSequence()
                .filter { it.startsWith(prefix) && it != relativeDirectory }
                .map { it.removePrefix(prefix).substringBefore('/') }
                .distinct()
                .sorted()
                .toList()
            val page = names.drop(offset).take(256)
            return WineContentPage(
                entries = page.map { name ->
                    val path = if (relativeDirectory.isEmpty()) name else "$relativeDirectory/$name"
                    WineContentEntry(name, files[path]?.size?.toLong(), path in directories)
                },
                hasMore = offset + page.size < names.size,
            )
        }

        override fun open(relativeFile: String): InputStream =
            ByteArrayInputStream(requireNotNull(files[relativeFile]))
    }

    private fun pe(machine: Int, subsystem: Int): ByteArray = ByteArray(512).also { bytes ->
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putShort(0, 0x5a4d.toShort())
        buffer.putInt(0x3c, 0x80)
        buffer.putInt(0x80, 0x0000_4550)
        buffer.putShort(0x84, machine.toShort())
        buffer.putShort(0x86, 0)
        buffer.putShort(0x94, 0xf0.toShort())
        buffer.putShort(0x98, 0x20b.toShort())
        buffer.putShort(0x98 + 68, subsystem.toShort())
        buffer.putInt(0x98 + 108, 0)
    }
}
