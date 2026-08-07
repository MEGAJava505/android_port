package io.github.megajava505.androidport

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalog
import io.github.megajava505.androidport.trust.ManifestTrustStore
import io.github.megajava505.androidport.trust.RuntimeCatalogInstallResult
import io.github.megajava505.androidport.trust.SignedManifestVerifier
import io.github.megajava505.androidport.trust.TrustedRuntimeCatalogStore
import io.github.megajava505.androidport.trust.TrustedSigningKey
import java.io.IOException

/** Stores only a catalog that passed signature, schema and expiry checks. */
internal class RuntimeCatalogManager(
    context: Context,
    trustedKeys: Iterable<TrustedSigningKey> = RuntimeReleaseTrustRoots.keys,
) {
    private val store = TrustedRuntimeCatalogStore(
        context.filesDir.toPath().resolve(CATALOG_DIRECTORY),
        SignedManifestVerifier(ManifestTrustStore(trustedKeys)),
    )

    fun install(contentResolver: ContentResolver, uri: Uri): RuntimeCatalogInstallResult {
        return contentResolver.openInputStream(uri)?.use { input -> store.install(input) }
            ?: throw IOException("selected runtime catalog cannot be opened")
    }

    fun readVerified(): RuntimeCatalog? = store.readVerified()

    companion object {
        private const val CATALOG_DIRECTORY = "runtime-catalog"
    }
}
