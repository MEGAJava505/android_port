package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.runtimeapi.MANIFEST_SIGNATURE_ALGORITHM

/**
 * Project-controlled release trust anchors. Only public keys belong in the repository.
 * Revocation is fail-closed and ships with the application; a revoked key cannot be
 * re-enabled by an external package or catalog.
 */
object ReleaseTrustRoots {
    const val PRIMARY_KEY_ID = "release-primary-2026"
    const val BACKUP_KEY_ID = "release-backup-2026"

    private val roots = listOf(
        TrustedSigningKey(
            keyId = PRIMARY_KEY_ID,
            algorithm = MANIFEST_SIGNATURE_ALGORITHM,
            x509PublicKeyBase64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEtgx6752JbVmhTsYM/Jt4PRx+ShqKEhiO6IfGgf97olPLMr5+5UfZPg9LdfqCEgf9XUI9t6hqUpEQIXwUor68og==",
        ),
        TrustedSigningKey(
            keyId = BACKUP_KEY_ID,
            algorithm = MANIFEST_SIGNATURE_ALGORITHM,
            x509PublicKeyBase64 = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAENGGfW4wNpHeyKBaqtsPNkpQX/B2YKDss2BmCPdanARv5sgU8TYDeRxnUwvtycAyGRYRJEyrJ3KKdj2tL3n1GiA==",
        ),
    )

    /** Intentionally empty until a key compromise or operational retirement is confirmed. */
    val revokedKeyIds: Set<String> = emptySet()

    val keys: List<TrustedSigningKey> = keys(staticRevokedKeyIds = revokedKeyIds)

    internal fun keys(staticRevokedKeyIds: Set<String>): List<TrustedSigningKey> {
        require(staticRevokedKeyIds.all { id -> roots.any { it.keyId == id } }) {
            "revocation list contains an unknown release key"
        }
        return roots.map { key ->
            key.copy(
                status = if (key.keyId in staticRevokedKeyIds) {
                    SigningKeyStatus.REVOKED
                } else {
                    SigningKeyStatus.ACTIVE
                },
            )
        }
    }
}

/** Both runtime and recipe domains use the same project release key rotation. */
object CompatibilityRecipeTrustRoots {
    val keys: List<TrustedSigningKey> = ReleaseTrustRoots.keys
}
