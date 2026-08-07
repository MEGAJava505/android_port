package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.runtimeapi.MANIFEST_SIGNATURE_ALGORITHM
import io.github.megajava505.androidport.runtimeapi.ManifestSignature
import io.github.megajava505.androidport.runtimeapi.RUNTIME_CATALOG_SCHEMA_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalog
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalogCodec
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalogEntry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrustedRuntimeCatalogStoreTest {
    private val keyPair: KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    @Test
    fun `untrusted replacement cannot overwrite the installed catalog`() {
        val store = TrustedRuntimeCatalogStore(createTempDirectory("catalog-store-"), verifier())
        val signed = signedCatalog()

        val installed = store.install(encoded(signed), NOW + 1_000)
        val changedWithOldSignature = signed.copy(
            entries = listOf(signed.entries.single().copy(packageBytes = 512)),
        )
        val rejected = store.install(encoded(changedWithOldSignature), NOW + 1_000)

        assertTrue(installed.verification.trusted)
        assertEquals(TrustDecision.INVALID_SIGNATURE, rejected.verification.decision)
        assertEquals(signed, store.readVerified(NOW + 1_000))
        assertNull(store.readVerified(NOW + 61_000))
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

    private fun signedCatalog(): RuntimeCatalog {
        val catalog = RuntimeCatalog(
            schemaVersion = RUNTIME_CATALOG_SCHEMA_VERSION,
            catalogId = "stable",
            generatedAtEpochMillis = NOW,
            expiresAtEpochMillis = NOW + 60_000,
            entries = listOf(
                RuntimeCatalogEntry(
                    runtimeId = "renpy-8",
                    runtimeVersion = "1.0.0",
                    packageSha256 = "b".repeat(64),
                    packageBytes = 256,
                    packageUrl = "https://example.test/renpy-8.aprt",
                ),
            ),
        )
        return catalog.copy(signature = sign(catalog))
    }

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

    private fun encoded(catalog: RuntimeCatalog): ByteArrayInputStream {
        val output = ByteArrayOutputStream()
        RuntimeCatalogCodec.write(output, catalog)
        return ByteArrayInputStream(output.toByteArray())
    }

    private companion object {
        const val KEY_ID = "test-release"
        const val NOW = 1_700_000_000_000L
    }
}
