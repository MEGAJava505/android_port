package io.github.megajava505.androidport.runtimewine

import io.github.megajava505.androidport.detection.GuestArchitecture
import io.github.megajava505.androidport.detection.PeAnalyzer
import io.github.megajava505.androidport.detection.PeMetadata
import io.github.megajava505.androidport.detection.PeSubsystem
import io.github.megajava505.androidport.detection.PathResult
import io.github.megajava505.androidport.detection.SafeRelativePath
import io.github.megajava505.androidport.runtimeapi.RuntimeLaunchRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionContractValidator
import java.io.IOException
import java.nio.file.Files
import java.nio.file.FileAlreadyExistsException
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.Comparator
import java.util.concurrent.atomic.AtomicBoolean

internal data class PreparedWineGameWorkspace(
    val sessionRoot: Path,
    val content: MaterializedWineContent,
    val entryPoint: Path,
    val entryPointMetadata: PeMetadata,
    val prefix: WinePrefixPaths,
    val logFile: Path,
)

internal data class WineGameWorkspaceResult(
    val ready: Boolean,
    val code: String,
    val detail: String,
    val lease: WineGameWorkspaceLease? = null,
)

internal class WineGameWorkspaceLease(
    val workspace: PreparedWineGameWorkspace,
    private val prefixLease: WinePrefixLease,
    private val discardSession: (Path) -> Unit,
) : AutoCloseable {
    private val closed = AtomicBoolean(false)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            runCatching { discardSession(workspace.sessionRoot) }
        } finally {
            prefixLease.close()
        }
    }
}

/**
 * Reserves an ephemeral game tree and a persistent per-build Wine prefix.
 * It validates the selected executable without starting guest code.
 */
internal class WineGameWorkspaceManager(
    sessionsRoot: Path,
    private val prefixManager: WinePrefixManager,
    private val materializer: WineContentMaterializer = WineContentMaterializer(),
) {
    private val sessionsRoot = sessionsRoot.toAbsolutePath().normalize()

    fun prepare(
        sessionId: String,
        request: RuntimeLaunchRequest,
        source: WineContentSource,
    ): WineGameWorkspaceResult {
        val violations = RuntimeSessionContractValidator.validate(request)
        if (violations.isNotEmpty()) {
            return rejected(
                "wine-workspace-request-invalid",
                violations.take(MAX_REPORTED_VIOLATIONS).joinToString { "${it.path}:${it.code}" },
            )
        }
        if (!SESSION_ID.matches(sessionId) || sessionId == "." || sessionId == "..") {
            return rejected("wine-workspace-session-invalid", "invalid private session identifier")
        }
        return runCatching { prepareChecked(sessionId, request, source) }.getOrElse { error ->
            if (error is WorkspaceFailure) {
                rejected(error.code, error.message ?: error.code)
            } else {
                rejected("wine-workspace-io-error", error.javaClass.simpleName)
            }
        }
    }

    private fun prepareChecked(
        sessionId: String,
        request: RuntimeLaunchRequest,
        source: WineContentSource,
    ): WineGameWorkspaceResult {
        prepareSessionsRoot()
        val session = sessionsRoot.resolve(sessionId).normalize()
        ensureChild(session, sessionsRoot)
        if (Files.exists(session, LinkOption.NOFOLLOW_LINKS)) {
            throw WorkspaceFailure("wine-workspace-session-exists", "session workspace already exists")
        }
        try {
            Files.createDirectory(session)
        } catch (_: FileAlreadyExistsException) {
            throw WorkspaceFailure("wine-workspace-session-exists", "session workspace already exists")
        }

        var prefixLease: WinePrefixLease? = null
        var content: MaterializedWineContent? = null
        try {
            val prefix = prefixManager.acquire(request.gameId, request.fingerprint)
            if (!prefix.acquired || prefix.lease == null) {
                throw WorkspaceFailure(prefix.code, prefix.detail)
            }
            prefixLease = prefix.lease
            content = materializer.materialize(
                source = source,
                destination = session.resolve(CONTENT_DIRECTORY),
                disabledPaths = request.compatibilityOverlay?.disabledPluginPaths.orEmpty(),
            )
            val relativeEntry = when (val normalized = SafeRelativePath.normalize(request.entryPoint)) {
                is PathResult.Invalid -> throw WorkspaceFailure(
                    "wine-entry-point-invalid",
                    normalized.reason,
                )
                is PathResult.Valid -> normalized.path
            }
            if (relativeEntry != request.entryPoint) {
                throw WorkspaceFailure("wine-entry-point-invalid", "entry point is not canonical")
            }
            val entryPoint = content.root.resolve(relativeEntry).normalize()
            if (
                entryPoint == content.root ||
                !entryPoint.startsWith(content.root) ||
                Files.isSymbolicLink(entryPoint) ||
                !Files.isRegularFile(entryPoint, LinkOption.NOFOLLOW_LINKS)
            ) {
                throw WorkspaceFailure("wine-entry-point-missing", "selected executable is unavailable")
            }
            val metadata = Files.newInputStream(entryPoint).use { input -> PeAnalyzer.analyze(input) }
                ?: throw WorkspaceFailure("wine-entry-point-not-pe", "selected entry point is not a valid PE image")
            if (metadata.architecture != GuestArchitecture.X86_64) {
                throw WorkspaceFailure(
                    "wine-entry-architecture-unsupported",
                    "headless Wine bundle currently supports only x86_64 PE images",
                )
            }
            if (metadata.subsystem !in SUPPORTED_SUBSYSTEMS) {
                throw WorkspaceFailure(
                    "wine-entry-subsystem-unsupported",
                    "PE subsystem ${metadata.subsystem.name} is not a Windows game executable",
                )
            }
            val workspace = PreparedWineGameWorkspace(
                sessionRoot = session,
                content = content,
                entryPoint = entryPoint,
                entryPointMetadata = metadata,
                prefix = prefixLease.paths,
                logFile = prefixLease.paths.logs.resolve("session-$sessionId.log"),
            )
            return WineGameWorkspaceResult(
                ready = true,
                code = "wine-workspace-ready",
                detail = "game content and persistent prefix are prepared",
                lease = WineGameWorkspaceLease(workspace, prefixLease, ::discardSession),
            )
        } catch (error: Exception) {
            content?.let { runCatching { materializer.discard(it) } }
            runCatching { discardSession(session) }
            prefixLease?.close()
            throw error
        }
    }

    private fun prepareSessionsRoot() {
        if (!Files.exists(sessionsRoot, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(sessionsRoot)
        if (Files.isSymbolicLink(sessionsRoot) || !Files.isDirectory(sessionsRoot, LinkOption.NOFOLLOW_LINKS)) {
            throw WorkspaceFailure("wine-workspace-root-invalid", "session root must be a real directory")
        }
    }

    private fun discardSession(session: Path) {
        val normalized = session.toAbsolutePath().normalize()
        ensureChild(normalized, sessionsRoot)
        if (!Files.exists(normalized, LinkOption.NOFOLLOW_LINKS)) return
        Files.walk(normalized).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists)
        }
    }

    private fun ensureChild(target: Path, parent: Path) {
        if (target == parent || !target.startsWith(parent)) {
            throw WorkspaceFailure("wine-workspace-session-invalid", "session path escaped private storage")
        }
    }

    private fun rejected(code: String, detail: String) = WineGameWorkspaceResult(
        ready = false,
        code = code,
        detail = detail.take(MAX_DETAIL_LENGTH),
    )

    private class WorkspaceFailure(val code: String, detail: String) : IOException(detail)

    private companion object {
        const val CONTENT_DIRECTORY = "game"
        const val MAX_DETAIL_LENGTH = 512
        const val MAX_REPORTED_VIOLATIONS = 4
        val SESSION_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
        val SUPPORTED_SUBSYSTEMS = setOf(PeSubsystem.WINDOWS_GUI, PeSubsystem.WINDOWS_CONSOLE)
    }
}
