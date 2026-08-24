package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.detection.AdapterOperation
import io.github.megajava505.androidport.detection.CompatibilityRecipe
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.runtimeapi.RUNTIME_MANIFEST_SCHEMA_VERSION
import io.github.megajava505.androidport.runtimeapi.RUNTIME_PLUGIN_API_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeAbi
import io.github.megajava505.androidport.runtimeapi.RuntimeCapability
import io.github.megajava505.androidport.runtimeapi.RuntimeKind
import io.github.megajava505.androidport.runtimeapi.RuntimeManifest
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.spec.ECGenParameterSpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ReleaseTrustAndSigningTest {
    private val keyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    @Test
    fun `release roots contain independent primary and backup P256 keys`() {
        val keys = ReleaseTrustRoots.keys

        assertEquals(2, keys.size)
        assertEquals(setOf(ReleaseTrustRoots.PRIMARY_KEY_ID, ReleaseTrustRoots.BACKUP_KEY_ID), keys.map { it.keyId }.toSet())
        assertTrue(keys.all { it.status == SigningKeyStatus.ACTIVE })
        ManifestTrustStore(keys)
    }

    @Test
    fun `static revocation disables a pinned key and rejects unknown IDs`() {
        val revoked = ReleaseTrustRoots.keys(setOf(ReleaseTrustRoots.PRIMARY_KEY_ID))
        assertEquals(SigningKeyStatus.REVOKED, revoked.first { it.keyId == ReleaseTrustRoots.PRIMARY_KEY_ID }.status)
        assertEquals(SigningKeyStatus.ACTIVE, revoked.first { it.keyId == ReleaseTrustRoots.BACKUP_KEY_ID }.status)
        assertFailsWith<IllegalArgumentException> { ReleaseTrustRoots.keys(setOf("not-a-release-key")) }
    }

    @Test
    fun `runtime signing utility produces an installable current format package`() {
        val root = Files.createTempDirectory("release-signing-")
        val artifact = root.resolve("runtime.apk")
        Files.write(artifact, "runtime-artifact".toByteArray())
        val signed = ReleasePackageSigner.signRuntime(unsignedManifest(), artifact, KEY_ID, keyPair.private)
        val packagePath = root.resolve("runtime.aprt")
        ReleasePackageSigner.writeRuntimePackage(packagePath, signed, artifact)
        val installer = RuntimeArtifactPackageInstaller(
            RuntimeArtifactInstaller(root.resolve("installed"), verifier()),
        )

        val result = installer.install(packagePath)

        assertEquals(TrustDecision.TRUSTED, result.verification.decision)
        assertTrue(Files.isRegularFile(result.artifactPath))
    }

    @Test
    fun `recipe signing utility produces a verifiable current format package`() {
        val recipe = CompatibilityRecipe(
            adapterId = "release.recipe",
            schemaVersion = 1,
            fingerprints = listOf(
                GameFingerprint("android-port-sha256-v1", mapOf("structure.v1" to "a".repeat(64))),
            ),
            runtimeId = "mkxp-rgss",
            operations = listOf(AdapterOperation.AddLaunchArgument("--safe")),
        )
        val packageValue = ReleasePackageSigner.signRecipe(recipe, KEY_ID, keyPair.private)

        assertEquals(TrustDecision.TRUSTED, verifier().verifyRecipe(recipe, packageValue.signature).decision)
    }

    @Test
    fun `signer rejects encrypted private key with actionable error`() {
        val key = Files.createTempFile("encrypted-key-", ".pem")
        Files.writeString(key, "-----BEGIN ENCRYPTED PRIVATE KEY-----\nAA==\n-----END ENCRYPTED PRIVATE KEY-----")

        val error = assertFailsWith<java.io.IOException> { ReleasePackageSigner.loadPkcs8PrivateKey(key) }

        assertTrue(error.message.orEmpty().contains("encrypted PKCS#8"))
    }

    private fun verifier() = SignedManifestVerifier(
        ManifestTrustStore(
            listOf(
                TrustedSigningKey(
                    keyId = KEY_ID,
                    algorithm = io.github.megajava505.androidport.runtimeapi.MANIFEST_SIGNATURE_ALGORITHM,
                    x509PublicKeyBase64 = java.util.Base64.getEncoder().encodeToString(keyPair.public.encoded),
                ),
            ),
        ),
    )

    private fun unsignedManifest() = RuntimeManifest(
        schemaVersion = RUNTIME_MANIFEST_SCHEMA_VERSION,
        runtimeId = "mkxp-rgss",
        displayName = "MKXP runtime",
        runtimeVersion = "1.0.0",
        pluginApiVersion = RUNTIME_PLUGIN_API_VERSION,
        kind = RuntimeKind.SPECIALIZED,
        minAndroidApi = 29,
        supportedAbis = setOf(RuntimeAbi.ARM64_V8A),
        supportedEngines = setOf(EngineKind.RPG_MAKER_VX_ACE),
        entryPointService = "io.github.megajava505.androidport.mkxp.MkxpRuntimeService",
        capabilities = setOf(RuntimeCapability.LAUNCH),
        artifactSha256 = "0".repeat(64),
    )

    private companion object {
        const val KEY_ID = "test-release-signing"
    }
}
