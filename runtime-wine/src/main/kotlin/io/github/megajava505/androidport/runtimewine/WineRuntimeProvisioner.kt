package io.github.megajava505.androidport.runtimewine

import io.github.megajava505.androidport.runtimeapi.RuntimeAbi
import io.github.megajava505.androidport.runtimeapi.RuntimeCompatibilityOverlay
import io.github.megajava505.androidport.runtimeapi.RuntimeLaunchRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeNetworkPolicy
import io.github.megajava505.androidport.runtimeapi.RuntimeProbeRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeKind
import io.github.megajava505.androidport.runtimeapi.RuntimeManifest
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.GuestArchitecture
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

object WineRuntimeArtifactContract {
    const val RUNTIME_ID = "wine-box64"
    const val ENTRY_POINT_SERVICE =
        "io.github.megajava505.androidport.runtimewine.WineRuntimeService"
    val runtimeVersion: String get() = BuildConfig.RUNTIME_VERSION
}

/** Exact opt-in contract used only by the device acceptance test. */
object WineHeadlessDiagnosticContract {
    const val RECIPE_ID = "internal.wine-headless-smoke"
    const val OPTION_KEY = "androidPortInternalWineSmoke"
    const val OPTION_VALUE = "v1"
    const val ENTRY_POINT = "diagnostic.exe"
    val recipeDigest: String = "0".repeat(64)

    fun overlay() = RuntimeCompatibilityOverlay(
        adapterId = RECIPE_ID,
        recipeDigest = recipeDigest,
    )

    internal fun matches(probe: RuntimeProbeRequest): Boolean =
        probe.engine == EngineKind.WINDOWS &&
            probe.architecture == GuestArchitecture.X86_64 &&
            probe.compatibilityRecipeId == RECIPE_ID

    internal fun matches(request: RuntimeLaunchRequest): Boolean =
        request.entryPoint == ENTRY_POINT &&
            request.networkPolicy == RuntimeNetworkPolicy.OFFLINE &&
            request.runtimeOptions == mapOf(OPTION_KEY to OPTION_VALUE) &&
            request.launchArguments.isEmpty() &&
            request.compatibilityOverlay == overlay()
}

/** Activates a trusted Wine data artifact for the built-in, non-exported service. */
class WineRuntimeProvisioner private constructor(
    private val installer: WineBundleArchiveInstaller,
) {
    constructor(applicationFiles: Path) : this(
        WineBundleArchiveInstaller(applicationFiles.resolve(RUNTIME_DIRECTORY)),
    )

    internal constructor(
        installer: WineBundleArchiveInstaller,
        @Suppress("UNUSED_PARAMETER") testing: Unit = Unit,
    ) : this(installer)

    fun provision(manifest: RuntimeManifest, trustedArtifact: Path): WineBundleInstallResult {
        val contractError = validateContract(manifest)
        if (contractError != null) {
            return WineBundleInstallResult(false, "wine-artifact-contract-mismatch", contractError)
        }
        val artifact = trustedArtifact.toAbsolutePath().normalize()
        if (Files.isSymbolicLink(artifact) || !Files.isRegularFile(artifact, LinkOption.NOFOLLOW_LINKS)) {
            return WineBundleInstallResult(
                false,
                "wine-artifact-missing",
                "trusted Wine artifact is unavailable",
            )
        }
        return runCatching {
            Files.newInputStream(artifact).use(installer::install)
        }.getOrElse { error ->
            WineBundleInstallResult(
                false,
                "wine-artifact-read-failed",
                error.javaClass.simpleName.take(MAX_DETAIL_LENGTH),
            )
        }
    }

    private fun validateContract(manifest: RuntimeManifest): String? = when {
        manifest.runtimeId != WineRuntimeArtifactContract.RUNTIME_ID -> "runtime ID does not target built-in Wine"
        manifest.runtimeVersion != BuildConfig.RUNTIME_VERSION -> "runtime version does not match the built-in service"
        manifest.entryPointService != WineRuntimeArtifactContract.ENTRY_POINT_SERVICE ->
            "entry-point service does not match built-in Wine"
        manifest.kind != RuntimeKind.WINDOWS_COMPATIBILITY -> "runtime kind is not Windows compatibility"
        RuntimeAbi.ARM64_V8A !in manifest.supportedAbis -> "runtime manifest does not support arm64-v8a"
        else -> null
    }

    private companion object {
        const val RUNTIME_DIRECTORY = "wine-runtime"
        const val MAX_DETAIL_LENGTH = 512
    }
}
