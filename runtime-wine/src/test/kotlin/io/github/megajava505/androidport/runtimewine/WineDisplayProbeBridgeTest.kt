package io.github.megajava505.androidport.runtimewine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WineDisplayProbeBridgeTest {
    @Test
    fun exactReadyShapeOpensOnlySurfaceVulkanEvidence() {
        val result = WineDisplayProbeBridge.decode(
            intArrayOf(1, 0, 1920, 1080, 1, 0x00403000, 0x00403000, 1, 2, 3, 2, 2),
            "Test GPU",
        )

        assertEquals(WineDisplayProbeStatus.SURFACE_VULKAN_READY, result.status)
        assertEquals("Test GPU", result.detail)
        assertTrue(result.surfaceVulkanReady)
    }

    @Test
    fun passingStatusCannotHideMissingSurfaceRequirements() {
        val result = WineDisplayProbeBridge.decode(
            intArrayOf(1, 0, 1920, 1080, 1, 0x00403000, 0x00403000, 1, -1, 0, 0, 2),
            "incomplete",
        )

        assertFalse(result.surfaceVulkanReady)
    }

    @Test
    fun unknownNativeStatusFailsClosedAndBoundsDetail() {
        val result = WineDisplayProbeBridge.decode(
            intArrayOf(1, 999, 1, 1, 1, 0, 0, 0, -1, 0, 0, 0),
            "x".repeat(400),
        )

        assertEquals(WineDisplayProbeStatus.INTERNAL_ERROR, result.status)
        assertFalse(result.surfaceVulkanReady)
        assertEquals(256, result.detail.length)
    }
}
