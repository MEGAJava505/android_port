package io.github.megajava505.androidport.runtimewine

import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.detection.GuestArchitecture
import io.github.megajava505.androidport.runtimeapi.RUNTIME_SESSION_PROTOCOL_VERSION
import io.github.megajava505.androidport.runtimeapi.RuntimeLaunchRequest
import io.github.megajava505.androidport.runtimeapi.RuntimeNetworkPolicy
import io.github.megajava505.androidport.runtimeapi.RuntimeProbeRequest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WineHeadlessDiagnosticContractTest {
    @Test
    fun exactProbeAndLaunchContractAreAccepted() {
        assertTrue(WineHeadlessDiagnosticContract.matches(probe()))
        assertTrue(WineHeadlessDiagnosticContract.matches(request()))
    }

    @Test
    fun ordinaryWindowsProbeNeverOpensDiagnosticGate() {
        assertFalse(WineHeadlessDiagnosticContract.matches(probe().copy(compatibilityRecipeId = null)))
        assertFalse(WineHeadlessDiagnosticContract.matches(probe().copy(engine = EngineKind.UNITY)))
        assertFalse(WineHeadlessDiagnosticContract.matches(probe().copy(architecture = GuestArchitecture.X86)))
    }

    @Test
    fun anyLaunchCapabilityExpansionIsRejected() {
        assertFalse(
            WineHeadlessDiagnosticContract.matches(
                request().copy(entryPoint = "game.exe"),
            ),
        )
        assertFalse(
            WineHeadlessDiagnosticContract.matches(
                request().copy(networkPolicy = RuntimeNetworkPolicy.ALLOW),
            ),
        )
        assertFalse(
            WineHeadlessDiagnosticContract.matches(
                request().copy(launchArguments = listOf("game.exe")),
            ),
        )
        assertFalse(
            WineHeadlessDiagnosticContract.matches(
                request().copy(runtimeOptions = emptyMap()),
            ),
        )
        assertFalse(
            WineHeadlessDiagnosticContract.matches(
                request().copy(compatibilityOverlay = null),
            ),
        )
    }

    private fun probe() = RuntimeProbeRequest(
        protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
        engine = EngineKind.WINDOWS,
        architecture = GuestArchitecture.X86_64,
        fingerprint = fingerprint,
        indexedFiles = 1,
        compatibilityRecipeId = WineHeadlessDiagnosticContract.RECIPE_ID,
    )

    private fun request() = RuntimeLaunchRequest(
        protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
        gameId = "wine-headless-smoke",
        fingerprint = fingerprint,
        contentUri = "content://io.github.megajava505.androidport.games/wine-headless-smoke/${"1".repeat(64)}",
        entryPoint = WineHeadlessDiagnosticContract.ENTRY_POINT,
        runtimeOptions = mapOf(
            WineHeadlessDiagnosticContract.OPTION_KEY to WineHeadlessDiagnosticContract.OPTION_VALUE,
        ),
        compatibilityOverlay = WineHeadlessDiagnosticContract.overlay(),
    )

    private companion object {
        val fingerprint = GameFingerprint("sha256", mapOf("diagnostic" to "1".repeat(64)))
    }
}
