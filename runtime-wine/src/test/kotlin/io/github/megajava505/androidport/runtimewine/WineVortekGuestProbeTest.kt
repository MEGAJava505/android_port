package io.github.megajava505.androidport.runtimewine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WineVortekGuestProbeTest {
    @Test
    fun exactGuestMarkerAndHostCompletionAreBothRequired() {
        val passed = WineVortekGuestProbe.evaluate(
            finished = true,
            exitCode = 0,
            output = "ANDROID_PORT_VORTEK_CONTEXT_OK interface=3 api=0x00403080\n" +
                "ANDROID_PORT_VORTEK_FRAME_OK window=1 size=1280x720 rgba=51,102,204,255\n",
            serverState = WineVortekDiagnosticState.COMPLETED,
        )
        val unfinishedHost = WineVortekGuestProbe.evaluate(
            finished = true,
            exitCode = 0,
            output = "ANDROID_PORT_VORTEK_CONTEXT_OK interface=3 api=0x00403080\n" +
                "ANDROID_PORT_VORTEK_FRAME_OK window=1 size=1280x720 rgba=51,102,204,255\n",
            serverState = WineVortekDiagnosticState.CONTEXT_ACTIVE,
        )

        assertTrue(passed.passed)
        assertEquals(WineVortekGuestProbeStatus.PASSED, passed.status)
        assertFalse(unfinishedHost.passed)
        assertEquals(
            WineVortekGuestProbeStatus.HOST_COMPLETION_MISSING,
            unfinishedHost.status,
        )
    }

    @Test
    fun timeoutNonzeroAndMarkerFailureRemainDistinct() {
        assertEquals(
            WineVortekGuestProbeStatus.TIMED_OUT,
            WineVortekGuestProbe.evaluate(
                false,
                null,
                "",
                WineVortekDiagnosticState.LISTENING,
            ).status,
        )
        assertEquals(
            WineVortekGuestProbeStatus.NONZERO_EXIT,
            WineVortekGuestProbe.evaluate(
                true,
                8,
                "failure",
                WineVortekDiagnosticState.ERROR_PROTOCOL,
            ).status,
        )
        assertEquals(
            WineVortekGuestProbeStatus.SUCCESS_MARKER_MISSING,
            WineVortekGuestProbe.evaluate(
                true,
                0,
                "almost",
                WineVortekDiagnosticState.COMPLETED,
            ).status,
        )
    }
}
