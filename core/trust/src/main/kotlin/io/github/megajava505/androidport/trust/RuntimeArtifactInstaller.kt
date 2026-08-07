package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.runtimeapi.RuntimeManifest
import io.github.megajava505.androidport.runtimeapi.RuntimeManifestCodec
import io.github.megajava505.androidport.runtimeapi.RuntimeManifestValidator
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Comparator
import java.util.UUID

data class RuntimeArtifactInstallResult(
    val verification: TrustVerification,
    val artifactPath: Path? = null,
    val replaced: Boolean = false,
)

data class InstalledRuntimeArtifact(
    val manifest: RuntimeManifest,
    val artifactPath: Path,
    val verification: TrustVerification,
)

/** Stores only artifacts that passed manifest, hash and signature verification. */
class RuntimeArtifactInstaller(
    root: Path,
    private val verifier: SignedManifestVerifier,
    private val maxArtifactBytes: Long = DEFAULT_MAX_ARTIFACT_BYTES,
) {
    private val root = root.toAbsolutePath().normalize()

    init {
        require(maxArtifactBytes > 0) { "max artifact size must be positive" }
        Files.createDirectories(this.root)
    }

    fun install(manifest: RuntimeManifest, artifact: InputStream): RuntimeArtifactInstallResult {
        val manifestViolations = RuntimeManifestValidator.validate(manifest)
        if (manifestViolations.isNotEmpty()) {
            return RuntimeArtifactInstallResult(
                TrustVerification(
                    TrustDecision.INVALID_DOCUMENT,
                    manifest.signature?.keyId,
                    manifestViolations.joinToString(limit = 4) { "${it.path}:${it.code}" },
                ),
            )
        }
        val componentViolation = validatePathComponents(manifest)
        if (componentViolation != null) {
            return RuntimeArtifactInstallResult(
                TrustVerification(TrustDecision.INVALID_DOCUMENT, manifest.signature?.keyId, componentViolation),
            )
        }

        val runtimeRoot = root.resolve(manifest.runtimeId).normalize()
        check(runtimeRoot.startsWith(root) && runtimeRoot != root)
        Files.createDirectories(runtimeRoot)
        val staging = runtimeRoot.resolve(".${manifest.runtimeVersion}.staging-${UUID.randomUUID()}").normalize()
        check(staging.startsWith(runtimeRoot) && staging != runtimeRoot)
        Files.createDirectory(staging)
        val stagedArtifact = staging.resolve(ARTIFACT_FILE)
        try {
            try {
                copyBounded(artifact, stagedArtifact)
            } catch (error: IOException) {
                return RuntimeArtifactInstallResult(
                    TrustVerification(
                        TrustDecision.ARTIFACT_READ_FAILED,
                        manifest.signature?.keyId,
                        error.message ?: "artifact read failed",
                    ),
                )
            }

            val verification = Files.newInputStream(stagedArtifact).use { verifier.verifyRuntime(manifest, it) }
            if (!verification.trusted) return RuntimeArtifactInstallResult(verification)
            RuntimeManifestCodec.write(staging.resolve(MANIFEST_FILE), manifest)

            val target = runtimeRoot.resolve(manifest.runtimeVersion).normalize()
            check(target.startsWith(runtimeRoot) && target != runtimeRoot)
            val backup = runtimeRoot.resolve(".${manifest.runtimeVersion}.backup-${UUID.randomUUID()}").normalize()
            val replaced = Files.exists(target)
            if (replaced) moveIntoPlace(target, backup)
            try {
                moveIntoPlace(staging, target)
            } catch (error: Throwable) {
                if (replaced && Files.exists(backup)) moveIntoPlace(backup, target)
                throw error
            }
            if (Files.exists(backup)) deleteTree(backup, runtimeRoot)
            return RuntimeArtifactInstallResult(verification, target.resolve(ARTIFACT_FILE), replaced)
        } finally {
            if (Files.exists(staging)) deleteTree(staging, runtimeRoot)
            deleteIfEmpty(runtimeRoot)
        }
    }

    fun listInstalled(): List<InstalledRuntimeArtifact> {
        val installed = mutableListOf<InstalledRuntimeArtifact>()
        Files.list(root).use { runtimeDirectories ->
            runtimeDirectories
                .filter(::isRegularDirectory)
                .filter { !it.fileName.toString().startsWith('.') }
                .forEach { runtimeDirectory ->
                    Files.list(runtimeDirectory).use { versionDirectories ->
                        versionDirectories
                            .filter(::isRegularDirectory)
                            .filter { !it.fileName.toString().startsWith('.') }
                            .forEach version@{ versionDirectory ->
                                val manifestPath = versionDirectory.resolve(MANIFEST_FILE)
                                val artifactPath = versionDirectory.resolve(ARTIFACT_FILE)
                                if (!isRegularFile(manifestPath) || !isRegularFile(artifactPath)) return@version
                                val manifest = runCatching { RuntimeManifestCodec.read(manifestPath) }.getOrNull()
                                    ?: return@version
                                if (
                                    manifest.runtimeId != runtimeDirectory.fileName.toString() ||
                                    manifest.runtimeVersion != versionDirectory.fileName.toString()
                                ) {
                                    return@version
                                }
                                val verification = Files.newInputStream(artifactPath).use {
                                    verifier.verifyRuntime(manifest, it)
                                }
                                installed += InstalledRuntimeArtifact(manifest, artifactPath, verification)
                            }
                    }
                }
        }
        return installed.sortedWith(
            compareBy<InstalledRuntimeArtifact> { it.manifest.runtimeId }
                .thenBy { it.manifest.runtimeVersion },
        )
    }

    private fun copyBounded(input: InputStream, target: Path) {
        var copied = 0L
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        Files.newOutputStream(target).buffered().use { output ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                copied = try {
                    Math.addExact(copied, read.toLong())
                } catch (_: ArithmeticException) {
                    throw IOException("runtime artifact size overflow")
                }
                if (copied > maxArtifactBytes) throw IOException("runtime artifact exceeds the configured size limit")
                output.write(buffer, 0, read)
            }
        }
    }

    private fun validatePathComponents(manifest: RuntimeManifest): String? {
        if (manifest.runtimeId.length > MAX_COMPONENT_LENGTH || !ID.matches(manifest.runtimeId)) {
            return "runtime ID is not a safe path component"
        }
        if (manifest.runtimeVersion.length > MAX_COMPONENT_LENGTH || !VERSION.matches(manifest.runtimeVersion)) {
            return "runtime version is not a safe path component"
        }
        return null
    }

    private fun moveIntoPlace(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target)
        } catch (_: FileAlreadyExistsException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun deleteTree(target: Path, allowedParent: Path) {
        val normalized = target.toAbsolutePath().normalize()
        val parent = allowedParent.toAbsolutePath().normalize()
        if (normalized == parent || !normalized.startsWith(parent)) {
            throw IOException("refusing to clean outside the runtime staging directory")
        }
        if (!Files.exists(normalized)) return
        Files.walk(normalized).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }

    private fun deleteIfEmpty(directory: Path) {
        if (!Files.isDirectory(directory)) return
        val empty = Files.list(directory).use { stream -> !stream.findAny().isPresent }
        if (empty) Files.deleteIfExists(directory)
    }

    private fun isRegularDirectory(path: Path): Boolean =
        Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)

    private fun isRegularFile(path: Path): Boolean =
        Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)

    private companion object {
        const val ARTIFACT_FILE = "artifact.bin"
        const val MANIFEST_FILE = "manifest-v1.bin"
        const val DEFAULT_MAX_ARTIFACT_BYTES = 2L shl 30
        const val MAX_COMPONENT_LENGTH = 128
        val ID = Regex("^[a-z0-9]+(?:[._-][a-z0-9]+)*$")
        val VERSION = Regex("^[0-9]+\\.[0-9]+\\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?$")
    }
}
