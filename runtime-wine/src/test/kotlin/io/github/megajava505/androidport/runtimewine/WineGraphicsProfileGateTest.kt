package io.github.megajava505.androidport.runtimewine

import io.github.megajava505.androidport.runtimeapi.RuntimeNetworkPolicy
import java.nio.file.Path
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WineGraphicsProfileGateTest {
    @Test
    fun surfaceVulkanProbeAloneCannotOpenDisplayOrOtherCapabilities() {
        val capabilities = WineGraphicsProfileGate.capabilities(
            headlessGatePassed = true,
            evidence = WineGraphicsProfileEvidence(surfaceProbe = readyProbe()),
        )

        val missing = capabilities.missingFor(plan(RuntimeNetworkPolicy.ALLOW))
        assertTrue("display-driver" in missing)
        assertTrue("audio-driver" in missing)
        assertTrue("input-bridge" in missing)
        assertFalse("headless-device-gate" in missing)
    }

    @Test
    fun listenerWithoutGuestContextHandshakeCannotOpenDisplay() {
        val capabilities = WineGraphicsProfileGate.capabilities(
            headlessGatePassed = true,
            evidence = WineGraphicsProfileEvidence(
                surfaceProbe = readyProbe(),
                vortekHost = readyHost(),
                xServerLifecyclePassed = true,
                dxvkD3d11FramePresented = true,
                androidAudioPlaybackPassed = true,
                inputLifecyclePassed = true,
                offlineNetworkIsolationPassed = true,
            ),
        )

        assertTrue("display-driver" in capabilities.missingFor(plan(RuntimeNetworkPolicy.ALLOW)))
    }

    @Test
    fun completeSessionEvidenceMapsToExactSupervisorCapabilities() {
        val capabilities = WineGraphicsProfileGate.capabilities(
            headlessGatePassed = true,
            evidence = WineGraphicsProfileEvidence(
                surfaceProbe = readyProbe(),
                vortekHost = readyHost(),
                vortekContextHandshakePassed = true,
                xServerLifecyclePassed = true,
                dxvkD3d11FramePresented = true,
                androidAudioPlaybackPassed = true,
                inputLifecyclePassed = true,
                offlineNetworkIsolationPassed = false,
            ),
        )

        assertEquals(emptyList<String>(), capabilities.missingFor(plan(RuntimeNetworkPolicy.ALLOW)))
        assertEquals(
            listOf("offline-network-isolation"),
            capabilities.missingFor(plan(RuntimeNetworkPolicy.OFFLINE)),
        )
    }

    private fun readyProbe() = WineDisplayProbeBridge.decode(
        intArrayOf(1, 0, 1280, 720, 1, 0x00403000, 0x00403000, 1, 0, 1, 1, 2),
        "device",
    )

    private fun readyHost() = WineVortekHostBridge.decode(WineVortekHostBridge.VULKAN_1_3)

    private fun plan(networkPolicy: RuntimeNetworkPolicy) = WineGameLaunchPlan(
        command = listOf("box64", "wine64", "game.exe"),
        cleanupCommand = listOf("box64", "wineserver", "-k"),
        environment = emptyMap(),
        workingDirectory = Path.of("work"),
        logFile = Path.of("logs", "game.log"),
        networkPolicy = networkPolicy,
        inputProfileId = "default",
    )
}
