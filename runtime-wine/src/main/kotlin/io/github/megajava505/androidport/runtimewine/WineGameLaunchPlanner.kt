package io.github.megajava505.androidport.runtimewine

import io.github.megajava505.androidport.detection.GuestArchitecture
import io.github.megajava505.androidport.detection.PeSubsystem
import io.github.megajava505.androidport.runtimeapi.RuntimeLaunchRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeNetworkPolicy
import io.github.megajava505.androidport.runtimeapi.RuntimeSessionContractValidator
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

internal data class WineGameLaunchPlan(
    val command: List<String>,
    val cleanupCommand: List<String>,
    val environment: Map<String, String>,
    val workingDirectory: Path,
    val logFile: Path,
    val networkPolicy: RuntimeNetworkPolicy,
    val inputProfileId: String?,
)

internal data class WineGameLaunchPlanResult(
    val ready: Boolean,
    val code: String,
    val detail: String,
    val plan: WineGameLaunchPlan? = null,
)

/** Builds a shell-free Box64/Wine command but never starts guest code. */
internal class WineGameLaunchPlanner(
    private val verifier: WineRuntimeBundleVerifier = WineRuntimeBundleVerifier(),
) {
    fun create(
        packagedBox64: Path,
        bundleRoot: Path,
        workspace: PreparedWineGameWorkspace,
        request: RuntimeLaunchRequest,
    ): WineGameLaunchPlanResult = runCatching {
        createChecked(packagedBox64, bundleRoot, workspace, request, verifier.verify(bundleRoot))
    }.getOrElse { error ->
        rejected("wine-game-plan-io-error", error.javaClass.simpleName)
    }

    internal fun createVerified(
        packagedBox64: Path,
        bundleRoot: Path,
        workspace: PreparedWineGameWorkspace,
        request: RuntimeLaunchRequest,
        bundleStatus: WineRuntimeBundleStatus,
    ): WineGameLaunchPlanResult = runCatching {
        createChecked(packagedBox64, bundleRoot, workspace, request, bundleStatus)
    }.getOrElse { error ->
        rejected("wine-game-plan-io-error", error.javaClass.simpleName)
    }

    private fun createChecked(
        packagedBox64: Path,
        bundleRoot: Path,
        workspace: PreparedWineGameWorkspace,
        request: RuntimeLaunchRequest,
        bundleStatus: WineRuntimeBundleStatus,
    ): WineGameLaunchPlanResult {
        val violations = RuntimeSessionContractValidator.validate(request)
        if (violations.isNotEmpty()) {
            return rejected(
                "wine-game-plan-request-invalid",
                violations.take(MAX_REPORTED_VIOLATIONS).joinToString { "${it.path}:${it.code}" },
            )
        }
        if (!bundleStatus.ready) return rejected(bundleStatus.code, bundleStatus.detail)

        val box64 = packagedBox64.toAbsolutePath().normalize()
        if (Files.isSymbolicLink(box64) || !Files.isRegularFile(box64, LinkOption.NOFOLLOW_LINKS)) {
            return rejected("wine-game-box64-missing", "packaged Box64 executable is unavailable")
        }
        val bundle = bundleRoot.toAbsolutePath().normalize()
        val wine64 = bundle.resolve("wine/bin/wine64")
        val wineserver = bundle.resolve("wine/bin/wineserver")
        val unixLibraries = bundle.resolve("wine/lib/wine/x86_64-unix")
        val missing = listOf(wine64, wineserver).firstOrNull { path ->
            Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
        }
        if (missing != null) {
            return rejected("wine-game-component-missing", bundle.relativize(missing).toString())
        }
        if (Files.isSymbolicLink(unixLibraries) || !Files.isDirectory(unixLibraries, LinkOption.NOFOLLOW_LINKS)) {
            return rejected("wine-game-component-missing", "wine/lib/wine/x86_64-unix")
        }

        val expectedEntry = workspace.content.root.resolve(request.entryPoint).normalize()
        if (
            expectedEntry != workspace.entryPoint ||
            !expectedEntry.startsWith(workspace.content.root) ||
            Files.isSymbolicLink(expectedEntry) ||
            !Files.isRegularFile(expectedEntry, LinkOption.NOFOLLOW_LINKS)
        ) {
            return rejected("wine-game-workspace-mismatch", "prepared entry point does not match launch request")
        }
        if (
            workspace.entryPointMetadata.architecture != GuestArchitecture.X86_64 ||
            workspace.entryPointMetadata.subsystem !in SUPPORTED_SUBSYSTEMS
        ) {
            return rejected("wine-game-workspace-mismatch", "prepared PE capability does not match Wine baseline")
        }
        val prefixDirectories = listOf(
            workspace.prefix.namespaceRoot,
            workspace.prefix.prefix,
            workspace.prefix.home,
            workspace.prefix.temporary,
            workspace.prefix.logs,
        )
        if (prefixDirectories.any { Files.isSymbolicLink(it) || !Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }) {
            return rejected("wine-game-prefix-invalid", "persistent prefix directory is unavailable or unsafe")
        }
        if (
            workspace.logFile.parent != workspace.prefix.logs ||
            Files.isSymbolicLink(workspace.logFile) ||
            (Files.exists(workspace.logFile, LinkOption.NOFOLLOW_LINKS) &&
                !Files.isRegularFile(workspace.logFile, LinkOption.NOFOLLOW_LINKS))
        ) {
            return rejected("wine-game-log-invalid", "session log path is unavailable or unsafe")
        }

        val environment = linkedMapOf(
            "HOME" to workspace.prefix.home.toString(),
            "TMPDIR" to workspace.prefix.temporary.toString(),
            "WINEARCH" to "win64",
            "WINEPREFIX" to workspace.prefix.prefix.toString(),
            "WINEDLLPATH" to bundle.resolve("wine/lib/wine").toString(),
            "WINESERVER" to wineserver.toString(),
            "WINEDEBUG" to "-all,err+all,warn+all",
            "BOX64_PATH" to bundle.resolve("wine/bin").toString(),
            "BOX64_LD_LIBRARY_PATH" to unixLibraries.toString(),
            "BOX64_DYNAREC" to "1",
            "BOX64_LOG" to "1",
            "BOX64_NOBANNER" to "1",
        )
        return WineGameLaunchPlanResult(
            ready = true,
            code = "wine-game-plan-ready",
            detail = "fixed Box64/Wine process plan is prepared; execution capability remains gated",
            plan = WineGameLaunchPlan(
                command = listOf(box64.toString(), wine64.toString(), workspace.entryPoint.toString()) +
                    request.launchArguments,
                cleanupCommand = listOf(box64.toString(), wineserver.toString(), "-k"),
                environment = environment,
                workingDirectory = workspace.entryPoint.parent,
                logFile = workspace.logFile,
                networkPolicy = request.networkPolicy,
                inputProfileId = request.inputProfileId,
            ),
        )
    }

    private fun rejected(code: String, detail: String) = WineGameLaunchPlanResult(
        ready = false,
        code = code,
        detail = detail.take(MAX_DETAIL_LENGTH),
    )

    private companion object {
        const val MAX_DETAIL_LENGTH = 512
        const val MAX_REPORTED_VIOLATIONS = 4
        val SUPPORTED_SUBSYSTEMS = setOf(PeSubsystem.WINDOWS_GUI, PeSubsystem.WINDOWS_CONSOLE)
    }
}
