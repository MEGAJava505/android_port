package io.github.megajava505.androidport

import android.app.Activity
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.FingerprintComputer
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SERVICE_ACTION
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SESSION_PROTOCOL_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeLaunchRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeProbeResult
import io.github.megajava505.androidport.runtimeapi.RuntimeSaveLocation
import io.github.megajava505.androidport.runtimeapi.RuntimeSaveLocations
import io.github.megajava505.androidport.runtimeapi.RuntimeServiceDescriptor
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionSnapshot
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionState
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionStateMachine
import io.github.megajava505.androidport.runtimeapi.SaveLocationKind
import io.github.megajava505.androidport.runtimeipc.IRuntimeService
import io.github.megajava505.androidport.runtimeipc.IRuntimeSessionCallback
import io.github.megajava505.androidport.runtimeipc.RuntimeBundleCodec
import io.github.megajava505.androidport.runtimemkxp.MkxpRuntimeService
import java.lang.ref.WeakReference
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal interface WebRuntimeProcessSession {
    fun activityStopped()
    fun activityFailed(code: String)
}

internal object WebRuntimeProcessSessions {
    private data class Entry(
        val controller: WebRuntimeProcessSession,
        var activity: WeakReference<Activity>? = null,
        var stopRequested: Boolean = false,
    )

    private val entries = ConcurrentHashMap<String, Entry>()

    fun register(sessionId: String, controller: WebRuntimeProcessSession) {
        entries[sessionId] = Entry(controller)
    }

    fun attach(sessionId: String, activity: Activity) {
        val entry = entries[sessionId] ?: return
        val shouldStop = synchronized(entry) {
            entry.activity = WeakReference(activity)
            entry.stopRequested
        }
        if (shouldStop) activity.runOnUiThread(activity::finish)
    }

    fun activityStopped(sessionId: String) {
        entries[sessionId]?.controller?.activityStopped()
    }

    fun activityFailed(sessionId: String, code: String) {
        entries[sessionId]?.controller?.activityFailed(code)
    }

    fun requestStop(sessionId: String): Boolean {
        val entry = entries[sessionId] ?: return false
        val activity = synchronized(entry) {
            entry.stopRequested = true
            entry.activity?.get()
        }
        activity?.runOnUiThread(activity::finish)
        return true
    }

    fun unregister(sessionId: String) {
        entries.remove(sessionId)
    }
}

internal object BuiltinWebRuntimeTargets {
    fun find(context: Context, runtimeId: String): RuntimeServiceTarget? {
        val serviceClass = when (runtimeId) {
            "web-rpgm" -> RpgMakerWebRuntimeService::class.java
            "web-isolated" -> IsolatedWebRuntimeService::class.java
            "mkxp-rgss" -> MkxpRuntimeService::class.java
            else -> return null
        }
        return RuntimeServiceTarget(
            component = ComponentName(context, serviceClass),
            packageName = context.packageName,
            runtimeId = runtimeId,
            runtimeVersion = BuildConfig.VERSION_NAME,
        )
    }
}

class RpgMakerWebRuntimeService : BuiltinWebRuntimeService() {
    override val runtimeId: String = "web-rpgm"
    override val supportedEngines = setOf(EngineKind.RPG_MAKER_MV, EngineKind.RPG_MAKER_MZ)
}

class IsolatedWebRuntimeService : BuiltinWebRuntimeService() {
    override val runtimeId: String = "web-isolated"
    override val supportedEngines = setOf(EngineKind.HTML5)
}

abstract class BuiltinWebRuntimeService : Service() {
    protected abstract val runtimeId: String
    protected abstract val supportedEngines: Set<EngineKind>
    private val sessions = ConcurrentHashMap<String, Session>()

    private val binder = object : IRuntimeService.Stub() {
        override fun getProtocolVersion(): Int = RUNTIME_SESSION_PROTOCOL_VERSION

        override fun getRuntimeDescriptor(): Bundle = RuntimeBundleCodec.encode(
            RuntimeServiceDescriptor(
                protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
                runtimeId = runtimeId,
                runtimeVersion = BuildConfig.VERSION_NAME,
            ),
        )

        override fun probe(request: Bundle): Bundle {
            val probe = RuntimeBundleCodec.decodeProbeRequest(request)
                ?: throw IllegalArgumentException("invalid runtime probe request")
            val supported = probe.engine in supportedEngines
            return RuntimeBundleCodec.encode(
                RuntimeProbeResult(
                    protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
                    supported = supported,
                    score = if (supported) 100 else 0,
                    reasonCodes = listOf(if (supported) "engine-supported" else "engine-unsupported"),
                ),
            )
        }

        override fun createSession(
            launchRequest: Bundle,
            callback: IRuntimeSessionCallback,
        ): String = createRuntimeSession(launchRequest, callback)

        override fun requestPrepare(sessionId: String) = prepare(sessionId)
        override fun requestLaunch(sessionId: String) = launch(sessionId)
        override fun requestPause(sessionId: String) = transition(sessionId, RuntimeSessionState.PAUSED)
        override fun requestResume(sessionId: String) = transition(sessionId, RuntimeSessionState.RUNNING)
        override fun requestStop(sessionId: String) = stop(sessionId)

        override fun getSessionSnapshot(sessionId: String): Bundle =
            sessions[sessionId]?.snapshot()?.let(RuntimeBundleCodec::encode) ?: Bundle.EMPTY

        override fun getSaveLocations(sessionId: String): Bundle = saveLocations(sessionId)

        override fun openDiagnostics(sessionId: String): ParcelFileDescriptor {
            val pipe = ParcelFileDescriptor.createPipe()
            pipe[1].close()
            return pipe[0]
        }

        override fun destroySession(sessionId: String) = destroy(sessionId)
    }

    override fun onBind(intent: Intent): IBinder? =
        binder.takeIf { intent.action == RUNTIME_SERVICE_ACTION }

    override fun onDestroy() {
        sessions.keys.toList().forEach(::destroy)
        super.onDestroy()
    }

    private fun createRuntimeSession(
        launchRequest: Bundle,
        callback: IRuntimeSessionCallback,
    ): String {
        val request = RuntimeBundleCodec.decodeLaunchRequest(launchRequest)
            ?: throw IllegalArgumentException("invalid runtime launch request")
        val sessionId = UUID.randomUUID().toString()
        val session = Session(sessionId, request, callback)
        sessions[sessionId] = session
        WebRuntimeProcessSessions.register(sessionId, session)
        session.notifyState()
        return sessionId
    }

    private fun prepare(sessionId: String) {
        val session = sessions[sessionId] ?: return
        if (!session.transition(RuntimeSessionState.PREPARING)) return
        val request = session.request
        val root = Uri.parse(request.contentUri)
        val versionId = FingerprintComputer.contentVersionId(request.fingerprint)
        if (
            root.scheme != "content" ||
            root.authority != BuildConfig.APPLICATION_ID + ".games" ||
            root.query != null ||
            root.fragment != null ||
            root.pathSegments != listOf(request.gameId, versionId)
        ) {
            session.fail("invalid-content-root")
            return
        }
        val entryUri = root.buildUpon().apply {
            request.entryPoint.split('/').forEach(::appendPath)
        }.build()
        val descriptor = runCatching { contentResolver.openFileDescriptor(entryUri, "r") }.getOrNull()
        if (descriptor == null) {
            session.fail("entry-point-unavailable")
            return
        }
        descriptor.use {
            if (session.transition(RuntimeSessionState.READY)) {
                session.notifySaveLocations(saveLocationReport(session))
            }
        }
    }

    private fun launch(sessionId: String) {
        val session = sessions[sessionId] ?: return
        if (!session.beginLaunch()) {
            if (session.state !in TERMINAL_OR_STOPPING_STATES) session.fail("launch-before-ready")
            return
        }
        val intent = WebRuntimeActivity.intent(this, session.request, sessionId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(intent) }
            .onSuccess { session.transition(RuntimeSessionState.RUNNING) }
            .onFailure {
                session.fail("activity-launch-failed")
                WebRuntimeProcessSessions.unregister(sessionId)
            }
    }

    private fun transition(sessionId: String, target: RuntimeSessionState) {
        sessions[sessionId]?.transition(target)
    }

    private fun stop(sessionId: String) {
        val session = sessions[sessionId] ?: return
        stopSession(session)
    }

    private fun destroy(sessionId: String) {
        sessions.remove(sessionId)?.let(::stopSession)
    }

    private fun stopSession(session: Session) {
        if (!session.requestStop()) {
            WebRuntimeProcessSessions.unregister(session.sessionId)
        } else if (!WebRuntimeProcessSessions.requestStop(session.sessionId)) {
            session.activityStopped()
        }
    }

    private fun saveLocations(sessionId: String): Bundle {
        val session = sessions[sessionId] ?: return Bundle.EMPTY
        return RuntimeBundleCodec.encode(saveLocationReport(session))
    }

    private fun saveLocationReport(session: Session) = RuntimeSaveLocations(
        protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
        sessionId = session.sessionId,
        locations = listOf(RuntimeSaveLocation(SaveLocationKind.WEB_STORAGE, "localStorage", writable = true)),
    )

    private inner class Session(
        val sessionId: String,
        val request: RuntimeLaunchRequest,
        private val callback: IRuntimeSessionCallback,
    ) : WebRuntimeProcessSession {
        @Volatile var state: RuntimeSessionState = RuntimeSessionState.CREATED
            private set
        private var startedAt: Long? = null
        private var failureCode: String? = null
        private var activityLaunchRequested = false

        fun beginLaunch(): Boolean = synchronized(this) {
            if (state != RuntimeSessionState.READY) return@synchronized false
            activityLaunchRequested = true
            true
        }

        override fun activityStopped() {
            synchronized(this) {
                when (state) {
                    RuntimeSessionState.CREATED -> transitionLocked(RuntimeSessionState.STOPPED)
                    RuntimeSessionState.PREPARING,
                    RuntimeSessionState.READY,
                    RuntimeSessionState.RUNNING,
                    RuntimeSessionState.PAUSED,
                    -> {
                        transitionLocked(RuntimeSessionState.STOPPING)
                        transitionLocked(RuntimeSessionState.STOPPED)
                    }
                    RuntimeSessionState.STOPPING -> transitionLocked(RuntimeSessionState.STOPPED)
                    RuntimeSessionState.STOPPED,
                    RuntimeSessionState.FAILED,
                    -> Unit
                }
            }
            WebRuntimeProcessSessions.unregister(sessionId)
        }

        override fun activityFailed(code: String) = fail(code)

        /** Returns true while an Activity has been requested and still needs a finish signal. */
        fun requestStop(): Boolean = synchronized(this) {
            when (state) {
                RuntimeSessionState.CREATED -> transitionLocked(RuntimeSessionState.STOPPED)
                RuntimeSessionState.PREPARING,
                RuntimeSessionState.READY,
                RuntimeSessionState.RUNNING,
                RuntimeSessionState.PAUSED,
                -> {
                    transitionLocked(RuntimeSessionState.STOPPING)
                    if (!activityLaunchRequested) transitionLocked(RuntimeSessionState.STOPPED)
                }
                RuntimeSessionState.STOPPING -> {
                    if (!activityLaunchRequested) transitionLocked(RuntimeSessionState.STOPPED)
                }
                RuntimeSessionState.STOPPED,
                RuntimeSessionState.FAILED,
                -> Unit
            }
            activityLaunchRequested && state != RuntimeSessionState.STOPPED
        }

        fun transition(target: RuntimeSessionState): Boolean = synchronized(this) {
            transitionLocked(target)
        }

        fun fail(code: String) = synchronized(this) {
            if (state == RuntimeSessionState.STOPPED || state == RuntimeSessionState.FAILED) return@synchronized
            if (RuntimeSessionStateMachine.canTransition(state, RuntimeSessionState.FAILED)) {
                failureCode = code
                state = RuntimeSessionState.FAILED
                notifyStateLocked()
            }
        }

        fun snapshot(): RuntimeSessionSnapshot = synchronized(this) { snapshotLocked() }

        fun notifyState() = synchronized(this) { notifyStateLocked() }

        fun notifySaveLocations(report: RuntimeSaveLocations) {
            runCatching { callback.onSaveLocationsChanged(RuntimeBundleCodec.encode(report)) }
        }

        private fun transitionLocked(target: RuntimeSessionState): Boolean {
            if (target == state) return true
            if (!RuntimeSessionStateMachine.canTransition(state, target)) return false
            state = target
            if (target == RuntimeSessionState.RUNNING && startedAt == null) {
                startedAt = System.currentTimeMillis()
            }
            notifyStateLocked()
            return true
        }

        private fun snapshotLocked() = RuntimeSessionSnapshot(
            protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
            sessionId = sessionId,
            state = state,
            startedAtEpochMillis = startedAt,
            failureCode = failureCode,
        )

        private fun notifyStateLocked() {
            runCatching { callback.onStateChanged(RuntimeBundleCodec.encode(snapshotLocked())) }
        }
    }

    private companion object {
        val TERMINAL_OR_STOPPING_STATES = setOf(
            RuntimeSessionState.STOPPING,
            RuntimeSessionState.STOPPED,
            RuntimeSessionState.FAILED,
        )
    }
}
