package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.detection.CompatibilityRecipe
import io.github.megajava505.androidport.detection.CompatibilityRecipeValidator
import io.github.megajava505.androidport.runtimeapi.MANIFEST_SIGNATURE_ALGORITHM
import io.github.megajava505.androidport.runtimeapi.ManifestSignature
import io.github.megajava505.androidport.runtimeapi.RuntimeManifest
import io.github.megajava505.androidport.runtimeapi.RuntimeManifestValidator
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalog
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalogValidator
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import java.util.Locale

enum class TrustDecision {
    TRUSTED,
    UNSIGNED,
    INVALID_DOCUMENT,
    ARTIFACT_READ_FAILED,
    ARTIFACT_HASH_MISMATCH,
    UNKNOWN_KEY,
    REVOKED_KEY,
    UNSUPPORTED_ALGORITHM,
    MALFORMED_SIGNATURE,
    INVALID_SIGNATURE,
    CRYPTO_PROVIDER_FAILED,
}

data class TrustVerification(
    val decision: TrustDecision,
    val keyId: String? = null,
    val detail: String,
) {
    val trusted: Boolean get() = decision == TrustDecision.TRUSTED
}

class SignedManifestVerifier(private val trustStore: ManifestTrustStore) {
    fun verifyRuntime(manifest: RuntimeManifest, artifact: InputStream): TrustVerification {
        val violations = RuntimeManifestValidator.validate(manifest)
        if (violations.isNotEmpty()) {
            return TrustVerification(
                TrustDecision.INVALID_DOCUMENT,
                manifest.signature?.keyId,
                violations.joinToString(limit = 4) { "${it.path}:${it.code}" },
            )
        }
        val artifactDigest = try {
            sha256(artifact)
        } catch (error: IOException) {
            return TrustVerification(
                TrustDecision.ARTIFACT_READ_FAILED,
                manifest.signature?.keyId,
                error.message ?: "artifact read failed",
            )
        }
        if (!constantTimeHexEquals(manifest.artifactSha256, artifactDigest)) {
            return TrustVerification(
                TrustDecision.ARTIFACT_HASH_MISMATCH,
                manifest.signature?.keyId,
                "runtime artifact SHA-256 does not match the manifest",
            )
        }
        return verifyPayload(ManifestCanonicalizer.runtime(manifest), manifest.signature)
    }

    fun verifyRecipe(recipe: CompatibilityRecipe, signature: ManifestSignature?): TrustVerification {
        val violations = CompatibilityRecipeValidator.validate(recipe)
        if (violations.isNotEmpty()) {
            return TrustVerification(
                TrustDecision.INVALID_DOCUMENT,
                signature?.keyId,
                violations.joinToString(limit = 4) { "${it.path}:${it.code}" },
            )
        }
        return verifyPayload(ManifestCanonicalizer.recipe(recipe), signature)
    }

    fun verifyCatalog(
        catalog: RuntimeCatalog,
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): TrustVerification {
        val violations = RuntimeCatalogValidator.validate(catalog)
        if (violations.isNotEmpty()) {
            return TrustVerification(
                TrustDecision.INVALID_DOCUMENT,
                catalog.signature?.keyId,
                violations.joinToString(limit = 4) { "${it.path}:${it.code}" },
            )
        }
        if (nowEpochMillis < 0 || catalog.expiresAtEpochMillis <= nowEpochMillis) {
            return TrustVerification(
                TrustDecision.INVALID_DOCUMENT,
                catalog.signature?.keyId,
                "runtime catalog has expired",
            )
        }
        return verifyPayload(ManifestCanonicalizer.catalog(catalog), catalog.signature)
    }

    private fun verifyPayload(payload: ByteArray, signature: ManifestSignature?): TrustVerification {
        signature ?: return TrustVerification(TrustDecision.UNSIGNED, detail = "signature is required")
        if (signature.algorithm != MANIFEST_SIGNATURE_ALGORITHM) {
            return TrustVerification(
                TrustDecision.UNSUPPORTED_ALGORITHM,
                signature.keyId,
                "unsupported signature algorithm",
            )
        }
        val signatureBytes = runCatching { Base64.getDecoder().decode(signature.valueBase64) }.getOrNull()
        if (signatureBytes == null || signatureBytes.size !in MIN_SIGNATURE_BYTES..MAX_SIGNATURE_BYTES) {
            return TrustVerification(
                TrustDecision.MALFORMED_SIGNATURE,
                signature.keyId,
                "signature is not bounded DER data",
            )
        }
        val key = trustStore.find(signature.keyId)
            ?: return TrustVerification(TrustDecision.UNKNOWN_KEY, signature.keyId, "signing key is not trusted")
        if (key.descriptor.status == SigningKeyStatus.REVOKED) {
            return TrustVerification(TrustDecision.REVOKED_KEY, signature.keyId, "signing key is revoked")
        }
        val valid = try {
            Signature.getInstance(JCA_SIGNATURE_ALGORITHM).run {
                initVerify(key.publicKey)
                update(payload)
                verify(signatureBytes)
            }
        } catch (error: java.security.GeneralSecurityException) {
            return TrustVerification(
                TrustDecision.CRYPTO_PROVIDER_FAILED,
                signature.keyId,
                error.message ?: "signature provider failed",
            )
        }
        return if (valid) {
            TrustVerification(TrustDecision.TRUSTED, signature.keyId, "signature and content are valid")
        } else {
            TrustVerification(TrustDecision.INVALID_SIGNATURE, signature.keyId, "signature does not match content")
        }
    }

    private fun sha256(input: InputStream): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (read > 0) digest.update(buffer, 0, read)
        }
        return digest.digest()
    }

    private fun constantTimeHexEquals(expectedHex: String, actual: ByteArray): Boolean {
        val actualHex = actual.joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
        return MessageDigest.isEqual(
            expectedHex.toByteArray(Charsets.US_ASCII),
            actualHex.toByteArray(Charsets.US_ASCII),
        )
    }

    private companion object {
        const val JCA_SIGNATURE_ALGORITHM = "SHA256withECDSA"
        const val MIN_SIGNATURE_BYTES = 8
        const val MAX_SIGNATURE_BYTES = 144
    }
}
