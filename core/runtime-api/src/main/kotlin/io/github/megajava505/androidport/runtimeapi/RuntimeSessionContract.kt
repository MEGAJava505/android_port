package io.github.megajava505.androidport.runtimeapi

import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.detection.GuestArchitecture
import io.github.megajava505.androidport.detection.PathResult
import io.github.megajava505.androidport.detection.SafeRelativePath
import java.net.URI

const val RUNTIME_SESSION_PROTOCOL_VERSION = 1
const val RUNTIME_SERVICE_ACTION = "io.github.megajava505.androidport.runtimeipc.RUNTIME_SERVICE_V1"

enum class RuntimeSessionState(val wireValue: Int) {
    CREATED(0),
    PREPARING(1),
    READY(2),
    RUNNING(3),
    PAUSED(4),
    STOPPING(5),
    STOPPED(6),
    FAILED(7),
}

enum class RuntimeNetworkPolicy(val wireValue: String) {
    OFFLINE("offline"),
    ASK("ask"),
    ALLOW("allow"),
}

enum class DiagnosticSeverity(val wireValue: Int) {
    DEBUG(0),
    INFO(1),
    WARNING(2),
    ERROR(3),
    FATAL(4),
}

enum class SaveLocationKind(val wireValue: String) {
    FILE("file"),
    DIRECTORY("directory"),
    WEB_STORAGE("web-storage"),
    WINE_PREFIX("wine-prefix"),
}

data class RuntimeProbeRequest(
    val protocolVersion: Int,
    val engine: EngineKind,
    val architecture: GuestArchitecture,
    val fingerprint: GameFingerprint,
    val indexedFiles: Int,
    val compatibilityRecipeId: String? = null,
)

data class RuntimeProbeResult(
    val protocolVersion: Int,
    val supported: Boolean,
    val score: Int,
    val reasonCodes: List<String>,
    val requiredRecipeId: String? = null,
)

data class RuntimeServiceDescriptor(
    val protocolVersion: Int,
    val runtimeId: String,
    val runtimeVersion: String,
)

data class RuntimeCompatibilityOverlay(
    val adapterId: String,
    val recipeDigest: String,
    val disabledPluginPaths: List<String> = emptyList(),
    val savePaths: List<String> = emptyList(),
)

data class RuntimeLaunchRequest(
    val protocolVersion: Int,
    val gameId: String,
    val fingerprint: GameFingerprint,
    val contentUri: String,
    val entryPoint: String,
    val inputProfileId: String? = null,
    val networkPolicy: RuntimeNetworkPolicy = RuntimeNetworkPolicy.OFFLINE,
    val runtimeOptions: Map<String, String> = emptyMap(),
    val launchArguments: List<String> = emptyList(),
    val compatibilityOverlay: RuntimeCompatibilityOverlay? = null,
)

data class RuntimeSessionSnapshot(
    val protocolVersion: Int,
    val sessionId: String,
    val state: RuntimeSessionState,
    val startedAtEpochMillis: Long? = null,
    val exitCode: Int? = null,
    val failureCode: String? = null,
)

data class RuntimeDiagnostic(
    val protocolVersion: Int,
    val sessionId: String,
    val sequence: Long,
    val timestampEpochMillis: Long,
    val severity: DiagnosticSeverity,
    val code: String,
    val message: String,
    val fields: Map<String, String> = emptyMap(),
)

data class RuntimeSaveLocation(
    val kind: SaveLocationKind,
    val relativePath: String,
    val writable: Boolean,
)

data class RuntimeSaveLocations(
    val protocolVersion: Int,
    val sessionId: String,
    val locations: List<RuntimeSaveLocation>,
)

data class SessionContractViolation(
    val path: String,
    val code: String,
    val detail: String,
)

object RuntimeSessionContractValidator {
    private val identifier = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
    private val optionKey = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
    private val fingerprintKey = Regex("^[A-Za-z0-9][A-Za-z0-9._:/-]{0,511}$")
    private val fingerprintAlgorithm = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")
    private val fingerprintValue = Regex("^[0-9a-f]{64}$")
    private val allowedContentSchemes = setOf("content", "android-port")

    fun validate(request: RuntimeLaunchRequest): List<SessionContractViolation> = buildList {
        validateProtocol(request.protocolVersion)
        validateIdentifier("gameId", request.gameId)
        validateFingerprint("fingerprint", request.fingerprint)
        val uri = runCatching { URI(request.contentUri) }.getOrNull()
        if (uri == null || uri.scheme !in allowedContentSchemes || uri.schemeSpecificPart.isNullOrBlank()) {
            add("contentUri", "unsafe-uri", "only content or android-port URIs are accepted")
        }
        validateRelativePath("entryPoint", request.entryPoint)
        request.inputProfileId?.let { validateIdentifier("inputProfileId", it) }
        if (request.runtimeOptions.size > MAX_OPTIONS) {
            add("runtimeOptions", "too-many", "at most $MAX_OPTIONS options are allowed")
        }
        request.runtimeOptions.forEach { (key, value) ->
            if (!optionKey.matches(key)) add("runtimeOptions", "invalid-key", key)
            validateText("runtimeOptions.$key", value, MAX_OPTION_VALUE_LENGTH, allowBlank = true)
        }
        if (request.launchArguments.size > MAX_ARGUMENTS) {
            add("launchArguments", "too-many", "at most $MAX_ARGUMENTS arguments are allowed")
        }
        request.launchArguments.forEachIndexed { index, value ->
            validateText("launchArguments[$index]", value, MAX_ARGUMENT_LENGTH, allowBlank = false)
        }
        request.compatibilityOverlay?.let { overlay ->
            validate(overlay).forEach { violation ->
                add("compatibilityOverlay.${violation.path}", violation.code, violation.detail)
            }
        }
    }

    fun validate(overlay: RuntimeCompatibilityOverlay): List<SessionContractViolation> = buildList {
        validateIdentifier("adapterId", overlay.adapterId)
        if (!fingerprintValue.matches(overlay.recipeDigest)) {
            add("recipeDigest", "invalid-value", "expected a lowercase SHA-256 value")
        }
        if (overlay.disabledPluginPaths.size > MAX_OVERLAY_PATHS) {
            add("disabledPluginPaths", "too-many", "at most $MAX_OVERLAY_PATHS paths are allowed")
        }
        overlay.disabledPluginPaths.forEachIndexed { index, path ->
            validateRelativePath("disabledPluginPaths[$index]", path)
        }
        if (overlay.savePaths.size > MAX_OVERLAY_PATHS) {
            add("savePaths", "too-many", "at most $MAX_OVERLAY_PATHS paths are allowed")
        }
        overlay.savePaths.forEachIndexed { index, path ->
            validateRelativePath("savePaths[$index]", path)
        }
    }

    fun validate(descriptor: RuntimeServiceDescriptor): List<SessionContractViolation> = buildList {
        validateProtocol(descriptor.protocolVersion)
        validateIdentifier("runtimeId", descriptor.runtimeId)
        if (!semanticVersion.matches(descriptor.runtimeVersion)) {
            add("runtimeVersion", "invalid-version", "must be a semantic version")
        }
    }

    fun validate(request: RuntimeProbeRequest): List<SessionContractViolation> = buildList {
        validateProtocol(request.protocolVersion)
        validateFingerprint("fingerprint", request.fingerprint)
        if (request.indexedFiles !in 0..MAX_INDEXED_FILES) {
            add("indexedFiles", "invalid-count", "must be between 0 and $MAX_INDEXED_FILES")
        }
        request.compatibilityRecipeId?.let { validateIdentifier("compatibilityRecipeId", it) }
    }

    fun validate(result: RuntimeProbeResult): List<SessionContractViolation> = buildList {
        validateProtocol(result.protocolVersion)
        if (result.score !in 0..100) add("score", "invalid-score", "score must be between 0 and 100")
        if (result.reasonCodes.size > MAX_REASON_CODES) {
            add("reasonCodes", "too-many", "at most $MAX_REASON_CODES reason codes are allowed")
        }
        result.reasonCodes.forEachIndexed { index, code -> validateIdentifier("reasonCodes[$index]", code) }
        result.requiredRecipeId?.let { validateIdentifier("requiredRecipeId", it) }
        if (result.supported && result.score == 0) {
            add("score", "supported-score", "supported probes must have a positive score")
        }
        if (!result.supported && result.requiredRecipeId != null) {
            add("requiredRecipeId", "unsupported-recipe", "an unsupported probe cannot require a recipe")
        }
        if (!result.supported && result.score != 0) {
            add("score", "unsupported-score", "unsupported probes must use score 0")
        }
    }

    fun validate(snapshot: RuntimeSessionSnapshot): List<SessionContractViolation> = buildList {
        validateProtocol(snapshot.protocolVersion)
        validateIdentifier("sessionId", snapshot.sessionId)
        if (snapshot.startedAtEpochMillis != null && snapshot.startedAtEpochMillis < 0) {
            add("startedAtEpochMillis", "negative", "timestamp cannot be negative")
        }
        snapshot.failureCode?.let { validateIdentifier("failureCode", it) }
        if (snapshot.state == RuntimeSessionState.FAILED && snapshot.failureCode == null) {
            add("failureCode", "required", "failed sessions require a stable failure code")
        }
        if (snapshot.exitCode != null && snapshot.state !in setOf(RuntimeSessionState.STOPPED, RuntimeSessionState.FAILED)) {
            add("exitCode", "premature", "exit code is valid only after stop or failure")
        }
    }

    fun validate(diagnostic: RuntimeDiagnostic): List<SessionContractViolation> = buildList {
        validateProtocol(diagnostic.protocolVersion)
        validateIdentifier("sessionId", diagnostic.sessionId)
        if (diagnostic.sequence < 0) add("sequence", "negative", "sequence cannot be negative")
        if (diagnostic.timestampEpochMillis < 0) {
            add("timestampEpochMillis", "negative", "timestamp cannot be negative")
        }
        validateIdentifier("code", diagnostic.code)
        validateText("message", diagnostic.message, MAX_DIAGNOSTIC_MESSAGE_LENGTH, allowBlank = false)
        if (diagnostic.fields.size > MAX_DIAGNOSTIC_FIELDS) {
            add("fields", "too-many", "at most $MAX_DIAGNOSTIC_FIELDS fields are allowed")
        }
        diagnostic.fields.forEach { (key, value) ->
            if (!optionKey.matches(key)) add("fields", "invalid-key", key)
            validateText("fields.$key", value, MAX_DIAGNOSTIC_FIELD_LENGTH, allowBlank = true)
        }
    }

    fun validate(saveLocation: RuntimeSaveLocation): List<SessionContractViolation> = buildList {
        if (saveLocation.kind != SaveLocationKind.WEB_STORAGE) {
            validateRelativePath("relativePath", saveLocation.relativePath)
        } else {
            validateText("relativePath", saveLocation.relativePath, 128, allowBlank = false)
        }
    }

    fun validate(saveLocations: RuntimeSaveLocations): List<SessionContractViolation> = buildList {
        validateProtocol(saveLocations.protocolVersion)
        validateIdentifier("sessionId", saveLocations.sessionId)
        if (saveLocations.locations.size > MAX_SAVE_LOCATIONS) {
            add("locations", "too-many", "at most $MAX_SAVE_LOCATIONS locations are allowed")
        }
        saveLocations.locations.forEachIndexed { index, location ->
            validate(location).forEach { violation ->
                add("locations[$index].${violation.path}", violation.code, violation.detail)
            }
        }
    }

    private fun MutableList<SessionContractViolation>.validateProtocol(version: Int) {
        if (version != RUNTIME_SESSION_PROTOCOL_VERSION) {
            add("protocolVersion", "unsupported-version", "expected $RUNTIME_SESSION_PROTOCOL_VERSION")
        }
    }

    private fun MutableList<SessionContractViolation>.validateIdentifier(path: String, value: String) {
        if (!identifier.matches(value)) add(path, "invalid-id", "invalid identifier")
    }

    private fun MutableList<SessionContractViolation>.validateFingerprint(path: String, value: GameFingerprint) {
        if (!fingerprintAlgorithm.matches(value.algorithm)) {
            add("$path.algorithm", "invalid-algorithm", "invalid fingerprint algorithm")
        }
        if (value.values.isEmpty() || value.values.size > MAX_FINGERPRINT_VALUES) {
            add("$path.values", "invalid-count", "must contain 1 to $MAX_FINGERPRINT_VALUES values")
        }
        value.values.forEach { (key, fingerprint) ->
            if (!fingerprintKey.matches(key)) {
                add("$path.values", "invalid-key", key)
            }
            if (!fingerprintValue.matches(fingerprint)) {
                add("$path.values.$key", "invalid-value", "expected a lowercase SHA-256 value")
            }
        }
    }

    private fun MutableList<SessionContractViolation>.validateRelativePath(path: String, value: String) {
        when (val result = SafeRelativePath.normalize(value)) {
            is PathResult.Invalid -> add(path, "unsafe-path", result.reason)
            is PathResult.Valid -> if (result.path != value) {
                add(path, "non-canonical-path", "store a normalized relative path")
            }
        }
    }

    private fun MutableList<SessionContractViolation>.validateText(
        path: String,
        value: String,
        maxLength: Int,
        allowBlank: Boolean,
    ) {
        if ('\u0000' in value || value.length > maxLength || (!allowBlank && value.isBlank())) {
            add(path, "invalid-value", "invalid or oversized text value")
        }
    }

    private fun MutableList<SessionContractViolation>.add(path: String, code: String, detail: String) {
        add(SessionContractViolation(path, code, detail))
    }

    private const val MAX_OPTIONS = 64
    private const val MAX_ARGUMENTS = 128
    private const val MAX_OPTION_VALUE_LENGTH = 4_096
    private const val MAX_ARGUMENT_LENGTH = 1_024
    private const val MAX_DIAGNOSTIC_MESSAGE_LENGTH = 8_192
    private const val MAX_DIAGNOSTIC_FIELDS = 64
    private const val MAX_DIAGNOSTIC_FIELD_LENGTH = 4_096
    private const val MAX_FINGERPRINT_VALUES = 64
    private const val MAX_REASON_CODES = 64
    private const val MAX_INDEXED_FILES = 1_000_000
    private const val MAX_SAVE_LOCATIONS = 64
    private const val MAX_OVERLAY_PATHS = 128
    private val semanticVersion = Regex(
        "^[0-9]+\\.[0-9]+\\.[0-9]+(?:-[0-9A-Za-z.-]+)?(?:\\+[0-9A-Za-z.-]+)?$",
    )
}

object RuntimeSessionStateMachine {
    private val transitions = mapOf(
        RuntimeSessionState.CREATED to setOf(
            RuntimeSessionState.PREPARING,
            RuntimeSessionState.STOPPED,
            RuntimeSessionState.FAILED,
        ),
        RuntimeSessionState.PREPARING to setOf(
            RuntimeSessionState.READY,
            RuntimeSessionState.STOPPING,
            RuntimeSessionState.FAILED,
        ),
        RuntimeSessionState.READY to setOf(
            RuntimeSessionState.RUNNING,
            RuntimeSessionState.STOPPING,
            RuntimeSessionState.FAILED,
        ),
        RuntimeSessionState.RUNNING to setOf(
            RuntimeSessionState.PAUSED,
            RuntimeSessionState.STOPPING,
            RuntimeSessionState.FAILED,
        ),
        RuntimeSessionState.PAUSED to setOf(
            RuntimeSessionState.RUNNING,
            RuntimeSessionState.STOPPING,
            RuntimeSessionState.FAILED,
        ),
        RuntimeSessionState.STOPPING to setOf(RuntimeSessionState.STOPPED, RuntimeSessionState.FAILED),
        RuntimeSessionState.FAILED to setOf(RuntimeSessionState.STOPPING, RuntimeSessionState.STOPPED),
        RuntimeSessionState.STOPPED to emptySet(),
    )

    fun canTransition(from: RuntimeSessionState, to: RuntimeSessionState): Boolean =
        to in transitions.getValue(from)
}

object RuntimeIpcKeys {
    const val PROTOCOL_VERSION = "protocolVersion"
    const val RUNTIME_ID = "runtimeId"
    const val RUNTIME_VERSION = "runtimeVersion"
    const val ENGINE = "engine"
    const val GUEST_ARCHITECTURE = "guestArchitecture"
    const val INDEXED_FILES = "indexedFiles"
    const val COMPATIBILITY_RECIPE_ID = "compatibilityRecipeId"
    const val PROBE_SUPPORTED = "probeSupported"
    const val PROBE_SCORE = "probeScore"
    const val PROBE_REASON_CODES = "probeReasonCodes"
    const val REQUIRED_RECIPE_ID = "requiredRecipeId"
    const val SESSION_ID = "sessionId"
    const val GAME_ID = "gameId"
    const val CONTENT_URI = "contentUri"
    const val ENTRY_POINT = "entryPoint"
    const val FINGERPRINT_ALGORITHM = "fingerprintAlgorithm"
    const val FINGERPRINT_VALUES = "fingerprintValues"
    const val INPUT_PROFILE_ID = "inputProfileId"
    const val NETWORK_POLICY = "networkPolicy"
    const val RUNTIME_OPTIONS = "runtimeOptions"
    const val LAUNCH_ARGUMENTS = "launchArguments"
    const val COMPATIBILITY_OVERLAY = "compatibilityOverlay"
    const val COMPATIBILITY_ADAPTER_ID = "compatibilityAdapterId"
    const val COMPATIBILITY_RECIPE_DIGEST = "compatibilityRecipeDigest"
    const val COMPATIBILITY_DISABLED_PLUGIN_PATHS = "compatibilityDisabledPluginPaths"
    const val COMPATIBILITY_SAVE_PATHS = "compatibilitySavePaths"
    const val STATE = "state"
    const val STARTED_AT_EPOCH_MILLIS = "startedAtEpochMillis"
    const val EXIT_CODE = "exitCode"
    const val SAVE_LOCATIONS = "saveLocations"
    const val SAVE_KIND = "saveKind"
    const val SAVE_RELATIVE_PATH = "saveRelativePath"
    const val SAVE_WRITABLE = "saveWritable"
    const val FAILURE_CODE = "failureCode"
    const val DIAGNOSTIC_SEQUENCE = "diagnosticSequence"
    const val DIAGNOSTIC_SEVERITY = "diagnosticSeverity"
    const val DIAGNOSTIC_TIMESTAMP_EPOCH_MILLIS = "diagnosticTimestampEpochMillis"
    const val DIAGNOSTIC_CODE = "diagnosticCode"
    const val DIAGNOSTIC_MESSAGE = "diagnosticMessage"
    const val DIAGNOSTIC_FIELDS = "diagnosticFields"
}
