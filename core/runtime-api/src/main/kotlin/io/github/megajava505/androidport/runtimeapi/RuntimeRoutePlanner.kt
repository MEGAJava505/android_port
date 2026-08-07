package io.github.megajava505.androidport.runtimeapi

import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.RuntimeCandidate

data class RuntimeDeviceProfile(
    val androidApi: Int,
    val abi: RuntimeAbi,
    val nativePageSize: Int,
)

data class InstalledRuntime(
    val manifest: RuntimeManifest,
    val verified: Boolean,
)

enum class RuntimeRouteRejectionCode {
    NO_CANDIDATES,
    MISSING_RUNTIME,
    UNVERIFIED_RUNTIME,
    INVALID_MANIFEST,
    ENGINE_UNSUPPORTED,
    ANDROID_API_UNSUPPORTED,
    ABI_UNSUPPORTED,
    PAGE_SIZE_UNSUPPORTED,
}

data class RuntimeRouteRejection(
    val runtimeId: String?,
    val code: RuntimeRouteRejectionCode,
    val detail: String,
)

data class RuntimeRoute(
    val candidate: RuntimeCandidate,
    val runtime: InstalledRuntime,
)

data class RuntimeRoutePlan(
    val selected: RuntimeRoute?,
    val rejections: List<RuntimeRouteRejection>,
)

/**
 * Converts passive detector candidates into an executable route only after
 * manifest, trust and device constraints have all been checked.
 */
object RuntimeRoutePlanner {
    fun plan(
        engine: EngineKind,
        candidates: List<RuntimeCandidate>,
        installedRuntimes: List<InstalledRuntime>,
        device: RuntimeDeviceProfile,
    ): RuntimeRoutePlan {
        if (candidates.isEmpty()) {
            return RuntimeRoutePlan(
                selected = null,
                rejections = listOf(
                    RuntimeRouteRejection(null, RuntimeRouteRejectionCode.NO_CANDIDATES, "the detector supplied no runtime candidates"),
                ),
            )
        }

        val manifests = installedRuntimes.groupBy { it.manifest.runtimeId }
        val rejections = mutableListOf<RuntimeRouteRejection>()
        val ordered = candidates.withIndex()
            .sortedWith(compareByDescending<IndexedValue<RuntimeCandidate>> { it.value.score }.thenBy { it.index })

        ordered.forEach { indexed ->
            val candidate = indexed.value
            val runtime = manifests[candidate.runtimeId]?.firstOrNull()
            if (runtime == null) {
                rejections += rejection(candidate, RuntimeRouteRejectionCode.MISSING_RUNTIME, "runtime is not installed")
                return@forEach
            }
            if (!runtime.verified) {
                rejections += rejection(candidate, RuntimeRouteRejectionCode.UNVERIFIED_RUNTIME, "runtime manifest or artifact is not verified")
                return@forEach
            }
            val violations = RuntimeManifestValidator.validate(runtime.manifest)
            if (violations.isNotEmpty()) {
                rejections += rejection(
                    candidate,
                    RuntimeRouteRejectionCode.INVALID_MANIFEST,
                    "manifest ${violations.first().path} is ${violations.first().code}",
                )
                return@forEach
            }
            if (engine !in runtime.manifest.supportedEngines) {
                rejections += rejection(candidate, RuntimeRouteRejectionCode.ENGINE_UNSUPPORTED, "manifest does not support $engine")
                return@forEach
            }
            if (device.androidApi < runtime.manifest.minAndroidApi) {
                rejections += rejection(
                    candidate,
                    RuntimeRouteRejectionCode.ANDROID_API_UNSUPPORTED,
                    "requires Android API ${runtime.manifest.minAndroidApi}",
                )
                return@forEach
            }
            if (device.abi !in runtime.manifest.supportedAbis) {
                rejections += rejection(candidate, RuntimeRouteRejectionCode.ABI_UNSUPPORTED, "ABI ${device.abi.wireValue} is unavailable")
                return@forEach
            }
            if (runtime.manifest.nativePageSizes.isNotEmpty() && device.nativePageSize !in runtime.manifest.nativePageSizes) {
                rejections += rejection(
                    candidate,
                    RuntimeRouteRejectionCode.PAGE_SIZE_UNSUPPORTED,
                    "native page size ${device.nativePageSize} is unavailable",
                )
                return@forEach
            }
            return RuntimeRoutePlan(RuntimeRoute(candidate, runtime), rejections)
        }

        return RuntimeRoutePlan(selected = null, rejections = rejections)
    }

    private fun rejection(
        candidate: RuntimeCandidate,
        code: RuntimeRouteRejectionCode,
        detail: String,
    ) = RuntimeRouteRejection(candidate.runtimeId, code, detail)
}
