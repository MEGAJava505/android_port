package io.github.megajava505.androidport.runtimewine

import android.view.Surface

enum class WineAhbPresenterStatus(val code: Int) {
    FRAME_PRESENTED(0),
    INVALID_HANDLE(-1),
    BUFFER_UNAVAILABLE(-2),
    EGL_UNAVAILABLE(-3),
    EGL_IMAGE_UNAVAILABLE(-4),
    GL_SETUP_FAILED(-5),
    DRAW_FAILED(-6),
    PIXEL_MISMATCH(-7),
    SWAP_FAILED(-8),
    INTERNAL_ERROR(-9),
    NATIVE_LIBRARY_UNAVAILABLE(-100),
    NOT_PRESENTED(-101),
}

data class WineAhbPresenterResult(
    val protocolVersion: Int,
    val status: WineAhbPresenterStatus,
    val bufferWidth: Int,
    val bufferHeight: Int,
    val bufferFormat: Int,
    val frameCount: Int,
    val red: Int,
    val green: Int,
    val blue: Int,
    val alpha: Int,
    val elapsedMicros: Int,
    val detail: String,
) {
    val framePresented: Boolean
        get() = protocolVersion == WineAhbPresenter.PROTOCOL_VERSION &&
            status == WineAhbPresenterStatus.FRAME_PRESENTED &&
            bufferWidth > 0 &&
            bufferHeight > 0 &&
            frameCount > 0 &&
            red in 43..59 &&
            green in 94..110 &&
            blue in 196..212 &&
            alpha in 247..255
}

/** Diagnostic AHardwareBuffer -> EGLImage -> Surface presenter; never used by normal routing. */
class WineAhbPresenter private constructor(
    private var nativeHandle: Long,
) : AutoCloseable {
    private var lastResult = unavailable(WineAhbPresenterStatus.NOT_PRESENTED, "frame-not-presented")

    @Synchronized
    fun getHardwareBuffer(width: Int, height: Int, useBgra8888: Boolean): Long {
        if (nativeHandle == 0L) return 0L
        return nativeGetHardwareBuffer(nativeHandle, width, height, useBgra8888)
    }

    @Synchronized
    fun present(): WineAhbPresenterResult {
        if (nativeHandle == 0L) {
            lastResult = unavailable(WineAhbPresenterStatus.INVALID_HANDLE, "presenter-closed")
            return lastResult
        }
        val values = IntArray(VALUE_COUNT)
        lastResult = runCatching {
            decode(
                values,
                nativePresent(
                    nativeHandle,
                    EXPECTED_RED,
                    EXPECTED_GREEN,
                    EXPECTED_BLUE,
                    EXPECTED_ALPHA,
                    values,
                ),
            )
        }.getOrElse { error ->
            unavailable(
                WineAhbPresenterStatus.INTERNAL_ERROR,
                "native-present-failed:${error.javaClass.simpleName}",
            )
        }
        return lastResult
    }

    @Synchronized
    fun snapshot(): WineAhbPresenterResult = lastResult

    @Synchronized
    override fun close() {
        if (nativeHandle != 0L) nativeClose(nativeHandle)
        nativeHandle = 0L
    }

    companion object {
        const val PROTOCOL_VERSION = 1
        internal const val EXPECTED_RED = 51
        internal const val EXPECTED_GREEN = 102
        internal const val EXPECTED_BLUE = 204
        internal const val EXPECTED_ALPHA = 255
        private const val VALUE_COUNT = 8
        private val nativeLoaded = runCatching { System.loadLibrary("wine_display_probe") }.isSuccess

        fun create(surface: Surface): WineAhbPresenter? {
            if (!nativeLoaded || !surface.isValid) return null
            val handle = runCatching { nativeCreate(surface) }.getOrDefault(0L)
            return if (handle != 0L) WineAhbPresenter(handle) else null
        }

        internal fun decode(values: IntArray, detail: String): WineAhbPresenterResult {
            if (values.size < VALUE_COUNT) {
                return unavailable(WineAhbPresenterStatus.INTERNAL_ERROR, "presenter-output-too-small")
            }
            val status = WineAhbPresenterStatus.entries.firstOrNull { it.code == values[1] }
                ?: WineAhbPresenterStatus.INTERNAL_ERROR
            val pixel = values[6]
            return WineAhbPresenterResult(
                protocolVersion = values[0],
                status = status,
                bufferWidth = values[2],
                bufferHeight = values[3],
                bufferFormat = values[4],
                frameCount = values[5],
                red = pixel and 0xff,
                green = pixel ushr 8 and 0xff,
                blue = pixel ushr 16 and 0xff,
                alpha = pixel ushr 24 and 0xff,
                elapsedMicros = values[7].coerceAtLeast(0),
                detail = detail.take(256),
            )
        }

        private fun unavailable(
            status: WineAhbPresenterStatus,
            detail: String,
        ) = WineAhbPresenterResult(
            protocolVersion = PROTOCOL_VERSION,
            status = status,
            bufferWidth = 0,
            bufferHeight = 0,
            bufferFormat = 0,
            frameCount = 0,
            red = 0,
            green = 0,
            blue = 0,
            alpha = 0,
            elapsedMicros = 0,
            detail = detail,
        )

        @JvmStatic
        private external fun nativeCreate(surface: Surface): Long

        @JvmStatic
        private external fun nativeGetHardwareBuffer(
            handle: Long,
            width: Int,
            height: Int,
            useBgra8888: Boolean,
        ): Long

        @JvmStatic
        private external fun nativePresent(
            handle: Long,
            expectedRed: Int,
            expectedGreen: Int,
            expectedBlue: Int,
            expectedAlpha: Int,
            values: IntArray,
        ): String

        @JvmStatic
        private external fun nativeClose(handle: Long)
    }
}
