package io.github.megajava505.androidport.runtimeipc

import android.os.Bundle
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.detection.GuestArchitecture
import io.github.megajava505.androidport.runtimeapi.DiagnosticSeverity
import io.github.megajava505.androidport.runtimeapi.RuntimeDiagnostic
import io.github.megajava505.androidport.runtimeapi.RuntimeIpcKeys
import io.github.megajava505.androidport.runtimeapi.RuntimeLaunchRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeCompatibilityOverlay
import io.github.megajava505.androidport.runtimeapi.RuntimeNetworkPolicy
import io.github.megajava505.androidport.runtimeapi.RuntimeProbeRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeProbeResult
import io.github.megajava505.androidport.runtimeapi.RuntimeServiceDescriptor
import io.github.megajava505.androidport.runtimeapi.RuntimeSaveLocation
import io.github.megajava505.androidport.runtimeapi.RuntimeSaveLocations
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionContractValidator
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionSnapshot
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionState
import io.github.megajava505.androidport.runtimeapi.SaveLocationKind
import java.util.Locale

/** Converts bounded platform-independent protocol values to and from Android Bundles. */
@Suppress("DEPRECATION")
object RuntimeBundleCodec {
    fun encode(request: RuntimeLaunchRequest): Bundle {
        val violations = RuntimeSessionContractValidator.validate(request)
        require(violations.isEmpty()) {
            violations.joinToString(limit = 4) { "${it.path}:${it.code}" }
        }
        return Bundle().apply {
            putInt(RuntimeIpcKeys.PROTOCOL_VERSION, request.protocolVersion)
            putString(RuntimeIpcKeys.GAME_ID, request.gameId)
            putString(RuntimeIpcKeys.CONTENT_URI, request.contentUri)
            putString(RuntimeIpcKeys.ENTRY_POINT, request.entryPoint)
            putString(RuntimeIpcKeys.FINGERPRINT_ALGORITHM, request.fingerprint.algorithm)
            putBundle(RuntimeIpcKeys.FINGERPRINT_VALUES, stringMap(request.fingerprint.values))
            request.inputProfileId?.let { putString(RuntimeIpcKeys.INPUT_PROFILE_ID, it) }
            putString(RuntimeIpcKeys.NETWORK_POLICY, request.networkPolicy.wireValue)
            putBundle(RuntimeIpcKeys.RUNTIME_OPTIONS, stringMap(request.runtimeOptions))
            putStringArrayList(RuntimeIpcKeys.LAUNCH_ARGUMENTS, ArrayList(request.launchArguments))
            request.compatibilityOverlay?.let { putBundle(RuntimeIpcKeys.COMPATIBILITY_OVERLAY, encodeCompatibilityOverlay(it)) }
        }
    }

    fun decodeLaunchRequest(bundle: Bundle): RuntimeLaunchRequest? = runCatching {
        if (!bundle.hasOnly(LAUNCH_KEYS) || bundle.size() !in REQUIRED_LAUNCH_KEYS..LAUNCH_KEYS.size) return null
        val fingerprintValues = bundle.requiredBundle(RuntimeIpcKeys.FINGERPRINT_VALUES)
            ?.toStringMap(MAX_FINGERPRINT_VALUES) ?: return null
        val runtimeOptions = bundle.requiredBundle(RuntimeIpcKeys.RUNTIME_OPTIONS)
            ?.toStringMap(MAX_RUNTIME_OPTIONS) ?: return null
        val arguments = bundle.requiredStringList(RuntimeIpcKeys.LAUNCH_ARGUMENTS, MAX_LAUNCH_ARGUMENTS) ?: return null
        val inputProfile = bundle.optionalString(RuntimeIpcKeys.INPUT_PROFILE_ID)
        if (!inputProfile.valid) return null
        val overlay = bundle.optionalBundle(RuntimeIpcKeys.COMPATIBILITY_OVERLAY)
        if (!overlay.valid) return null
        val compatibilityOverlay = overlay.value?.let { decodeCompatibilityOverlay(it) ?: return null }
        val networkValue = bundle.requiredString(RuntimeIpcKeys.NETWORK_POLICY) ?: return null
        val request = RuntimeLaunchRequest(
            protocolVersion = bundle.requiredInt(RuntimeIpcKeys.PROTOCOL_VERSION) ?: return null,
            gameId = bundle.requiredString(RuntimeIpcKeys.GAME_ID) ?: return null,
            fingerprint = GameFingerprint(
                algorithm = bundle.requiredString(RuntimeIpcKeys.FINGERPRINT_ALGORITHM) ?: return null,
                values = fingerprintValues,
            ),
            contentUri = bundle.requiredString(RuntimeIpcKeys.CONTENT_URI) ?: return null,
            entryPoint = bundle.requiredString(RuntimeIpcKeys.ENTRY_POINT) ?: return null,
            inputProfileId = inputProfile.value,
            networkPolicy = RuntimeNetworkPolicy.entries.firstOrNull { it.wireValue == networkValue } ?: return null,
            runtimeOptions = runtimeOptions,
            launchArguments = arguments,
            compatibilityOverlay = compatibilityOverlay,
        )
        request.takeIf { RuntimeSessionContractValidator.validate(it).isEmpty() }
    }.getOrNull()

    fun encode(descriptor: RuntimeServiceDescriptor): Bundle {
        require(RuntimeSessionContractValidator.validate(descriptor).isEmpty())
        return Bundle(3).apply {
            putInt(RuntimeIpcKeys.PROTOCOL_VERSION, descriptor.protocolVersion)
            putString(RuntimeIpcKeys.RUNTIME_ID, descriptor.runtimeId)
            putString(RuntimeIpcKeys.RUNTIME_VERSION, descriptor.runtimeVersion)
        }
    }

    fun encode(request: RuntimeProbeRequest): Bundle {
        require(RuntimeSessionContractValidator.validate(request).isEmpty())
        return Bundle(PROBE_REQUEST_KEYS.size).apply {
            putInt(RuntimeIpcKeys.PROTOCOL_VERSION, request.protocolVersion)
            putString(RuntimeIpcKeys.ENGINE, request.engine.toWireValue())
            putString(RuntimeIpcKeys.GUEST_ARCHITECTURE, request.architecture.toWireValue())
            putString(RuntimeIpcKeys.FINGERPRINT_ALGORITHM, request.fingerprint.algorithm)
            putBundle(RuntimeIpcKeys.FINGERPRINT_VALUES, stringMap(request.fingerprint.values))
            putInt(RuntimeIpcKeys.INDEXED_FILES, request.indexedFiles)
            request.compatibilityRecipeId?.let { putString(RuntimeIpcKeys.COMPATIBILITY_RECIPE_ID, it) }
        }
    }

    fun encode(result: RuntimeProbeResult): Bundle {
        require(RuntimeSessionContractValidator.validate(result).isEmpty())
        return Bundle().apply {
            putInt(RuntimeIpcKeys.PROTOCOL_VERSION, result.protocolVersion)
            putBoolean(RuntimeIpcKeys.PROBE_SUPPORTED, result.supported)
            putInt(RuntimeIpcKeys.PROBE_SCORE, result.score)
            putStringArrayList(RuntimeIpcKeys.PROBE_REASON_CODES, ArrayList(result.reasonCodes))
            result.requiredRecipeId?.let { putString(RuntimeIpcKeys.REQUIRED_RECIPE_ID, it) }
        }
    }

    fun encode(snapshot: RuntimeSessionSnapshot): Bundle {
        require(RuntimeSessionContractValidator.validate(snapshot).isEmpty())
        return Bundle().apply {
            putInt(RuntimeIpcKeys.PROTOCOL_VERSION, snapshot.protocolVersion)
            putString(RuntimeIpcKeys.SESSION_ID, snapshot.sessionId)
            putInt(RuntimeIpcKeys.STATE, snapshot.state.wireValue)
            snapshot.startedAtEpochMillis?.let { putLong(RuntimeIpcKeys.STARTED_AT_EPOCH_MILLIS, it) }
            snapshot.exitCode?.let { putInt(RuntimeIpcKeys.EXIT_CODE, it) }
            snapshot.failureCode?.let { putString(RuntimeIpcKeys.FAILURE_CODE, it) }
        }
    }

    fun encode(diagnostic: RuntimeDiagnostic): Bundle {
        require(RuntimeSessionContractValidator.validate(diagnostic).isEmpty())
        return Bundle().apply {
            putInt(RuntimeIpcKeys.PROTOCOL_VERSION, diagnostic.protocolVersion)
            putString(RuntimeIpcKeys.SESSION_ID, diagnostic.sessionId)
            putLong(RuntimeIpcKeys.DIAGNOSTIC_SEQUENCE, diagnostic.sequence)
            putLong(RuntimeIpcKeys.DIAGNOSTIC_TIMESTAMP_EPOCH_MILLIS, diagnostic.timestampEpochMillis)
            putInt(RuntimeIpcKeys.DIAGNOSTIC_SEVERITY, diagnostic.severity.wireValue)
            putString(RuntimeIpcKeys.DIAGNOSTIC_CODE, diagnostic.code)
            putString(RuntimeIpcKeys.DIAGNOSTIC_MESSAGE, diagnostic.message)
            if (diagnostic.fields.isNotEmpty()) {
                putBundle(RuntimeIpcKeys.DIAGNOSTIC_FIELDS, stringMap(diagnostic.fields))
            }
        }
    }

    fun encode(saveLocations: RuntimeSaveLocations): Bundle {
        require(RuntimeSessionContractValidator.validate(saveLocations).isEmpty())
        val encoded = ArrayList<Bundle>(saveLocations.locations.size)
        saveLocations.locations.forEach { location ->
            encoded += Bundle(3).apply {
                putString(RuntimeIpcKeys.SAVE_KIND, location.kind.wireValue)
                putString(RuntimeIpcKeys.SAVE_RELATIVE_PATH, location.relativePath)
                putBoolean(RuntimeIpcKeys.SAVE_WRITABLE, location.writable)
            }
        }
        return Bundle(3).apply {
            putInt(RuntimeIpcKeys.PROTOCOL_VERSION, saveLocations.protocolVersion)
            putString(RuntimeIpcKeys.SESSION_ID, saveLocations.sessionId)
            putParcelableArrayList(RuntimeIpcKeys.SAVE_LOCATIONS, encoded)
        }
    }

    fun decodeDescriptor(bundle: Bundle): RuntimeServiceDescriptor? = runCatching {
        if (!bundle.hasOnly(DESCRIPTOR_KEYS) || bundle.size() != DESCRIPTOR_KEYS.size) return null
        val descriptor = RuntimeServiceDescriptor(
            protocolVersion = bundle.requiredInt(RuntimeIpcKeys.PROTOCOL_VERSION) ?: return null,
            runtimeId = bundle.requiredString(RuntimeIpcKeys.RUNTIME_ID) ?: return null,
            runtimeVersion = bundle.requiredString(RuntimeIpcKeys.RUNTIME_VERSION) ?: return null,
        )
        descriptor.takeIf { RuntimeSessionContractValidator.validate(it).isEmpty() }
    }.getOrNull()

    fun decodeProbeRequest(bundle: Bundle): RuntimeProbeRequest? = runCatching {
        if (!bundle.hasOnly(PROBE_REQUEST_KEYS) || bundle.size() !in 6..PROBE_REQUEST_KEYS.size) return null
        val fingerprintValues = bundle.requiredBundle(RuntimeIpcKeys.FINGERPRINT_VALUES)
            ?.toStringMap(MAX_FINGERPRINT_VALUES) ?: return null
        val engineValue = bundle.requiredString(RuntimeIpcKeys.ENGINE) ?: return null
        val architectureValue = bundle.requiredString(RuntimeIpcKeys.GUEST_ARCHITECTURE) ?: return null
        val recipeId = bundle.optionalString(RuntimeIpcKeys.COMPATIBILITY_RECIPE_ID)
        if (!recipeId.valid) return null
        val request = RuntimeProbeRequest(
            protocolVersion = bundle.requiredInt(RuntimeIpcKeys.PROTOCOL_VERSION) ?: return null,
            engine = EngineKind.entries.firstOrNull { it.toWireValue() == engineValue } ?: return null,
            architecture = GuestArchitecture.entries.firstOrNull {
                it.toWireValue() == architectureValue
            } ?: return null,
            fingerprint = GameFingerprint(
                algorithm = bundle.requiredString(RuntimeIpcKeys.FINGERPRINT_ALGORITHM) ?: return null,
                values = fingerprintValues,
            ),
            indexedFiles = bundle.requiredInt(RuntimeIpcKeys.INDEXED_FILES) ?: return null,
            compatibilityRecipeId = recipeId.value,
        )
        request.takeIf { RuntimeSessionContractValidator.validate(it).isEmpty() }
    }.getOrNull()

    fun decodeProbeResult(bundle: Bundle): RuntimeProbeResult? = runCatching {
        if (!bundle.hasOnly(PROBE_RESULT_KEYS) || bundle.size() !in 4..PROBE_RESULT_KEYS.size) return null
        val reasonCodes = bundle.requiredStringList(RuntimeIpcKeys.PROBE_REASON_CODES, MAX_PROBE_REASON_CODES)
            ?: return null
        val requiredRecipe = bundle.optionalString(RuntimeIpcKeys.REQUIRED_RECIPE_ID)
        if (!requiredRecipe.valid) return null
        val result = RuntimeProbeResult(
            protocolVersion = bundle.requiredInt(RuntimeIpcKeys.PROTOCOL_VERSION) ?: return null,
            supported = bundle.requiredBoolean(RuntimeIpcKeys.PROBE_SUPPORTED) ?: return null,
            score = bundle.requiredInt(RuntimeIpcKeys.PROBE_SCORE) ?: return null,
            reasonCodes = reasonCodes,
            requiredRecipeId = requiredRecipe.value,
        )
        result.takeIf { RuntimeSessionContractValidator.validate(it).isEmpty() }
    }.getOrNull()

    fun decodeSnapshot(bundle: Bundle): RuntimeSessionSnapshot? = runCatching {
        if (!bundle.hasOnly(SNAPSHOT_KEYS) || bundle.size() !in 3..SNAPSHOT_KEYS.size) return null
        val stateValue = bundle.requiredInt(RuntimeIpcKeys.STATE) ?: return null
        val startedAt = bundle.optionalLong(RuntimeIpcKeys.STARTED_AT_EPOCH_MILLIS)
        val exitCode = bundle.optionalInt(RuntimeIpcKeys.EXIT_CODE)
        val failureCode = bundle.optionalString(RuntimeIpcKeys.FAILURE_CODE)
        if (!startedAt.valid || !exitCode.valid || !failureCode.valid) return null
        val snapshot = RuntimeSessionSnapshot(
            protocolVersion = bundle.requiredInt(RuntimeIpcKeys.PROTOCOL_VERSION) ?: return null,
            sessionId = bundle.requiredString(RuntimeIpcKeys.SESSION_ID) ?: return null,
            state = RuntimeSessionState.entries.firstOrNull { it.wireValue == stateValue } ?: return null,
            startedAtEpochMillis = startedAt.value,
            exitCode = exitCode.value,
            failureCode = failureCode.value,
        )
        snapshot.takeIf { RuntimeSessionContractValidator.validate(it).isEmpty() }
    }.getOrNull()

    fun decodeDiagnostic(bundle: Bundle): RuntimeDiagnostic? = runCatching {
        if (!bundle.hasOnly(DIAGNOSTIC_KEYS) || bundle.size() !in 7..DIAGNOSTIC_KEYS.size) return null
        val severityValue = bundle.requiredInt(RuntimeIpcKeys.DIAGNOSTIC_SEVERITY) ?: return null
        val fields = bundle.optionalBundle(RuntimeIpcKeys.DIAGNOSTIC_FIELDS)
        if (!fields.valid) return null
        val decodedFields = fields.value?.toStringMap(MAX_DIAGNOSTIC_FIELDS)
            ?: if (fields.value == null) emptyMap() else return null
        val diagnostic = RuntimeDiagnostic(
            protocolVersion = bundle.requiredInt(RuntimeIpcKeys.PROTOCOL_VERSION) ?: return null,
            sessionId = bundle.requiredString(RuntimeIpcKeys.SESSION_ID) ?: return null,
            sequence = bundle.requiredLong(RuntimeIpcKeys.DIAGNOSTIC_SEQUENCE) ?: return null,
            timestampEpochMillis = bundle.requiredLong(RuntimeIpcKeys.DIAGNOSTIC_TIMESTAMP_EPOCH_MILLIS) ?: return null,
            severity = DiagnosticSeverity.entries.firstOrNull { it.wireValue == severityValue } ?: return null,
            code = bundle.requiredString(RuntimeIpcKeys.DIAGNOSTIC_CODE) ?: return null,
            message = bundle.requiredString(RuntimeIpcKeys.DIAGNOSTIC_MESSAGE) ?: return null,
            fields = decodedFields,
        )
        diagnostic.takeIf { RuntimeSessionContractValidator.validate(it).isEmpty() }
    }.getOrNull()

    fun decodeSaveLocations(bundle: Bundle): RuntimeSaveLocations? = runCatching {
        if (!bundle.hasOnly(SAVE_REPORT_KEYS) || bundle.size() != SAVE_REPORT_KEYS.size) return null
        val rawLocations = bundle.get(RuntimeIpcKeys.SAVE_LOCATIONS) as? ArrayList<*> ?: return null
        if (rawLocations.size > MAX_SAVE_LOCATIONS) return null
        val locations = rawLocations.map { raw ->
            val value = raw as? Bundle ?: return null
            if (!value.hasOnly(SAVE_LOCATION_KEYS) || value.size() != SAVE_LOCATION_KEYS.size) return null
            val kindValue = value.requiredString(RuntimeIpcKeys.SAVE_KIND) ?: return null
            RuntimeSaveLocation(
                kind = SaveLocationKind.entries.firstOrNull { it.wireValue == kindValue } ?: return null,
                relativePath = value.requiredString(RuntimeIpcKeys.SAVE_RELATIVE_PATH) ?: return null,
                writable = value.requiredBoolean(RuntimeIpcKeys.SAVE_WRITABLE) ?: return null,
            )
        }
        val report = RuntimeSaveLocations(
            protocolVersion = bundle.requiredInt(RuntimeIpcKeys.PROTOCOL_VERSION) ?: return null,
            sessionId = bundle.requiredString(RuntimeIpcKeys.SESSION_ID) ?: return null,
            locations = locations,
        )
        report.takeIf { RuntimeSessionContractValidator.validate(it).isEmpty() }
    }.getOrNull()

    private fun encodeCompatibilityOverlay(overlay: RuntimeCompatibilityOverlay): Bundle = Bundle(4).apply {
        putString(RuntimeIpcKeys.COMPATIBILITY_ADAPTER_ID, overlay.adapterId)
        putString(RuntimeIpcKeys.COMPATIBILITY_RECIPE_DIGEST, overlay.recipeDigest)
        putStringArrayList(RuntimeIpcKeys.COMPATIBILITY_DISABLED_PLUGIN_PATHS, ArrayList(overlay.disabledPluginPaths))
        putStringArrayList(RuntimeIpcKeys.COMPATIBILITY_SAVE_PATHS, ArrayList(overlay.savePaths))
    }

    private fun decodeCompatibilityOverlay(bundle: Bundle): RuntimeCompatibilityOverlay? {
        if (!bundle.hasOnly(COMPATIBILITY_OVERLAY_KEYS) || bundle.size() != COMPATIBILITY_OVERLAY_KEYS.size) return null
        val disabled = bundle.requiredStringList(RuntimeIpcKeys.COMPATIBILITY_DISABLED_PLUGIN_PATHS, MAX_OVERLAY_PATHS) ?: return null
        val saves = bundle.requiredStringList(RuntimeIpcKeys.COMPATIBILITY_SAVE_PATHS, MAX_OVERLAY_PATHS) ?: return null
        val overlay = RuntimeCompatibilityOverlay(
            adapterId = bundle.requiredString(RuntimeIpcKeys.COMPATIBILITY_ADAPTER_ID) ?: return null,
            recipeDigest = bundle.requiredString(RuntimeIpcKeys.COMPATIBILITY_RECIPE_DIGEST) ?: return null,
            disabledPluginPaths = disabled,
            savePaths = saves,
        )
        return overlay.takeIf { RuntimeSessionContractValidator.validate(it).isEmpty() }
    }

    private fun stringMap(values: Map<String, String>) = Bundle(values.size).apply {
        values.forEach { (key, value) -> putString(key, value) }
    }

    private fun Bundle.hasOnly(keys: Set<String>): Boolean = size() <= keys.size && keySet().all(keys::contains)

    private fun Bundle.requiredString(key: String): String? =
        if (containsKey(key) && get(key) is String) getString(key) else null

    private fun Bundle.requiredInt(key: String): Int? =
        if (containsKey(key) && get(key) is Int) getInt(key) else null

    private fun Bundle.requiredLong(key: String): Long? =
        if (containsKey(key) && get(key) is Long) getLong(key) else null

    private fun Bundle.requiredBundle(key: String): Bundle? =
        if (containsKey(key) && get(key) is Bundle) getBundle(key) else null

    private fun Bundle.requiredBoolean(key: String): Boolean? =
        if (containsKey(key) && get(key) is Boolean) getBoolean(key) else null

    private fun Bundle.requiredStringList(key: String, maxEntries: Int): List<String>? {
        val values = get(key) as? ArrayList<*> ?: return null
        if (values.size > maxEntries || values.any { it !is String }) return null
        return values.filterIsInstance<String>()
    }

    private fun Bundle.optionalString(key: String): OptionalField<String> = when {
        !containsKey(key) -> OptionalField(valid = true, value = null)
        get(key) is String -> OptionalField(valid = true, value = getString(key))
        else -> OptionalField(valid = false, value = null)
    }

    private fun Bundle.optionalInt(key: String): OptionalField<Int> = when {
        !containsKey(key) -> OptionalField(valid = true, value = null)
        get(key) is Int -> OptionalField(valid = true, value = getInt(key))
        else -> OptionalField(valid = false, value = null)
    }

    private fun Bundle.optionalLong(key: String): OptionalField<Long> = when {
        !containsKey(key) -> OptionalField(valid = true, value = null)
        get(key) is Long -> OptionalField(valid = true, value = getLong(key))
        else -> OptionalField(valid = false, value = null)
    }

    private fun Bundle.optionalBundle(key: String): OptionalField<Bundle> = when {
        !containsKey(key) -> OptionalField(valid = true, value = null)
        get(key) is Bundle -> OptionalField(valid = true, value = getBundle(key))
        else -> OptionalField(valid = false, value = null)
    }

    private fun Bundle.toStringMap(maxEntries: Int): Map<String, String>? {
        if (size() > maxEntries) return null
        val decoded = mutableMapOf<String, String>()
        keySet().forEach { key ->
            val value = get(key) as? String ?: return null
            decoded[key] = value
        }
        return decoded
    }

    private data class OptionalField<T>(val valid: Boolean, val value: T?)

    private fun Enum<*>.toWireValue(): String = name.lowercase(Locale.ROOT).replace('_', '-')

    private const val REQUIRED_LAUNCH_KEYS = 9
    private const val MAX_FINGERPRINT_VALUES = 64
    private const val MAX_RUNTIME_OPTIONS = 64
    private const val MAX_LAUNCH_ARGUMENTS = 128
    private const val MAX_OVERLAY_PATHS = 128
    private val LAUNCH_KEYS = setOf(
        RuntimeIpcKeys.PROTOCOL_VERSION,
        RuntimeIpcKeys.GAME_ID,
        RuntimeIpcKeys.CONTENT_URI,
        RuntimeIpcKeys.ENTRY_POINT,
        RuntimeIpcKeys.FINGERPRINT_ALGORITHM,
        RuntimeIpcKeys.FINGERPRINT_VALUES,
        RuntimeIpcKeys.INPUT_PROFILE_ID,
        RuntimeIpcKeys.NETWORK_POLICY,
        RuntimeIpcKeys.RUNTIME_OPTIONS,
        RuntimeIpcKeys.LAUNCH_ARGUMENTS,
        RuntimeIpcKeys.COMPATIBILITY_OVERLAY,
    )

    private val COMPATIBILITY_OVERLAY_KEYS = setOf(
        RuntimeIpcKeys.COMPATIBILITY_ADAPTER_ID,
        RuntimeIpcKeys.COMPATIBILITY_RECIPE_DIGEST,
        RuntimeIpcKeys.COMPATIBILITY_DISABLED_PLUGIN_PATHS,
        RuntimeIpcKeys.COMPATIBILITY_SAVE_PATHS,
    )

    private val DESCRIPTOR_KEYS = setOf(
        RuntimeIpcKeys.PROTOCOL_VERSION,
        RuntimeIpcKeys.RUNTIME_ID,
        RuntimeIpcKeys.RUNTIME_VERSION,
    )
    private val PROBE_REQUEST_KEYS = setOf(
        RuntimeIpcKeys.PROTOCOL_VERSION,
        RuntimeIpcKeys.ENGINE,
        RuntimeIpcKeys.GUEST_ARCHITECTURE,
        RuntimeIpcKeys.FINGERPRINT_ALGORITHM,
        RuntimeIpcKeys.FINGERPRINT_VALUES,
        RuntimeIpcKeys.INDEXED_FILES,
        RuntimeIpcKeys.COMPATIBILITY_RECIPE_ID,
    )
    private const val MAX_PROBE_REASON_CODES = 64
    private val PROBE_RESULT_KEYS = setOf(
        RuntimeIpcKeys.PROTOCOL_VERSION,
        RuntimeIpcKeys.PROBE_SUPPORTED,
        RuntimeIpcKeys.PROBE_SCORE,
        RuntimeIpcKeys.PROBE_REASON_CODES,
        RuntimeIpcKeys.REQUIRED_RECIPE_ID,
    )
    private val SNAPSHOT_KEYS = setOf(
        RuntimeIpcKeys.PROTOCOL_VERSION,
        RuntimeIpcKeys.SESSION_ID,
        RuntimeIpcKeys.STATE,
        RuntimeIpcKeys.STARTED_AT_EPOCH_MILLIS,
        RuntimeIpcKeys.EXIT_CODE,
        RuntimeIpcKeys.FAILURE_CODE,
    )
    private const val MAX_DIAGNOSTIC_FIELDS = 64
    private val DIAGNOSTIC_KEYS = setOf(
        RuntimeIpcKeys.PROTOCOL_VERSION,
        RuntimeIpcKeys.SESSION_ID,
        RuntimeIpcKeys.DIAGNOSTIC_SEQUENCE,
        RuntimeIpcKeys.DIAGNOSTIC_TIMESTAMP_EPOCH_MILLIS,
        RuntimeIpcKeys.DIAGNOSTIC_SEVERITY,
        RuntimeIpcKeys.DIAGNOSTIC_CODE,
        RuntimeIpcKeys.DIAGNOSTIC_MESSAGE,
        RuntimeIpcKeys.DIAGNOSTIC_FIELDS,
    )
    private const val MAX_SAVE_LOCATIONS = 64
    private val SAVE_REPORT_KEYS = setOf(
        RuntimeIpcKeys.PROTOCOL_VERSION,
        RuntimeIpcKeys.SESSION_ID,
        RuntimeIpcKeys.SAVE_LOCATIONS,
    )
    private val SAVE_LOCATION_KEYS = setOf(
        RuntimeIpcKeys.SAVE_KIND,
        RuntimeIpcKeys.SAVE_RELATIVE_PATH,
        RuntimeIpcKeys.SAVE_WRITABLE,
    )
}
