package io.github.megajava505.androidport

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import io.github.megajava505.androidport.trust.InstalledRuntimeArtifact
import io.github.megajava505.androidport.trust.ManifestTrustStore
import io.github.megajava505.androidport.trust.RuntimeArtifactInstallResult
import io.github.megajava505.androidport.trust.RuntimeArtifactInstaller
import io.github.megajava505.androidport.trust.RuntimeArtifactPackageInstaller
import io.github.megajava505.androidport.trust.SignedManifestVerifier
import io.github.megajava505.androidport.trust.TrustedSigningKey
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

internal data class RuntimePackageInstallReport(
    val result: RuntimeArtifactInstallResult,
    val installed: InstalledRuntimeArtifact?,
    val verifiedRuntimes: List<InstalledRuntimeArtifact>,
)

/** Android-facing storage and import boundary for signed runtime packages. */
internal class RuntimePackageManager(
    context: Context,
    trustedKeys: Iterable<TrustedSigningKey> = RuntimeReleaseTrustRoots.keys,
    private val maxPackageBytes: Long = MAX_PACKAGE_BYTES,
) {
    private val applicationContext = context.applicationContext
    private val runtimeRoot: Path = applicationContext.filesDir.toPath().resolve(RUNTIME_DIRECTORY)
    private val installer: RuntimeArtifactInstaller
    private val packageInstaller: RuntimeArtifactPackageInstaller

    val hasTrustedReleaseKeys: Boolean

    init {
        require(maxPackageBytes > 0) { "runtime package size limit must be positive" }
        val keys = trustedKeys.toList()
        hasTrustedReleaseKeys = keys.isNotEmpty()
        installer = RuntimeArtifactInstaller(runtimeRoot, SignedManifestVerifier(ManifestTrustStore(keys)))
        packageInstaller = RuntimeArtifactPackageInstaller(installer, maxPackageBytes = maxPackageBytes)
    }

    fun install(contentResolver: ContentResolver, uri: Uri): RuntimePackageInstallReport {
        val stagingDirectory = Files.createTempDirectory(
            applicationContext.cacheDir.toPath(),
            PACKAGE_STAGING_PREFIX,
        )
        return try {
            val source = contentResolver.openInputStream(uri)
                ?: throw IOException("selected runtime package cannot be opened")
            val result = source.use { input ->
                packageInstaller.install(input, stagingDirectory)
            }
            val verifiedRuntimes = if (result.verification.trusted) listVerified() else emptyList()
            val installed = result.artifactPath?.let { artifactPath ->
                verifiedRuntimes.firstOrNull { it.artifactPath == artifactPath }
            }
            RuntimePackageInstallReport(result, installed, verifiedRuntimes)
        } finally {
            runCatching { Files.deleteIfExists(stagingDirectory) }
        }
    }

    fun listVerified(): List<InstalledRuntimeArtifact> = installer.listInstalled()
        .filter { it.verification.trusted }

    private companion object {
        const val RUNTIME_DIRECTORY = "installed-runtimes"
        const val PACKAGE_STAGING_PREFIX = "runtime-package-import-"
        const val MAX_PACKAGE_BYTES = 2L shl 30
    }
}

/** Deliberately empty until a project-controlled release public key is selected and pinned. */
internal object RuntimeReleaseTrustRoots {
    val keys: List<TrustedSigningKey> = emptyList()
}
