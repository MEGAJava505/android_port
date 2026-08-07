package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.runtimeapi.MANIFEST_SIGNATURE_ALGORITHM
import io.github.megajava505.androidport.runtimeapi.ManifestSignature
import io.github.megajava505.androidport.runtimeapi.RUNTIME_CATALOG_SCHEMA_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalog
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalogEntry
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RuntimeCatalogTrustTest {
    private val keyPair: KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    @Test
    fun `accepts a signed current catalog and rejects changes or expiry`() {
        val unsigned = catalog()
        val signed = unsigned.copy(signature = sign(unsigned))
        val verifier = verifier()

        val trusted = verifier.verifyCatalog(signed, NOW + 1_000)
        val changed = verifier.verifyCatalog(
            signed.copy(entries = listOf(signed.entries.single().copy(packageBytes = 256))),
            NOW + 1_000,
        )
        val expired = verifier.verifyCatalog(signed, NOW + 61_000)

        assertEquals(TrustDecision.TRUSTED, trusted.decision)
        assertTrue(trusted.trusted)
        assertEquals(TrustDecision.INVALID_SIGNATURE, changed.decision)
        assertEquals(TrustDecision.INVALID_DOCUMENT, expired.decision)
        assertFalse(expired.trusted)
    }

    private fun verifier(): SignedManifestVerifier = SignedManifestVerifier(
        ManifestTrustStore(
            listOf(
                TrustedSigningKey(
                    keyId = KEY_ID,
                    algorithm = MANIFEST_SIGNATURE_ALGORITHM,
                    x509PublicKeyBase64 = Base64.getEncoder().encodeToString(keyPair.public.encoded),
                ),
            ),
        ),
    )

    private fun sign(catalog: RuntimeCatalog): ManifestSignature {
        val value = Signature.getInstance("SHA256withECDSA").run {
            initSign(keyPair.private)
            update(ManifestCanonicalizer.catalog(catalog))
            sign()
        }
        return ManifestSignature(
            keyId = KEY_ID,
            algorithm = MANIFEST_SIGNATURE_ALGORITHM,
            valueBase64 = Base64.getEncoder().encodeToString(value),
        )
    }

    private fun catalog() = RuntimeCatalog(
        schemaVersion = RUNTIME_CATALOG_SCHEMA_VERSION,
        catalogId = "stable",
        generatedAtEpochMillis = NOW,
        expiresAtEpochMillis = NOW + 60_000,
        entries = listOf(
            RuntimeCatalogEntry(
                runtimeId = "web-rpgm",
                runtimeVersion = "1.0.0",
                packageSha256 = "a".repeat(64),
                packageBytes = 128,
                packageUrl = "https://example.test/runtime.aprt",
            ),
        ),
    )

    private companion object {
        const val KEY_ID = "test-release"
        const val NOW = 1_700_000_000_000L
    }
}
