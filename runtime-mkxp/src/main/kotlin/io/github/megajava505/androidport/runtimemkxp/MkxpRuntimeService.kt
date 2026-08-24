package io.github.megajava505.androidport.runtimemkxp

import android.app.Activity
import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.FingerprintComputer
import io.github.megajava505.androidport.runtimeapi.DiagnosticSeverity
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SERVICE_ACTION
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SESSION_PROTOCOL_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeDiagnostic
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
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal data class MkxpActivityLaunch(val root: String, val generation: Int, val encoding: String, val arguments: List<String>)
internal data class MkxpActivityAttachment(val launch: MkxpActivityLaunch, val stopRequested: Boolean)

internal object MkxpRuntimeProcessSessions {
    private data class Entry(val controller: Controller, var activity: WeakReference<Activity>? = null)
    internal interface Controller {
        fun attached(): MkxpActivityAttachment?
        fun started()
        fun paused()
        fun resumed()
        fun exited(code: Int)
        fun failed(code: String)
        fun detached()
    }
    private val entries = ConcurrentHashMap<String, Entry>()
    fun register(id: String, controller: Controller) { entries[id] = Entry(controller) }
    fun attach(id: String, activity: Activity): MkxpActivityAttachment? = entries[id]?.let { entry ->
        synchronized(entry) {
            entry.activity = WeakReference(activity)
            entry.controller.attached()
        }
    }
    fun requestStop(id: String): Boolean {
        val entry = entries[id] ?: return false
        val activity = synchronized(entry) {
            entry.activity?.get()?.takeUnless { it.isDestroyed }
                .also { if (it == null) entry.activity = null }
        } ?: return false
        activity.runOnUiThread(activity::finish)
        return true
    }
    fun hasAttachedActivity(id: String): Boolean = entries[id]?.let { entry ->
        synchronized(entry) {
            entry.activity?.get()?.takeUnless { it.isDestroyed } != null
        }
    } ?: false
    fun exited(id: String, code: Int) { entries[id]?.controller?.exited(code) }
    fun started(id: String) { entries[id]?.controller?.started() }
    fun paused(id: String) { entries[id]?.controller?.paused() }
    fun resumed(id: String) { entries[id]?.controller?.resumed() }
    fun failed(id: String, code: String) { entries[id]?.controller?.failed(code) }
    fun detached(id: String) {
        val entry = entries[id] ?: return
        synchronized(entry) { entry.activity = null }
        entry.controller.detached()
    }
    fun unregister(id: String) { entries.remove(id) }
}

class MkxpRuntimeService : Service() {
    private val sessions = ConcurrentHashMap<String, Session>()
    private val executor = Executors.newCachedThreadPool()
    private val launchGate = MkxpRuntimeLaunchGate()
    private val liveSessions = AtomicInteger(0)
    @Volatile private var serviceDestroyed = false
    private val savePersistence by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        MkxpSavePersistence(filesDir.toPath().resolve("mkxp-saves").resolve("active"))
    }

    private val binder = object : IRuntimeService.Stub() {
        override fun getProtocolVersion() = RUNTIME_SESSION_PROTOCOL_VERSION
        override fun getRuntimeDescriptor() = RuntimeBundleCodec.encode(
            RuntimeServiceDescriptor(RUNTIME_SESSION_PROTOCOL_VERSION, RUNTIME_ID, BuildConfig.RUNTIME_VERSION),
        )
        override fun probe(request: Bundle): Bundle {
            val probe = RuntimeBundleCodec.decodeProbeRequest(request)
                ?: throw IllegalArgumentException("invalid runtime probe request")
            val engineSupported = probe.engine in SUPPORTED_ENGINES
            val nativeValidation = MkxpNativeBridge.validation
            return RuntimeBundleCodec.encode(
                RuntimeProbeResult(
                    RUNTIME_SESSION_PROTOCOL_VERSION,
                    engineSupported && nativeValidation.launchable,
                    if (engineSupported && nativeValidation.launchable) 100 else 0,
                    listOf(
                        if (!engineSupported) "engine-unsupported" else nativeValidation.code,
                    ),
                ),
            )
        }
        override fun createSession(request: Bundle, callback: IRuntimeSessionCallback): String {
            val decoded = RuntimeBundleCodec.decodeLaunchRequest(request)
                ?: throw IllegalArgumentException("invalid runtime launch request")
            val id = UUID.randomUUID().toString()
            val session = Session(id, decoded, callback)
            sessions[id] = session
            liveSessions.incrementAndGet()
            MkxpRuntimeProcessSessions.register(id, session)
            session.notifyState()
            return id
        }
        override fun requestPrepare(sessionId: String) { sessions[sessionId]?.prepare() }
        override fun requestLaunch(sessionId: String) { sessions[sessionId]?.launch() }
        override fun requestPause(sessionId: String) { sessions[sessionId]?.transition(RuntimeSessionState.PAUSED) }
        override fun requestResume(sessionId: String) { sessions[sessionId]?.transition(RuntimeSessionState.RUNNING) }
        override fun requestStop(sessionId: String) { sessions[sessionId]?.stop() }
        override fun getSessionSnapshot(sessionId: String): Bundle = sessions[sessionId]?.snapshot()?.let(RuntimeBundleCodec::encode) ?: Bundle.EMPTY
        override fun getSaveLocations(sessionId: String): Bundle = sessions[sessionId]?.saveLocations()?.let(RuntimeBundleCodec::encode) ?: Bundle.EMPTY
        override fun openDiagnostics(sessionId: String): ParcelFileDescriptor {
            val session = sessions[sessionId] ?: throw IllegalArgumentException("unknown session")
            val pipe = ParcelFileDescriptor.createPipe()
            executor.execute {
                FileOutputStream(pipe[1].fileDescriptor).bufferedWriter().use { it.write(session.diagnosticText()) }
                pipe[1].close()
            }
            return pipe[0]
        }
        override fun destroySession(sessionId: String) { sessions.remove(sessionId)?.destroy() }
    }

    override fun onBind(intent: Intent): IBinder? = binder.takeIf { intent.action == RUNTIME_SERVICE_ACTION }
    override fun onDestroy() {
        serviceDestroyed = true
        sessions.keys.toList().forEach { sessions.remove(it)?.destroy() }
        maybeShutdownExecutor()
        super.onDestroy()
    }

    private fun maybeShutdownExecutor() {
        if (serviceDestroyed && liveSessions.get() == 0) executor.shutdown()
    }

    internal inner class Session(
        private val id: String,
        private val request: RuntimeLaunchRequest,
        private val callback: IRuntimeSessionCallback,
    ) : MkxpRuntimeProcessSessions.Controller {
        @Volatile private var state = RuntimeSessionState.CREATED
        private var startedAt: Long? = null
        private var pendingExitCode: Int? = null
        private var failureCode: String? = null
        private var sequence = AtomicLong()
        private val cleanedUp = AtomicBoolean(false)
        private val nativeFinalizationStarted = AtomicBoolean(false)
        @Volatile private var destroyRequested = false
        @Volatile private var preparationInFlight = false
        @Volatile private var activityPending = false
        @Volatile private var nativeLifecycleStarted = false
        @Volatile private var nativeFinalizationInFlight = false
        @Volatile private var nativeFinalizationComplete = false
        @Volatile private var preserveWorkspaceForRecovery = false
        private var prepared: MaterializedMkxpContent? = null
        private var saveSpec: MkxpSaveSpec? = null
        private val buildId = FingerprintComputer.contentVersionId(request.fingerprint)
        @Volatile internal var activityLaunch: MkxpActivityLaunch? = null
            private set

        fun prepare() {
            if (!transition(RuntimeSessionState.PREPARING)) return
            preparationInFlight = true
            executor.execute {
                runCatching {
                    val destination = filesDir.toPath().resolve("mkxp-sessions").resolve(id).resolve("game")
                    val content = MkxpContentMaterializer(contentResolver, assets::open).materialize(
                        Uri.parse(request.contentUri),
                        destination,
                        expectedEngine = null,
                        runtimeOptions = request.runtimeOptions,
                        launchArguments = request.launchArguments,
                        disabledPaths = request.compatibilityOverlay?.disabledPluginPaths.orEmpty().toSet(),
                    )
                    val spec = MkxpSaveSpec.create(
                        content.plan.generation,
                        request.compatibilityOverlay?.savePaths.orEmpty(),
                    )
                    val restored = savePersistence.restore(request.gameId, buildId, content.root, spec)
                    PreparedMkxpSession(content, spec, restored)
                }.onSuccess { result ->
                    if (destroyRequested || state != RuntimeSessionState.PREPARING) return@onSuccess
                    val content = result.content
                    prepared = content
                    saveSpec = result.saveSpec
                    activityLaunch = MkxpActivityLaunch(
                        content.root.toString(),
                        content.plan.generation.ordinal + 1,
                        content.plan.encoding,
                        content.plan.launchArguments,
                    )
                    diagnostic("content-prepared", "RGSS content was materialized through the read-only provider", mapOf(
                        "generation" to content.plan.generation.name,
                        "scripts" to content.plan.scriptsArchive,
                        "rtpDeclared" to content.plan.rtpNames.joinToString(","),
                        "rtpResolved" to content.rtpResolution.paths.joinToString(","),
                        "rtpMissing" to content.rtpResolution.missingNames.joinToString(","),
                    ))
                    diagnostic(
                        "saves-restored",
                        "persistent RGSS saves were restored into the ephemeral session",
                        mapOf(
                            "files" to result.restored.fileCount.toString(),
                            "bytes" to result.restored.totalBytes.toString(),
                            "buildId" to buildId,
                        ),
                    )
                    transition(RuntimeSessionState.READY)
                    notifySaveLocations()
                }.onFailure { if (!destroyRequested) fail("content-prepare-failed", it.message ?: it.javaClass.simpleName) }
                    .also {
                        preparationInFlight = false
                        maybeCleanup()
                    }
            }
        }

        fun launch() {
            if (!MkxpNativeBridge.validation.launchable) {
                fail(MkxpNativeBridge.validation.code, "native MKXP capability contract rejected the build")
                return
            }
            if (!launchGate.tryAcquire(id)) {
                fail("runtime-busy", "another MKXP engine session is still active")
                return
            }
            if (!transition(RuntimeSessionState.RUNNING)) {
                launchGate.release(id)
                fail("launch-before-ready", "session is not ready")
                return
            }
            startedAt = System.currentTimeMillis()
            val intent = MkxpRuntimeActivity.intent(this@MkxpRuntimeService, id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            activityPending = true
            runCatching { startActivity(intent) }.onFailure {
                activityPending = false
                launchGate.release(id)
                fail("activity-launch-failed", it.message ?: it.javaClass.simpleName)
                maybeCleanup()
            }
        }

        fun stop() {
            synchronized(this) {
                if (state == RuntimeSessionState.STOPPED) return
                if (
                    state != RuntimeSessionState.FAILED && state != RuntimeSessionState.STOPPING &&
                    RuntimeSessionStateMachine.canTransition(state, RuntimeSessionState.STOPPING)
                ) {
                    transitionLocked(RuntimeSessionState.STOPPING)
                }
            }
            if (
                !MkxpRuntimeProcessSessions.requestStop(id) && !activityPending &&
                (!nativeLifecycleStarted || nativeFinalizationComplete)
            ) {
                launchGate.release(id)
                synchronized(this) {
                    if (state == RuntimeSessionState.STOPPING) transitionLocked(RuntimeSessionState.STOPPED)
                }
                maybeCleanup()
            }
        }

        fun destroy() {
            destroyRequested = true
            stop()
            maybeCleanup()
        }

        private fun maybeCleanup() {
            if (
                !destroyRequested || preparationInFlight || activityPending || nativeFinalizationInFlight ||
                (nativeLifecycleStarted && !nativeFinalizationComplete) ||
                MkxpRuntimeProcessSessions.hasAttachedActivity(id)
            ) return
            cleanup()
        }

        private fun cleanup() {
            if (!cleanedUp.compareAndSet(false, true)) return
            launchGate.release(id)
            MkxpRuntimeProcessSessions.unregister(id)
            val deleteWorkspace = Runnable {
                try {
                    if (preserveWorkspaceForRecovery) {
                        diagnostic(
                            "save-recovery-preserved",
                            "session workspace was retained because persistent save publication failed",
                            mapOf("recoverySessionId" to id),
                            DiagnosticSeverity.WARNING,
                        )
                    } else {
                        filesDir.toPath().resolve("mkxp-sessions").resolve(id).toFile().deleteRecursively()
                    }
                } finally {
                    liveSessions.decrementAndGet()
                    maybeShutdownExecutor()
                }
            }
            runCatching { executor.execute(deleteWorkspace) }.onFailure { deleteWorkspace.run() }
        }

        override fun attached(): MkxpActivityAttachment? = synchronized(this) {
            activityPending = false
            activityLaunch?.let { launch ->
                MkxpActivityAttachment(
                    launch,
                    stopRequested = state != RuntimeSessionState.RUNNING || destroyRequested,
                )
            }
        }

        override fun started() {
            nativeLifecycleStarted = true
            nativeFinalizationComplete = false
        }

        override fun paused() = synchronized(this) {
            mkxpActivityPauseTransition(state)?.let(::transitionLocked)
            Unit
        }

        override fun resumed() = synchronized(this) {
            mkxpActivityResumeTransition(state)?.let(::transitionLocked)
            Unit
        }

        override fun exited(code: Int) {
            if (code != 0) {
                synchronized(this) {
                    pendingExitCode = code
                    failureCode = "native-engine-exit-$code"
                    diagnostic(
                        "native-engine-exit",
                        "mkxp-z returned a non-zero exit status",
                        mapOf("exitCode" to code.toString()),
                        DiagnosticSeverity.ERROR,
                    )
                    if (state != RuntimeSessionState.FAILED && state != RuntimeSessionState.STOPPED) {
                        transitionLocked(RuntimeSessionState.FAILED)
                    }
                }
                return
            }
            synchronized(this) {
                pendingExitCode = code
                if (state == RuntimeSessionState.RUNNING || state == RuntimeSessionState.PAUSED) {
                    transitionLocked(RuntimeSessionState.STOPPING)
                }
            }
        }
        override fun failed(code: String) = fail(code, code)
        override fun detached() {
            activityPending = false
            synchronized(this) {
                if (state == RuntimeSessionState.RUNNING || state == RuntimeSessionState.PAUSED) {
                    transitionLocked(RuntimeSessionState.STOPPING)
                }
                if (state == RuntimeSessionState.STOPPING) {
                    if (!nativeLifecycleStarted) transitionLocked(RuntimeSessionState.STOPPED)
                }
            }
            if (nativeLifecycleStarted) finalizeNativeLifecycle() else {
                launchGate.release(id)
                maybeCleanup()
            }
        }

        private fun finalizeNativeLifecycle() {
            if (!nativeFinalizationStarted.compareAndSet(false, true)) return
            nativeFinalizationInFlight = true
            val finalize = Runnable {
                val result = runCatching {
                    val content = prepared ?: throw IllegalStateException("materialized game content is unavailable")
                    val spec = saveSpec ?: throw IllegalStateException("save policy is unavailable")
                    savePersistence.persist(request.gameId, buildId, content.root, spec)
                }
                synchronized(this) {
                    result.onSuccess { transfer ->
                        diagnostic(
                            "saves-persisted",
                            "RGSS saves were atomically persisted before session cleanup",
                            mapOf(
                                "files" to transfer.fileCount.toString(),
                                "bytes" to transfer.totalBytes.toString(),
                                "buildId" to buildId,
                            ),
                        )
                        if (state == RuntimeSessionState.STOPPING) {
                            transitionLocked(RuntimeSessionState.STOPPED)
                        }
                    }.onFailure { error ->
                        preserveWorkspaceForRecovery = true
                        diagnostic(
                            "save-persist-failed",
                            error.message ?: error.javaClass.simpleName,
                            mapOf("buildId" to buildId),
                            DiagnosticSeverity.ERROR,
                        )
                        if (state == RuntimeSessionState.STOPPING) {
                            failureCode = "save-persist-failed"
                            transitionLocked(RuntimeSessionState.FAILED)
                        }
                    }
                    nativeFinalizationComplete = true
                    nativeFinalizationInFlight = false
                }
                notifySaveLocations()
                launchGate.release(id)
                maybeCleanup()
            }
            runCatching { executor.execute(finalize) }.onFailure { finalize.run() }
        }

        fun transition(target: RuntimeSessionState): Boolean = synchronized(this) { transitionLocked(target) }
        private fun transitionLocked(target: RuntimeSessionState): Boolean {
            if (state == target) return true
            if (!RuntimeSessionStateMachine.canTransition(state, target)) return false
            state = target
            notifyStateLocked()
            return true
        }
        fun snapshot(): RuntimeSessionSnapshot = synchronized(this) {
            RuntimeSessionSnapshot(
                RUNTIME_SESSION_PROTOCOL_VERSION,
                id,
                state,
                startedAt,
                publishedMkxpExitCode(state, pendingExitCode),
                failureCode,
            )
        }
        fun notifyState() = synchronized(this) { notifyStateLocked() }
        private fun notifyStateLocked() { runCatching { callback.onStateChanged(RuntimeBundleCodec.encode(snapshot())) } }
        private fun fail(code: String, detail: String) = synchronized(this) {
            if (state == RuntimeSessionState.STOPPED || state == RuntimeSessionState.FAILED) return@synchronized
            failureCode = code
            state = RuntimeSessionState.FAILED
            diagnostic(code, detail, emptyMap(), DiagnosticSeverity.ERROR)
            notifyStateLocked()
        }
        fun saveLocations() = RuntimeSaveLocations(
            RUNTIME_SESSION_PROTOCOL_VERSION,
            id,
            runCatching { saveSpec?.reportedPaths(prepared?.root).orEmpty() }
                .getOrElse { emptyList() }
                .take(MAX_REPORTED_SAVE_LOCATIONS)
                .map { path ->
                    RuntimeSaveLocation(
                        if (path.kind == MkxpSavePathKind.FILE) SaveLocationKind.FILE else SaveLocationKind.DIRECTORY,
                        path.relativePath,
                        true,
                    )
                },
        )
        private fun notifySaveLocations() { runCatching { callback.onSaveLocationsChanged(RuntimeBundleCodec.encode(saveLocations())) } }
        private fun diagnostic(code: String, message: String, fields: Map<String, String>, severity: DiagnosticSeverity = DiagnosticSeverity.INFO) {
            val value = RuntimeDiagnostic(
                RUNTIME_SESSION_PROTOCOL_VERSION, id, sequence.getAndIncrement(), System.currentTimeMillis(), severity, code, message, fields,
            )
            runCatching { callback.onDiagnostic(RuntimeBundleCodec.encode(value)) }
        }
        fun diagnosticText(): String = buildString {
            append("runtime=").append(RUNTIME_ID).append('\n')
            append("session=").append(id).append('\n')
            append("state=").append(state.name).append('\n')
            append("nativeEngine=").append(MkxpNativeBridge.available).append('\n')
            append("nativeValidation=").append(MkxpNativeBridge.validation.code).append('\n')
            MkxpNativeBridge.capability?.let {
                append("nativeAbi=").append(it.abi).append('\n')
                append("nativeVersion=").append(it.runtimeVersion).append('\n')
                append("nativeProtocol=").append(it.bootstrapProtocol).append('\n')
                append("nativeEngineApi=").append(it.engineApiVersion).append('\n')
            }
            prepared?.plan?.let { append("rgss=").append(it.generation.name).append('\n').append("scripts=").append(it.scriptsArchive).append('\n') }
            failureCode?.let { append("failure=").append(it).append('\n') }
        }
    }

    private companion object {
        const val RUNTIME_ID = "mkxp-rgss"
        const val MAX_REPORTED_SAVE_LOCATIONS = 64
        val SUPPORTED_ENGINES = setOf(EngineKind.RPG_MAKER_XP, EngineKind.RPG_MAKER_VX, EngineKind.RPG_MAKER_VX_ACE)
    }
}

private data class PreparedMkxpSession(
    val content: MaterializedMkxpContent,
    val saveSpec: MkxpSaveSpec,
    val restored: MkxpSaveTransfer,
)
