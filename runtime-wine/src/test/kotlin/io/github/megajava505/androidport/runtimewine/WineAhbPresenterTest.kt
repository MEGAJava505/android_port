package io.github.megajava505.androidport.runtimewine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WineAhbPresenterTest {
    @Test
    fun exactDiagnosticPixelAndFrameShapePasses() {
        val result = WineAhbPresenter.decode(
            intArrayOf(
                1,
                0,
                1280,
                720,
                1,
                1,
                51 or (102 shl 8) or (204 shl 16) or (255 shl 24),
                1234,
            ),
            "ahardwarebuffer-frame-presented",
        )

        assertEquals(WineAhbPresenterStatus.FRAME_PRESENTED, result.status)
        assertEquals(204, result.blue)
        assertTrue(result.framePresented)
    }

    @Test
    fun statusAloneCannotHideWrongPixel() {
        val result = WineAhbPresenter.decode(
            intArrayOf(1, 0, 1280, 720, 1, 1, 0, 10),
            "wrong",
        )

        assertFalse(result.framePresented)
    }

    @Test
    fun unknownStatusAndLongDetailFailClosed() {
        val result = WineAhbPresenter.decode(
            intArrayOf(1, 999, 1, 1, 1, 1, -1, -5),
            "x".repeat(400),
        )

        assertEquals(WineAhbPresenterStatus.INTERNAL_ERROR, result.status)
        assertEquals(256, result.detail.length)
        assertEquals(0, result.elapsedMicros)
        assertFalse(result.framePresented)
    }
}
