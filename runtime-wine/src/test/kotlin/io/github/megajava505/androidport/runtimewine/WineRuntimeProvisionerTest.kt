package io.github.megajava505.androidport.runtimewine

import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.runtimeapi.RUNTIME_MANIFEST_SCHEMA_VERSION
import io.github.megajava505.androidport.runtimeapi.RUNTIME_PLUGIN_API_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeAbi
import io.github.megajava505.androidport.runtimeapi.RuntimeCapability
import io.github.megajava505.androidport.runtimeapi.RuntimeKind
import io.github.megajava505.androidport.runtimeapi.RuntimeManifest
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WineRuntimeProvisionerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun foreignRuntimeContractIsRejectedBeforeArtifactRead() {
        val provisioner = WineRuntimeProvisioner(temporary.newFolder().toPath())

        val result = provisioner.provision(
            manifest().copy(runtimeId = "foreign-runtime"),
            temporary.root.toPath().resolve("missing-artifact"),
        )

        assertFalse(result.installed)
        assertEquals("wine-artifact-contract-mismatch", result.code)
    }

    @Test
    fun builtInServiceVersionMustExactlyMatchDataArtifact() {
        val provisioner = WineRuntimeProvisioner(temporary.newFolder().toPath())

        val result = provisioner.provision(
            manifest().copy(runtimeVersion = "99.0.0"),
            temporary.root.toPath().resolve("missing-artifact"),
        )

        assertFalse(result.installed)
        assertEquals("wine-artifact-contract-mismatch", result.code)
    }

    @Test
    fun exactContractAdvancesToTrustedArtifactCheck() {
        val root = temporary.newFolder().toPath()
        val provisioner = WineRuntimeProvisioner(root)
        val missing = root.resolve("missing-artifact")
        Files.deleteIfExists(missing)

        val result = provisioner.provision(manifest(), missing)

        assertFalse(result.installed)
        assertEquals("wine-artifact-missing", result.code)
    }

    private fun manifest() = RuntimeManifest(
        schemaVersion = RUNTIME_MANIFEST_SCHEMA_VERSION,
        runtimeId = WineRuntimeArtifactContract.RUNTIME_ID,
        displayName = "Wine/Box64 headless gate",
        runtimeVersion = BuildConfig.RUNTIME_VERSION,
        pluginApiVersion = RUNTIME_PLUGIN_API_VERSION,
        kind = RuntimeKind.WINDOWS_COMPATIBILITY,
        minAndroidApi = 29,
        supportedAbis = setOf(RuntimeAbi.ARM64_V8A),
        supportedEngines = setOf(EngineKind.WINDOWS),
        entryPointService = WineRuntimeArtifactContract.ENTRY_POINT_SERVICE,
        capabilities = setOf(RuntimeCapability.LAUNCH, RuntimeCapability.DIAGNOSTICS),
        nativePageSizes = setOf(4_096, 16_384),
        artifactSha256 = "0".repeat(64),
    )
}
