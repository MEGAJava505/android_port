package io.github.megajava505.androidport.adapter

import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Comparator
import java.util.UUID

data class InstalledCompatibilityOverlay(
    val directory: Path,
    val overlay: CompatibilityOverlay,
    val reused: Boolean,
)

class TransactionalAdapterStore(storeRoot: Path) {
    private val root = storeRoot.toAbsolutePath().normalize()

    init {
        Files.createDirectories(root)
    }

    fun install(
        gameId: String,
        buildId: String,
        overlay: CompatibilityOverlay,
    ): InstalledCompatibilityOverlay {
        val target = target(gameId, buildId, overlay.adapterId)
        if (Files.isDirectory(target)) return reuse(target, overlay)

        val parent = target.parent
        Files.createDirectories(parent)
        val staging = parent.resolve(".${overlay.adapterId}.staging-${UUID.randomUUID()}").normalize()
        check(staging.startsWith(parent) && staging != parent)
        Files.createDirectory(staging)
        try {
            CompatibilityOverlayCodec.write(staging.resolve(OVERLAY_FILE), overlay)
            try {
                moveIntoPlace(staging, target)
            } catch (_: FileAlreadyExistsException) {
                deleteTree(staging, parent)
                return reuse(target, overlay)
            }
            return InstalledCompatibilityOverlay(target, overlay, reused = false)
        } catch (error: Throwable) {
            deleteTree(staging, parent)
            throw error
        }
    }

    fun load(gameId: String, buildId: String, adapterId: String): CompatibilityOverlay? {
        val target = target(gameId, buildId, adapterId)
        val file = target.resolve(OVERLAY_FILE)
        return file.takeIf(Files::isRegularFile)?.let(CompatibilityOverlayCodec::read)
    }

    fun rollback(gameId: String, buildId: String, adapterId: String): Boolean {
        val target = target(gameId, buildId, adapterId)
        if (!Files.exists(target)) return false
        deleteTree(target, target.parent)
        return true
    }

    private fun reuse(target: Path, requested: CompatibilityOverlay): InstalledCompatibilityOverlay {
        val stored = CompatibilityOverlayCodec.read(target.resolve(OVERLAY_FILE))
        if (stored.recipeDigest != requested.recipeDigest) {
            throw IOException("adapter ID ${requested.adapterId} already refers to a different recipe")
        }
        return InstalledCompatibilityOverlay(target, stored, reused = true)
    }

    private fun target(gameId: String, buildId: String, adapterId: String): Path {
        require(ID.matches(gameId)) { "invalid game ID" }
        require(BUILD_ID.matches(buildId)) { "invalid build ID" }
        require(ID.matches(adapterId)) { "invalid adapter ID" }
        val target = root.resolve(gameId).resolve(buildId).resolve(adapterId).normalize()
        check(target.startsWith(root) && target != root)
        return target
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
        val parent = allowedParent.toAbsolutePath().normalize()
        if (normalized == parent || !normalized.startsWith(parent)) {
            throw IOException("refusing to delete outside the adapter overlay")
        }
        if (!Files.exists(normalized)) return
        Files.walk(normalized).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }

    private companion object {
        const val OVERLAY_FILE = "overlay-v1.bin"
        val ID = Regex("^[a-z0-9]+(?:[._-][a-z0-9]+)*$")
        val BUILD_ID = Regex("^[0-9a-f]{64}$")
    }
}
