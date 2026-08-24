package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.detection.AdapterOperation
import io.github.megajava505.androidport.detection.CompatibilityRecipe
import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.runtimeapi.MANIFEST_SIGNATURE_ALGORITHM
import io.github.megajava505.androidport.runtimeapi.ManifestSignature
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompatibilityRecipePackageTest {
    private val keyPair: KeyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    @Test
    fun `recipe package round trips through the bounded container`() {
        val recipe = recipe("adapter.roundtrip", AdapterOperation.AddLaunchArgument("--safe"))
        val packageValue = CompatibilityRecipePackage(recipe, sign(recipe))
        val root = createTempDirectory("recipe-package-")
        try {
            val path = root.resolve("recipe.aprecipe")
            CompatibilityRecipePackageCodec.write(path, packageValue)
            assertEquals(packageValue, CompatibilityRecipePackageCodec.read(path))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `trusted store retains versions and rolls back the active recipe`() {
        val store = TrustedCompatibilityRecipeStore(
            createTempDirectory("recipe-store-"),
            verifier(),
        )
        val firstRecipe = recipe("adapter.rollback", AdapterOperation.AddLaunchArgument("--one"))
        val firstPackage = CompatibilityRecipePackage(firstRecipe, sign(firstRecipe))
        val secondRecipe = firstRecipe.copy(operations = listOf(AdapterOperation.AddLaunchArgument("--two")))
        val secondPackage = CompatibilityRecipePackage(secondRecipe, sign(secondRecipe))

        val firstResult = store.install(encoded(firstPackage))
        val secondResult = store.install(encoded(secondPackage))

        assertTrue(firstResult.verification.trusted)
        assertTrue(secondResult.verification.trusted)
        assertEquals("adapter.rollback", store.listActiveVerified().single().recipe.adapterId)
        assertEquals(secondRecipe, store.listActiveVerified().single().recipe)
        assertTrue(store.rollback("adapter.rollback", firstResult.installed!!.recipeDigest))
        assertEquals(firstRecipe, store.listActiveVerified().single().recipe)
        assertFalse(store.rollback("adapter.rollback", "f".repeat(64)))
    }

    private fun verifier() = SignedManifestVerifier(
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

    private fun recipe(adapterId: String, operation: AdapterOperation) = CompatibilityRecipe(
        adapterId = adapterId,
        schemaVersion = 1,
        fingerprints = listOf(
            GameFingerprint(
                algorithm = "android-port-sha256-v1",
                values = mapOf("structure.v1" to "a".repeat(64)),
            ),
        ),
        runtimeId = "mkxp-rgss",
        operations = listOf(operation),
    )

    private fun sign(recipe: CompatibilityRecipe): ManifestSignature {
        val value = Signature.getInstance("SHA256withECDSA").run {
            initSign(keyPair.private)
            update(ManifestCanonicalizer.recipe(recipe))
            sign()
        }
        return ManifestSignature(
            keyId = KEY_ID,
            algorithm = MANIFEST_SIGNATURE_ALGORITHM,
            valueBase64 = Base64.getEncoder().encodeToString(value),
        )
    }

    private fun encoded(packageValue: CompatibilityRecipePackage): ByteArrayInputStream {
        val root = Files.createTempDirectory("recipe-encode-")
        val path = root.resolve("package.aprecipe")
        CompatibilityRecipePackageCodec.write(path, packageValue)
        val bytes = Files.readAllBytes(path)
        root.toFile().deleteRecursively()
        return ByteArrayInputStream(bytes)
    }

    private companion object {
        const val KEY_ID = "test-release"
    }
}