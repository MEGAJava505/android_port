package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.runtimeapi.RuntimeCatalog
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalogCodec
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.UUID

data class RuntimeCatalogInstallResult(
    val verification: TrustVerification,
    val catalog: RuntimeCatalog? = null,
)

/** Atomically publishes only a currently trusted catalog. */
class TrustedRuntimeCatalogStore(
    root: Path,
    private val verifier: SignedManifestVerifier,
) {
    private val root = root.toAbsolutePath().normalize()
    private val catalogPath = this.root.resolve(CATALOG_FILE).normalize()

    init {
        Files.createDirectories(this.root)
        check(catalogPath.startsWith(this.root) && catalogPath != this.root)
    }

    fun install(
        input: InputStream,
        nowEpochMillis: Long = System.currentTimeMillis(),
    ): RuntimeCatalogInstallResult {
        val catalog = RuntimeCatalogCodec.read(input)
        val verification = verifier.verifyCatalog(catalog, nowEpochMillis)
        if (!verification.trusted) return RuntimeCatalogInstallResult(verification)

        val staging = root.resolve(".$CATALOG_FILE.staging-${UUID.randomUUID()}").normalize()
        check(staging.startsWith(root) && staging != root)
        try {
            RuntimeCatalogCodec.write(staging, catalog)
            moveIntoPlace(staging, catalogPath)
        } finally {
            Files.deleteIfExists(staging)
        }
        return RuntimeCatalogInstallResult(verification, catalog)
    }

    fun readVerified(nowEpochMillis: Long = System.currentTimeMillis()): RuntimeCatalog? {
        if (!Files.isRegularFile(catalogPath, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(catalogPath)) {
            return null
        }
        return runCatching {
            RuntimeCatalogCodec.read(catalogPath).takeIf { verifier.verifyCatalog(it, nowEpochMillis).trusted }
        }.getOrNull()
    }

    private fun moveIntoPlace(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private companion object {
        const val CATALOG_FILE = "runtime-catalog-v1.bin"
    }
}
