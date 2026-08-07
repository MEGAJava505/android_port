package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.runtimeapi.RuntimeManifest
import io.github.megajava505.androidport.runtimeapi.RuntimeManifestCodec
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalogEntry
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Reads the bounded runtime package container before delegating trust checks to the artifact installer. */
class RuntimeArtifactPackageInstaller(
    private val installer: RuntimeArtifactInstaller,
    private val maxPackageBytes: Long = DEFAULT_MAX_PACKAGE_BYTES,
    private val maxManifestBytes: Long = DEFAULT_MAX_MANIFEST_BYTES,
) {
    init {
        require(maxPackageBytes > 0)
        require(maxManifestBytes > 0)
    }

    fun install(
        packageInput: InputStream,
        stagingDirectory: Path,
        catalogEntry: RuntimeCatalogEntry? = null,
    ): RuntimeArtifactInstallResult {
        val stagingRoot = stagingDirectory.toAbsolutePath().normalize()
        return try {
            Files.createDirectories(stagingRoot)
            val staged = Files.createTempFile(stagingRoot, "runtime-package-", ".aprt")
            try {
                copyBounded(packageInput, staged, maxPackageBytes, "runtime package")
                install(staged, catalogEntry)
            } finally {
                deleteTemporaryFile(staged)
            }
        } catch (error: IOException) {
            invalid("runtime package cannot be staged: " + (error.message ?: "read failed"))
        } catch (error: RuntimeException) {
            invalid("runtime package cannot be staged: " + (error.message ?: "read failed"))
        }
    }

    fun install(
        packagePath: Path,
        catalogEntry: RuntimeCatalogEntry? = null,
    ): RuntimeArtifactInstallResult {
        val source = packagePath.toAbsolutePath().normalize()
        val size = runCatching { Files.size(source) }.getOrElse { error ->
            return invalid("runtime package cannot be read: ${error.message ?: "unknown error"}")
        }
        if (size > maxPackageBytes) return invalid("runtime package exceeds the configured size limit")
        if (catalogEntry != null) {
            if (catalogEntry.packageBytes !in 1..maxPackageBytes || !SHA256.matches(catalogEntry.packageSha256)) {
                return invalid("runtime catalog package expectation is invalid")
            }
            if (size != catalogEntry.packageBytes) {
                return invalid("runtime package size does not match the trusted catalog")
            }
            val actualHash = runCatching { sha256(source) }.getOrElse { error ->
                return invalid("runtime package hash cannot be read: ${error.message ?: "unknown error"}")
            }
            if (!constantTimeHexEquals(catalogEntry.packageSha256, actualHash)) {
                return invalid("runtime package SHA-256 does not match the trusted catalog")
            }
        }

        return try {
            ZipFile(source.toFile()).use { zip ->
                val byName = linkedMapOf<String, ZipEntry>()
                val entries = zip.entries()
                var entryCount = 0
                while (entries.hasMoreElements()) {
                    entryCount++
                    if (entryCount > REQUIRED_ENTRIES.size) {
                        return invalid("runtime package contains an unsupported or duplicate entry")
                    }
                    val entry = entries.nextElement()
                    if (entry.isDirectory || entry.name !in REQUIRED_ENTRIES || byName.put(entry.name, entry) != null) {
                        return invalid("runtime package contains an unsupported or duplicate entry")
                    }
                }
                if (byName.keys != REQUIRED_ENTRIES) return invalid("runtime package entries are incomplete")

                val manifestEntry = byName.getValue(MANIFEST_ENTRY)
                val manifestPath = Files.createTempFile("runtime-manifest-", ".bin")
                try {
                    zip.getInputStream(manifestEntry).use { input ->
                        copyBounded(input, manifestPath, maxManifestBytes, "runtime manifest")
                    }
                    val manifest = RuntimeManifestCodec.read(manifestPath)
                    val matchesCatalog = catalogEntry == null ||
                        (
                            manifest.runtimeId == catalogEntry.runtimeId &&
                                manifest.runtimeVersion == catalogEntry.runtimeVersion
                            )
                    if (!matchesCatalog) {
                        return invalid("runtime package identity does not match the trusted catalog")
                    }
                    val artifactEntry = byName.getValue(ARTIFACT_ENTRY)
                    zip.getInputStream(artifactEntry).use { artifact -> installer.install(manifest, artifact) }
                } finally {
                    deleteTemporaryFile(manifestPath)
                }
            }
        } catch (error: IOException) {
            invalid("runtime package is invalid: ${error.message ?: "read failed"}")
        } catch (error: RuntimeException) {
            invalid("runtime package is invalid: ${error.message ?: "read failed"}")
        }
    }

    private fun copyBounded(input: InputStream, target: Path, limit: Long, label: String) {
        var copied = 0L
        Files.newOutputStream(target, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE).use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                copied = try {
                    Math.addExact(copied, read.toLong())
                } catch (_: ArithmeticException) {
                    throw IOException(label + " size overflow")
                }
                if (copied > limit) throw IOException(label + " exceeds the configured size limit")
                output.write(buffer, 0, read)
            }
        }
    }

    private fun invalid(detail: String) = RuntimeArtifactInstallResult(
        TrustVerification(TrustDecision.INVALID_DOCUMENT, detail = detail),
    )

    private fun sha256(path: Path): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest()
    }

    private fun constantTimeHexEquals(expectedHex: String, actual: ByteArray): Boolean {
        val actualHex = actual.joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
        return MessageDigest.isEqual(
            expectedHex.toByteArray(Charsets.US_ASCII),
            actualHex.toByteArray(Charsets.US_ASCII),
        )
    }

    private fun deleteTemporaryFile(path: Path) {
        try {
            Files.deleteIfExists(path)
        } catch (_: IOException) {
            // A private-cache residue must not rewrite a completed trust/install result.
        } catch (_: SecurityException) {
            // The caller can clear its private cache later.
        }
    }

    private companion object {
        const val MANIFEST_ENTRY = "manifest-v1.bin"
        const val ARTIFACT_ENTRY = "artifact.bin"
        val REQUIRED_ENTRIES = setOf(MANIFEST_ENTRY, ARTIFACT_ENTRY)
        const val DEFAULT_MAX_PACKAGE_BYTES = 2L shl 30
        const val DEFAULT_MAX_MANIFEST_BYTES = 256L * 1024
        val SHA256 = Regex("^[0-9a-f]{64}$")
    }
}
