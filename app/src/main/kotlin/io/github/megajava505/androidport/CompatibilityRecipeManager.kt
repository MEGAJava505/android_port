package io.github.megajava505.androidport

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import io.github.megajava505.androidport.adapter.CompatibilityOverlay
import io.github.megajava505.androidport.adapter.CompatibilityOverlayBuilder
import io.github.megajava505.androidport.adapter.CompatibilityRecipeRegistry
import io.github.megajava505.androidport.adapter.InstalledCompatibilityOverlay
import io.github.megajava505.androidport.adapter.RecipeMatch
import io.github.megajava505.androidport.adapter.TransactionalAdapterStore
import io.github.megajava505.androidport.detection.FingerprintComputer
import io.github.megajava505.androidport.trust.CompatibilityRecipeInstallResult
import io.github.megajava505.androidport.trust.CompatibilityRecipeTrustRoots
import io.github.megajava505.androidport.trust.InstalledCompatibilityRecipe
import io.github.megajava505.androidport.trust.ManifestTrustStore
import io.github.megajava505.androidport.trust.SignedManifestVerifier
import io.github.megajava505.androidport.trust.TrustedCompatibilityRecipeStore
import java.io.IOException

internal data class AppliedCompatibilityRecipe(
    val match: RecipeMatch,
    val overlay: CompatibilityOverlay,
    val installedOverlay: InstalledCompatibilityOverlay,
)

/** Android boundary for importing trusted recipe packages and materializing per-game overlays. */
internal class CompatibilityRecipeManager(context: Context) {
    private val appContext = context.applicationContext
    private val recipeStore = TrustedCompatibilityRecipeStore(
        appContext.filesDir.toPath().resolve(RECIPE_DIRECTORY),
        SignedManifestVerifier(ManifestTrustStore(CompatibilityRecipeTrustRoots.keys)),
    )
    private val overlayStore = TransactionalAdapterStore(
        appContext.filesDir.toPath().resolve(OVERLAY_DIRECTORY),
    )

    val hasTrustedRecipeKeys: Boolean
        get() = CompatibilityRecipeTrustRoots.keys.any()

    fun install(contentResolver: ContentResolver, uri: Uri): CompatibilityRecipeInstallResult {
        return contentResolver.openInputStream(uri)?.use(recipeStore::install)
            ?: throw IOException("selected compatibility recipe cannot be opened")
    }

    fun activeRecipes(): List<InstalledCompatibilityRecipe> = recipeStore.listActiveVerified()

    fun apply(
        game: ImportedGame,
        recipes: Iterable<InstalledCompatibilityRecipe> = activeRecipes(),
    ): AppliedCompatibilityRecipe? {
        val match = CompatibilityRecipeRegistry.match(
            game.fingerprint,
            BuiltinCompatibilityRecipeRegistry.recipes + recipes.map(InstalledCompatibilityRecipe::recipe),
        ).matches.firstOrNull() ?: return null
        val overlay = CompatibilityOverlayBuilder.build(match.recipe)
        val buildId = FingerprintComputer.contentVersionId(game.fingerprint)
        val existing = overlayStore.load(game.id, buildId, overlay.adapterId)
        val installed = if (existing != null && existing.recipeDigest != overlay.recipeDigest) {
            overlayStore.rollback(game.id, buildId, overlay.adapterId)
            overlayStore.install(game.id, buildId, overlay)
        } else {
            overlayStore.install(game.id, buildId, overlay)
        }
        return AppliedCompatibilityRecipe(match, overlay, installed)
    }

    fun rollback(adapterId: String, recipeDigest: String): Boolean =
        recipeStore.rollback(adapterId, recipeDigest)

    fun listVersions(adapterId: String): List<InstalledCompatibilityRecipe> = recipeStore.listVersions(adapterId)

    private companion object {
        const val RECIPE_DIRECTORY = "compatibility-recipes"
        const val OVERLAY_DIRECTORY = "compatibility-overlays"
    }
}
