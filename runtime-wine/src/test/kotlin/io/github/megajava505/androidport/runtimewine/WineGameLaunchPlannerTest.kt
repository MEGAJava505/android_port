package io.github.megajava505.androidport.runtimewine

import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.detection.GuestArchitecture
import io.github.megajava505.androidport.detection.PeMetadata
import io.github.megajava505.androidport.detection.PeSubsystem
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SESSION_PROTOCOL_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeLaunchRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeNetworkPolicy
import java.nio.file.Files
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WineGameLaunchPlannerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun buildsShellFreePerGameCommandAndPrivateEnvironment() {
        val fixture = fixture()
        val request = request().copy(
            launchArguments = listOf("--name=two words", "&not-a-shell-token"),
            networkPolicy = RuntimeNetworkPolicy.ALLOW,
            inputProfileId = "touch-default",
        )

        val result = WineGameLaunchPlanner().createVerified(
            fixture.box64,
            fixture.bundle,
            fixture.workspace,
            request,
            WineRuntimeBundleStatus(true, "bundle-ready", "verified"),
        )

        assertTrue(result.detail, result.ready)
        val plan = requireNotNull(result.plan)
        assertEquals(fixture.box64.toAbsolutePath().toString(), plan.command[0])
        assertEquals(fixture.workspace.entryPoint.toString(), plan.command[2])
        assertEquals(listOf("--name=two words", "&not-a-shell-token"), plan.command.drop(3))
        assertEquals(fixture.workspace.entryPoint.parent, plan.workingDirectory)
        assertEquals(fixture.workspace.prefix.prefix.toString(), plan.environment["WINEPREFIX"])
        assertEquals("1", plan.environment["BOX64_DYNAREC"])
        assertFalse("LD_LIBRARY_PATH" in plan.environment)
        assertEquals(RuntimeNetworkPolicy.ALLOW, plan.networkPolicy)
        assertEquals("touch-default", plan.inputProfileId)
        assertEquals("-k", plan.cleanupCommand.last())
    }

    @Test
    fun propagatesFailedBundleGateWithoutBuildingCommand() {
        val fixture = fixture()

        val result = WineGameLaunchPlanner().createVerified(
            fixture.box64,
            fixture.bundle,
            fixture.workspace,
            request(),
            WineRuntimeBundleStatus(false, "bundle-digest-mismatch", "tampered"),
        )

        assertFalse(result.ready)
        assertEquals("bundle-digest-mismatch", result.code)
        assertNull(result.plan)
    }

    @Test
    fun rejectsWorkspaceThatDoesNotMatchRequestedEntryPoint() {
        val fixture = fixture()
        Files.write(fixture.workspace.content.root.resolve("Other.exe"), byteArrayOf(1))

        val result = WineGameLaunchPlanner().createVerified(
            fixture.box64,
            fixture.bundle,
            fixture.workspace,
            request().copy(entryPoint = "Other.exe"),
            WineRuntimeBundleStatus(true, "bundle-ready", "verified"),
        )

        assertFalse(result.ready)
        assertEquals("wine-game-workspace-mismatch", result.code)
    }

    @Test
    fun rejectsMissingRuntimeComponent() {
        val fixture = fixture(createWineServer = false)

        val result = WineGameLaunchPlanner().createVerified(
            fixture.box64,
            fixture.bundle,
            fixture.workspace,
            request(),
            WineRuntimeBundleStatus(true, "bundle-ready", "verified"),
        )

        assertFalse(result.ready)
        assertEquals("wine-game-component-missing", result.code)
    }

    private fun fixture(createWineServer: Boolean = true): Fixture {
        val root = temporary.newFolder().toPath()
        val bundle = root.resolve("bundle")
        val wine64 = bundle.resolve("wine/bin/wine64")
        val wineserver = bundle.resolve("wine/bin/wineserver")
        val unixLibraries = bundle.resolve("wine/lib/wine/x86_64-unix")
        Files.createDirectories(unixLibraries)
        Files.createDirectories(wine64.parent)
        Files.write(wine64, byteArrayOf(1))
        if (createWineServer) Files.write(wineserver, byteArrayOf(2))
        val box64 = Files.write(root.resolve("libbox64.so"), byteArrayOf(3))
        val session = root.resolve("sessions/session")
        val contentRoot = session.resolve("game")
        Files.createDirectories(contentRoot)
        val entry = Files.write(contentRoot.resolve("Game.exe"), byteArrayOf(4))
        val prefixRoot = root.resolve("prefixes/game/build")
        val prefix = WinePrefixPaths(
            namespaceRoot = prefixRoot,
            prefix = prefixRoot.resolve("prefix"),
            home = prefixRoot.resolve("home"),
            temporary = prefixRoot.resolve("tmp"),
            logs = prefixRoot.resolve("logs"),
            contentVersionId = "1".repeat(64),
        )
        listOf(prefix.prefix, prefix.home, prefix.temporary, prefix.logs).forEach(Files::createDirectories)
        val content = MaterializedWineContent(contentRoot, 1, 0, 1, 0)
        val metadata = PeMetadata(
            architecture = GuestArchitecture.X86_64,
            subsystem = PeSubsystem.WINDOWS_GUI,
            hasClrHeader = false,
            importedDlls = emptySet(),
            graphicsApis = emptySet(),
            usesMediaFoundation = false,
            partial = false,
        )
        return Fixture(
            box64,
            bundle,
            PreparedWineGameWorkspace(
                sessionRoot = session,
                content = content,
                entryPoint = entry,
                entryPointMetadata = metadata,
                prefix = prefix,
                logFile = prefix.logs.resolve("session-session.log"),
            ),
        )
    }

    private fun request() = RuntimeLaunchRequest(
        protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
        gameId = "game",
        fingerprint = GameFingerprint("sha256", mapOf("content" to "1".repeat(64))),
        contentUri = "content://io.github.megajava505.androidport.games/game/${"1".repeat(64)}",
        entryPoint = "Game.exe",
    )

    private data class Fixture(
        val box64: Path,
        val bundle: Path,
        val workspace: PreparedWineGameWorkspace,
    )
}
