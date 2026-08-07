package io.github.megajava505.androidport.runtimeapi

import java.net.URI
import java.util.Base64

const val RUNTIME_CATALOG_SCHEMA_VERSION = 1
const val MAX_RUNTIME_CATALOG_ENTRIES = 128
const val MAX_RUNTIME_PACKAGE_BYTES = 2L shl 30

data class RuntimeCatalog(
    val schemaVersion: Int,
    val catalogId: String,
    val generatedAtEpochMillis: Long,
    val expiresAtEpochMillis: Long,
    val entries: List<RuntimeCatalogEntry>,
    val signature: ManifestSignature? = null,
)

data class RuntimeCatalogEntry(
    val runtimeId: String,
    val runtimeVersion: String,
    val packageSha256: String,
    val packageBytes: Long,
    val packageUrl: String,
    val releaseNotes: String? = null,
)

object RuntimeCatalogValidator {
    private val catalogId = Regex("^[a-z0-9]+(?:[._-][a-z0-9]+)*$")
    private val runtimeId = Regex("^[a-z0-9]+(?:[._-][a-z0-9]+)*$")
    private val semanticVersion = Regex("^[0-9]+\\.[0-9]+\\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?$")
    private val sha256 = Regex("^[0-9a-f]{64}$")

    fun validate(catalog: RuntimeCatalog): List<RuntimeCatalogViolation> = buildList {
        if (catalog.schemaVersion != RUNTIME_CATALOG_SCHEMA_VERSION) {
            add("schemaVersion", "unsupported-version", "expected $RUNTIME_CATALOG_SCHEMA_VERSION")
        }
        if (!catalogId.matches(catalog.catalogId) || catalog.catalogId.length > MAX_ID_LENGTH) {
            add("catalogId", "invalid-id", "catalog ID is not a safe identifier")
        }
        if (catalog.generatedAtEpochMillis < 0) {
            add("generatedAtEpochMillis", "invalid-timestamp", "timestamp cannot be negative")
        }
        if (catalog.expiresAtEpochMillis <= catalog.generatedAtEpochMillis) {
            add("expiresAtEpochMillis", "invalid-expiry", "expiry must be after generation")
        }
        if (catalog.entries.size !in 1..MAX_RUNTIME_CATALOG_ENTRIES) {
            add("entries", "invalid-count", "catalog must contain 1 to $MAX_RUNTIME_CATALOG_ENTRIES entries")
        }
        val seen = HashSet<RuntimeCatalogKey>()
        catalog.entries.forEachIndexed { index, entry ->
            val path = "entries[$index]"
            if (!runtimeId.matches(entry.runtimeId) || entry.runtimeId.length > MAX_ID_LENGTH) {
                add("$path.runtimeId", "invalid-id", "runtime ID is not safe")
            }
            if (!semanticVersion.matches(entry.runtimeVersion) || entry.runtimeVersion.length > MAX_VERSION_LENGTH) {
                add("$path.runtimeVersion", "invalid-version", "runtime version is not semantic")
            }
            if (!sha256.matches(entry.packageSha256)) {
                add("$path.packageSha256", "invalid-sha256", "package hash must be lowercase SHA-256")
            }
            if (entry.packageBytes !in 1..MAX_RUNTIME_PACKAGE_BYTES) {
                add("$path.packageBytes", "invalid-size", "package size is outside the bounded range")
            }
            validateUrl("$path.packageUrl", entry.packageUrl)?.let { violation -> add(violation) }
            entry.releaseNotes?.let { notes ->
                if (notes.length > MAX_RELEASE_NOTES_LENGTH || notes.any(Char::isISOControl)) {
                    add("$path.releaseNotes", "invalid-text", "release notes contain unsupported text")
                }
            }
            if (!seen.add(entry.runtimeId to entry.runtimeVersion)) {
                add(path, "duplicate", "runtime ID and version already appear in the catalog")
            }
        }
        catalog.signature?.let { signature ->
            if (!SIGNING_KEY_ID.matches(signature.keyId) || signature.keyId.length > MAX_ID_LENGTH) {
                add("signature.keyId", "invalid-key-id", "signing key ID is not safe")
            }
            if (signature.algorithm != MANIFEST_SIGNATURE_ALGORITHM) {
                add("signature.algorithm", "unsupported-algorithm", "only $MANIFEST_SIGNATURE_ALGORITHM is supported")
            }
            val decoded = runCatching { Base64.getDecoder().decode(signature.valueBase64) }.getOrNull()
            if (decoded == null || decoded.size !in MIN_SIGNATURE_BYTES..MAX_SIGNATURE_BYTES) {
                add("signature.valueBase64", "invalid-signature", "signature must be bounded DER data")
            }
        }
    }

    private fun MutableList<RuntimeCatalogViolation>.add(path: String, code: String, detail: String) {
        add(RuntimeCatalogViolation(path, code, detail))
    }

    private fun validateUrl(path: String, value: String): RuntimeCatalogViolation? {
        if (value.length !in 1..MAX_URL_LENGTH) {
            return RuntimeCatalogViolation(path, "invalid-url", "URL length is outside the bounded range")
        }
        val uri = runCatching { URI(value) }.getOrNull()
        if (uri?.scheme != "https" || uri.host.isNullOrBlank() || uri.userInfo != null || uri.fragment != null) {
            return RuntimeCatalogViolation(path, "invalid-url", "only absolute HTTPS URLs without credentials are allowed")
        }
        return null
    }

    private const val MAX_ID_LENGTH = 128
    private const val MAX_VERSION_LENGTH = 64
    private const val MAX_URL_LENGTH = 2_048
    private const val MAX_RELEASE_NOTES_LENGTH = 1_024
    private const val MIN_SIGNATURE_BYTES = 8
    private const val MAX_SIGNATURE_BYTES = 144
    private val SIGNING_KEY_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
}

data class RuntimeCatalogViolation(
    val path: String,
    val code: String,
    val detail: String,
)

private typealias RuntimeCatalogKey = Pair<String, String>
