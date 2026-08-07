package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.runtimeapi.RuntimeManifest
import io.github.megajava505.androidport.runtimeapi.RuntimeManifestCodec
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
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

    fun install(packagePath: Path): RuntimeArtifactInstallResult {
        val source = packagePath.toAbsolutePath().normalize()
        val size = runCatching { Files.size(source) }.getOrElse { error ->
            return invalid("runtime package cannot be read: ${error.message ?: "unknown error"}")
        }
        if (size > maxPackageBytes) return invalid("runtime package exceeds the configured size limit")

        return try {
            ZipFile(source.toFile()).use { zip ->
                val entries = zip.entries().asSequence().toList()
                val byName = linkedMapOf<String, ZipEntry>()
                entries.forEach { entry ->
                    if (entry.isDirectory || entry.name !in REQUIRED_ENTRIES || byName.put(entry.name, entry) != null) {
                        return invalid("runtime package contains an unsupported or duplicate entry")
                    }
                }
                if (byName.keys != REQUIRED_ENTRIES) return invalid("runtime package entries are incomplete")

                val manifestEntry = byName.getValue(MANIFEST_ENTRY)
                val manifestPath = Files.createTempFile("runtime-manifest-", ".bin")
                try {
                    zip.getInputStream(manifestEntry).use { input ->
                        copyBounded(input, manifestPath, maxManifestBytes)
                    }
                    val manifest = RuntimeManifestCodec.read(manifestPath)
                    val artifactEntry = byName.getValue(ARTIFACT_ENTRY)
                    zip.getInputStream(artifactEntry).use { artifact -> installer.install(manifest, artifact) }
                } finally {
                    Files.deleteIfExists(manifestPath)
                }
            }
        } catch (error: IOException) {
            invalid("runtime package is invalid: ${error.message ?: "read failed"}")
        } catch (error: RuntimeException) {
            invalid("runtime package is invalid: ${error.message ?: "read failed"}")
        }
    }

    private fun copyBounded(input: InputStream, target: Path, limit: Long) {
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
                    throw IOException("runtime manifest size overflow")
                }
                if (copied > limit) throw IOException("runtime manifest exceeds the configured size limit")
                output.write(buffer, 0, read)
            }
        }
    }

    private fun invalid(detail: String) = RuntimeArtifactInstallResult(
        TrustVerification(TrustDecision.INVALID_DOCUMENT, detail = detail),
    )

    private companion object {
        const val MANIFEST_ENTRY = "manifest-v1.bin"
        const val ARTIFACT_ENTRY = "artifact.bin"
        val REQUIRED_ENTRIES = setOf(MANIFEST_ENTRY, ARTIFACT_ENTRY)
        const val DEFAULT_MAX_PACKAGE_BYTES = 2L shl 30
        const val DEFAULT_MAX_MANIFEST_BYTES = 256L * 1024
    }
}
