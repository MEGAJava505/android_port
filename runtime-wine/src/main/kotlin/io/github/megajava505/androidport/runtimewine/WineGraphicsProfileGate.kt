package io.github.megajava505.androidport.runtimewine

/**
 * Session-scoped evidence shape for the future normal-game profile.
 *
 * Nothing currently creates this in production. In particular, a successful
 * Surface/Vulkan probe is necessary but cannot stand in for X, DXVK, audio or
 * input evidence and therefore cannot open [WineGameProcessSupervisor].
 */
internal data class WineGraphicsProfileEvidence(
    val surfaceProbe: WineDisplayProbeResult? = null,
    val vortekHost: WineVortekHostResult? = null,
    val vortekContextHandshakePassed: Boolean = false,
    val xServerLifecyclePassed: Boolean = false,
    val dxvkD3d11FramePresented: Boolean = false,
    val androidAudioPlaybackPassed: Boolean = false,
    val inputLifecyclePassed: Boolean = false,
    val offlineNetworkIsolationPassed: Boolean = false,
)

internal object WineGraphicsProfileGate {
    fun capabilities(
        headlessGatePassed: Boolean,
        evidence: WineGraphicsProfileEvidence,
    ) = WineGameExecutionCapabilities(
        headlessGatePassed = headlessGatePassed,
        displayReady = evidence.surfaceProbe?.surfaceVulkanReady == true &&
            evidence.vortekHost?.ready == true &&
            evidence.vortekContextHandshakePassed &&
            evidence.xServerLifecyclePassed &&
            evidence.dxvkD3d11FramePresented,
        audioReady = evidence.androidAudioPlaybackPassed,
        inputReady = evidence.inputLifecyclePassed,
        offlineNetworkReady = evidence.offlineNetworkIsolationPassed,
    )
}
