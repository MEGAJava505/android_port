package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.detection.CompatibilityRecipe
import io.github.megajava505.androidport.detection.CompatibilityRecipeValidator
import io.github.megajava505.androidport.runtimeapi.MANIFEST_SIGNATURE_ALGORITHM
import io.github.megajava505.androidport.runtimeapi.ManifestSignature
import io.github.megajava505.androidport.runtimeapi.RuntimeManifest
import io.github.megajava505.androidport.runtimeapi.RuntimeManifestCodec
import io.github.megajava505.androidport.runtimeapi.RuntimeManifestValidator
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.interfaces.ECPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Offline release package signing built on the same canonical bytes used by verification. */
object ReleasePackageSigner {
    fun loadPkcs8PrivateKey(path: Path): PrivateKey {
        val text = Files.readString(path, Charsets.US_ASCII)
        if ("ENCRYPTED PRIVATE KEY" in text) {
            throw IOException("encrypted PKCS#8 keys are not supported; decrypt into a protected temporary file")
        }
        val encoded = text
            .replace("-----BEGIN PRIVATE KEY-----", "")
            .replace("-----END PRIVATE KEY-----", "")
            .filterNot(Char::isWhitespace)
        val bytes = runCatching { Base64.getDecoder().decode(encoded) }
            .getOrElse { throw IOException("private key is not valid PKCS#8 PEM", it) }
        val key = runCatching {
            KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(bytes))
        }.getOrElse { throw IOException("private key is not a valid EC PKCS#8 key", it) }
        val ec = key as? ECPrivateKey ?: throw IOException("private key is not an EC key")
        if (ec.params.curve.field.fieldSize != 256 || ec.params.cofactor != 1) {
            throw IOException("private key must use the NIST P-256 curve")
        }
        return key
    }

    fun signRuntime(
        manifest: RuntimeManifest,
        artifact: Path,
        keyId: String,
        privateKey: PrivateKey,
    ): RuntimeManifest {
        val unsigned = manifest.copy(artifactSha256 = sha256(artifact), signature = null)
        val violations = RuntimeManifestValidator.validate(unsigned)
        if (violations.isNotEmpty()) {
            throw IOException("invalid runtime manifest: ${violations.first().path}:${violations.first().code}")
        }
        return unsigned.copy(signature = sign(ManifestCanonicalizer.runtime(unsigned), keyId, privateKey))
    }

    fun signRecipe(
        recipe: CompatibilityRecipe,
        keyId: String,
        privateKey: PrivateKey,
    ): CompatibilityRecipePackage {
        val violations = CompatibilityRecipeValidator.validate(recipe)
        if (violations.isNotEmpty()) {
            throw IOException("invalid compatibility recipe: ${violations.first().path}:${violations.first().code}")
        }
        return CompatibilityRecipePackage(recipe, sign(ManifestCanonicalizer.recipe(recipe), keyId, privateKey))
    }

    fun writeRuntimePackage(path: Path, manifest: RuntimeManifest, artifact: Path) {
        require(manifest.signature != null) { "runtime manifest must be signed" }
        createNew(path)
        val manifestPath = Files.createTempFile("release-runtime-manifest-", ".bin")
        try {
            RuntimeManifestCodec.write(manifestPath, manifest)
            ZipOutputStream(Files.newOutputStream(path, StandardOpenOption.WRITE)).use { zip ->
                zip.putNextEntry(ZipEntry("manifest-v1.bin"))
                Files.copy(manifestPath, zip)
                zip.closeEntry()
                zip.putNextEntry(ZipEntry("artifact.bin"))
                Files.copy(artifact, zip)
                zip.closeEntry()
            }
        } catch (error: Throwable) {
            Files.deleteIfExists(path)
            throw error
        } finally {
            Files.deleteIfExists(manifestPath)
        }
    }

    private fun sign(payload: ByteArray, keyId: String, privateKey: PrivateKey): ManifestSignature {
        require(KEY_ID.matches(keyId)) { "invalid signing key ID" }
        val bytes = try {
            Signature.getInstance("SHA256withECDSA").run {
                initSign(privateKey)
                update(payload)
                sign()
            }
        } catch (error: java.security.GeneralSecurityException) {
            throw IOException("manifest signing failed", error)
        }
        return ManifestSignature(
            keyId,
            MANIFEST_SIGNATURE_ALGORITHM,
            Base64.getEncoder().encodeToString(bytes),
        )
    }

    private fun sha256(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).buffered().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (read > 0) digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { byte -> "%02x".format(Locale.ROOT, byte) }
    }

    private fun createNew(path: Path) {
        path.parent?.let(Files::createDirectories)
        Files.newOutputStream(path, StandardOpenOption.CREATE_NEW).close()
    }

    private val KEY_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
}
