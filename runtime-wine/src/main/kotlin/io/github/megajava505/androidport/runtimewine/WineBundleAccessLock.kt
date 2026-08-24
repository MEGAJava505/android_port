package io.github.megajava505.androidport.runtimewine

import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Serializes bundle replacement, verification and execution across app processes. */
internal class WineBundleAccessLock(runtimeRoot: Path) {
    private val runtimeRoot = runtimeRoot.toAbsolutePath().normalize()
    private val lockPath = this.runtimeRoot.resolve(LOCK_FILE)
    private val processLock = PROCESS_LOCKS.computeIfAbsent(lockPath) { ReentrantLock() }

    fun <T> withExclusive(operation: () -> T): T = processLock.withLock {
        prepareRoot()
        if (Files.isSymbolicLink(lockPath)) throw IOException("Wine bundle lock path is a symlink")
        FileChannel.open(
            lockPath,
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
            LinkOption.NOFOLLOW_LINKS,
        ).use { channel -> channel.lock().use { operation() } }
    }

    private fun prepareRoot() {
        if (Files.exists(runtimeRoot, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(runtimeRoot) || !Files.isDirectory(runtimeRoot, LinkOption.NOFOLLOW_LINKS)) {
                throw IOException("Wine runtime root must be a real directory")
            }
        } else {
            Files.createDirectories(runtimeRoot)
        }
    }

    private companion object {
        const val LOCK_FILE = ".bundle.lock"
        val PROCESS_LOCKS = ConcurrentHashMap<Path, ReentrantLock>()
    }
}
