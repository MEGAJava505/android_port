package io.github.megajava505.androidport

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SERVICE_ACTION
import io.github.megajava505.androidport.trust.InstalledRuntimeArtifact
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

internal enum class RuntimeServiceStatus {
    READY,
    ARTIFACT_NOT_APK,
    ARTIFACT_SERVICE_MISSING,
    INSTALL_REQUIRED,
    INSTALLED_VERSION_MISMATCH,
    INSTALLED_ARTIFACT_MISMATCH,
    INSTALLED_SPLIT_PACKAGE,
    SERVICE_MISSING,
    SERVICE_DISABLED,
    SERVICE_NOT_EXPORTED,
    SERVICE_ACTION_MISSING,
    SERVICE_PERMISSION_DENIED,
    DISCOVERY_FAILED,
}

internal data class RuntimeServiceTarget(
    val component: ComponentName,
    val packageName: String,
    val runtimeId: String,
    val runtimeVersion: String,
)

internal data class RuntimeServiceResolution(
    val artifact: InstalledRuntimeArtifact,
    val status: RuntimeServiceStatus,
    val detail: String,
    val target: RuntimeServiceTarget? = null,
    val canRequestInstall: Boolean = false,
) {
    val runnable: Boolean get() = status == RuntimeServiceStatus.READY && target != null
}

/** Resolves a verified APK artifact to one exact, installed Binder service. */
internal class RuntimeServiceDiscovery(context: Context) {
    private val appContext = context.applicationContext
    private val packageManager = appContext.packageManager

    fun resolve(artifact: InstalledRuntimeArtifact): RuntimeServiceResolution {
        if (!artifact.verification.trusted) {
            return unavailable(
                artifact,
                RuntimeServiceStatus.DISCOVERY_FAILED,
                "runtime artifact is not trusted",
            )
        }
        return runCatching { resolveTrusted(artifact) }.getOrElse { error ->
            unavailable(
                artifact,
                RuntimeServiceStatus.DISCOVERY_FAILED,
                error.message ?: error.javaClass.simpleName,
            )
        }
    }

    fun installationIntent(artifact: InstalledRuntimeArtifact): Intent {
        val uri = FileProvider.getUriForFile(
            appContext,
            BuildConfig.APPLICATION_ID + ".files",
            artifact.artifactPath.toFile(),
        )
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun resolveTrusted(artifact: InstalledRuntimeArtifact): RuntimeServiceResolution {
        val archive = archiveInfo(artifact.artifactPath.toFile())
            ?: return unavailable(
                artifact,
                RuntimeServiceStatus.ARTIFACT_NOT_APK,
                "verified artifact is not an Android APK",
            )
        val packageName = archive.packageName?.takeIf(String::isNotBlank)
            ?: return unavailable(
                artifact,
                RuntimeServiceStatus.ARTIFACT_NOT_APK,
                "verified APK has no package identity",
            )
        val expected = ComponentName(packageName, artifact.manifest.entryPointService)
        val archiveService = archive.services.orEmpty().firstOrNull { service ->
            service.packageName == packageName && service.name == artifact.manifest.entryPointService
        } ?: return unavailable(
            artifact,
            RuntimeServiceStatus.ARTIFACT_SERVICE_MISSING,
            "verified APK does not declare ${artifact.manifest.entryPointService}",
        )
        if (!archiveService.exported) {
            return unavailable(
                artifact,
                RuntimeServiceStatus.SERVICE_NOT_EXPORTED,
                "verified APK runtime service is not exported",
            )
        }

        val installed = try {
            installedPackageInfo(packageName)
        } catch (_: PackageManager.NameNotFoundException) {
            return unavailable(
                artifact,
                RuntimeServiceStatus.INSTALL_REQUIRED,
                "verified APK must be installed through Android before it can run",
                canRequestInstall = true,
            )
        }
        if (installed.longVersionCode != archive.longVersionCode) {
            return unavailable(
                artifact,
                RuntimeServiceStatus.INSTALLED_VERSION_MISMATCH,
                "installed Android package version differs from the verified APK",
                canRequestInstall = true,
            )
        }
        val applicationInfo = installed.applicationInfo
            ?: return unavailable(
                artifact,
                RuntimeServiceStatus.DISCOVERY_FAILED,
                "installed runtime package has no application metadata",
            )
        if (!applicationInfo.splitSourceDirs.isNullOrEmpty()) {
            return unavailable(
                artifact,
                RuntimeServiceStatus.INSTALLED_SPLIT_PACKAGE,
                "installed runtime contains unverified split APKs",
                canRequestInstall = true,
            )
        }
        val installedHash = sha256(File(applicationInfo.sourceDir))
        if (!MessageDigest.isEqual(
                installedHash.toByteArray(Charsets.US_ASCII),
                artifact.manifest.artifactSha256.toByteArray(Charsets.US_ASCII),
            )
        ) {
            return unavailable(
                artifact,
                RuntimeServiceStatus.INSTALLED_ARTIFACT_MISMATCH,
                "installed base APK does not match the signed runtime artifact",
                canRequestInstall = true,
            )
        }

        val service = try {
            serviceInfo(expected)
        } catch (_: PackageManager.NameNotFoundException) {
            return unavailable(
                artifact,
                RuntimeServiceStatus.SERVICE_MISSING,
                "installed package has no matching runtime service",
            )
        }
        if (!applicationInfo.enabled || !service.enabled) {
            return unavailable(
                artifact,
                RuntimeServiceStatus.SERVICE_DISABLED,
                "installed runtime service is disabled",
            )
        }
        if (!service.exported) {
            return unavailable(
                artifact,
                RuntimeServiceStatus.SERVICE_NOT_EXPORTED,
                "installed runtime service is not exported",
            )
        }
        if (!declaresRuntimeAction(packageName, expected)) {
            return unavailable(
                artifact,
                RuntimeServiceStatus.SERVICE_ACTION_MISSING,
                "installed service does not declare the runtime protocol action",
            )
        }
        val permission = service.permission
        if (permission != null && appContext.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            return unavailable(
                artifact,
                RuntimeServiceStatus.SERVICE_PERMISSION_DENIED,
                "launcher does not hold the runtime service permission",
            )
        }
        return RuntimeServiceResolution(
            artifact = artifact,
            status = RuntimeServiceStatus.READY,
            detail = "verified Binder runtime service is available",
            target = RuntimeServiceTarget(
                component = expected,
                packageName = packageName,
                runtimeId = artifact.manifest.runtimeId,
                runtimeVersion = artifact.manifest.runtimeVersion,
            ),
        )
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(file: File): PackageInfo? {
        val flags = PackageManager.GET_SERVICES or PackageManager.GET_SIGNING_CERTIFICATES
        return if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            packageManager.getPackageArchiveInfo(file.absolutePath, flags)
        }
    }

    @Suppress("DEPRECATION")
    private fun installedPackageInfo(packageName: String): PackageInfo {
        val flags = PackageManager.GET_SERVICES or PackageManager.GET_SIGNING_CERTIFICATES
        return if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            packageManager.getPackageInfo(packageName, flags)
        }
    }

    @Suppress("DEPRECATION")
    private fun serviceInfo(component: ComponentName) = if (Build.VERSION.SDK_INT >= 33) {
        packageManager.getServiceInfo(component, PackageManager.ComponentInfoFlags.of(0))
    } else {
        packageManager.getServiceInfo(component, 0)
    }

    @Suppress("DEPRECATION")
    private fun declaresRuntimeAction(packageName: String, expected: ComponentName): Boolean {
        val intent = Intent(RUNTIME_SERVICE_ACTION).setPackage(packageName)
        val services = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            packageManager.queryIntentServices(intent, 0)
        }
        return services.any { resolution ->
            resolution.serviceInfo?.let { info ->
                info.packageName == expected.packageName && info.name == expected.className
            } == true
        }
    }

    private fun sha256(file: File): String {
        if (!file.isFile) throw IOException("installed base APK cannot be read")
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
    }

    private fun unavailable(
        artifact: InstalledRuntimeArtifact,
        status: RuntimeServiceStatus,
        detail: String,
        canRequestInstall: Boolean = false,
    ) = RuntimeServiceResolution(artifact, status, detail, canRequestInstall = canRequestInstall)

    private companion object {
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    }
}
