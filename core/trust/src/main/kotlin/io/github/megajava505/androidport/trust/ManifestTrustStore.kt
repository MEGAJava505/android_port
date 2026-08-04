package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.runtimeapi.MANIFEST_SIGNATURE_ALGORITHM
import java.math.BigInteger
import java.security.KeyFactory
import java.security.PublicKey
import java.security.interfaces.ECPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

enum class SigningKeyStatus {
    ACTIVE,
    REVOKED,
}

data class TrustedSigningKey(
    val keyId: String,
    val algorithm: String,
    val x509PublicKeyBase64: String,
    val status: SigningKeyStatus = SigningKeyStatus.ACTIVE,
)

internal data class ParsedSigningKey(
    val descriptor: TrustedSigningKey,
    val publicKey: PublicKey,
)

class ManifestTrustStore(keys: Iterable<TrustedSigningKey>) {
    private val keysById: Map<String, ParsedSigningKey>

    init {
        val parsed = linkedMapOf<String, ParsedSigningKey>()
        keys.forEach { descriptor ->
            require(KEY_ID.matches(descriptor.keyId)) { "invalid signing key ID" }
            require(descriptor.algorithm == MANIFEST_SIGNATURE_ALGORITHM) { "unsupported signing key algorithm" }
            require(descriptor.keyId !in parsed) { "duplicate signing key ID ${descriptor.keyId}" }
            val encoded = runCatching { Base64.getDecoder().decode(descriptor.x509PublicKeyBase64) }
                .getOrElse { throw IllegalArgumentException("invalid public key encoding", it) }
            require(encoded.size in 1..MAX_PUBLIC_KEY_BYTES) { "public key is too large" }
            val publicKey = runCatching {
                KeyFactory.getInstance(JCA_KEY_ALGORITHM).generatePublic(X509EncodedKeySpec(encoded))
            }.getOrElse { throw IllegalArgumentException("invalid EC public key", it) }
            require(publicKey.isP256()) { "signing key must use the NIST P-256 curve" }
            parsed[descriptor.keyId] = ParsedSigningKey(descriptor, publicKey)
        }
        keysById = parsed.toMap()
    }

    internal fun find(keyId: String): ParsedSigningKey? = keysById[keyId]

    private fun PublicKey.isP256(): Boolean {
        val ec = this as? ECPublicKey ?: return false
        return ec.params.curve.field.fieldSize == 256 &&
            ec.params.order == P256_ORDER &&
            ec.params.cofactor == 1
    }

    private companion object {
        const val JCA_KEY_ALGORITHM = "EC"
        const val MAX_PUBLIC_KEY_BYTES = 512
        val KEY_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
        val P256_ORDER = BigInteger(
            "FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551",
            16,
        )
    }
}
