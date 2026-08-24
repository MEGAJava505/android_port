package io.github.megajava505.androidport.runtimewine

import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.GuestArchitecture
import io.github.megajava505.androidport.runtimeapi.DiagnosticSeverity
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SERVICE_ACTION
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SESSION_PROTOCOL_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeDiagnostic
import io.github.megajava505.androidport.runtimeapi.RuntimeLaunchRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeProbeResult
import io.github.megajava505.androidport.runtimeapi.RuntimeSaveLocations
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionContractValidator
import io.github.megajava505.androidport.runtimeapi.RuntimeServiceDescriptor
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionSnapshot
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionState
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionStateMachine
import io.github.megajava505.androidport.runtimeipc.IRuntimeService
import io.github.megajava505.androidport.runtimeipc.IRuntimeSessionCallback
import io.github.megajava505.androidport.runtimeipc.RuntimeBundleCodec
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Dormant Binder boundary for the Windows fallback.
 *
 * Normal game probes remain unsupported until the native display/audio/input
 * bridge is implemented and independently device-tested. One exact internal
 * recipe can exercise the fixed headless cmd.exe acceptance gate through the
 * real Binder lifecycle without making Wine available to normal routing.
 */
class WineRuntimeService : Service() {
    private val verifier = WineRuntimeBundleVerifier()
    private val packagedBox64Verifier = PackagedBox64Verifier()
    private val smokePlanner = WineHeadlessSmokePlanner(verifier)
    private val diagnosticContentMaterializer = WineContentMaterializer(
        maxEntries = 1,
        maxFileBytes = MAX_DIAGNOSTIC_CONTENT_BYTES,
        maxTotalBytes = MAX_DIAGNOSTIC_CONTENT_BYTES,
        maxDepth = 1,
    )
    private val sessions = ConcurrentHashMap<String, Session>()
    private val diagnosticsExecutor = Executors.newSingleThreadExecutor()
    private val smokeExecutionExecutor = Executors.newSingleThreadExecutor()
    private val smokeExecutionInUse = AtomicBoolean(false)
    private val bundleCacheLock = Any()
    private var cachedBundleGeneration: String? = null
    private var cachedBundleStatus: WineRuntimeBundleStatus? = null
    private val runtimeRoot by lazy(LazyThreadSafetyMode.NONE) {
        filesDir.toPath().resolve("wine-runtime")
    }
    private val bundleAccessLock by lazy(LazyThreadSafetyMode.NONE) {
        WineBundleAccessLock(runtimeRoot)
    }
    private val bundleRoot by lazy(LazyThreadSafetyMode.NONE) {
        runtimeRoot.resolve("bundle")
    }
    private val packagedBox64Path by lazy(LazyThreadSafetyMode.NONE) {
        java.io.File(applicationInfo.nativeLibraryDir, "libbox64.so").toPath()
    }
    private val packagedBox64 by lazy(LazyThreadSafetyMode.NONE) {
        packagedBox64Verifier.verify(packagedBox64Path, BuildConfig.BOX64_SHA256)
    }
    private val smokeSessionsRoot by lazy(LazyThreadSafetyMode.NONE) {
        runtimeRoot.resolve("sessions")
    }

    private val binder = object : IRuntimeService.Stub() {
        override fun getProtocolVersion(): Int = RUNTIME_SESSION_PROTOCOL_VERSION

        override fun getRuntimeDescriptor(): Bundle = RuntimeBundleCodec.encode(
            RuntimeServiceDescriptor(
                protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
                runtimeId = WineRuntimeBaseline.RUNTIME_ID,
                runtimeVersion = BuildConfig.RUNTIME_VERSION,
            ),
        )

        override fun probe(request: Bundle): Bundle {
            val probe = RuntimeBundleCodec.decodeProbeRequest(request)
                ?: throw IllegalArgumentException("invalid runtime probe request")
            val bundle = verifyBundlePreflight()
            val box64 = packagedBox64
            val diagnosticGate = WineHeadlessDiagnosticContract.matches(probe)
            val reasons = buildList {
                if (!diagnosticGate && probe.engine !in WINDOWS_FALLBACK_ENGINES) add("engine-unsupported")
                if (WineRuntimeBaseline.HOST_ABI !in Build.SUPPORTED_ABIS) add("host-abi-unsupported")
                if (!diagnosticGate && probe.architecture != GuestArchitecture.X86_64) {
                    add("guest-architecture-unproven")
                }
                if (!box64.ready) add(box64.code)
                if (!bundle.ready) add(bundle.code)
                if (!diagnosticGate) add("runtime-scaffold-only")
            }.distinct()
            val supported = diagnosticGate && reasons.isEmpty()
            return RuntimeBundleCodec.encode(
                RuntimeProbeResult(
                    protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
                    supported = supported,
                    score = if (supported) 1 else 0,
                    reasonCodes = reasons,
                    requiredRecipeId = WineHeadlessDiagnosticContract.RECIPE_ID.takeIf { supported },
                ),
            )
        }

        override fun createSession(launchRequest: Bundle, callback: IRuntimeSessionCallback): String {
            val request = RuntimeBundleCodec.decodeLaunchRequest(launchRequest)
                ?: throw IllegalArgumentException("invalid runtime launch request")
            require(RuntimeSessionContractValidator.validate(request).isEmpty()) {
                "runtime launch request violates protocol contract"
            }
            val id = UUID.randomUUID().toString()
            sessions[id] = Session(
                id,
                request,
                callback,
                diagnosticContentMaterializer::discard,
            ).also(Session::notifyState)
            return id
        }

        override fun requestPrepare(sessionId: String) {
            val session = sessions[sessionId] ?: return
            if (!session.transition(RuntimeSessionState.PREPARING)) return
            if (!session.isDiagnosticSmokeRequest()) {
                session.fail("runtime-scaffold-only")
                return
            }
            val box64 = packagedBox64
            session.diagnostic(box64.code, box64.detail, box64.ready)
            if (!box64.ready) {
                session.fail(box64.code)
                return
            }
            val status = verifyBundlePreflight()
            session.diagnostic(status.code, status.detail, status.ready)
            if (!status.ready) {
                session.fail(status.code)
                return
            }
            val materialized = runCatching {
                val content = diagnosticContentMaterializer.materialize(
                    source = AndroidWineContentSource(contentResolver, Uri.parse(session.contentUri())),
                    destination = smokeSessionsRoot.resolve(session.id).resolve(DIAGNOSTIC_CONTENT_DIRECTORY),
                )
                try {
                    verifyDiagnosticContent(content)
                    content
                } catch (error: Exception) {
                    runCatching { diagnosticContentMaterializer.discard(content) }
                    throw error
                }
            }.getOrElse { error ->
                session.diagnostic(
                    "diagnostic-content-prepare-failed",
                    error.message ?: error.javaClass.simpleName,
                    false,
                )
                session.fail("diagnostic-content-prepare-failed")
                return
            }
            session.diagnostic(
                "diagnostic-content-prepared",
                "read-only diagnostic content was atomically materialized",
                true,
                fields = mapOf(
                    "files" to materialized.files.toString(),
                    "bytes" to materialized.bytes.toString(),
                ),
            )
            val smoke = smokePlanner.createVerified(
                packagedBox64 = packagedBox64Path,
                bundleRoot = bundleRoot,
                sessionsRoot = smokeSessionsRoot,
                sessionId = session.id,
                bundleStatus = status,
            )
            session.diagnostic(smoke.code, smoke.detail, smoke.ready)
            if (!smoke.ready || smoke.plan == null) {
                runCatching { diagnosticContentMaterializer.discard(materialized) }
                session.fail(smoke.code)
                return
            }
            if (!session.prepare(smoke.plan, materialized)) {
                runCatching { diagnosticContentMaterializer.discard(materialized) }
            }
        }

        override fun requestLaunch(sessionId: String) {
            val session = sessions[sessionId] ?: return
            if (!smokeExecutionInUse.compareAndSet(false, true)) {
                session.fail("wine-runtime-busy")
                return
            }
            val lease = ExecutionLease { smokeExecutionInUse.set(false) }
            if (!session.beginLaunch()) {
                lease.close()
                session.fail("headless-smoke-not-ready")
                return
            }
            val future = runCatching {
                smokeExecutionExecutor.submit {
                    try {
                        session.finish(executeSmokeGate(session.id))
                    } finally {
                        lease.close()
                    }
                }
            }.getOrElse { error ->
                lease.close()
                session.fail("headless-smoke-submit-failed")
                session.diagnostic("headless-smoke-submit-failed", error.javaClass.simpleName, false)
                return
            }
            session.attachExecution(future, lease)
        }

        override fun requestPause(sessionId: String) = Unit
        override fun requestResume(sessionId: String) = Unit

        override fun requestStop(sessionId: String) {
            sessions[sessionId]?.stop()
        }

        override fun getSessionSnapshot(sessionId: String): Bundle =
            sessions[sessionId]?.snapshot()?.let(RuntimeBundleCodec::encode) ?: Bundle.EMPTY

        override fun getSaveLocations(sessionId: String): Bundle = sessions[sessionId]?.let { session ->
            RuntimeBundleCodec.encode(
                RuntimeSaveLocations(RUNTIME_SESSION_PROTOCOL_VERSION, session.id, emptyList()),
            )
        } ?: Bundle.EMPTY

        override fun openDiagnostics(sessionId: String): ParcelFileDescriptor {
            val session = sessions[sessionId] ?: throw IllegalArgumentException("unknown session")
            val pipe = ParcelFileDescriptor.createPipe()
            diagnosticsExecutor.execute {
                FileOutputStream(pipe[1].fileDescriptor).bufferedWriter().use { writer ->
                    writer.write(session.diagnosticText())
                }
                pipe[1].close()
            }
            return pipe[0]
        }

        override fun destroySession(sessionId: String) {
            sessions.remove(sessionId)?.stop()
        }
    }

    override fun onBind(intent: Intent): IBinder? = binder.takeIf { intent.action == RUNTIME_SERVICE_ACTION }

    override fun onDestroy() {
        sessions.keys.toList().forEach { sessions.remove(it)?.stop() }
        smokeExecutionExecutor.shutdownNow()
        diagnosticsExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun verifyBundlePreflight(): WineRuntimeBundleStatus = runCatching {
        bundleAccessLock.withExclusive {
            val generation = inventoryGeneration()
            synchronized(bundleCacheLock) {
                if (generation != null && generation == cachedBundleGeneration) {
                    cachedBundleStatus?.let { return@withExclusive it }
                }
            }
            verifier.verify(bundleRoot).also { status -> cacheBundleStatus(generation, status) }
        }
    }.getOrElse { error ->
        WineRuntimeBundleStatus(false, "bundle-lock-failed", error.javaClass.simpleName)
    }

    private fun executeSmokeGate(sessionId: String): WineHeadlessSmokeResult = runCatching {
        bundleAccessLock.withExclusive {
            val status = verifier.verify(bundleRoot)
            cacheBundleStatus(inventoryGeneration(), status)
            if (!status.ready) {
                return@withExclusive WineHeadlessSmokeResult(false, status.code, status.detail)
            }
            val refreshed = smokePlanner.createVerified(
                packagedBox64 = packagedBox64Path,
                bundleRoot = bundleRoot,
                sessionsRoot = smokeSessionsRoot,
                sessionId = sessionId,
                bundleStatus = status,
            )
            val plan = refreshed.plan
            if (!refreshed.ready || plan == null) {
                return@withExclusive WineHeadlessSmokeResult(false, refreshed.code, refreshed.detail)
            }
            WineHeadlessSmokeExecutor().execute(plan)
        }
    }.getOrElse { error ->
        WineHeadlessSmokeResult(false, "headless-smoke-bundle-lock-failed", error.javaClass.simpleName)
    }

    private fun cacheBundleStatus(generation: String?, status: WineRuntimeBundleStatus) {
        synchronized(bundleCacheLock) {
            cachedBundleGeneration = generation
            cachedBundleStatus = status.takeIf { generation != null }
        }
    }

    private fun inventoryGeneration(): String? {
        val inventory = bundleRoot.resolve(WineRuntimeBaseline.INVENTORY_NAME)
        if (Files.isSymbolicLink(inventory) || !Files.isRegularFile(inventory, LinkOption.NOFOLLOW_LINKS)) return null
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(inventory).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verifyDiagnosticContent(content: MaterializedWineContent) {
        if (
            content.files != 1 ||
            content.directories != 0 ||
            content.skippedEntries != 0 ||
            content.bytes > MAX_DIAGNOSTIC_CONTENT_BYTES
        ) {
            throw IOException("diagnostic content must contain exactly one bounded file")
        }
        val entryPoint = content.root.resolve(WineHeadlessDiagnosticContract.ENTRY_POINT).normalize()
        if (
            entryPoint.parent != content.root ||
            Files.isSymbolicLink(entryPoint) ||
            !Files.isRegularFile(entryPoint, LinkOption.NOFOLLOW_LINKS)
        ) {
            throw IOException("diagnostic content entry point is unavailable")
        }
    }

    private class Session(
        val id: String,
        private val request: RuntimeLaunchRequest,
        private val callback: IRuntimeSessionCallback,
        private val discardContent: (MaterializedWineContent) -> Unit,
    ) {
        @Volatile private var state = RuntimeSessionState.CREATED
        private var startedAtEpochMillis: Long? = null
        private var exitCode: Int? = null
        private var failureCode: String? = null
        private var lastDiagnostic = "runtime scaffold has not inspected a bundle"
        private var smokePlan: WineHeadlessSmokePlan? = null
        private var materializedContent: MaterializedWineContent? = null
        private var execution: Future<*>? = null
        private var executionLease: ExecutionLease? = null
        private val sequence = AtomicLong()

        fun transition(target: RuntimeSessionState): Boolean = synchronized(this) {
            if (target == state) return@synchronized true
            if (!RuntimeSessionStateMachine.canTransition(state, target)) return@synchronized false
            state = target
            notifyStateLocked()
            true
        }

        fun isDiagnosticSmokeRequest(): Boolean = WineHeadlessDiagnosticContract.matches(request)

        fun contentUri(): String = request.contentUri

        fun prepare(plan: WineHeadlessSmokePlan, content: MaterializedWineContent): Boolean = synchronized(this) {
            if (state != RuntimeSessionState.PREPARING) return@synchronized false
            smokePlan = plan
            materializedContent = content
            transitionLocked(RuntimeSessionState.READY)
            true
        }

        fun beginLaunch(): Boolean = synchronized(this) {
            if (state != RuntimeSessionState.READY || smokePlan == null) return@synchronized false
            startedAtEpochMillis = System.currentTimeMillis()
            transitionLocked(RuntimeSessionState.RUNNING)
            true
        }

        fun attachExecution(future: Future<*>, lease: ExecutionLease) {
            val cancel = synchronized(this) {
                if (state == RuntimeSessionState.RUNNING) {
                    execution = future
                    executionLease = lease
                    false
                } else {
                    true
                }
            }
            if (cancel) {
                future.cancel(true)
                lease.close()
            }
        }

        fun finish(result: WineHeadlessSmokeResult) {
            diagnostic(
                code = result.code,
                detail = result.detail,
                ready = result.passed,
                executionEnabled = true,
                fields = buildMap {
                    result.exitCode?.let { put("exitCode", it.toString()) }
                    put("logBytes", result.logBytes.toString())
                    put("droppedLogBytes", result.droppedLogBytes.toString())
                },
            )
            synchronized(this) {
                if (state != RuntimeSessionState.RUNNING) return@synchronized
                execution = null
                executionLease = null
                if (result.passed) {
                    transitionLocked(RuntimeSessionState.STOPPING)
                    exitCode = result.exitCode
                    transitionLocked(RuntimeSessionState.STOPPED)
                } else {
                    exitCode = result.exitCode
                    failureCode = result.code
                    transitionLocked(RuntimeSessionState.FAILED)
                }
            }
        }

        fun fail(code: String) = synchronized(this) {
            if (state in TERMINAL_STATES) return@synchronized
            if (!RuntimeSessionStateMachine.canTransition(state, RuntimeSessionState.FAILED)) return@synchronized
            failureCode = code
            state = RuntimeSessionState.FAILED
            notifyStateLocked()
        }

        fun stop() {
            val pending = synchronized(this) {
                when (state) {
                    RuntimeSessionState.CREATED -> transitionLocked(RuntimeSessionState.STOPPED)
                    RuntimeSessionState.PREPARING,
                    RuntimeSessionState.READY,
                    RuntimeSessionState.RUNNING,
                    RuntimeSessionState.PAUSED,
                    RuntimeSessionState.FAILED,
                    -> {
                        transitionLocked(RuntimeSessionState.STOPPING)
                        transitionLocked(RuntimeSessionState.STOPPED)
                    }
                    RuntimeSessionState.STOPPING -> transitionLocked(RuntimeSessionState.STOPPED)
                    RuntimeSessionState.STOPPED -> Unit
                }
                Triple(
                    execution.also { execution = null },
                    executionLease.also { executionLease = null },
                    materializedContent.also { materializedContent = null },
                )
            }
            pending.first?.cancel(true)
            pending.second?.close()
            pending.third?.let { content -> runCatching { discardContent(content) } }
        }

        fun snapshot(): RuntimeSessionSnapshot = synchronized(this) { snapshotLocked() }
        fun notifyState() = synchronized(this) { notifyStateLocked() }

        fun diagnostic(
            code: String,
            detail: String,
            ready: Boolean,
            executionEnabled: Boolean = false,
            fields: Map<String, String> = emptyMap(),
        ) {
            val diagnostic = synchronized(this) {
                lastDiagnostic = "$code: $detail"
                RuntimeDiagnostic(
                    protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
                    sessionId = id,
                    sequence = sequence.getAndIncrement(),
                    timestampEpochMillis = System.currentTimeMillis(),
                    severity = if (ready) DiagnosticSeverity.WARNING else DiagnosticSeverity.ERROR,
                    code = code,
                    message = detail,
                    fields = fields + ("executionEnabled" to executionEnabled.toString()),
                )
            }
            runCatching { callback.onDiagnostic(RuntimeBundleCodec.encode(diagnostic)) }
        }

        fun diagnosticText(): String = synchronized(this) {
            buildString {
                appendLine("runtimeId=${WineRuntimeBaseline.RUNTIME_ID}")
                appendLine("state=${state.name}")
                appendLine("executionEnabled=${isDiagnosticSmokeRequest()}")
                appendLine("detail=$lastDiagnostic")
            }
        }

        private fun transitionLocked(target: RuntimeSessionState) {
            if (target == state || !RuntimeSessionStateMachine.canTransition(state, target)) return
            state = target
            notifyStateLocked()
        }

        private fun snapshotLocked() = RuntimeSessionSnapshot(
            protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
            sessionId = id,
            state = state,
            startedAtEpochMillis = startedAtEpochMillis,
            exitCode = exitCode,
            failureCode = failureCode,
        )

        private fun notifyStateLocked() {
            runCatching { callback.onStateChanged(RuntimeBundleCodec.encode(snapshotLocked())) }
        }
    }

    private class ExecutionLease(private val release: () -> Unit) : AutoCloseable {
        private val closed = AtomicBoolean(false)

        override fun close() {
            if (closed.compareAndSet(false, true)) release()
        }
    }

    private companion object {
        const val DIAGNOSTIC_CONTENT_DIRECTORY = "game"
        const val MAX_DIAGNOSTIC_CONTENT_BYTES = 64L * 1024L
        val TERMINAL_STATES = setOf(RuntimeSessionState.STOPPED, RuntimeSessionState.FAILED)
        val WINDOWS_FALLBACK_ENGINES = EngineKind.entries - setOf(EngineKind.HTML5)
    }
}
