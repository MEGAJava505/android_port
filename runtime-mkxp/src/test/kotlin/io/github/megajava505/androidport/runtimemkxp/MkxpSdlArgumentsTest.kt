package io.github.megajava505.androidport.runtimemkxp

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class MkxpSdlArgumentsTest {
    @Test
    fun framesSessionMetadataBeforeRuntimeArguments() {
        val launch = MkxpActivityLaunch(
            root = "/managed/game",
            generation = 3,
            encoding = "SHIFT_JIS",
            arguments = listOf("--fullscreen", "false"),
        )

        assertArrayEquals(
            arrayOf("/managed/game", "3", "SHIFT_JIS", "--fullscreen", "false"),
            mkxpSdlArguments(launch),
        )
    }
}
