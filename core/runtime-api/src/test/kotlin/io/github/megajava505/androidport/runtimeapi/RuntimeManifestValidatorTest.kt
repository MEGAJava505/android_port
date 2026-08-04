package io.github.megajava505.androidport.runtimeapi

import io.github.megajava505.androidport.detection.EngineKind
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RuntimeManifestValidatorTest {
    @Test
    fun `accepts a complete schema v1 manifest`() {
        val manifest = validManifest().copy(
            signature = ManifestSignature(
                keyId = "release-2026",
                algorithm = MANIFEST_SIGNATURE_ALGORITHM,
                valueBase64 = Base64.getEncoder().encodeToString(ByteArray(72)),
            ),
        )

        assertEquals(emptyList(), RuntimeManifestValidator.validate(manifest))
    }

    @Test
    fun `rejects incompatible and ambiguous runtime metadata`() {
        val manifest = validManifest().copy(
            schemaVersion = 2,
            runtimeId = "Runtime With Spaces",
            runtimeVersion = "latest",
            pluginApiVersion = 3,
            minAndroidApi = 21,
            supportedAbis = emptySet(),
            supportedEngines = emptySet(),
            entryPointService = "RuntimeService",
            capabilities = emptySet(),
            nativePageSizes = setOf(8_192),
            artifactSha256 = "not-a-hash",
        )

        val codes = RuntimeManifestValidator.validate(manifest).map { it.code }.toSet()

        assertTrue("unsupported-version" in codes)
        assertTrue("invalid-id" in codes)
        assertTrue("invalid-version" in codes)
        assertTrue("unsupported-api" in codes)
        assertTrue("empty" in codes)
        assertTrue("invalid-component" in codes)
        assertTrue("launch-required" in codes)
        assertTrue("unsupported-page-size" in codes)
        assertTrue("invalid-sha256" in codes)
    }

    private fun validManifest() = RuntimeManifest(
        schemaVersion = RUNTIME_MANIFEST_SCHEMA_VERSION,
        runtimeId = "builtin.web",
        displayName = "Web runtime",
        runtimeVersion = "1.0.0",
        pluginApiVersion = RUNTIME_PLUGIN_API_VERSION,
        kind = RuntimeKind.SPECIALIZED,
        minAndroidApi = 29,
        supportedAbis = setOf(RuntimeAbi.ARM64_V8A),
        supportedEngines = setOf(EngineKind.HTML5, EngineKind.RPG_MAKER_MV, EngineKind.RPG_MAKER_MZ),
        entryPointService = "io.github.megajava505.androidport.web.WebRuntimeService",
        capabilities = setOf(RuntimeCapability.LAUNCH, RuntimeCapability.SAVE_DISCOVERY),
        nativePageSizes = emptySet(),
        artifactSha256 = "0".repeat(64),
    )
}
