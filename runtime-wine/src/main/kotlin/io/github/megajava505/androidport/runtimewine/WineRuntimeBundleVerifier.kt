package io.github.megajava505.androidport.runtimewine

import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest

internal object WineRuntimeBaseline {
    const val RUNTIME_ID = WineRuntimeArtifactContract.RUNTIME_ID
    const val BUNDLE_MAGIC = "android-port-wine-bundle-v1"
    const val BUNDLE_ID = "wine-box64-arm64-baseline-1"
    const val HOST_ABI = "arm64-v8a"
    const val GUEST_ARCHITECTURES = "x86_64"
    const val WINE_REVISION = "db11d0fe6a169c457e23d007e20404643d067aa8"
    const val BOX64_REVISION = "e99ca51299ec897e6a96da6d00983d90406a836f"
    const val WINLATOR_REFERENCE_REVISION = "6b829aaea5ba5b264364c7cc060c3a7b2ac83771"
    const val INVENTORY_NAME = "bundle.inventory"

    val requiredExecutables = setOf(
        "bin/box64",
        "wine/bin/wine64",
        "wine/bin/wineserver",
    )
}

internal data class WineRuntimeBundleFile(
    val sha256: String,
    val executable: Boolean,
    val relativePath: String,
)

internal data class WineRuntimeBundleManifest(
    val bundleId: String,
    val hostAbi: String,
    val guestArchitectures: String,
    val wineRevision: String,
    val box64Revision: String,
    val winlatorReferenceRevision: String,
    val files: List<WineRuntimeBundleFile>,
)

internal data class WineRuntimeBundleStatus(
    val ready: Boolean,
    val code: String,
    val detail: String,
    val manifest: WineRuntimeBundleManifest? = null,
)

/**
 * Verifies an unpacked, APK-private Wine bundle without executing any payload.
 * The inventory is deliberately strict and complete: unlisted files, symlinks,
 * unsafe paths, source-pin drift, and digest mismatches all reject the bundle.
 */
internal class WineRuntimeBundleVerifier {
    fun verify(root: Path): WineRuntimeBundleStatus = runCatching {
        verifyChecked(root)
    }.getOrElse { error ->
        rejected("bundle-io-error", error.javaClass.simpleName)
    }

    private fun verifyChecked(root: Path): WineRuntimeBundleStatus {
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            return rejected("runtime-bundle-missing", "verified Wine bundle is not installed")
        }
        if (Files.isSymbolicLink(root) || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            return rejected("bundle-root-invalid", "bundle root must be a real directory")
        }
        val inventory = root.resolve(WineRuntimeBaseline.INVENTORY_NAME)
        if (!Files.isRegularFile(inventory, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(inventory)) {
            return rejected("bundle-inventory-missing", "bundle.inventory is absent or unsafe")
        }
        if (Files.size(inventory) > MAX_INVENTORY_BYTES) {
            return rejected("bundle-inventory-too-large", "bundle.inventory exceeds the bounded size")
        }
        val parsed = parseInventory(Files.readAllLines(inventory, StandardCharsets.UTF_8))
        if (parsed is ParseResult.Error) return rejected(parsed.code, parsed.detail)
        val manifest = (parsed as ParseResult.Success).manifest

        if (
            manifest.bundleId != WineRuntimeBaseline.BUNDLE_ID ||
            manifest.hostAbi != WineRuntimeBaseline.HOST_ABI ||
            manifest.guestArchitectures != WineRuntimeBaseline.GUEST_ARCHITECTURES ||
            manifest.wineRevision != WineRuntimeBaseline.WINE_REVISION ||
            manifest.box64Revision != WineRuntimeBaseline.BOX64_REVISION ||
            manifest.winlatorReferenceRevision != WineRuntimeBaseline.WINLATOR_REFERENCE_REVISION
        ) {
            return rejected("bundle-pin-mismatch", "bundle identity or source revisions do not match the compiled baseline")
        }

        val byPath = manifest.files.associateBy(WineRuntimeBundleFile::relativePath)
        val missingExecutables = WineRuntimeBaseline.requiredExecutables.filter { path ->
            byPath[path]?.executable != true
        }
        if (missingExecutables.isNotEmpty()) {
            return rejected("bundle-required-entry-missing", missingExecutables.sorted().joinToString(","))
        }

        val actualFiles = linkedSetOf<String>()
        var totalBytes = 0L
        Files.walk(root).use { paths ->
            val iterator = paths.iterator()
            while (iterator.hasNext()) {
                val path = iterator.next()
                if (path == root) continue
                val relative = root.relativize(path).joinToString("/") { it.toString() }
                if (Files.isSymbolicLink(path)) {
                    return rejected("bundle-symlink-rejected", relative)
                }
                if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) continue
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    return rejected("bundle-file-type-rejected", relative)
                }
                if (relative == WineRuntimeBaseline.INVENTORY_NAME) continue
                actualFiles += relative
                if (actualFiles.size > MAX_FILES) {
                    return rejected("bundle-too-many-files", "bundle exceeds the bounded file count")
                }
                val size = Files.size(path)
                if (size > MAX_FILE_BYTES) {
                    return rejected("bundle-file-too-large", relative)
                }
                totalBytes = Math.addExact(totalBytes, size)
                if (totalBytes > MAX_TOTAL_BYTES) {
                    return rejected("bundle-too-large", "bundle exceeds the bounded total size")
                }
            }
        }

        val declaredFiles = byPath.keys
        val unlisted = actualFiles - declaredFiles
        if (unlisted.isNotEmpty()) {
            return rejected("bundle-unlisted-file", unlisted.sorted().first())
        }
        val absent = declaredFiles - actualFiles
        if (absent.isNotEmpty()) {
            return rejected("bundle-declared-file-missing", absent.sorted().first())
        }
        for (file in manifest.files.sortedBy(WineRuntimeBundleFile::relativePath)) {
            val actual = sha256(root.resolve(file.relativePath))
            if (actual != file.sha256) {
                return rejected("bundle-hash-mismatch", file.relativePath)
            }
        }
        return WineRuntimeBundleStatus(true, "bundle-ready", "verified ${manifest.files.size} files", manifest)
    }

    private fun parseInventory(lines: List<String>): ParseResult {
        if (lines.size !in 2..MAX_INVENTORY_LINES || lines.first() != WineRuntimeBaseline.BUNDLE_MAGIC) {
            return ParseResult.Error("bundle-inventory-invalid", "invalid inventory header or line count")
        }
        val properties = linkedMapOf<String, String>()
        val files = mutableListOf<WineRuntimeBundleFile>()
        val filePaths = mutableSetOf<String>()
        for (line in lines.drop(1)) {
            if (line.isBlank() || line.startsWith("#")) continue
            if (line.startsWith("file=")) {
                if (files.size >= MAX_FILES) {
                    return ParseResult.Error("bundle-too-many-files", "inventory exceeds the bounded file count")
                }
                val fields = line.removePrefix("file=").split('\t')
                if (fields.size != 3 || !SHA256.matches(fields[0]) || fields[1] !in FILE_MODES) {
                    return ParseResult.Error("bundle-file-entry-invalid", "invalid file inventory entry")
                }
                val path = fields[2]
                if (!isSafeRelativePath(path)) {
                    return ParseResult.Error("bundle-unsafe-path", path.take(MAX_DETAIL_LENGTH))
                }
                if (!filePaths.add(path)) {
                    return ParseResult.Error("bundle-duplicate-path", path)
                }
                files += WineRuntimeBundleFile(fields[0], fields[1] == "x", path)
                continue
            }
            val separator = line.indexOf('=')
            if (separator <= 0 || separator == line.lastIndex) {
                return ParseResult.Error("bundle-property-invalid", "invalid inventory property")
            }
            val key = line.substring(0, separator)
            val value = line.substring(separator + 1)
            if (key !in REQUIRED_PROPERTIES || properties.put(key, value) != null) {
                return ParseResult.Error("bundle-property-invalid", key.take(MAX_DETAIL_LENGTH))
            }
        }
        if (properties.keys != REQUIRED_PROPERTIES || files.isEmpty()) {
            return ParseResult.Error("bundle-property-missing", "inventory is incomplete")
        }
        return ParseResult.Success(
            WineRuntimeBundleManifest(
                bundleId = properties.getValue("bundleId"),
                hostAbi = properties.getValue("hostAbi"),
                guestArchitectures = properties.getValue("guestArchitectures"),
                wineRevision = properties.getValue("wineRevision"),
                box64Revision = properties.getValue("box64Revision"),
                winlatorReferenceRevision = properties.getValue("winlatorReferenceRevision"),
                files = files,
            ),
        )
    }

    private fun isSafeRelativePath(value: String): Boolean {
        if (value.length !in 1..MAX_PATH_LENGTH || '\\' in value || !SAFE_PATH.matches(value)) return false
        val segments = value.split('/')
        return segments.none { it.isEmpty() || it == "." || it == ".." }
    }

    private fun sha256(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input -> updateDigest(digest, input) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun updateDigest(digest: MessageDigest, input: InputStream) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return
            if (count > 0) digest.update(buffer, 0, count)
        }
    }

    private fun rejected(code: String, detail: String) = WineRuntimeBundleStatus(
        ready = false,
        code = code,
        detail = detail.take(MAX_DETAIL_LENGTH),
    )

    private sealed interface ParseResult {
        data class Success(val manifest: WineRuntimeBundleManifest) : ParseResult
        data class Error(val code: String, val detail: String) : ParseResult
    }

    private companion object {
        val SHA256 = Regex("^[0-9a-f]{64}$")
        val SAFE_PATH = Regex("^[A-Za-z0-9._+/-]+$")
        val FILE_MODES = setOf("r", "x")
        val REQUIRED_PROPERTIES = setOf(
            "bundleId",
            "hostAbi",
            "guestArchitectures",
            "wineRevision",
            "box64Revision",
            "winlatorReferenceRevision",
        )
        const val MAX_INVENTORY_BYTES = 1024L * 1024L
        const val MAX_INVENTORY_LINES = 4096
        const val MAX_FILES = 2048
        const val MAX_FILE_BYTES = 512L * 1024L * 1024L
        const val MAX_TOTAL_BYTES = 4L * 1024L * 1024L * 1024L
        const val MAX_PATH_LENGTH = 240
        const val MAX_DETAIL_LENGTH = 512
    }
}
