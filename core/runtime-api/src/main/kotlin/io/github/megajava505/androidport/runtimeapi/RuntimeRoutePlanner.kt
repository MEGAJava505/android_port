package io.github.megajava505.androidport.runtimeapi

import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.RuntimeCandidate

data class RuntimeDeviceProfile(
    val androidApi: Int,
    val abi: RuntimeAbi?,
    val nativePageSize: Int,
)

data class InstalledRuntime(
    val manifest: RuntimeManifest,
    val verified: Boolean,
    val runnable: Boolean = true,
    val unavailableDetail: String? = null,
)

enum class RuntimeRouteRejectionCode {
    NO_CANDIDATES,
    MISSING_RUNTIME,
    UNVERIFIED_RUNTIME,
    RUNTIME_NOT_RUNNABLE,
    INVALID_MANIFEST,
    ENGINE_UNSUPPORTED,
    ANDROID_API_UNSUPPORTED,
    ABI_UNSUPPORTED,
    PAGE_SIZE_UNSUPPORTED,
    RUNTIME_VERSION_UNSUPPORTED,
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
        preferredRuntimeId: String? = null,
        preferredRuntimeVersions: Map<String, String> = emptyMap(),
        runtimeVersionConstraints: Map<String, String> = emptyMap(),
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
            .sortedWith(
                compareByDescending<IndexedValue<RuntimeCandidate>> {
                    it.value.runtimeId == preferredRuntimeId
                }
                    .thenByDescending { it.value.score }
                    .thenBy { it.index },
            )

        ordered.forEach { indexed ->
            val candidate = indexed.value
            val preferredVersion = preferredRuntimeVersions[candidate.runtimeId]
            val runtimes = manifests[candidate.runtimeId]
                ?.sortedWith { left, right ->
                    val leftPreferred = left.manifest.runtimeVersion == preferredVersion
                    val rightPreferred = right.manifest.runtimeVersion == preferredVersion
                    when {
                        leftPreferred != rightPreferred -> if (leftPreferred) -1 else 1
                        else -> compareVersions(right.manifest.runtimeVersion, left.manifest.runtimeVersion)
                    }
                }
                .orEmpty()
            if (runtimes.isEmpty()) {
                rejections += rejection(candidate, RuntimeRouteRejectionCode.MISSING_RUNTIME, "runtime is not installed")
                return@forEach
            }
            val compatible = runtimes.firstOrNull { runtime ->
                checkCompatibility(candidate, runtime, engine, device, runtimeVersionConstraints, rejections)
            }
            if (compatible != null) return RuntimeRoutePlan(RuntimeRoute(candidate, compatible), rejections)
        }

        return RuntimeRoutePlan(selected = null, rejections = rejections)
    }

    private fun rejection(
        candidate: RuntimeCandidate,
        code: RuntimeRouteRejectionCode,
        detail: String,
    ) = RuntimeRouteRejection(candidate.runtimeId, code, detail)

    private fun checkCompatibility(
        candidate: RuntimeCandidate,
        runtime: InstalledRuntime,
        engine: EngineKind,
        device: RuntimeDeviceProfile,
        runtimeVersionConstraints: Map<String, String>,
        rejections: MutableList<RuntimeRouteRejection>,
    ): Boolean {
        val version = runtime.manifest.runtimeVersion
        fun reject(code: RuntimeRouteRejectionCode, detail: String): Boolean {
            rejections += rejection(candidate, code, "$detail (version $version)")
            return false
        }
        if (!runtime.verified) return reject(
            RuntimeRouteRejectionCode.UNVERIFIED_RUNTIME,
            "runtime manifest or artifact is not verified",
        )
        if (!runtime.runnable) return reject(
            RuntimeRouteRejectionCode.RUNTIME_NOT_RUNNABLE,
            runtime.unavailableDetail ?: "runtime has no available executable entry point",
        )
        val constraint = runtimeVersionConstraints[candidate.runtimeId]
        if (constraint != null && !versionSatisfies(version, constraint)) return reject(
            RuntimeRouteRejectionCode.RUNTIME_VERSION_UNSUPPORTED,
            "version does not satisfy compatibility constraint $constraint",
        )
        val violations = RuntimeManifestValidator.validate(runtime.manifest)
        if (violations.isNotEmpty()) return reject(
            RuntimeRouteRejectionCode.INVALID_MANIFEST,
            "manifest ${violations.first().path} is ${violations.first().code}",
        )
        if (engine !in runtime.manifest.supportedEngines) return reject(
            RuntimeRouteRejectionCode.ENGINE_UNSUPPORTED,
            "manifest does not support $engine",
        )
        if (device.androidApi < runtime.manifest.minAndroidApi) return reject(
            RuntimeRouteRejectionCode.ANDROID_API_UNSUPPORTED,
            "requires Android API ${runtime.manifest.minAndroidApi}",
        )
        if (device.abi == null || device.abi !in runtime.manifest.supportedAbis) return reject(
            RuntimeRouteRejectionCode.ABI_UNSUPPORTED,
            "ABI " + (device.abi?.wireValue ?: "unknown") + " is unavailable",
        )
        if (runtime.manifest.nativePageSizes.isNotEmpty() && device.nativePageSize !in runtime.manifest.nativePageSizes) {
            return reject(
                RuntimeRouteRejectionCode.PAGE_SIZE_UNSUPPORTED,
                "native page size ${device.nativePageSize} is unavailable",
            )
        }
        return true
    }

    private fun versionSatisfies(version: String, constraint: String): Boolean {
        if (constraint == "*") return true
        val tokenPattern = Regex("^(>=|<=|>|<|=)?([0-9]+\\.[0-9]+\\.[0-9]+(?:-[0-9A-Za-z.-]+)?)$")
        val tokens = constraint.trim().split(Regex("\\s+"))
        if (tokens.isEmpty() || tokens.any { it.isBlank() }) return false
        return tokens.all { token ->
            val match = tokenPattern.matchEntire(token) ?: return@all false
            val operator = match.groupValues[1].ifBlank { "=" }
            val target = match.groupValues[2]
            val comparison = compareVersions(version, target)
            when (operator) {
                ">=" -> comparison >= 0
                "<=" -> comparison <= 0
                ">" -> comparison > 0
                "<" -> comparison < 0
                "=" -> comparison == 0
                else -> false
            }
        }
    }

    private fun compareVersions(first: String, second: String): Int {
        val firstCore = first.substringBefore('-').substringBefore('+').split('.')
        val secondCore = second.substringBefore('-').substringBefore('+').split('.')
        repeat(3) { index ->
            val difference = (firstCore.getOrNull(index)?.toIntOrNull() ?: 0)
                .compareTo(secondCore.getOrNull(index)?.toIntOrNull() ?: 0)
            if (difference != 0) return difference
        }
        val firstPreRelease = first.contains('-')
        val secondPreRelease = second.contains('-')
        return when {
            firstPreRelease == secondPreRelease -> 0
            firstPreRelease -> -1
            else -> 1
        }
    }
}
