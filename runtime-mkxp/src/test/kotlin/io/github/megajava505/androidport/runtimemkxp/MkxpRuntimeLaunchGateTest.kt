package io.github.megajava505.androidport.runtimemkxp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MkxpRuntimeLaunchGateTest {
    @Test
    fun permitsOnlyOneSessionUntilItsOwnerReleasesTheEngine() {
        val gate = MkxpRuntimeLaunchGate()

        assertTrue(gate.tryAcquire("session-a"))
        assertTrue(gate.tryAcquire("session-a"))
        assertFalse(gate.tryAcquire("session-b"))

        gate.release("session-b")
        assertFalse(gate.tryAcquire("session-b"))

        gate.release("session-a")
        assertTrue(gate.tryAcquire("session-b"))
    }
}
