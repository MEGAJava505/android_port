package io.github.megajava505.androidport.runtimewine

import java.io.Closeable
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class WineVortekDiagnosticState(val nativeCode: Int) {
    NOT_RUNNING(0),
    LISTENING(1),
    CLIENT_VERIFIED(2),
    CONTEXT_ACTIVE(3),
    COMPLETED(4),
    STOPPED(5),
    ERROR_BIND(-10),
    ERROR_ACCEPT(-11),
    ERROR_PEER(-12),
    ERROR_PROTOCOL(-13),
    ERROR_CONTEXT(-14),
    START_FAILED(-100),
    NATIVE_UNAVAILABLE(-101),
    UNKNOWN(Int.MIN_VALUE),
    ;

    val listenerReady: Boolean
        get() = this == LISTENING
}

/**
 * Diagnostic-only Vortek socket listener.
 *
 * It is deliberately not reachable from normal Wine routing. The native side
 * accepts one same-UID client, one context and bounded protocol messages.
 */
class WineVortekDiagnosticServer private constructor(
    val socketFile: File,
    private val sessionDirectory: File,
) : Closeable {
    interface Callbacks {
        fun getWindowWidth(windowId: Int): Int
        fun getWindowHeight(windowId: Int): Int
        fun getWindowHardwareBuffer(windowId: Int, useBgra8888: Boolean): Long
        fun updateWindowContent(windowId: Int)
    }

    class Options(
        @JvmField val vkMaxVersion: Int = VK_MAX_VERSION,
        @JvmField val maxDeviceMemory: Short = 0,
        @JvmField val imageCacheSize: Short = DEFAULT_IMAGE_CACHE_SIZE,
        @JvmField val resourceMemoryType: Byte = 0,
        @JvmField val exposedDeviceExtensions: Array<String>? = null,
    )

    private val closed = AtomicBoolean(false)

    fun state(): WineVortekDiagnosticState {
        if (closed.get()) return WineVortekDiagnosticState.NOT_RUNNING
        return runCatching { decode(nativeState()) }
            .getOrDefault(WineVortekDiagnosticState.NATIVE_UNAVAILABLE)
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { nativeStop() }
        socketFile.delete()
        sessionDirectory.delete()
    }

    companion object {
        const val VK_MAX_VERSION = 0x00403080
        const val DEFAULT_IMAGE_CACHE_SIZE: Short = 256
        private const val SOCKET_NAME = "v.sock"
        private const val UNIX_PATH_CAPACITY_BYTES = 108
        private const val MAX_DIRECTORY_ATTEMPTS = 8
        private val sequence = AtomicLong()

        fun start(
            rootDirectory: File,
            callbacks: Callbacks,
            options: Options = Options(),
        ): WineVortekDiagnosticServer? {
            val root = runCatching { rootDirectory.canonicalFile }.getOrNull() ?: return null
            if ((!root.isDirectory && !root.mkdirs()) || !root.isDirectory) return null

            repeat(MAX_DIRECTORY_ATTEMPTS) {
                val suffix = java.lang.Long.toUnsignedString(
                    System.nanoTime() xor sequence.incrementAndGet(),
                    36,
                )
                val session = File(root, "s${suffix.takeLast(10)}")
                if (!session.mkdir()) return@repeat
                val socket = File(session, SOCKET_NAME)
                if (!isContainedSocketPath(root, socket)) {
                    session.delete()
                    return@repeat
                }

                val started = runCatching {
                    nativeStart(socket.canonicalPath, callbacks, options)
                }.getOrDefault(false)
                if (started) return WineVortekDiagnosticServer(socket, session)
                socket.delete()
                session.delete()
            }
            return null
        }

        internal fun decode(nativeCode: Int): WineVortekDiagnosticState =
            WineVortekDiagnosticState.entries.firstOrNull { it.nativeCode == nativeCode }
                ?: WineVortekDiagnosticState.UNKNOWN

        internal fun isContainedSocketPath(rootDirectory: File, socketFile: File): Boolean =
            runCatching {
                val root = rootDirectory.canonicalFile.toPath()
                val socket = socketFile.canonicalFile.toPath()
                val session = socket.parent ?: return@runCatching false
                socket.fileName.toString() == SOCKET_NAME &&
                    session.parent == root &&
                    socket.toString().toByteArray(StandardCharsets.UTF_8).size <
                    UNIX_PATH_CAPACITY_BYTES &&
                    !socketFile.exists()
            }.getOrDefault(false)

        @JvmStatic
        private external fun nativeStart(
            path: String,
            callbacks: Callbacks,
            options: Options,
        ): Boolean

        @JvmStatic
        private external fun nativeState(): Int

        @JvmStatic
        private external fun nativeStop()
    }
}
