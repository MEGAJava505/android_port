package io.github.megajava505.androidport.detection

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.Locale

enum class RpgMakerNativeDependencyKind {
    WIN32_API,
    NATIVE_LIBRARY,
    EXTERNAL_PROCESS,
}

data class RpgMakerNativeDependencyFinding(
    val path: String,
    val kind: RpgMakerNativeDependencyKind,
    val reference: String? = null,
)

data class RpgMakerNativeDependencyAssessment(
    val scannedFiles: Int,
    val candidateFiles: Int,
    val findings: List<RpgMakerNativeDependencyFinding>,
    val warnings: List<IndexWarning>,
) {
    val requiresCompatibilityAdapter: Boolean get() = findings.isNotEmpty()

    fun evidence(): List<DetectionEvidence> = findings.map { finding ->
        val description = when (finding.kind) {
            RpgMakerNativeDependencyKind.WIN32_API ->
                "Win32API call requires an MKXP shim or Windows fallback"
            RpgMakerNativeDependencyKind.NATIVE_LIBRARY ->
                "native Windows library ${finding.reference ?: "reference"} requires an adapter or Wine"
            RpgMakerNativeDependencyKind.EXTERNAL_PROCESS ->
                "external process call requires a compatibility adapter or Wine"
        }
        DetectionEvidence(finding.path, description)
    }
}

/** Passively scans bounded plain Ruby scripts; compressed RGSS archives are never executed or unpacked here. */
object RpgMakerNativeDependencyProbe {
    fun assess(
        index: GameFileIndex,
        reader: GameContentReader,
        maxFiles: Int = DEFAULT_MAX_FILES,
        maxBytesPerFile: Int = DEFAULT_MAX_BYTES_PER_FILE,
        maxTotalBytes: Int = DEFAULT_MAX_TOTAL_BYTES,
        maxFindings: Int = DEFAULT_MAX_FINDINGS,
    ): RpgMakerNativeDependencyAssessment {
        require(maxFiles > 0 && maxBytesPerFile > 0 && maxTotalBytes > 0 && maxFindings > 0)
        val candidates = index.files
            .filter { it.path.endsWith(".rb", ignoreCase = true) }
            .sortedBy { it.path.lowercase(Locale.ROOT) }
        val warnings = mutableListOf<IndexWarning>()
        if (candidates.size > maxFiles) {
            warnings += IndexWarning(
                "rpgmaker-native-scan-truncated",
                "plain Ruby script scan is limited to $maxFiles of ${candidates.size} files",
            )
        }
        val findings = mutableListOf<RpgMakerNativeDependencyFinding>()
        var scannedFiles = 0
        var totalBytes = 0
        var totalLimitReported = false

        for (file in candidates.take(maxFiles)) {
            val remaining = maxTotalBytes - totalBytes
            if (remaining <= 0) {
                if (!totalLimitReported) {
                    warnings += IndexWarning(
                        "rpgmaker-native-scan-truncated",
                        "plain Ruby script scan reached the total byte limit",
                    )
                    totalLimitReported = true
                }
                break
            }
            val limit = minOf(maxBytesPerFile, remaining)
            if (file.size != null && file.size > limit.toLong()) {
                warnings += IndexWarning(
                    "rpgmaker-native-script-skipped",
                    "${file.path}: script exceeds the bounded scan limit",
                )
                continue
            }
            val input = try {
                reader.open(file.path)
            } catch (error: IOException) {
                warnings += unreadable(file.path, error)
                continue
            } catch (error: RuntimeException) {
                warnings += unreadable(file.path, error)
                continue
            } ?: run {
                warnings += IndexWarning("rpgmaker-native-script-unreadable", "${file.path}: script is unavailable")
                continue
            }
            val bytes = input.use { readBounded(it, limit) }
            if (bytes == null) {
                warnings += IndexWarning(
                    "rpgmaker-native-script-skipped",
                    "${file.path}: script exceeds the bounded scan limit",
                )
                continue
            }
            scannedFiles += 1
            totalBytes += bytes.size
            val text = bytes.toString(Charsets.ISO_8859_1)
                .lineSequence()
                .filterNot { it.trimStart().startsWith('#') }
                .joinToString("\n")
            if (WIN32_API.containsMatchIn(text)) {
                findings.addUnique(file.path, RpgMakerNativeDependencyKind.WIN32_API)
            }
            NATIVE_LIBRARY.findAll(text).forEach { match ->
                val reference = match.groupValues[1]
                    .substringAfterLast('/')
                    .substringAfterLast('\\')
                    .lowercase(Locale.ROOT)
                findings.addUnique(file.path, RpgMakerNativeDependencyKind.NATIVE_LIBRARY, reference)
            }
            if (EXTERNAL_PROCESS.containsMatchIn(text)) {
                findings.addUnique(file.path, RpgMakerNativeDependencyKind.EXTERNAL_PROCESS)
            }
            if (findings.size >= maxFindings) {
                warnings += IndexWarning(
                    "rpgmaker-native-findings-truncated",
                    "native dependency findings are limited to $maxFindings entries",
                )
                break
            }
        }

        return RpgMakerNativeDependencyAssessment(
            scannedFiles = scannedFiles,
            candidateFiles = candidates.size,
            findings = findings.take(maxFindings),
            warnings = warnings,
        )
    }

    private fun MutableList<RpgMakerNativeDependencyFinding>.addUnique(
        path: String,
        kind: RpgMakerNativeDependencyKind,
        reference: String? = null,
    ) {
        if (none { it.path == path && it.kind == kind && it.reference == reference }) {
            add(RpgMakerNativeDependencyFinding(path, kind, reference))
        }
    }

    private fun readBounded(input: java.io.InputStream, limit: Int): ByteArray? {
        val output = ByteArrayOutputStream(minOf(limit, 16 * 1024))
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            if (read > limit - total) return null
            total += read
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun unreadable(path: String, error: Throwable) = IndexWarning(
        "rpgmaker-native-script-unreadable",
        "$path: ${error.message ?: "script cannot be opened"}",
    )

    private val WIN32_API = Regex("\\bWin32API\\s*(?:\\.|::)?\\s*new\\b", RegexOption.IGNORE_CASE)
    private val NATIVE_LIBRARY = Regex("[\"']([^\"'\\r\\n]{1,240}\\.dll)[\"']", RegexOption.IGNORE_CASE)
    private val EXTERNAL_PROCESS = Regex(
        "\\b(?:IO\\s*\\.\\s*popen|Process\\s*\\.\\s*spawn|system\\s*\\()",
        RegexOption.IGNORE_CASE,
    )
    private const val DEFAULT_MAX_FILES = 256
    private const val DEFAULT_MAX_BYTES_PER_FILE = 256 * 1024
    private const val DEFAULT_MAX_TOTAL_BYTES = 2 * 1024 * 1024
    private const val DEFAULT_MAX_FINDINGS = 64
}
