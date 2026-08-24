package io.github.megajava505.androidport

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalogEntry
import io.github.megajava505.androidport.runtimewine.WineBundleInstallResult
import io.github.megajava505.androidport.runtimewine.WineRuntimeArtifactContract
import io.github.megajava505.androidport.runtimewine.WineRuntimeProvisioner
import io.github.megajava505.androidport.trust.InstalledRuntimeArtifact
import io.github.megajava505.androidport.trust.ManifestTrustStore
import io.github.megajava505.androidport.trust.ReleaseTrustRoots
import io.github.megajava505.androidport.trust.RuntimeArtifactInstallResult
import io.github.megajava505.androidport.trust.RuntimeArtifactInstaller
import io.github.megajava505.androidport.trust.RuntimeArtifactPackageInstaller
import io.github.megajava505.androidport.trust.SignedManifestVerifier
import io.github.megajava505.androidport.trust.TrustedSigningKey
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import javax.net.ssl.HttpsURLConnection

internal data class RuntimePackageInstallReport(
    val result: RuntimeArtifactInstallResult,
    val installed: InstalledRuntimeArtifact?,
    val verifiedRuntimes: List<InstalledRuntimeArtifact>,
    val activation: WineBundleInstallResult? = null,
)

/** Android-facing storage and import boundary for signed runtime packages. */
internal class RuntimePackageManager(
    context: Context,
    trustedKeys: Iterable<TrustedSigningKey> = ReleaseTrustRoots.keys,
    private val maxPackageBytes: Long = MAX_PACKAGE_BYTES,
) {
    private val applicationContext = context.applicationContext
    private val runtimeRoot: Path = applicationContext.filesDir.toPath().resolve(RUNTIME_DIRECTORY)
    private val installer: RuntimeArtifactInstaller
    private val packageInstaller: RuntimeArtifactPackageInstaller
    private val wineProvisioner = WineRuntimeProvisioner(applicationContext.filesDir.toPath())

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
            createReport(result)
        } finally {
            runCatching { Files.deleteIfExists(stagingDirectory) }
        }
    }

    fun installFromCatalog(entry: RuntimeCatalogEntry): RuntimePackageInstallReport {
        val stagingDirectory = Files.createTempDirectory(
            applicationContext.cacheDir.toPath(),
            PACKAGE_STAGING_PREFIX,
        )
        var connection: HttpsURLConnection? = null
        return try {
            val activeConnection = openCatalogConnection(entry)
            connection = activeConnection
            val result = activeConnection.inputStream.use { input ->
                packageInstaller.install(input, stagingDirectory, entry)
            }
            createReport(result)
        } finally {
            connection?.disconnect()
            runCatching { Files.deleteIfExists(stagingDirectory) }
        }
    }

    fun listVerified(): List<InstalledRuntimeArtifact> = installer.listInstalled()
        .filter { it.verification.trusted }

    private fun createReport(result: RuntimeArtifactInstallResult): RuntimePackageInstallReport {
        val verifiedRuntimes = if (result.verification.trusted) listVerified() else emptyList()
        val installed = result.artifactPath?.let { artifactPath ->
            verifiedRuntimes.firstOrNull { it.artifactPath == artifactPath }
        }
        val activation = installed
            ?.takeIf { it.manifest.runtimeId == WineRuntimeArtifactContract.RUNTIME_ID }
            ?.let { wineProvisioner.provision(it.manifest, it.artifactPath) }
        return RuntimePackageInstallReport(result, installed, verifiedRuntimes, activation)
    }

    private fun openCatalogConnection(entry: RuntimeCatalogEntry): HttpsURLConnection {
        val connection = URI(entry.packageUrl).toURL().openConnection() as? HttpsURLConnection
            ?: throw IOException("runtime catalog URL is not HTTPS")
        connection.instanceFollowRedirects = false
        connection.connectTimeout = CONNECT_TIMEOUT_MILLIS
        connection.readTimeout = READ_TIMEOUT_MILLIS
        connection.useCaches = false
        connection.doInput = true
        connection.doOutput = false
        connection.setRequestProperty("Accept", "application/octet-stream")
        connection.setRequestProperty("Accept-Encoding", "identity")
        return try {
            connection.connect()
            val responseCode = connection.responseCode
            if (responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("runtime package server returned HTTP $responseCode")
            }
            val declaredBytes = connection.contentLengthLong
            if (declaredBytes >= 0 && declaredBytes != entry.packageBytes) {
                throw IOException("runtime package Content-Length does not match the trusted catalog")
            }
            connection
        } catch (error: Throwable) {
            connection.disconnect()
            throw error
        }
    }

    private companion object {
        const val RUNTIME_DIRECTORY = "installed-runtimes"
        const val PACKAGE_STAGING_PREFIX = "runtime-package-import-"
        const val MAX_PACKAGE_BYTES = 2L shl 30
        const val CONNECT_TIMEOUT_MILLIS = 15_000
        const val READ_TIMEOUT_MILLIS = 60_000
    }
}
