package io.github.megajava505.androidport

import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.runtimeapi.InstalledRuntime
import io.github.megajava505.androidport.runtimeapi.RUNTIME_MANIFEST_SCHEMA_VERSION
import io.github.megajava505.androidport.runtimeapi.RUNTIME_PLUGIN_API_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeAbi
import io.github.megajava505.androidport.runtimeapi.RuntimeCapability
import io.github.megajava505.androidport.runtimeapi.RuntimeKind
import io.github.megajava505.androidport.runtimeapi.RuntimeManifest
import io.github.megajava505.androidport.runtimemkxp.MkxpRuntimeService

/** Built-in code is authenticated by the installed APK rather than an external runtime package. */
internal object BuiltinRuntimeRegistry {
    val runtimes: List<InstalledRuntime> = listOf(
        webRuntime(
            id = "web-rpgm",
            name = "Built-in RPG Maker Web runtime",
            engines = setOf(EngineKind.RPG_MAKER_MV, EngineKind.RPG_MAKER_MZ),
        ),
        webRuntime(
            id = "web-isolated",
            name = "Built-in isolated Web runtime",
            engines = setOf(EngineKind.HTML5),
        ),
        InstalledRuntime(
            manifest = RuntimeManifest(
                schemaVersion = RUNTIME_MANIFEST_SCHEMA_VERSION,
                runtimeId = "mkxp-rgss",
                displayName = "Android MKXP runtime boundary",
                runtimeVersion = BuildConfig.VERSION_NAME,
                pluginApiVersion = RUNTIME_PLUGIN_API_VERSION,
                kind = RuntimeKind.SPECIALIZED,
                minAndroidApi = 29,
                supportedAbis = setOf(RuntimeAbi.ARM64_V8A, RuntimeAbi.X86_64),
                supportedEngines = setOf(
                    EngineKind.RPG_MAKER_XP,
                    EngineKind.RPG_MAKER_VX,
                    EngineKind.RPG_MAKER_VX_ACE,
                ),
                entryPointService = MkxpRuntimeService::class.java.name,
                capabilities = setOf(
                    RuntimeCapability.LAUNCH,
                    RuntimeCapability.DIAGNOSTICS,
                    RuntimeCapability.MANAGED_STORAGE,
                ),
                artifactSha256 = "0".repeat(64),
            ),
            verified = true,
        ),
    )

    private fun webRuntime(id: String, name: String, engines: Set<EngineKind>) = InstalledRuntime(
        manifest = RuntimeManifest(
            schemaVersion = RUNTIME_MANIFEST_SCHEMA_VERSION,
            runtimeId = id,
            displayName = name,
            runtimeVersion = BuildConfig.VERSION_NAME,
            pluginApiVersion = RUNTIME_PLUGIN_API_VERSION,
            kind = RuntimeKind.SPECIALIZED,
            minAndroidApi = 29,
            supportedAbis = setOf(RuntimeAbi.ARM64_V8A, RuntimeAbi.X86_64),
            supportedEngines = engines,
            entryPointService = when (id) {
                "web-rpgm" -> RpgMakerWebRuntimeService::class.java.name
                else -> IsolatedWebRuntimeService::class.java.name
            },
            capabilities = setOf(
                RuntimeCapability.LAUNCH,
                RuntimeCapability.DIAGNOSTICS,
                RuntimeCapability.INPUT_OVERLAY,
                RuntimeCapability.MANAGED_STORAGE,
            ),
            artifactSha256 = "0".repeat(64),
        ),
        verified = true,
    )
}
