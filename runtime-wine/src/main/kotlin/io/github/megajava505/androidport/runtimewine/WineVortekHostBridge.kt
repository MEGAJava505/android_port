package io.github.megajava505.androidport.runtimewine

enum class WineVortekHostStatus {
    READY,
    NATIVE_LIBRARY_UNAVAILABLE,
    VULKAN_LOADER_MISSING,
    REQUIRED_SYMBOL_MISSING,
    VERSION_QUERY_FAILED,
    VULKAN_LOADER_TOO_OLD,
    INTERNAL_ERROR,
}

data class WineVortekHostResult(
    val status: WineVortekHostStatus,
    val loaderApiVersion: Int,
) {
    val ready: Boolean
        get() = status == WineVortekHostStatus.READY &&
            loaderApiVersion >= WineVortekHostBridge.VULKAN_1_3
}

/**
 * Diagnostic-only entry to the source-built ARM64 Vortek host.
 *
 * Context handling is available only through [WineVortekDiagnosticServer]. A
 * passing loader result alone cannot open normal Wine game routing.
 */
object WineVortekHostBridge {
    const val VULKAN_1_3 = 0x00403000
    private val nativeLoaded = runCatching { System.loadLibrary("wine_vortek_host") }.isSuccess

    fun initializeSystemVulkan(): WineVortekHostResult {
        if (!nativeLoaded) {
            return WineVortekHostResult(
                WineVortekHostStatus.NATIVE_LIBRARY_UNAVAILABLE,
                loaderApiVersion = 0,
            )
        }
        return runCatching { decode(nativeInitializeSystemVulkan()) }.getOrElse {
            WineVortekHostResult(WineVortekHostStatus.INTERNAL_ERROR, loaderApiVersion = 0)
        }
    }

    internal fun decode(nativeResult: Int): WineVortekHostResult = when {
        nativeResult >= VULKAN_1_3 -> WineVortekHostResult(
            WineVortekHostStatus.READY,
            nativeResult,
        )
        nativeResult >= 0 -> WineVortekHostResult(
            WineVortekHostStatus.VULKAN_LOADER_TOO_OLD,
            nativeResult,
        )
        nativeResult == -2 -> WineVortekHostResult(
            WineVortekHostStatus.VULKAN_LOADER_MISSING,
            loaderApiVersion = 0,
        )
        nativeResult == -3 -> WineVortekHostResult(
            WineVortekHostStatus.REQUIRED_SYMBOL_MISSING,
            loaderApiVersion = 0,
        )
        nativeResult == -4 -> WineVortekHostResult(
            WineVortekHostStatus.VERSION_QUERY_FAILED,
            loaderApiVersion = 0,
        )
        else -> WineVortekHostResult(
            WineVortekHostStatus.INTERNAL_ERROR,
            loaderApiVersion = 0,
        )
    }

    @JvmStatic
    private external fun nativeInitializeSystemVulkan(): Int
}
