package io.github.megajava505.androidport.storage

import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Comparator
import java.util.UUID

fun interface PayloadMaterializer {
    fun copyInto(destination: Path): PayloadCopyReport
}

data class PreparedPayload(
    val directory: Path,
    val report: PayloadCopyReport?,
    val reused: Boolean,
)

class ManagedPayloadInstaller(storeRoot: Path) {
    private val root = storeRoot.toAbsolutePath().normalize()

    init {
        Files.createDirectories(root)
    }

    fun prepare(
        gameId: String,
        versionId: String,
        materializer: PayloadMaterializer,
    ): PreparedPayload {
        require(ID.matches(gameId)) { "invalid game ID" }
        require(VERSION_ID.matches(versionId)) { "invalid payload version ID" }

        val gameDirectory = root.resolve(gameId).normalize()
        check(gameDirectory.startsWith(root))
        Files.createDirectories(gameDirectory)
        val target = gameDirectory.resolve(versionId).normalize()
        if (Files.isDirectory(target)) return PreparedPayload(target, null, reused = true)

        val staging = gameDirectory.resolve(".$versionId.staging-${UUID.randomUUID()}").normalize()
        check(staging.startsWith(gameDirectory) && staging != gameDirectory)
        Files.createDirectory(staging)

        try {
            val report = materializer.copyInto(staging)
            try {
                moveIntoPlace(staging, target)
            } catch (_: FileAlreadyExistsException) {
                deleteTree(staging, gameDirectory)
                if (Files.isDirectory(target)) return PreparedPayload(target, null, reused = true)
                throw IOException("payload target exists but is not a directory")
            }
            return PreparedPayload(target, report, reused = false)
        } catch (error: Throwable) {
            deleteTree(staging, gameDirectory)
            throw error
        }
    }

    fun find(gameId: String, versionId: String): Path? {
        require(ID.matches(gameId)) { "invalid game ID" }
        require(VERSION_ID.matches(versionId)) { "invalid payload version ID" }
        val target = root.resolve(gameId).resolve(versionId).normalize()
        check(target.startsWith(root) && target != root)
        return target.takeIf(Files::isDirectory)
    }

    private fun moveIntoPlace(staging: Path, target: Path) {
        try {
            Files.move(staging, target, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(staging, target)
        }
    }

    private fun deleteTree(target: Path, allowedParent: Path) {
        val normalized = target.toAbsolutePath().normalize()
        if (normalized == allowedParent || !normalized.startsWith(allowedParent)) {
            throw IOException("refusing to clean a path outside the staging directory")
        }
        if (!Files.exists(normalized)) return
        Files.walk(normalized).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }

    private companion object {
        val ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
        val VERSION_ID = Regex("^[0-9a-f]{64}$")
    }
}
