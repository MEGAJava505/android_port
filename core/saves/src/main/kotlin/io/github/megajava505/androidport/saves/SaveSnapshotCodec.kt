package io.github.megajava505.androidport.saves

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

internal object SaveSnapshotCodec {
    fun write(path: Path, snapshot: SaveSnapshot) {
        DataOutputStream(
            Files.newOutputStream(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).buffered(),
        ).use { output ->
            output.writeInt(MAGIC)
            output.writeInt(FORMAT_VERSION)
            output.writeUTF(snapshot.snapshotId)
            output.writeUTF(snapshot.gameId)
            output.writeUTF(snapshot.buildId)
            output.writeLong(snapshot.createdAtEpochMillis)
            output.writeInt(snapshot.fileCount)
            output.writeLong(snapshot.totalBytes)
            output.writeUTF(snapshot.contentSha256)
        }
    }

    fun read(path: Path, directory: Path): SaveSnapshot =
        DataInputStream(Files.newInputStream(path).buffered()).use { input ->
            if (input.readInt() != MAGIC) throw IOException("invalid save snapshot metadata")
            if (input.readInt() != FORMAT_VERSION) throw IOException("unsupported save snapshot metadata version")
            SaveSnapshot(
                snapshotId = input.readUTF(),
                gameId = input.readUTF(),
                buildId = input.readUTF(),
                createdAtEpochMillis = input.readLong(),
                fileCount = input.readInt(),
                totalBytes = input.readLong(),
                contentSha256 = input.readUTF(),
                directory = directory,
            ).also {
                if (input.read() != -1) throw IOException("trailing save snapshot metadata")
            }
        }

    private const val MAGIC = 0x41505356
    private const val FORMAT_VERSION = 1
}
