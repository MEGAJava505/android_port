package io.github.megajava505.androidport

import android.content.Intent
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.megajava505.androidport.runtimewine.WineDisplayProbeActivity
import io.github.megajava505.androidport.runtimewine.WineDisplayProbeBridge
import io.github.megajava505.androidport.runtimewine.WineDisplayProbeStatus
import io.github.megajava505.androidport.runtimewine.WineAhbPresenterStatus
import io.github.megajava505.androidport.runtimewine.WineVortekHostStatus
import io.github.megajava505.androidport.runtimewine.WineVortekDiagnosticState
import io.github.megajava505.androidport.runtimewine.WineVortekGuestProbeStatus
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Explicit real-device gate; pass -e runWineDisplayProbe true to execute it. */
@RunWith(AndroidJUnit4::class)
class WineDisplayProbeDeviceTest {
    @Test
    fun realSurfaceHasVulkan13PresentPath() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(
            "explicit Wine display gate was not requested",
            InstrumentationRegistry.getArguments().getString(ARG_RUN_GATE) == "true",
        )
        assertTrue(
            "arm64-v8a host is required: ${Build.SUPPORTED_ABIS.joinToString()}",
            "arm64-v8a" in Build.SUPPORTED_ABIS,
        )
        val monitor = instrumentation.addMonitor(
            WineDisplayProbeActivity::class.java.name,
            null,
            false,
        )
        var activity: WineDisplayProbeActivity? = null
        try {
            instrumentation.targetContext.startActivity(
                Intent(instrumentation.targetContext, WineDisplayProbeActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            activity = monitor.waitForActivityWithTimeout(ACTIVITY_TIMEOUT_MILLIS)
                as? WineDisplayProbeActivity
            assertNotNull("Wine display probe activity did not start", activity)
            val result = activity?.awaitProbe(PROBE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
                ?: throw AssertionError("Wine display probe did not complete")
            assertEquals(result.detail, WineDisplayProbeBridge.PROTOCOL_VERSION, result.protocolVersion)
            assertEquals(result.detail, WineDisplayProbeStatus.SURFACE_VULKAN_READY, result.status)
            assertTrue(result.toString(), result.surfaceVulkanReady)
            val vortekHost = activity?.awaitVortekHost(
                PROBE_TIMEOUT_MILLIS,
                TimeUnit.MILLISECONDS,
            ) ?: throw AssertionError("Vortek host probe did not complete")
            assertEquals(vortekHost.toString(), WineVortekHostStatus.READY, vortekHost.status)
            assertTrue(vortekHost.toString(), vortekHost.ready)
            val vortekServer = activity?.awaitVortekServer(
                PROBE_TIMEOUT_MILLIS,
                TimeUnit.MILLISECONDS,
            ) ?: throw AssertionError("Vortek diagnostic server did not complete startup")
            assertEquals(
                "Vortek diagnostic server state",
                WineVortekDiagnosticState.COMPLETED,
                vortekServer,
            )
            val vortekGuest = activity?.awaitVortekGuest(
                PROBE_TIMEOUT_MILLIS,
                TimeUnit.MILLISECONDS,
            ) ?: throw AssertionError("Vortek guest context probe did not complete")
            assertEquals(
                vortekGuest.toString(),
                WineVortekGuestProbeStatus.PASSED,
                vortekGuest.status,
            )
            assertTrue(vortekGuest.toString(), vortekGuest.passed)
            val presenter = activity?.awaitPresenter(
                PROBE_TIMEOUT_MILLIS,
                TimeUnit.MILLISECONDS,
            ) ?: throw AssertionError("AHardwareBuffer presenter did not produce a result")
            assertEquals(
                presenter.toString(),
                WineAhbPresenterStatus.FRAME_PRESENTED,
                presenter.status,
            )
            assertTrue(presenter.toString(), presenter.framePresented)
        } finally {
            activity?.finish()
            instrumentation.removeMonitor(monitor)
        }
    }

    private companion object {
        const val ARG_RUN_GATE = "runWineDisplayProbe"
        const val ACTIVITY_TIMEOUT_MILLIS = 15_000L
        const val PROBE_TIMEOUT_MILLIS = 60_000L
    }
}
