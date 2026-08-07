package io.github.megajava505.androidport.detection

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

data class RenPyEngineVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
) {
    init {
        require(major in 1..99)
        require(minor in 0..9_999)
        require(patch in 0..9_999)
    }

    override fun toString(): String = listOf(major, minor, patch).joinToString(".")
}

data class RenPyVersionAssessment(
    val version: RenPyEngineVersion?,
    val metadataPath: String?,
    val warnings: List<IndexWarning>,
) {
    val runtimeId: String get() = version?.let { "renpy-" + it.major } ?: "renpy-compatible"
    val pythonMajor: Int? get() = version?.let { if (it.major >= 8) 3 else 2 }

    fun runtimeCandidate(): RuntimeCandidate {
        val detected = version
        return if (detected == null) {
            RuntimeCandidate(
                runtimeId = runtimeId,
                score = 100,
                reason = "Ren'Py version was not proven; use a manually selected compatible channel",
            )
        } else {
            RuntimeCandidate(
                runtimeId = runtimeId,
                score = 100,
                reason = "Ren'Py " + detected + " uses the Python " + pythonMajor + " runtime channel",
            )
        }
    }

    fun evidence(): DetectionEvidence? {
        val path = metadataPath ?: return null
        val detected = version ?: return null
        return DetectionEvidence(path, "Ren'Py " + detected + " metadata; Python " + pythonMajor + " channel")
    }
}

/** Reads only bounded, known Ren'Py metadata and never imports or executes Python code. */
object RenPyVersionProbe {
    fun assess(
        index: GameFileIndex,
        reader: GameContentReader,
        maxMetadataBytes: Int = DEFAULT_MAX_METADATA_BYTES,
    ): RenPyVersionAssessment {
        require(maxMetadataBytes > 0)
        val metadata = index.files.firstOrNull { file ->
            METADATA_NAMES.any { name ->
                file.path.equals(name, ignoreCase = true) ||
                    file.path.endsWith("/" + name, ignoreCase = true)
            }
        } ?: return RenPyVersionAssessment(null, null, emptyList())

        if (metadata.size != null && metadata.size > maxMetadataBytes) {
            return unreadable(metadata.path, "metadata exceeds the configured size limit")
        }
        val input = try {
            reader.open(metadata.path)
        } catch (error: IOException) {
            return unreadable(metadata.path, error.message ?: "metadata cannot be opened")
        } catch (error: RuntimeException) {
            return unreadable(metadata.path, error.message ?: "metadata cannot be opened")
        } ?: return unreadable(metadata.path, "metadata cannot be opened")

        val text = input.use { stream ->
            readBounded(stream, maxMetadataBytes)
        } ?: return unreadable(metadata.path, "metadata exceeds the configured size limit")
        val version = parseVersion(text)
            ?: return RenPyVersionAssessment(
                version = null,
                metadataPath = metadata.path,
                warnings = listOf(IndexWarning("renpy-version-unknown", metadata.path)),
            )
        return RenPyVersionAssessment(version, metadata.path, emptyList())
    }

    internal fun parseVersion(text: String): RenPyEngineVersion? {
        VERSION_PATTERNS.forEach { pattern ->
            val match = pattern.find(text) ?: return@forEach
            val major = match.groupValues.getOrNull(1)?.toIntOrNull() ?: return@forEach
            val minor = match.groupValues.getOrNull(2)?.toIntOrNull() ?: return@forEach
            val patch = match.groupValues.getOrNull(3)?.takeIf(String::isNotEmpty)?.toIntOrNull() ?: 0
            return runCatching { RenPyEngineVersion(major, minor, patch) }.getOrNull()
        }
        return null
    }

    private fun readBounded(input: InputStream, limit: Int): String? {
        val output = ByteArrayOutputStream(minOf(limit, DEFAULT_BUFFER_SIZE))
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read == 0) continue
            total = try {
                Math.addExact(total, read)
            } catch (_: ArithmeticException) {
                return null
            }
            if (total > limit) return null
            output.write(buffer, 0, read)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun unreadable(path: String, detail: String) = RenPyVersionAssessment(
        version = null,
        metadataPath = path,
        warnings = listOf(IndexWarning("renpy-version-unreadable", path + ": " + detail)),
    )

    private val METADATA_NAMES = listOf(
        "renpy/__init__.py",
        "renpy/_version.py",
        "renpy/vc_version.py",
    )
    private val VERSION_PATTERNS = listOf(
        Regex("""(?m)^\s*version_tuple\s*=\s*\(\s*(\d{1,2})\s*,\s*(\d{1,4})\s*,\s*(\d{1,4})"""),
        Regex("""(?mi)^\s*(?:version|version_name)\s*=\s*["'](?:Ren['’]?Py\s+)?(\d{1,2})\.(\d{1,4})(?:\.(\d{1,4}))?"""),
    )
    private const val DEFAULT_MAX_METADATA_BYTES = 256 * 1024
}
