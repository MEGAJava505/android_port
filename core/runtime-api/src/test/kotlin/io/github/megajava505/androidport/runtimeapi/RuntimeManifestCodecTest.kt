package io.github.megajava505.androidport.runtimeapi

import io.github.megajava505.androidport.detection.EngineKind
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RuntimeManifestCodecTest {
    @Test
    fun `round trips complete runtime manifest metadata`() {
        val directory = Files.createTempDirectory("runtime-manifest-codec-")
        val path = directory.resolve("manifest-v1.bin")
        val manifest = manifest()

        RuntimeManifestCodec.write(path, manifest)

        assertEquals(manifest, RuntimeManifestCodec.read(path))
    }

    @Test
    fun `rejects corrupt or extended metadata`() {
        val directory = Files.createTempDirectory("runtime-manifest-codec-")
        val path = directory.resolve("manifest-v1.bin")
        RuntimeManifestCodec.write(path, manifest())
        Files.write(path, byteArrayOf(1), StandardOpenOption.APPEND)

        assertFailsWith<IOException> { RuntimeManifestCodec.read(path) }

        val corrupt = directory.resolve("corrupt.bin")
        Files.write(corrupt, ByteArray(12))
        assertFailsWith<IOException> { RuntimeManifestCodec.read(corrupt) }
    }

    private fun manifest() = RuntimeManifest(
        schemaVersion = RUNTIME_MANIFEST_SCHEMA_VERSION,
        runtimeId = "love.android",
        displayName = "LOVE Android runtime",
        runtimeVersion = "11.5.0",
        pluginApiVersion = RUNTIME_PLUGIN_API_VERSION,
        kind = RuntimeKind.SPECIALIZED,
        minAndroidApi = 29,
        supportedAbis = linkedSetOf(RuntimeAbi.ARM64_V8A, RuntimeAbi.X86_64),
        supportedEngines = setOf(EngineKind.LOVE),
        entryPointService = "io.github.megajava505.runtime.love.Service",
        capabilities = linkedSetOf(RuntimeCapability.LAUNCH, RuntimeCapability.INPUT_OVERLAY),
        nativePageSizes = linkedSetOf(4_096, 16_384),
        artifactSha256 = "a".repeat(64),
        signature = ManifestSignature(
            keyId = "release-2026",
            algorithm = MANIFEST_SIGNATURE_ALGORITHM,
            valueBase64 = Base64.getEncoder().encodeToString(ByteArray(72)),
        ),
    )
}
