package io.github.megajava505.androidport.runtimemkxp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MkxpNativeContractTest {
    private val expected = MkxpNativeExpectation(
        runtimeVersion = "0.2.0-dev",
        supportedAbis = setOf("arm64-v8a", "x86_64"),
    )

    @Test
    fun acceptsCompleteMatchingEngine() {
        val result = validateMkxpNativeContract(
            loaded = true,
            capability = MkxpNativeCapability(1, "0.2.0-dev", "arm64-v8a", true, 1),
            expectation = expected,
        )

        assertTrue(result.launchable)
        assertEquals("native-engine-ready", result.code)
    }

    @Test
    fun bootstrapWithoutEngineFailsClosed() {
        val result = validateMkxpNativeContract(
            loaded = true,
            capability = MkxpNativeCapability(1, "0.2.0-dev", "x86_64", false, 0),
            expectation = expected,
        )

        assertFalse(result.launchable)
        assertEquals("native-engine-unavailable", result.code)
    }

    @Test
    fun rejectsLoadProtocolVersionAbiAndEngineApiMismatches() {
        val cases = listOf(
            validateMkxpNativeContract(false, null, expected) to "native-bootstrap-unavailable",
            validateMkxpNativeContract(true, MkxpNativeCapability(2, "0.2.0-dev", "arm64-v8a", true, 1), expected) to "native-protocol-mismatch",
            validateMkxpNativeContract(true, MkxpNativeCapability(1, "other", "arm64-v8a", true, 1), expected) to "native-version-mismatch",
            validateMkxpNativeContract(true, MkxpNativeCapability(1, "0.2.0-dev", "armeabi-v7a", true, 1), expected) to "native-abi-unsupported",
            validateMkxpNativeContract(true, MkxpNativeCapability(1, "0.2.0-dev", "arm64-v8a", true, 2), expected) to "native-engine-api-mismatch",
        )

        cases.forEach { (actual, code) ->
            assertFalse(actual.launchable)
            assertEquals(code, actual.code)
        }
    }
}
