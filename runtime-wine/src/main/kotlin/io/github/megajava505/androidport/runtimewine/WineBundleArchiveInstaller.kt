package io.github.megajava505.androidport.runtimewine

import android.system.Os
import java.io.BufferedInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Comparator
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

data class WineBundleInstallResult(
    val installed: Boolean,
    val code: String,
    val detail: String,
    val replacedExistingBundle: Boolean = false,
)

/**
 * Installs the payload of an already signature-verified runtime artifact.
 *
 * The inner artifact is a bounded ZIP whose first entry is bundle.inventory.
 * Extraction always targets a new private staging directory. The complete
 * inventory is verified before executable modes are applied and the previous
 * bundle is atomically replaced.
 */
class WineBundleArchiveInstaller private constructor(
    runtimeRoot: Path,
    private val verifier: WineRuntimeBundleVerifier,
    private val permissionSetter: WineBundlePermissionSetter,
    private val limits: WineBundleArchiveLimits,
) {
    private val runtimeRoot = runtimeRoot.toAbsolutePath().normalize()
    private val bundleRoot = this.runtimeRoot.resolve(BUNDLE_DIRECTORY)
    private val accessLock = WineBundleAccessLock(this.runtimeRoot)

    constructor(runtimeRoot: Path) : this(
        runtimeRoot = runtimeRoot,
        verifier = WineRuntimeBundleVerifier(),
        permissionSetter = AndroidWineBundlePermissionSetter,
        limits = WineBundleArchiveLimits(),
    )

    internal constructor(
        runtimeRoot: Path,
        verifier: WineRuntimeBundleVerifier,
        permissionSetter: WineBundlePermissionSetter,
        limits: WineBundleArchiveLimits = WineBundleArchiveLimits(),
        @Suppress("UNUSED_PARAMETER") testing: Unit = Unit,
    ) : this(runtimeRoot, verifier, permissionSetter, limits)

    fun install(archive: InputStream): WineBundleInstallResult = try {
        accessLock.withExclusive { installLocked(archive) }
    } catch (error: Exception) {
        WineBundleInstallResult(
            installed = false,
            code = "bundle-install-lock-error",
            detail = error.javaClass.simpleName.take(MAX_DETAIL_LENGTH),
        )
    }

    private fun installLocked(archive: InputStream): WineBundleInstallResult {
        var staging: Path? = null
        return try {
            prepareRuntimeRoot()
            staging = runtimeRoot.resolve(".$BUNDLE_DIRECTORY.staging-${UUID.randomUUID()}")
            Files.createDirectory(staging)
            extractArchive(archive, staging)

            val verified = verifier.verify(staging)
            if (!verified.ready || verified.manifest == null) {
                throw InstallFailure(verified.code, verified.detail)
            }
            applyPermissions(staging, verified.manifest)
            val replaced = activate(staging)
            staging = null
            WineBundleInstallResult(
                installed = true,
                code = "bundle-installed",
                detail = "verified and installed ${verified.manifest.files.size} files",
                replacedExistingBundle = replaced,
            )
        } catch (failure: InstallFailure) {
            WineBundleInstallResult(false, failure.code, failure.message.orEmpty().take(MAX_DETAIL_LENGTH))
        } catch (error: Exception) {
            WineBundleInstallResult(
                installed = false,
                code = "bundle-install-io-error",
                detail = error.javaClass.simpleName.take(MAX_DETAIL_LENGTH),
            )
        } finally {
            staging?.let(::deleteTreeQuietly)
        }
    }

    private fun prepareRuntimeRoot() {
        if (Files.exists(runtimeRoot, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(runtimeRoot) || !Files.isDirectory(runtimeRoot, LinkOption.NOFOLLOW_LINKS)) {
                throw InstallFailure("bundle-install-root-invalid", "runtime root must be a real directory")
            }
        } else {
            Files.createDirectories(runtimeRoot)
        }
    }

    private fun extractArchive(archive: InputStream, staging: Path) {
        val names = mutableSetOf<String>()
        val caseFoldedNames = mutableSetOf<String>()
        var entryCount = 0
        var totalBytes = 0L
        var firstEntry = true

        ZipInputStream(BufferedInputStream(archive), StandardCharsets.UTF_8).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entryCount += 1
                if (entryCount > limits.maxEntries) {
                    throw InstallFailure("bundle-archive-too-many-entries", "archive exceeds the bounded entry count")
                }
                if (entry.method != ZipEntry.STORED && entry.method != ZipEntry.DEFLATED) {
                    throw InstallFailure("bundle-archive-method-rejected", entry.name.take(MAX_DETAIL_LENGTH))
                }

                val normalizedName = validateEntryName(entry.name, entry.isDirectory)
                if (firstEntry && (entry.isDirectory || normalizedName != WineRuntimeBaseline.INVENTORY_NAME)) {
                    throw InstallFailure(
                        "bundle-archive-order-invalid",
                        "bundle.inventory must be the first archive entry",
                    )
                }
                firstEntry = false
                if (!names.add(normalizedName) || !caseFoldedNames.add(normalizedName.lowercase())) {
                    throw InstallFailure("bundle-archive-duplicate-entry", normalizedName)
                }

                val target = staging.resolve(normalizedName).normalize()
                if (!target.startsWith(staging)) {
                    throw InstallFailure("bundle-archive-unsafe-path", normalizedName)
                }
                if (entry.isDirectory) {
                    Files.createDirectories(target)
                } else {
                    Files.createDirectories(target.parent)
                    val entryLimit = if (normalizedName == WineRuntimeBaseline.INVENTORY_NAME) {
                        limits.maxInventoryBytes
                    } else {
                        limits.maxFileBytes
                    }
                    val written = Files.newOutputStream(target, StandardOpenOption.CREATE_NEW).use { output ->
                        copyBounded(zip, output::write, entryLimit, totalBytes)
                    }
                    totalBytes = Math.addExact(totalBytes, written)
                    if (totalBytes > limits.maxTotalBytes) {
                        throw InstallFailure("bundle-archive-too-large", "archive exceeds the bounded total size")
                    }
                }
                zip.closeEntry()
            }
        }
        if (firstEntry) {
            throw InstallFailure("bundle-archive-empty", "runtime artifact contains no entries")
        }
    }

    private fun copyBounded(
        input: InputStream,
        write: (ByteArray, Int, Int) -> Unit,
        entryLimit: Long,
        bytesBeforeEntry: Long,
    ): Long {
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        var written = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return written
            if (count == 0) continue
            written = Math.addExact(written, count.toLong())
            if (written > entryLimit) {
                throw InstallFailure("bundle-archive-entry-too-large", "archive entry exceeds the bounded size")
            }
            if (Math.addExact(bytesBeforeEntry, written) > limits.maxTotalBytes) {
                throw InstallFailure("bundle-archive-too-large", "archive exceeds the bounded total size")
            }
            write(buffer, 0, count)
        }
    }

    private fun validateEntryName(rawName: String, directory: Boolean): String {
        if (rawName.length !in 1..MAX_ARCHIVE_PATH_LENGTH || '\\' in rawName || '\u0000' in rawName) {
            throw InstallFailure("bundle-archive-unsafe-path", rawName.take(MAX_DETAIL_LENGTH))
        }
        val value = if (directory) rawName.removeSuffix("/") else rawName
        if (value.isEmpty() || rawName.startsWith('/') || (!directory && rawName.endsWith('/'))) {
            throw InstallFailure("bundle-archive-unsafe-path", rawName.take(MAX_DETAIL_LENGTH))
        }
        val segments = value.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." || !SAFE_SEGMENT.matches(it) }) {
            throw InstallFailure("bundle-archive-unsafe-path", rawName.take(MAX_DETAIL_LENGTH))
        }
        return value
    }

    private fun applyPermissions(staging: Path, manifest: WineRuntimeBundleManifest) {
        Files.walk(staging).use { paths ->
            paths.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }
                .forEach(permissionSetter::setDirectory)
        }
        permissionSetter.setFile(staging.resolve(WineRuntimeBaseline.INVENTORY_NAME), executable = false)
        manifest.files.forEach { file ->
            permissionSetter.setFile(staging.resolve(file.relativePath), file.executable)
        }
    }

    private fun activate(staging: Path): Boolean {
        val replaced = Files.exists(bundleRoot, LinkOption.NOFOLLOW_LINKS)
        if (!replaced) {
            move(staging, bundleRoot)
            return false
        }

        val backup = runtimeRoot.resolve(".$BUNDLE_DIRECTORY.backup-${UUID.randomUUID()}")
        move(bundleRoot, backup)
        try {
            move(staging, bundleRoot)
        } catch (error: Exception) {
            runCatching { move(backup, bundleRoot) }.exceptionOrNull()?.let(error::addSuppressed)
            throw error
        }
        deleteTreeQuietly(backup)
        return true
    }

    private fun move(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target)
        }
    }

    private fun deleteTreeQuietly(root: Path) {
        runCatching {
            if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return@runCatching
            Files.walk(root).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
            }
        }
    }

    private class InstallFailure(val code: String, detail: String) : Exception(detail)

    private companion object {
        const val BUNDLE_DIRECTORY = "bundle"
        const val COPY_BUFFER_BYTES = 64 * 1024
        const val MAX_ARCHIVE_PATH_LENGTH = 241
        const val MAX_DETAIL_LENGTH = 512
        val SAFE_SEGMENT = Regex("^[A-Za-z0-9._+-]+$")
    }
}

internal data class WineBundleArchiveLimits(
    val maxEntries: Int = 4096,
    val maxInventoryBytes: Long = 1024L * 1024L,
    val maxFileBytes: Long = 512L * 1024L * 1024L,
    val maxTotalBytes: Long = 4L * 1024L * 1024L * 1024L,
)

internal fun interface WineBundlePermissionSetter {
    fun setFile(path: Path, executable: Boolean)

    fun setDirectory(path: Path) = Unit
}

private object AndroidWineBundlePermissionSetter : WineBundlePermissionSetter {
    override fun setFile(path: Path, executable: Boolean) {
        Os.chmod(path.toString(), if (executable) MODE_0755 else MODE_0644)
    }

    override fun setDirectory(path: Path) {
        Os.chmod(path.toString(), MODE_0755)
    }

    private const val MODE_0644 = 420
    private const val MODE_0755 = 493
}
