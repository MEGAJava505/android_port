package io.github.megajava505.androidport.runtimewine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WineVortekHostBridgeTest {
    @Test
    fun vulkan13LoaderIsTheOnlyReadyNativeShape() {
        val result = WineVortekHostBridge.decode(WineVortekHostBridge.VULKAN_1_3)

        assertEquals(WineVortekHostStatus.READY, result.status)
        assertTrue(result.ready)
    }

    @Test
    fun oldLoaderAndNativeErrorsFailClosed() {
        val old = WineVortekHostBridge.decode(0x00402000)
        val missing = WineVortekHostBridge.decode(-2)
        val unknown = WineVortekHostBridge.decode(-99)

        assertEquals(WineVortekHostStatus.VULKAN_LOADER_TOO_OLD, old.status)
        assertEquals(WineVortekHostStatus.VULKAN_LOADER_MISSING, missing.status)
        assertEquals(WineVortekHostStatus.INTERNAL_ERROR, unknown.status)
        assertFalse(old.ready)
        assertFalse(missing.ready)
        assertFalse(unknown.ready)
    }
}
