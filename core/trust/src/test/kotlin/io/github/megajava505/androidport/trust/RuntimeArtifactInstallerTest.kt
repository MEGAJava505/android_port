package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.runtimeapi.MANIFEST_SIGNATURE_ALGORITHM
import io.github.megajava505.androidport.runtimeapi.ManifestSignature
import io.github.megajava505.androidport.runtimeapi.RUNTIME_MANIFEST_SCHEMA_VERSION
import io.github.megajava505.androidport.runtimeapi.RUNTIME_PLUGIN_API_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeAbi
import io.github.megajava505.androidport.runtimeapi.RuntimeCapability
import io.github.megajava505.androidport.runtimeapi.RuntimeCatalogEntry
import io.github.megajava505.androidport.runtimeapi.RuntimeKind
import io.github.megajava505.androidport.runtimeapi.RuntimeManifest
import io.github.megajava505.androidport.runtimeapi.RuntimeManifestCodec
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RuntimeArtifactInstallerTest {
    private val keyPair = KeyPairGenerator.getInstance("EC").run {
        initialize(ECGenParameterSpec("secp256r1"))
        generateKeyPair()
    }

    @Test
    fun `installs a trusted artifact and atomically replaces its version`() {
        val root = Files.createTempDirectory("runtime-installer-")
        val installer = RuntimeArtifactInstaller(root, verifier())
        val firstArtifact = "runtime-v1".toByteArray()
        val firstManifest = signedManifest(firstArtifact)

        val first = installer.install(firstManifest, ByteArrayInputStream(firstArtifact))
        assertEquals(TrustDecision.TRUSTED, first.verification.decision)
        assertFalse(first.replaced)
        assertContentEquals(firstArtifact, Files.readAllBytes(assertNotNull(first.artifactPath)))
        assertEquals(TrustDecision.TRUSTED, installer.listInstalled().single().verification.decision)

        val replacement = "runtime-v1-rebuilt".toByteArray()
        val replacementManifest = signedManifest(replacement)
        val second = installer.install(replacementManifest, ByteArrayInputStream(replacement))
        assertTrue(second.replaced)
        assertContentEquals(replacement, Files.readAllBytes(assertNotNull(second.artifactPath)))
        assertEquals(replacementManifest, installer.listInstalled().single().manifest)
    }

    @Test
    fun `rechecks an installed artifact before listing it as trusted`() {
        val root = Files.createTempDirectory("runtime-installer-")
        val installer = RuntimeArtifactInstaller(root, verifier())
        val artifact = "runtime-v1".toByteArray()
        val installed = installer.install(signedManifest(artifact), ByteArrayInputStream(artifact))
        Files.write(assertNotNull(installed.artifactPath), "tampered".toByteArray())

        val record = installer.listInstalled().single()

        assertEquals(TrustDecision.ARTIFACT_HASH_MISMATCH, record.verification.decision)
    }

    @Test
    fun `does not materialize an unsigned or oversized artifact`() {
        val root = Files.createTempDirectory("runtime-installer-")
        val installer = RuntimeArtifactInstaller(root, verifier(), maxArtifactBytes = 16)
        val artifact = "runtime".toByteArray()
        val unsigned = unsignedManifest(artifact)

        val unsignedResult = installer.install(unsigned, ByteArrayInputStream(artifact))
        assertEquals(TrustDecision.UNSIGNED, unsignedResult.verification.decision)
        assertEquals(null, unsignedResult.artifactPath)
        assertEquals(0L, Files.list(root).use { it.count() })

        val oversizedInstaller = RuntimeArtifactInstaller(root, verifier(), maxArtifactBytes = 4)
        val oversizedResult = oversizedInstaller.install(unsigned, ByteArrayInputStream("12345".toByteArray()))
        assertEquals(TrustDecision.ARTIFACT_READ_FAILED, oversizedResult.verification.decision)
        assertEquals(0L, Files.list(root).use { it.count() })
    }

    @Test
    fun `installs a trusted two-entry runtime package`() {
        val root = Files.createTempDirectory("runtime-package-")
        val installer = RuntimeArtifactInstaller(root.resolve("installed"), verifier())
        val artifact = "runtime-package".toByteArray()
        val manifest = signedManifest(artifact)
        val packagePath = root.resolve("runtime.aprt")
        writePackage(packagePath, manifest, artifact)

        val result = RuntimeArtifactPackageInstaller(installer).install(packagePath)

        assertEquals(TrustDecision.TRUSTED, result.verification.decision)
        assertContentEquals(artifact, Files.readAllBytes(assertNotNull(result.artifactPath)))
    }

    @Test
    fun `installs only when the package matches its trusted catalog entry`() {
        val root = Files.createTempDirectory("runtime-package-catalog-")
        val installer = RuntimeArtifactInstaller(root.resolve("installed"), verifier())
        val artifact = "catalog-runtime-package".toByteArray()
        val manifest = signedManifest(artifact)
        val packagePath = root.resolve("runtime.aprt")
        writePackage(packagePath, manifest, artifact)
        val entry = catalogEntry(packagePath, manifest)

        val result = RuntimeArtifactPackageInstaller(installer).install(packagePath, entry)

        assertEquals(TrustDecision.TRUSTED, result.verification.decision)
        assertContentEquals(artifact, Files.readAllBytes(assertNotNull(result.artifactPath)))
    }

    @Test
    fun `catalog hash or identity mismatch cannot touch the artifact installer`() {
        val root = Files.createTempDirectory("runtime-package-catalog-")
        val installedRoot = root.resolve("installed")
        val installer = RuntimeArtifactInstaller(installedRoot, verifier())
        val artifact = "catalog-runtime-package".toByteArray()
        val manifest = signedManifest(artifact)
        val packagePath = root.resolve("runtime.aprt")
        writePackage(packagePath, manifest, artifact)
        val entry = catalogEntry(packagePath, manifest)
        val packageInstaller = RuntimeArtifactPackageInstaller(installer)

        val wrongSize = packageInstaller.install(packagePath, entry.copy(packageBytes = entry.packageBytes + 1))
        val wrongHash = packageInstaller.install(packagePath, entry.copy(packageSha256 = "0".repeat(64)))
        val wrongIdentity = packageInstaller.install(packagePath, entry.copy(runtimeId = "renpy-8"))

        assertEquals(TrustDecision.INVALID_DOCUMENT, wrongSize.verification.decision)
        assertEquals(TrustDecision.INVALID_DOCUMENT, wrongHash.verification.decision)
        assertEquals(TrustDecision.INVALID_DOCUMENT, wrongIdentity.verification.decision)
        assertEquals(0L, Files.list(installedRoot).use { it.count() })
    }

    @Test
    fun `rejects extra package entries before touching the installer`() {
        val root = Files.createTempDirectory("runtime-package-")
        val installer = RuntimeArtifactInstaller(root.resolve("installed"), verifier())
        val artifact = "runtime-package".toByteArray()
        val packagePath = root.resolve("runtime.aprt")
        writePackage(packagePath, signedManifest(artifact), artifact, "unexpected.bin" to "nope".toByteArray())

        val result = RuntimeArtifactPackageInstaller(installer).install(packagePath)

        assertEquals(TrustDecision.INVALID_DOCUMENT, result.verification.decision)
        assertEquals(0L, Files.list(root.resolve("installed")).use { it.count() })
    }

    @Test
    fun stagesPackageStreamWithinBoundAndCleansTempCopy() {
        val root = Files.createTempDirectory("runtime-package-")
        val artifact = "runtime-package".toByteArray()
        val manifest = signedManifest(artifact)
        val packagePath = root.resolve("source.aprt")
        writePackage(packagePath, manifest, artifact)
        val staging = root.resolve("staging")
        val installer = RuntimeArtifactInstaller(root.resolve("installed"), verifier())
        val entry = catalogEntry(packagePath, manifest)

        val result = Files.newInputStream(packagePath).use { input ->
            RuntimeArtifactPackageInstaller(installer).install(input, staging, entry)
        }

        assertEquals(TrustDecision.TRUSTED, result.verification.decision)
        assertContentEquals(artifact, Files.readAllBytes(assertNotNull(result.artifactPath)))
        assertEquals(0L, Files.list(staging).use { it.count() })
    }

    @Test
    fun rejectsOversizedPackageStreamBeforeOpeningZip() {
        val root = Files.createTempDirectory("runtime-package-")
        val staging = root.resolve("staging")
        val installer = RuntimeArtifactInstaller(root.resolve("installed"), verifier())

        val result = RuntimeArtifactPackageInstaller(installer, maxPackageBytes = 4)
            .install(ByteArrayInputStream("12345".toByteArray()), staging)

        assertEquals(TrustDecision.INVALID_DOCUMENT, result.verification.decision)
        assertEquals(0L, Files.list(staging).use { it.count() })
        assertEquals(0L, Files.list(root.resolve("installed")).use { it.count() })
    }

    @Test
    fun `bounds the manifest entry before decoding it`() {
        val root = Files.createTempDirectory("runtime-package-")
        val installer = RuntimeArtifactInstaller(root.resolve("installed"), verifier())
        val artifact = "runtime-package".toByteArray()
        val packagePath = root.resolve("runtime.aprt")
        writePackage(packagePath, signedManifest(artifact), artifact)

        val result = RuntimeArtifactPackageInstaller(installer, maxManifestBytes = 1).install(packagePath)

        assertEquals(TrustDecision.INVALID_DOCUMENT, result.verification.decision)
        assertEquals(0L, Files.list(root.resolve("installed")).use { it.count() })
    }

    private fun verifier(): SignedManifestVerifier {
        val key = TrustedSigningKey(
            keyId = KEY_ID,
            algorithm = MANIFEST_SIGNATURE_ALGORITHM,
            x509PublicKeyBase64 = Base64.getEncoder().encodeToString(keyPair.public.encoded),
        )
        return SignedManifestVerifier(ManifestTrustStore(listOf(key)))
    }

    private fun signedManifest(artifact: ByteArray): RuntimeManifest {
        val unsigned = unsignedManifest(artifact)
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(keyPair.private)
            update(ManifestCanonicalizer.runtime(unsigned))
            sign()
        }
        return unsigned.copy(
            signature = ManifestSignature(
                keyId = KEY_ID,
                algorithm = MANIFEST_SIGNATURE_ALGORITHM,
                valueBase64 = Base64.getEncoder().encodeToString(signature),
            ),
        )
    }

    private fun unsignedManifest(artifact: ByteArray) = RuntimeManifest(
        schemaVersion = RUNTIME_MANIFEST_SCHEMA_VERSION,
        runtimeId = "builtin.web",
        displayName = "Web runtime",
        runtimeVersion = "1.0.0",
        pluginApiVersion = RUNTIME_PLUGIN_API_VERSION,
        kind = RuntimeKind.SPECIALIZED,
        minAndroidApi = 29,
        supportedAbis = setOf(RuntimeAbi.ARM64_V8A),
        supportedEngines = setOf(EngineKind.HTML5),
        entryPointService = "io.github.megajava505.androidport.web.WebRuntimeService",
        capabilities = setOf(RuntimeCapability.LAUNCH),
        artifactSha256 = sha256(artifact),
    )

    private fun sha256(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(value)
        .joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }

    private fun catalogEntry(packagePath: java.nio.file.Path, manifest: RuntimeManifest) = RuntimeCatalogEntry(
        runtimeId = manifest.runtimeId,
        runtimeVersion = manifest.runtimeVersion,
        packageSha256 = sha256(Files.readAllBytes(packagePath)),
        packageBytes = Files.size(packagePath),
        packageUrl = "https://example.test/runtime.aprt",
    )

    private fun writePackage(
        packagePath: java.nio.file.Path,
        manifest: RuntimeManifest,
        artifact: ByteArray,
        vararg extras: Pair<String, ByteArray>,
    ) {
        val manifestPath = Files.createTempFile("runtime-manifest-test-", ".bin")
        try {
            RuntimeManifestCodec.write(manifestPath, manifest)
            ZipOutputStream(Files.newOutputStream(packagePath)).use { zip ->
                zip.putNextEntry(ZipEntry("manifest-v1.bin"))
                zip.write(Files.readAllBytes(manifestPath))
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("artifact.bin"))
                zip.write(artifact)
                zip.closeEntry()
                extras.forEach { (name, bytes) ->
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
        } finally {
            Files.deleteIfExists(manifestPath)
        }
    }

    private companion object {
        const val KEY_ID = "release-2026"
    }
}
