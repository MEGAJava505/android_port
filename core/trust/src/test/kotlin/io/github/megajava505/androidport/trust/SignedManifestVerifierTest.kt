package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.detection.AdapterOperation
import io.github.megajava505.androidport.detection.CompatibilityRecipe
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.runtimeapi.MANIFEST_SIGNATURE_ALGORITHM
import io.github.megajava505.androidport.runtimeapi.ManifestSignature
import io.github.megajava505.androidport.runtimeapi.RUNTIME_MANIFEST_SCHEMA_VERSION
import io.github.megajava505.androidport.runtimeapi.RUNTIME_PLUGIN_API_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeAbi
import io.github.megajava505.androidport.runtimeapi.RuntimeCapability
import io.github.megajava505.androidport.runtimeapi.RuntimeKind
import io.github.megajava505.androidport.runtimeapi.RuntimeManifest
import java.io.ByteArrayInputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SignedManifestVerifierTest {
    private val keyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    @Test
    fun `accepts signed runtime only when artifact and manifest both match`() {
        val artifact = "runtime-apk".toByteArray()
        val unsigned = runtimeManifest(artifact)
        val signed = unsigned.copy(signature = sign(ManifestCanonicalizer.runtime(unsigned)))
        val verifier = verifier(SigningKeyStatus.ACTIVE)

        val trusted = verifier.verifyRuntime(signed, ByteArrayInputStream(artifact))
        val wrongArtifact = verifier.verifyRuntime(signed, ByteArrayInputStream("changed".toByteArray()))
        val changedManifest = verifier.verifyRuntime(
            signed.copy(displayName = "Substituted runtime"),
            ByteArrayInputStream(artifact),
        )

        assertEquals(TrustDecision.TRUSTED, trusted.decision)
        assertTrue(trusted.trusted)
        assertEquals(TrustDecision.ARTIFACT_HASH_MISMATCH, wrongArtifact.decision)
        assertEquals(TrustDecision.INVALID_SIGNATURE, changedManifest.decision)
        assertFalse(changedManifest.trusted)
    }

    @Test
    fun `accepts a signed recipe and rejects semantic changes`() {
        val recipe = compatibilityRecipe()
        val signature = sign(ManifestCanonicalizer.recipe(recipe))
        val verifier = verifier(SigningKeyStatus.ACTIVE)

        val trusted = verifier.verifyRecipe(recipe, signature)
        val changed = verifier.verifyRecipe(
            recipe.copy(operations = listOf(AdapterOperation.AddLaunchArgument("--unsafe-change"))),
            signature,
        )

        assertEquals(TrustDecision.TRUSTED, trusted.decision)
        assertEquals(TrustDecision.INVALID_SIGNATURE, changed.decision)
    }

    @Test
    fun `revoked and unknown keys never become trusted`() {
        val recipe = compatibilityRecipe()
        val signature = sign(ManifestCanonicalizer.recipe(recipe))

        assertEquals(
            TrustDecision.REVOKED_KEY,
            verifier(SigningKeyStatus.REVOKED).verifyRecipe(recipe, signature).decision,
        )
        assertEquals(
            TrustDecision.UNKNOWN_KEY,
            SignedManifestVerifier(ManifestTrustStore(emptyList())).verifyRecipe(recipe, signature).decision,
        )
        assertEquals(
            TrustDecision.UNSIGNED,
            verifier(SigningKeyStatus.ACTIVE).verifyRecipe(recipe, null).decision,
        )
    }

    @Test
    fun `runtime set order does not change canonical bytes`() {
        val artifact = "runtime-apk".toByteArray()
        val first = runtimeManifest(artifact)
        val reordered = first.copy(
            supportedEngines = linkedSetOf(EngineKind.RPG_MAKER_MZ, EngineKind.HTML5),
            capabilities = linkedSetOf(RuntimeCapability.SAVE_DISCOVERY, RuntimeCapability.LAUNCH),
        )

        assertContentEquals(ManifestCanonicalizer.runtime(first), ManifestCanonicalizer.runtime(reordered))
    }

    private fun verifier(status: SigningKeyStatus): SignedManifestVerifier {
        val key = TrustedSigningKey(
            keyId = KEY_ID,
            algorithm = MANIFEST_SIGNATURE_ALGORITHM,
            x509PublicKeyBase64 = Base64.getEncoder().encodeToString(keyPair.public.encoded),
            status = status,
        )
        return SignedManifestVerifier(ManifestTrustStore(listOf(key)))
    }

    private fun sign(payload: ByteArray): ManifestSignature {
        val value = Signature.getInstance("SHA256withECDSA").run {
            initSign(keyPair.private)
            update(payload)
            sign()
        }
        return ManifestSignature(
            keyId = KEY_ID,
            algorithm = MANIFEST_SIGNATURE_ALGORITHM,
            valueBase64 = Base64.getEncoder().encodeToString(value),
        )
    }

    private fun runtimeManifest(artifact: ByteArray) = RuntimeManifest(
        schemaVersion = RUNTIME_MANIFEST_SCHEMA_VERSION,
        runtimeId = "builtin.web",
        displayName = "Web runtime",
        runtimeVersion = "1.0.0",
        pluginApiVersion = RUNTIME_PLUGIN_API_VERSION,
        kind = RuntimeKind.SPECIALIZED,
        minAndroidApi = 29,
        supportedAbis = setOf(RuntimeAbi.ARM64_V8A),
        supportedEngines = linkedSetOf(EngineKind.HTML5, EngineKind.RPG_MAKER_MZ),
        entryPointService = "io.github.megajava505.androidport.web.WebRuntimeService",
        capabilities = linkedSetOf(RuntimeCapability.LAUNCH, RuntimeCapability.SAVE_DISCOVERY),
        artifactSha256 = sha256(artifact),
    )

    private fun compatibilityRecipe() = CompatibilityRecipe(
        adapterId = "rpg-maker.safe-web",
        schemaVersion = 1,
        fingerprints = listOf(
            GameFingerprint(
                algorithm = "android-port-sha256-v1",
                values = mapOf("structure.v1" to "a".repeat(64)),
            ),
        ),
        runtimeId = "builtin.web",
        operations = listOf(AdapterOperation.SetRuntimeOption("renderer", "webgl")),
        inputProfileId = "rpg-maker.default",
    )

    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value)
        .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }

    private companion object {
        const val KEY_ID = "release-2026"
    }
}
