package io.github.megajava505.androidport.saves

import java.nio.file.Path

data class SaveSnapshotLimits(
    val maxFiles: Int = 10_000,
    val maxTotalBytes: Long = 1L shl 30,
    val maxFileBytes: Long = 256L shl 20,
    val maxDepth: Int = 32,
) {
    init {
        require(maxFiles > 0)
        require(maxTotalBytes > 0)
        require(maxFileBytes in 1..maxTotalBytes)
        require(maxDepth in 1..128)
    }
}

data class SaveSnapshot(
    val snapshotId: String,
    val gameId: String,
    val buildId: String,
    val createdAtEpochMillis: Long,
    val fileCount: Int,
    val totalBytes: Long,
    val contentSha256: String,
    val directory: Path,
)

data class SaveSnapshotVerification(
    val valid: Boolean,
    val reason: String? = null,
)
