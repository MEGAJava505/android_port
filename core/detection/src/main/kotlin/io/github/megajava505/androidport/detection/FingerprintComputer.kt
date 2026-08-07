package io.github.megajava505.androidport.detection

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Locale

fun interface GameContentReader {
    fun open(relativePath: String): InputStream?
}

data class FingerprintLimits(
    val maxFiles: Int = 16,
    val maxBytesPerFile: Long = 128L * 1024 * 1024,
    val maxTotalBytes: Long = 256L * 1024 * 1024,
)

data class FingerprintReport(
    val fingerprint: GameFingerprint,
    val warnings: List<IndexWarning>,
)

object FingerprintComputer {
    private val characteristicNames = setOf(
        "game.ini",
        "package.json",
        "project.godot",
        "unityplayer.dll",
        "gameassembly.dll",
        "globalgamemanagers",
        "scripts.rvdata2",
        "scripts.rvdata",
        "scripts.rxdata",
        "rpg_core.js",
        "rmmz_core.js",
        "data.win",
    )

    fun compute(
        index: GameFileIndex,
        entryPoint: String? = null,
        additionalMarkers: List<String> = emptyList(),
        reader: GameContentReader? = null,
        limits: FingerprintLimits = FingerprintLimits(),
    ): FingerprintReport {
        require(limits.maxFiles > 0)
        require(limits.maxBytesPerFile > 0)
        require(limits.maxTotalBytes > 0)

        val warnings = mutableListOf<IndexWarning>()
        val values = linkedMapOf("structure.v1" to structureHash(index))
        if (reader == null) {
            return FingerprintReport(GameFingerprint(ALGORITHM, values), warnings)
        }

        val requested = buildList {
            entryPoint?.let(::add)
            addAll(additionalMarkers)
            index.files
                .filter { it.path.substringAfterLast('/').lowercase(Locale.ROOT) in characteristicNames }
                .mapTo(this, GameFile::path)
        }
        val selected = requested
            .mapNotNull { requestedPath -> index.files.firstOrNull { it.path.equals(requestedPath, true) } }
            .distinctBy { it.path.lowercase(Locale.ROOT) }
            .take(limits.maxFiles)

        var remaining = limits.maxTotalBytes
        selected.forEach { file ->
            val declaredSize = file.size
            if (declaredSize != null && declaredSize > limits.maxBytesPerFile) {
                warnings += IndexWarning("fingerprint-file-too-large", file.path)
                return@forEach
            }
            val allowance = minOf(limits.maxBytesPerFile, remaining)
            if (allowance <= 0) {
                warnings += IndexWarning("fingerprint-total-limit", file.path)
                return@forEach
            }
            val stream = runCatching { reader.open(file.path) }.getOrNull()
            if (stream == null) {
                warnings += IndexWarning("fingerprint-file-unreadable", file.path)
                return@forEach
            }
            val result = stream.use { hashBounded(it, allowance) }
            if (result == null) {
                warnings += IndexWarning("fingerprint-file-too-large", file.path)
                return@forEach
            }
            values["file:${file.path.lowercase(Locale.ROOT)}"] = result.hash
            remaining -= result.bytesRead
        }

        return FingerprintReport(GameFingerprint(ALGORITHM, values), warnings)
    }

    fun structureHash(index: GameFileIndex): String {
        val digest = MessageDigest.getInstance("SHA-256")
        index.files
            .sortedBy { it.path.lowercase(Locale.ROOT) }
            .forEach { file ->
                val path = file.path.lowercase(Locale.ROOT).toByteArray(Charsets.UTF_8)
                digest.updateInt(path.size)
                digest.update(path)
                digest.updateLong(file.size ?: -1L)
            }
        return digest.digest().toHex()
    }

    /** Returns a stable payload version that changes when any fingerprint value changes. */
    fun contentVersionId(fingerprint: GameFingerprint): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.updateString(fingerprint.algorithm)
        fingerprint.values.toSortedMap().forEach { (key, value) ->
            digest.updateString(key)
            digest.updateString(value)
        }
        return digest.digest().toHex()
    }

    private fun hashBounded(input: InputStream, maxBytes: Long): HashResult? {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var readTotal = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            readTotal += count
            if (readTotal > maxBytes) return null
            digest.update(buffer, 0, count)
        }
        return HashResult(digest.digest().toHex(), readTotal)
    }

    private fun MessageDigest.updateInt(value: Int) {
        update(ByteBuffer.allocate(Int.SIZE_BYTES).order(ByteOrder.BIG_ENDIAN).putInt(value).array())
    }

    private fun MessageDigest.updateString(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        updateInt(bytes.size)
        update(bytes)
    }

    private fun MessageDigest.updateLong(value: Long) {
        update(ByteBuffer.allocate(Long.SIZE_BYTES).order(ByteOrder.BIG_ENDIAN).putLong(value).array())
    }

    private fun ByteArray.toHex(): String = joinToString("") { byte -> "%02x".format(byte) }

    private data class HashResult(val hash: String, val bytesRead: Long)
    private const val ALGORITHM = "android-port-sha256-v1"
}
