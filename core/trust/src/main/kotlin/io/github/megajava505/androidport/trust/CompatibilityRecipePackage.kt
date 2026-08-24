package io.github.megajava505.androidport.trust

import io.github.megajava505.androidport.detection.AdapterOperation
import io.github.megajava505.androidport.detection.CompatibilityRecipe
import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.runtimeapi.ManifestSignature
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class CompatibilityRecipePackage(
    val recipe: CompatibilityRecipe,
    val signature: ManifestSignature,
)

data class InstalledCompatibilityRecipe(
    val packagePath: Path,
    val recipe: CompatibilityRecipe,
    val signature: ManifestSignature,
    val recipeDigest: String,
    val verification: TrustVerification,
)

data class CompatibilityRecipeInstallResult(
    val verification: TrustVerification,
    val installed: InstalledCompatibilityRecipe? = null,
)

/**
 * Bounded ZIP container for a signed compatibility recipe. The package contains
 * exactly one binary entry; no executable payload is accepted here.
 */
object CompatibilityRecipePackageCodec {
    const val PACKAGE_ENTRY = "recipe-v1.bin"
    const val DEFAULT_MAX_PACKAGE_BYTES = 8L shl 20
    const val DEFAULT_MAX_PAYLOAD_BYTES = 512L shl 10

    fun write(path: Path, packageValue: CompatibilityRecipePackage) {
        val payload = encodePayload(packageValue)
        if (payload.size > DEFAULT_MAX_PAYLOAD_BYTES) {
            throw IOException("compatibility recipe metadata exceeds the configured size limit")
        }
        path.parent?.let(Files::createDirectories)
        ZipOutputStream(
            Files.newOutputStream(
                path,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE,
            ).buffered(),
        ).use { zip ->
            zip.putNextEntry(ZipEntry(PACKAGE_ENTRY))
            zip.write(payload)
            zip.closeEntry()
        }
    }

    fun read(
        path: Path,
        maxPackageBytes: Long = DEFAULT_MAX_PACKAGE_BYTES,
        maxPayloadBytes: Long = DEFAULT_MAX_PAYLOAD_BYTES,
    ): CompatibilityRecipePackage {
        val normalized = path.toAbsolutePath().normalize()
        val size = Files.size(normalized)
        if (size !in 1..maxPackageBytes) throw IOException("compatibility recipe package has an invalid size")
        ZipFile(normalized.toFile()).use { zip ->
            val entries = zip.entries()
            var count = 0
            var payloadEntry: ZipEntry? = null
            while (entries.hasMoreElements()) {
                count++
                if (count > 1) throw IOException("compatibility recipe package contains unsupported entries")
                val entry = entries.nextElement()
                if (entry.isDirectory || entry.name != PACKAGE_ENTRY) {
                    throw IOException("compatibility recipe package contains an unsupported entry")
                }
                payloadEntry = entry
            }
            val entry = payloadEntry ?: throw IOException("compatibility recipe package is empty")
            val payload = ByteArrayOutputStream(minOf(maxPayloadBytes.toIntBounded(), 64 * 1024))
            zip.getInputStream(entry).use { input -> copyBounded(input, payload, maxPayloadBytes) }
            return decodePayload(payload.toByteArray())
        }
    }

    private fun encodePayload(packageValue: CompatibilityRecipePackage): ByteArray =
        ByteArrayOutputStream().also { bytes ->
            DataOutputStream(bytes).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(FORMAT_VERSION)
                val recipe = packageValue.recipe
                output.writeUTF(recipe.adapterId)
                output.writeInt(recipe.schemaVersion)
                output.writeInt(recipe.fingerprints.size)
                recipe.fingerprints.forEach { fingerprint ->
                    output.writeUTF(fingerprint.algorithm)
                    output.writeInt(fingerprint.values.size)
                    fingerprint.values.toSortedMap().forEach { (key, value) ->
                        output.writeUTF(key)
                        output.writeUTF(value)
                    }
                }
                output.writeUTF(recipe.runtimeId)
                output.writeNullableUtf(recipe.runtimeVersionConstraint)
                output.writeInt(recipe.operations.size)
                recipe.operations.forEach { operation ->
                    when (operation) {
                        is AdapterOperation.DisablePlugin -> {
                            output.writeByte(OP_DISABLE_PLUGIN)
                            output.writeUTF(operation.relativePath)
                        }
                        is AdapterOperation.SetRuntimeOption -> {
                            output.writeByte(OP_SET_RUNTIME_OPTION)
                            output.writeUTF(operation.key)
                            output.writeUTF(operation.value)
                        }
                        is AdapterOperation.AddLaunchArgument -> {
                            output.writeByte(OP_ADD_LAUNCH_ARGUMENT)
                            output.writeUTF(operation.value)
                        }
                        is AdapterOperation.MapSavePath -> {
                            output.writeByte(OP_MAP_SAVE_PATH)
                            output.writeUTF(operation.relativePath)
                        }
                    }
                }
                output.writeNullableUtf(recipe.inputProfileId)
                output.writeStrings(recipe.savePaths)
                output.writeNullableUtf(recipe.fallbackRuntimeId)
                output.writeUTF(packageValue.signature.keyId)
                output.writeUTF(packageValue.signature.algorithm)
                output.writeUTF(packageValue.signature.valueBase64)
            }
        }.toByteArray()

    private fun decodePayload(payload: ByteArray): CompatibilityRecipePackage =
        DataInputStream(ByteArrayInputStream(payload)).use { input ->
            if (input.readInt() != MAGIC) throw IOException("invalid compatibility recipe package magic")
            if (input.readInt() != FORMAT_VERSION) throw IOException("unsupported compatibility recipe package format")
            val adapterId = input.readUtf("adapterId", MAX_IDENTIFIER_LENGTH)
            val schemaVersion = input.readInt()
            val fingerprints = List(input.readCount("fingerprints", MAX_FINGERPRINTS)) {
                val algorithm = input.readUtf("fingerprint algorithm", MAX_ALGORITHM_LENGTH)
                val values = buildMap {
                    repeat(input.readCount("fingerprint values", MAX_FINGERPRINT_VALUES)) {
                        put(
                            input.readUtf("fingerprint key", MAX_FINGERPRINT_KEY_LENGTH),
                            input.readUtf("fingerprint value", SHA256_LENGTH),
                        )
                    }
                }
                GameFingerprint(algorithm, values)
            }
            val runtimeId = input.readUtf("runtimeId", MAX_IDENTIFIER_LENGTH)
            val runtimeVersionConstraint = input.readNullableUtf("runtime version constraint", MAX_CONSTRAINT_LENGTH)
            val operations = List(input.readCount("operations", MAX_OPERATIONS)) {
                when (input.readUnsignedByte()) {
                    OP_DISABLE_PLUGIN -> AdapterOperation.DisablePlugin(
                        input.readUtf("disabled plugin path", MAX_PATH_LENGTH),
                    )
                    OP_SET_RUNTIME_OPTION -> AdapterOperation.SetRuntimeOption(
                        input.readUtf("runtime option key", MAX_OPTION_KEY_LENGTH),
                        input.readUtf("runtime option value", MAX_OPTION_VALUE_LENGTH),
                    )
                    OP_ADD_LAUNCH_ARGUMENT -> AdapterOperation.AddLaunchArgument(
                        input.readUtf("launch argument", MAX_ARGUMENT_LENGTH),
                    )
                    OP_MAP_SAVE_PATH -> AdapterOperation.MapSavePath(
                        input.readUtf("save path", MAX_PATH_LENGTH),
                    )
                    else -> throw IOException("unsupported compatibility recipe operation")
                }
            }
            val inputProfileId = input.readNullableUtf("input profile", MAX_IDENTIFIER_LENGTH)
            val savePaths = input.readStrings("save paths", MAX_SAVE_PATHS, MAX_PATH_LENGTH)
            val fallbackRuntimeId = input.readNullableUtf("fallback runtime ID", MAX_IDENTIFIER_LENGTH)
            val signature = ManifestSignature(
                keyId = input.readUtf("signature key ID", MAX_IDENTIFIER_LENGTH),
                algorithm = input.readUtf("signature algorithm", MAX_ALGORITHM_LENGTH),
                valueBase64 = input.readUtf("signature value", MAX_SIGNATURE_LENGTH),
            )
            if (input.read() != -1) throw IOException("compatibility recipe package has trailing data")
            CompatibilityRecipePackage(
                recipe = CompatibilityRecipe(
                    adapterId = adapterId,
                    schemaVersion = schemaVersion,
                    fingerprints = fingerprints,
                    runtimeId = runtimeId,
                    runtimeVersionConstraint = runtimeVersionConstraint,
                    operations = operations,
                    inputProfileId = inputProfileId,
                    savePaths = savePaths,
                    fallbackRuntimeId = fallbackRuntimeId,
                ),
                signature = signature,
            )
        }

    private fun DataOutputStream.writeNullableUtf(value: String?) {
        writeBoolean(value != null)
        value?.let(::writeUTF)
    }

    private fun DataOutputStream.writeStrings(values: Collection<String>) {
        writeInt(values.size)
        values.forEach(::writeUTF)
    }

    private fun DataInputStream.readNullableUtf(label: String, maxLength: Int): String? =
        if (readBoolean()) readUtf(label, maxLength) else null

    private fun DataInputStream.readStrings(label: String, maxCount: Int, maxLength: Int): List<String> =
        List(readCount(label, maxCount)) { readUtf(label, maxLength) }

    private fun DataInputStream.readCount(label: String, max: Int): Int {
        val count = readInt()
        if (count !in 0..max) throw IOException("invalid $label count")
        return count
    }

    private fun DataInputStream.readUtf(label: String, maxLength: Int): String {
        val value = readUTF()
        if (value.length > maxLength || '\u0000' in value) throw IOException("invalid $label")
        return value
    }

    private fun copyBounded(input: InputStream, output: ByteArrayOutputStream, limit: Long) {
        var copied = 0L
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return
            if (read == 0) continue
            copied = try {
                Math.addExact(copied, read.toLong())
            } catch (_: ArithmeticException) {
                throw IOException("compatibility recipe payload size overflow")
            }
            if (copied > limit) throw IOException("compatibility recipe payload exceeds the configured size limit")
            output.write(buffer, 0, read)
        }
    }

    private fun Long.toIntBounded(): Int =
        coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    private const val MAGIC = 0x41505243
    private const val FORMAT_VERSION = 1
    private const val OP_DISABLE_PLUGIN = 1
    private const val OP_SET_RUNTIME_OPTION = 2
    private const val OP_ADD_LAUNCH_ARGUMENT = 3
    private const val OP_MAP_SAVE_PATH = 4
    private const val MAX_IDENTIFIER_LENGTH = 128
    private const val MAX_ALGORITHM_LENGTH = 64
    private const val MAX_FINGERPRINT_KEY_LENGTH = 512
    private const val SHA256_LENGTH = 64
    private const val MAX_CONSTRAINT_LENGTH = 128
    private const val MAX_FINGERPRINTS = 32
    private const val MAX_FINGERPRINT_VALUES = 64
    private const val MAX_OPERATIONS = 128
    private const val MAX_OPTION_KEY_LENGTH = 128
    private const val MAX_OPTION_VALUE_LENGTH = 4_096
    private const val MAX_ARGUMENT_LENGTH = 1_024
    private const val MAX_PATH_LENGTH = 4_096
    private const val MAX_SAVE_PATHS = 512
    private const val MAX_SIGNATURE_LENGTH = 192
}

/** Atomically stores only recipes that passed schema and signature verification. */
class TrustedCompatibilityRecipeStore(
    storeRoot: Path,
    private val verifier: SignedManifestVerifier,
    private val maxPackageBytes: Long = CompatibilityRecipePackageCodec.DEFAULT_MAX_PACKAGE_BYTES,
) {
    private val root = storeRoot.toAbsolutePath().normalize()

    init {
        require(maxPackageBytes > 0)
        Files.createDirectories(root)
    }

    fun install(input: InputStream): CompatibilityRecipeInstallResult {
        val staging = Files.createTempFile(root, ".recipe-package-", ".staging")
        return try {
            copyBounded(input, staging, maxPackageBytes)
            val packageValue = CompatibilityRecipePackageCodec.read(staging, maxPackageBytes)
            val verification = verifier.verifyRecipe(packageValue.recipe, packageValue.signature)
            if (!verification.trusted) return CompatibilityRecipeInstallResult(verification)
            val digest = recipeDigest(packageValue.recipe)
            val versionDirectory = versionDirectory(packageValue.recipe.adapterId, digest)
            Files.createDirectories(versionDirectory)
            val packagePath = versionDirectory.resolve(PACKAGE_FILE)
            if (!isRegularFile(packagePath)) {
                val stagedPackage = versionDirectory.resolve(".$PACKAGE_FILE.staging-${UUID.randomUUID()}")
                try {
                    CompatibilityRecipePackageCodec.write(stagedPackage, packageValue)
                    moveIntoPlace(stagedPackage, packagePath)
                } finally {
                    Files.deleteIfExists(stagedPackage)
                }
            }
            writeActive(packageValue.recipe.adapterId, digest)
            CompatibilityRecipeInstallResult(
                verification,
                InstalledCompatibilityRecipe(packagePath, packageValue.recipe, packageValue.signature, digest, verification),
            )
        } catch (error: IOException) {
            CompatibilityRecipeInstallResult(invalid("compatibility recipe package is invalid: ${error.message ?: "read failed"}"))
        } catch (error: RuntimeException) {
            CompatibilityRecipeInstallResult(invalid("compatibility recipe package is invalid: ${error.message ?: "read failed"}"))
        } finally {
            Files.deleteIfExists(staging)
        }
    }

    fun listActiveVerified(): List<InstalledCompatibilityRecipe> =
        listAdapterIds().mapNotNull { adapterId ->
            runCatching {
                val digest = readActiveDigest(adapterId) ?: return@runCatching null
                load(adapterId, digest)
            }.getOrNull()
        }.filterNotNull().sortedBy { it.recipe.adapterId }

    fun listVersions(adapterId: String): List<InstalledCompatibilityRecipe> {
        require(ID.matches(adapterId)) { "invalid adapter ID" }
        val directory = root.resolve(adapterId).normalize()
        if (!isRegularDirectory(directory)) return emptyList()
        return Files.list(directory).use { stream ->
            stream.filter { path -> isRegularDirectory(path) && BUILD_ID.matches(path.fileName.toString()) }
                .toList()
                .mapNotNull { path -> runCatching { load(adapterId, path.fileName.toString()) }.getOrNull() }
                .sortedBy(InstalledCompatibilityRecipe::recipeDigest)
        }
    }

    fun rollback(adapterId: String, recipeDigest: String): Boolean {
        val installed = runCatching { load(adapterId, recipeDigest) }.getOrNull() ?: return false
        writeActive(installed.recipe.adapterId, installed.recipeDigest)
        return true
    }

    private fun load(adapterId: String, digest: String): InstalledCompatibilityRecipe? {
        require(ID.matches(adapterId)) { "invalid adapter ID" }
        require(BUILD_ID.matches(digest)) { "invalid recipe digest" }
        val packagePath = versionDirectory(adapterId, digest).resolve(PACKAGE_FILE)
        if (!isRegularFile(packagePath)) return null
        val packageValue = CompatibilityRecipePackageCodec.read(packagePath, maxPackageBytes)
        if (packageValue.recipe.adapterId != adapterId || recipeDigest(packageValue.recipe) != digest) return null
        val verification = verifier.verifyRecipe(packageValue.recipe, packageValue.signature)
        if (!verification.trusted) return null
        return InstalledCompatibilityRecipe(packagePath, packageValue.recipe, packageValue.signature, digest, verification)
    }

    private fun listAdapterIds(): List<String> {
        if (!isRegularDirectory(root)) return emptyList()
        return Files.list(root).use { stream ->
            stream.filter { path -> isRegularDirectory(path) && ID.matches(path.fileName.toString()) }
                .map(Path::getFileName)
                .map(Path::toString)
                .sorted()
                .toList()
        }
    }

    private fun readActiveDigest(adapterId: String): String? {
        val marker = root.resolve(adapterId).resolve(ACTIVE_FILE).normalize()
        if (!isRegularFile(marker) || Files.size(marker) > MAX_ACTIVE_BYTES) return null
        val digest = Files.readString(marker, Charsets.US_ASCII).trim()
        return digest.takeIf(BUILD_ID::matches)
    }

    private fun writeActive(adapterId: String, digest: String) {
        val directory = root.resolve(adapterId).normalize()
        Files.createDirectories(directory)
        val staging = directory.resolve(".$ACTIVE_FILE.staging-${UUID.randomUUID()}")
        try {
            Files.writeString(
                staging,
                digest,
                Charsets.US_ASCII,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE,
            )
            moveIntoPlace(staging, directory.resolve(ACTIVE_FILE))
        } finally {
            Files.deleteIfExists(staging)
        }
    }

    private fun versionDirectory(adapterId: String, digest: String): Path {
        require(ID.matches(adapterId)) { "invalid adapter ID" }
        require(BUILD_ID.matches(digest)) { "invalid recipe digest" }
        val directory = root.resolve(adapterId).resolve(digest).normalize()
        check(directory.startsWith(root) && directory != root)
        return directory
    }

    private fun moveIntoPlace(source: Path, target: Path) {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun isRegularDirectory(path: Path): Boolean =
        Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)

    private fun isRegularFile(path: Path): Boolean =
        Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)

    private fun copyBounded(input: InputStream, target: Path, limit: Long) {
        var copied = 0L
        Files.newOutputStream(target, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE).use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) return
                if (read == 0) continue
                copied = try {
                    Math.addExact(copied, read.toLong())
                } catch (_: ArithmeticException) {
                    throw IOException("compatibility recipe package size overflow")
                }
                if (copied > limit) throw IOException("compatibility recipe package exceeds the configured size limit")
                output.write(buffer, 0, read)
            }
        }
    }

    private fun recipeDigest(recipe: io.github.megajava505.androidport.detection.CompatibilityRecipe): String =
        MessageDigest.getInstance("SHA-256")
            .digest(ManifestCanonicalizer.recipe(recipe))
            .joinToString("") { byte -> "%02x".format(java.util.Locale.ROOT, byte) }

    private fun invalid(detail: String) = TrustVerification(TrustDecision.INVALID_DOCUMENT, detail = detail)

    private companion object {
        const val PACKAGE_FILE = "recipe-package-v1.aprecipe"
        const val ACTIVE_FILE = "active-v1.txt"
        const val MAX_ACTIVE_BYTES = 128L
        val ID = Regex("^[a-z0-9]+(?:[._-][a-z0-9]+)*$")
        val BUILD_ID = Regex("^[0-9a-f]{64}$")
    }
}
