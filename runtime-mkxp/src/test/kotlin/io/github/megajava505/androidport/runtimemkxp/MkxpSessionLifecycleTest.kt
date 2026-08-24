package io.github.megajava505.androidport.runtimemkxp

import io.github.megajava505.androidport.runtimeapi.RuntimeSessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MkxpSessionLifecycleTest {
    @Test
    fun exitCodeIsPublishedOnlyInTerminalStates() {
        RuntimeSessionState.entries
            .filterNot { it == RuntimeSessionState.STOPPED || it == RuntimeSessionState.FAILED }
            .forEach { state -> assertNull(state.name, publishedMkxpExitCode(state, 7)) }

        assertEquals(0, publishedMkxpExitCode(RuntimeSessionState.STOPPED, 0))
        assertEquals(16, publishedMkxpExitCode(RuntimeSessionState.FAILED, 16))
        assertNull(publishedMkxpExitCode(RuntimeSessionState.STOPPED, null))
    }

    @Test
    fun activityLifecycleOnlyChangesRunningAndPausedSessions() {
        RuntimeSessionState.entries.forEach { state ->
            assertEquals(
                state.name,
                RuntimeSessionState.PAUSED.takeIf { state == RuntimeSessionState.RUNNING },
                mkxpActivityPauseTransition(state),
            )
            assertEquals(
                state.name,
                RuntimeSessionState.RUNNING.takeIf { state == RuntimeSessionState.PAUSED },
                mkxpActivityResumeTransition(state),
            )
        }
    }
}
