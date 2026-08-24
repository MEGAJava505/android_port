package io.github.megajava505.androidport

import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SERVICE_ACTION
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SESSION_PROTOCOL_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeDiagnostic
import io.github.megajava505.androidport.runtimeapi.RuntimeLaunchRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeProbeRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeSaveLocations
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionContractValidator
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionSnapshot
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionState
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionStateMachine
import io.github.megajava505.androidport.runtimeipc.IRuntimeService
import io.github.megajava505.androidport.runtimeipc.IRuntimeSessionCallback
import io.github.megajava505.androidport.runtimeipc.RuntimeBundleCodec
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal sealed interface RuntimeSessionLaunchResult {
    data class Started(val session: ActiveRuntimeSession) : RuntimeSessionLaunchResult
    data class Rejected(val code: String, val detail: String) : RuntimeSessionLaunchResult
}

internal sealed interface RuntimeSessionEvent {
    data class StateChanged(val snapshot: RuntimeSessionSnapshot) : RuntimeSessionEvent
    data class Diagnostic(val diagnostic: RuntimeDiagnostic) : RuntimeSessionEvent
    data class SaveLocationsChanged(val saveLocations: RuntimeSaveLocations) : RuntimeSessionEvent
}

internal class ActiveRuntimeSession(
    private val context: Context,
    private val connection: ServiceConnection,
    private val service: IRuntimeService,
    val sessionId: String,
    private val contentUri: Uri,
) : Closeable {
    private val closed = AtomicBoolean(false)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { service.requestStop(sessionId) }
        runCatching { service.destroySession(sessionId) }
        runCatching { context.unbindService(connection) }
        runCatching { context.revokeUriPermission(contentUri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private companion object {
        const val URI_GRANT_FLAGS =
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
    }
}

/** Performs an explicit, bounded bind/create/prepare/launch sequence. */
internal class RuntimeSessionLauncher(context: Context) {
    private val appContext = context.applicationContext

    fun launch(
        target: RuntimeServiceTarget,
        probeRequest: RuntimeProbeRequest,
        request: RuntimeLaunchRequest,
        listener: (RuntimeSessionEvent) -> Unit = {},
    ): RuntimeSessionLaunchResult {
        val probeViolations = RuntimeSessionContractValidator.validate(probeRequest)
        if (probeViolations.isNotEmpty()) {
            return rejected("invalid-probe-request", probeViolations.joinToString(limit = 4) { "${it.path}:${it.code}" })
        }
        val violations = RuntimeSessionContractValidator.validate(request)
        if (violations.isNotEmpty()) {
            return rejected("invalid-launch-request", violations.joinToString(limit = 4) { "${it.path}:${it.code}" })
        }
        val contentUri = Uri.parse(request.contentUri)
        if (contentUri.scheme != "content" || contentUri.authority != BuildConfig.APPLICATION_ID + ".games") {
            return rejected("invalid-content-uri", "launch content must use the managed game provider")
        }
        if (probeRequest.fingerprint != request.fingerprint) {
            return rejected("probe-fingerprint-mismatch", "probe and launch requests must describe the same game build")
        }
        if (probeRequest.compatibilityRecipeId != request.compatibilityOverlay?.adapterId) {
            return rejected("probe-recipe-mismatch", "probe and launch requests must use the same compatibility recipe")
        }
        return bind(target, probeRequest, request, contentUri, listener)
    }

    private fun bind(
        target: RuntimeServiceTarget,
        probeRequest: RuntimeProbeRequest,
        request: RuntimeLaunchRequest,
        contentUri: Uri,
        listener: (RuntimeSessionEvent) -> Unit,
    ): RuntimeSessionLaunchResult {
        val grantFailure = runCatching {
            appContext.grantUriPermission(target.packageName, contentUri, URI_GRANT_FLAGS)
        }.exceptionOrNull()
        if (grantFailure != null) {
            return rejected("content-grant-failed", grantFailure.message ?: grantFailure.javaClass.simpleName)
        }
        val connection = BlockingServiceConnection()
        val intent = Intent(RUNTIME_SERVICE_ACTION)
            .setComponent(target.component)
            .addFlags(URI_GRANT_FLAGS)
        intent.clipData = ClipData.newRawUri("game-content", contentUri)
        val bound = runCatching {
            appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }.getOrElse { error ->
            revoke(contentUri)
            return rejected("bind-failed", error.message ?: error.javaClass.simpleName)
        }
        if (!bound || !connection.await(BIND_TIMEOUT_MILLIS)) {
            cleanup(connection, contentUri)
            return rejected(if (bound) "bind-timeout" else "bind-failed", "runtime service did not connect")
        }
        connection.failure?.let { detail ->
            cleanup(connection, contentUri)
            return rejected("bind-failed", detail)
        }
        val binder = connection.binder ?: run {
            cleanup(connection, contentUri)
            return rejected("null-binding", "runtime service returned no Binder")
        }
        val service = IRuntimeService.Stub.asInterface(binder)
        val descriptor = runCatching {
            if (service.getProtocolVersion() != RUNTIME_SESSION_PROTOCOL_VERSION) null
            else RuntimeBundleCodec.decodeDescriptor(service.getRuntimeDescriptor())
        }.getOrNull()
        if (descriptor == null || descriptor.runtimeId != target.runtimeId || descriptor.runtimeVersion != target.runtimeVersion) {
            cleanup(connection, contentUri)
            return rejected("descriptor-mismatch", "runtime Binder descriptor does not match the verified manifest")
        }
        val probeResult = runCatching {
            RuntimeBundleCodec.decodeProbeResult(service.probe(RuntimeBundleCodec.encode(probeRequest)))
        }.getOrNull()
        if (probeResult == null) {
            cleanup(connection, contentUri)
            return rejected("probe-failed", "runtime returned an invalid or unavailable capability probe")
        }
        if (!probeResult.supported) {
            cleanup(connection, contentUri)
            val detail = probeResult.reasonCodes.joinToString().ifBlank { "runtime rejected this game build" }
            return rejected("runtime-unsupported", detail)
        }
        probeResult.requiredRecipeId?.let { recipeId ->
            if (probeRequest.compatibilityRecipeId != recipeId) {
                cleanup(connection, contentUri)
                return rejected("runtime-recipe-required", "runtime requires compatibility recipe $recipeId")
            }
        }
        return createAndLaunch(service, connection, contentUri, request, listener)
    }

    private fun createAndLaunch(
        service: IRuntimeService,
        connection: ServiceConnection,
        contentUri: Uri,
        request: RuntimeLaunchRequest,
        listener: (RuntimeSessionEvent) -> Unit,
    ): RuntimeSessionLaunchResult {
        val tracker = SessionTracker(listener)
        val sessionId = runCatching {
            service.createSession(RuntimeBundleCodec.encode(request), tracker.callback)
        }.getOrElse { error ->
            cleanup(connection, contentUri)
            return rejected("create-session-failed", error.message ?: error.javaClass.simpleName)
        }
        val initial = sessionId?.let {
            RuntimeSessionSnapshot(RUNTIME_SESSION_PROTOCOL_VERSION, it, RuntimeSessionState.CREATED)
        }
        if (initial == null || RuntimeSessionContractValidator.validate(initial).isNotEmpty()) {
            sessionId?.let { runCatching { service.destroySession(it) } }
            cleanup(connection, contentUri)
            return rejected("invalid-session-id", "runtime returned an invalid session ID")
        }
        tracker.attach(sessionId)
        val active = ActiveRuntimeSession(appContext, connection, service, sessionId, contentUri)

        val prepareFailure = runCatching { service.requestPrepare(sessionId) }.exceptionOrNull()
        if (prepareFailure != null) {
            active.close()
            return rejected("prepare-request-failed", prepareFailure.message ?: prepareFailure.javaClass.simpleName)
        }
        tracker.await(RuntimeSessionState.READY, PREPARE_TIMEOUT_MILLIS).failure("prepare")?.let {
            active.close()
            return it
        }
        val launchFailure = runCatching { service.requestLaunch(sessionId) }.exceptionOrNull()
        if (launchFailure != null) {
            active.close()
            return rejected("launch-request-failed", launchFailure.message ?: launchFailure.javaClass.simpleName)
        }
        tracker.await(RuntimeSessionState.RUNNING, LAUNCH_TIMEOUT_MILLIS).failure("launch")?.let {
            active.close()
            return it
        }
        return RuntimeSessionLaunchResult.Started(active)
    }

    private fun SessionWaitResult.failure(stage: String): RuntimeSessionLaunchResult.Rejected? = when (this) {
        SessionWaitResult.Reached -> null
        SessionWaitResult.TimedOut -> rejected("$stage-timeout", "runtime $stage timed out")
        is SessionWaitResult.Failed -> rejected("$stage-failed", detail)
    }

    private fun cleanup(connection: ServiceConnection, contentUri: Uri) {
        runCatching { appContext.unbindService(connection) }
        revoke(contentUri)
    }

    private fun revoke(contentUri: Uri) {
        runCatching { appContext.revokeUriPermission(contentUri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    private fun rejected(code: String, detail: String) = RuntimeSessionLaunchResult.Rejected(code, detail)

    private companion object {
        const val URI_GRANT_FLAGS =
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        const val BIND_TIMEOUT_MILLIS = 10_000L
        const val PREPARE_TIMEOUT_MILLIS = 60_000L
        const val LAUNCH_TIMEOUT_MILLIS = 15_000L
    }
}

private class BlockingServiceConnection : ServiceConnection {
    private val connected = CountDownLatch(1)
    @Volatile var binder: IBinder? = null
        private set
    @Volatile var failure: String? = null
        private set

    override fun onServiceConnected(name: ComponentName, service: IBinder) {
        binder = service
        connected.countDown()
    }

    override fun onServiceDisconnected(name: ComponentName) {
        failure = "runtime service disconnected"
    }

    override fun onNullBinding(name: ComponentName) {
        failure = "runtime service returned a null binding"
        connected.countDown()
    }

    override fun onBindingDied(name: ComponentName) {
        failure = "runtime service binding died"
        connected.countDown()
    }

    fun await(timeoutMillis: Long): Boolean = connected.await(timeoutMillis, TimeUnit.MILLISECONDS)
}

private sealed interface SessionWaitResult {
    data object Reached : SessionWaitResult
    data object TimedOut : SessionWaitResult
    data class Failed(val detail: String) : SessionWaitResult
}

private class SessionTracker(private val listener: (RuntimeSessionEvent) -> Unit) {
    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var sessionId: String? = null
    private var state = RuntimeSessionState.CREATED
    private var failure: String? = null
    private var runtimeFailureCode: String? = null
    private val pending = ArrayDeque<RuntimeSessionSnapshot>()

    val callback = object : IRuntimeSessionCallback.Stub() {
        override fun onStateChanged(snapshot: Bundle) {
            val decoded = RuntimeBundleCodec.decodeSnapshot(snapshot)
            if (decoded == null) fail("runtime returned an invalid session snapshot")
            else if (accept(decoded)) listener(RuntimeSessionEvent.StateChanged(decoded))
        }

        override fun onDiagnostic(diagnostic: Bundle) {
            val decoded = RuntimeBundleCodec.decodeDiagnostic(diagnostic) ?: return
            if (decoded.sessionId == lock.withLock { sessionId }) {
                listener(RuntimeSessionEvent.Diagnostic(decoded))
            }
        }

        override fun onSaveLocationsChanged(saveLocations: Bundle) {
            val decoded = RuntimeBundleCodec.decodeSaveLocations(saveLocations)
            if (decoded == null) fail("runtime returned invalid save locations")
            else if (decoded.sessionId == lock.withLock { sessionId }) {
                listener(RuntimeSessionEvent.SaveLocationsChanged(decoded))
            }
        }
    }

    fun attach(expectedSessionId: String) {
        val queued = lock.withLock {
            sessionId = expectedSessionId
            pending.toList().also { pending.clear() }
        }
        queued.forEach { if (accept(it)) listener(RuntimeSessionEvent.StateChanged(it)) }
    }

    fun await(expectedState: RuntimeSessionState, timeoutMillis: Long): SessionWaitResult {
        lock.withLock {
            var remaining = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            while (true) {
                failure?.let { return SessionWaitResult.Failed(it) }
                if (state == expectedState) return SessionWaitResult.Reached
                if (state == RuntimeSessionState.FAILED || state == RuntimeSessionState.STOPPED) {
                    val detail = if (state == RuntimeSessionState.FAILED) {
                        "runtime session failed: ${runtimeFailureCode ?: "unknown-failure"}"
                    } else {
                        "runtime session ended in stopped"
                    }
                    return SessionWaitResult.Failed(detail)
                }
                if (remaining <= 0L) return SessionWaitResult.TimedOut
                remaining = changed.awaitNanos(remaining)
            }
        }
    }

    private fun accept(snapshot: RuntimeSessionSnapshot): Boolean = lock.withLock {
        val expected = sessionId
        if (expected == null) {
            if (pending.size >= MAX_PENDING_SNAPSHOTS) failLocked("too many early runtime snapshots")
            else pending.addLast(snapshot)
            return@withLock false
        }
        if (snapshot.sessionId != expected) {
            failLocked("runtime snapshot session ID mismatch")
            return@withLock false
        }
        if (snapshot.state != state && !RuntimeSessionStateMachine.canTransition(state, snapshot.state)) {
            failLocked("invalid runtime state transition ${state.name} -> ${snapshot.state.name}")
            return@withLock false
        }
        state = snapshot.state
        runtimeFailureCode = snapshot.failureCode
        changed.signalAll()
        true
    }

    private fun fail(detail: String) = lock.withLock { failLocked(detail) }

    private fun failLocked(detail: String) {
        failure = detail
        changed.signalAll()
    }

    private companion object {
        const val MAX_PENDING_SNAPSHOTS = 8
    }
}
