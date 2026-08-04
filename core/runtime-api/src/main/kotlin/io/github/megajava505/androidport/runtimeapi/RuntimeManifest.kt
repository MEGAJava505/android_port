package io.github.megajava505.androidport.runtimeapi

import io.github.megajava505.androidport.detection.EngineKind
import java.util.Base64

const val RUNTIME_MANIFEST_SCHEMA_VERSION = 1
const val RUNTIME_PLUGIN_API_VERSION = 1
const val MANIFEST_SIGNATURE_ALGORITHM = "ECDSA_P256_SHA256"

enum class RuntimeKind(val wireValue: String) {
    SPECIALIZED("specialized"),
    WINDOWS_COMPATIBILITY("windows-compatibility"),
    STREAMING("streaming"),
}

enum class RuntimeAbi(val wireValue: String) {
    ARM64_V8A("arm64-v8a"),
    X86_64("x86_64"),
}

enum class RuntimeCapability(val wireValue: String) {
    LAUNCH("launch"),
    PAUSE("pause"),
    RESUME("resume"),
    SAVE_DISCOVERY("save-discovery"),
    DIAGNOSTICS("diagnostics"),
    INPUT_OVERLAY("input-overlay"),
    MANAGED_STORAGE("managed-storage"),
}

data class ManifestSignature(
    val keyId: String,
    val algorithm: String,
    val valueBase64: String,
)

data class RuntimeManifest(
    val schemaVersion: Int,
    val runtimeId: String,
    val displayName: String,
    val runtimeVersion: String,
    val pluginApiVersion: Int,
    val kind: RuntimeKind,
    val minAndroidApi: Int,
    val supportedAbis: Set<RuntimeAbi>,
    val supportedEngines: Set<EngineKind>,
    val entryPointService: String,
    val capabilities: Set<RuntimeCapability>,
    val nativePageSizes: Set<Int> = emptySet(),
    val artifactSha256: String,
    val signature: ManifestSignature? = null,
)

data class ManifestViolation(
    val path: String,
    val code: String,
    val detail: String,
)

object RuntimeManifestValidator {
    private val runtimeId = Regex("^[a-z0-9]+(?:[._-][a-z0-9]+)*$")
    private val semanticVersion = Regex("^[0-9]+\\.[0-9]+\\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?$")
    private val serviceName = Regex("^[A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)+$")
    private val sha256 = Regex("^[0-9a-f]{64}$")
    private val keyId = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
    private val allowedPageSizes = setOf(4_096, 16_384)

    fun validate(manifest: RuntimeManifest): List<ManifestViolation> = buildList {
        if (manifest.schemaVersion != RUNTIME_MANIFEST_SCHEMA_VERSION) {
            add("schemaVersion", "unsupported-version", "expected $RUNTIME_MANIFEST_SCHEMA_VERSION")
        }
        if (!runtimeId.matches(manifest.runtimeId) || manifest.runtimeId.length > 128) {
            add("runtimeId", "invalid-id", "use a lowercase dotted, dashed or underscored identifier")
        }
        if (manifest.displayName.isBlank() || manifest.displayName.length > 80) {
            add("displayName", "invalid-name", "must contain 1 to 80 characters")
        }
        if (!semanticVersion.matches(manifest.runtimeVersion)) {
            add("runtimeVersion", "invalid-version", "must be a semantic version")
        }
        if (manifest.pluginApiVersion != RUNTIME_PLUGIN_API_VERSION) {
            add("pluginApiVersion", "unsupported-version", "expected $RUNTIME_PLUGIN_API_VERSION")
        }
        if (manifest.minAndroidApi < 29) {
            add("minAndroidApi", "unsupported-api", "must be at least Android API 29")
        }
        if (manifest.supportedAbis.isEmpty()) {
            add("supportedAbis", "empty", "at least one ABI is required")
        }
        if (manifest.supportedEngines.isEmpty()) {
            add("supportedEngines", "empty", "at least one engine is required")
        }
        if (!serviceName.matches(manifest.entryPointService)) {
            add("entryPointService", "invalid-component", "must be a fully qualified service class")
        }
        if (RuntimeCapability.LAUNCH !in manifest.capabilities) {
            add("capabilities", "launch-required", "the launch capability is mandatory")
        }
        manifest.nativePageSizes
            .filterNot(allowedPageSizes::contains)
            .forEach { size -> add("nativePageSizes", "unsupported-page-size", "$size is not supported") }
        if (!sha256.matches(manifest.artifactSha256)) {
            add("artifactSha256", "invalid-sha256", "must be 64 lowercase hexadecimal characters")
        }
        manifest.signature?.let { signature ->
            if (!keyId.matches(signature.keyId)) {
                add("signature.keyId", "invalid-key-id", "invalid signing key identifier")
            }
            if (signature.algorithm != MANIFEST_SIGNATURE_ALGORITHM) {
                add(
                    "signature.algorithm",
                    "unsupported-algorithm",
                    "only $MANIFEST_SIGNATURE_ALGORITHM is defined by schema v1",
                )
            }
            val decoded = runCatching { Base64.getDecoder().decode(signature.valueBase64) }.getOrNull()
            if (decoded == null || decoded.size !in MIN_ECDSA_SIGNATURE_BYTES..MAX_ECDSA_SIGNATURE_BYTES) {
                add("signature.valueBase64", "invalid-signature", "must encode a bounded DER ECDSA signature")
            }
        }
    }

    private fun MutableList<ManifestViolation>.add(path: String, code: String, detail: String) {
        add(ManifestViolation(path, code, detail))
    }

    private const val MIN_ECDSA_SIGNATURE_BYTES = 8
    private const val MAX_ECDSA_SIGNATURE_BYTES = 144
}
