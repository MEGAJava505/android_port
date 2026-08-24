package io.github.megajava505.androidport.runtimewine

import android.view.Surface

enum class WineDisplayProbeStatus(val code: Int) {
    SURFACE_VULKAN_READY(0),
    INVALID_SURFACE(-1),
    VULKAN_LOADER_MISSING(-2),
    VULKAN_LOADER_API_TOO_OLD(-3),
    REQUIRED_INSTANCE_EXTENSION_MISSING(-4),
    INSTANCE_CREATE_FAILED(-5),
    ANDROID_SURFACE_CREATE_FAILED(-6),
    NO_PHYSICAL_DEVICE(-7),
    NO_VULKAN_1_3_DEVICE(-8),
    NO_SWAPCHAIN_EXTENSION(-9),
    NO_PRESENT_QUEUE(-10),
    SURFACE_QUERY_FAILED(-11),
    NO_SURFACE_FORMATS(-12),
    NO_PRESENT_MODES(-13),
    INTERNAL_ERROR(-14),
    NATIVE_LIBRARY_UNAVAILABLE(-100),
}

data class WineDisplayProbeResult(
    val protocolVersion: Int,
    val status: WineDisplayProbeStatus,
    val surfaceWidth: Int,
    val surfaceHeight: Int,
    val surfaceFormat: Int,
    val loaderApiVersion: Int,
    val deviceApiVersion: Int,
    val physicalDeviceCount: Int,
    val queueFamilyIndex: Int,
    val surfaceFormatCount: Int,
    val presentModeCount: Int,
    val physicalDeviceType: Int,
    val detail: String,
) {
    val surfaceVulkanReady: Boolean
        get() = protocolVersion == WineDisplayProbeBridge.PROTOCOL_VERSION &&
            status == WineDisplayProbeStatus.SURFACE_VULKAN_READY &&
            surfaceWidth > 0 &&
            surfaceHeight > 0 &&
            deviceApiVersion >= WineDisplayProbeBridge.VULKAN_1_3 &&
            queueFamilyIndex >= 0 &&
            surfaceFormatCount > 0 &&
            presentModeCount > 0
}

/** Diagnostic-only native boundary. A passing result does not enable Wine game execution. */
object WineDisplayProbeBridge {
    const val PROTOCOL_VERSION = 1
    const val VULKAN_1_3 = 0x00403000
    private const val VALUE_COUNT = 12
    private val nativeLoaded = runCatching { System.loadLibrary("wine_display_probe") }.isSuccess

    fun probe(surface: Surface): WineDisplayProbeResult {
        if (!nativeLoaded) return unavailable("native-library-unavailable")
        if (!surface.isValid) return unavailable("surface-invalid", WineDisplayProbeStatus.INVALID_SURFACE)
        val values = IntArray(VALUE_COUNT)
        return runCatching {
            val detail = nativeProbe(surface, values)
            decode(values, detail)
        }.getOrElse { error ->
            unavailable("native-probe-failed:${error.javaClass.simpleName}")
        }
    }

    internal fun decode(values: IntArray, detail: String): WineDisplayProbeResult {
        if (values.size < VALUE_COUNT) return unavailable("probe-output-too-small")
        val status = WineDisplayProbeStatus.entries.firstOrNull { it.code == values[1] }
            ?: WineDisplayProbeStatus.INTERNAL_ERROR
        return WineDisplayProbeResult(
            protocolVersion = values[0],
            status = status,
            surfaceWidth = values[2],
            surfaceHeight = values[3],
            surfaceFormat = values[4],
            loaderApiVersion = values[5],
            deviceApiVersion = values[6],
            physicalDeviceCount = values[7],
            queueFamilyIndex = values[8],
            surfaceFormatCount = values[9],
            presentModeCount = values[10],
            physicalDeviceType = values[11],
            detail = detail.take(256),
        )
    }

    private fun unavailable(
        detail: String,
        status: WineDisplayProbeStatus = WineDisplayProbeStatus.NATIVE_LIBRARY_UNAVAILABLE,
    ) = WineDisplayProbeResult(
        protocolVersion = PROTOCOL_VERSION,
        status = status,
        surfaceWidth = 0,
        surfaceHeight = 0,
        surfaceFormat = 0,
        loaderApiVersion = 0,
        deviceApiVersion = 0,
        physicalDeviceCount = 0,
        queueFamilyIndex = -1,
        surfaceFormatCount = 0,
        presentModeCount = 0,
        physicalDeviceType = 0,
        detail = detail,
    )

    @JvmStatic
    private external fun nativeProbe(surface: Surface, values: IntArray): String
}
