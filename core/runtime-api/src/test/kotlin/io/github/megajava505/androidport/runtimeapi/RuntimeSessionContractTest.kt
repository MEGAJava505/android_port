package io.github.megajava505.androidport.runtimeapi

import io.github.megajava505.androidport.detection.GameFingerprint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RuntimeSessionContractTest {
    @Test
    fun `accepts a bounded content uri launch request`() {
        val request = validLaunchRequest().copy(
            runtimeOptions = mapOf("renderer" to "webgl"),
            launchArguments = listOf("--safe-mode"),
        )

        assertEquals(emptyList(), RuntimeSessionContractValidator.validate(request))
    }

    @Test
    fun `rejects file uri traversal and unversioned fingerprints`() {
        val request = validLaunchRequest().copy(
            protocolVersion = 2,
            contentUri = "file:///sdcard/private",
            entryPoint = "../../private.txt",
            fingerprint = GameFingerprint("unknown", mapOf("structure.v1" to "short")),
        )

        val codes = RuntimeSessionContractValidator.validate(request).map { it.code }.toSet()

        assertTrue("unsupported-version" in codes)
        assertTrue("unsafe-uri" in codes)
        assertTrue("unsafe-path" in codes)
        assertTrue("invalid-value" in codes)
    }

    @Test
    fun `requires a failure code for failed sessions`() {
        val snapshot = RuntimeSessionSnapshot(
            protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
            sessionId = "session-1",
            state = RuntimeSessionState.FAILED,
        )

        assertEquals("required", RuntimeSessionContractValidator.validate(snapshot).single().code)
    }

    @Test
    fun `state machine permits pause resume and orderly stop only`() {
        assertTrue(RuntimeSessionStateMachine.canTransition(RuntimeSessionState.CREATED, RuntimeSessionState.PREPARING))
        assertTrue(RuntimeSessionStateMachine.canTransition(RuntimeSessionState.RUNNING, RuntimeSessionState.PAUSED))
        assertTrue(RuntimeSessionStateMachine.canTransition(RuntimeSessionState.PAUSED, RuntimeSessionState.RUNNING))
        assertTrue(RuntimeSessionStateMachine.canTransition(RuntimeSessionState.RUNNING, RuntimeSessionState.STOPPING))
        assertFalse(RuntimeSessionStateMachine.canTransition(RuntimeSessionState.CREATED, RuntimeSessionState.RUNNING))
        assertFalse(RuntimeSessionStateMachine.canTransition(RuntimeSessionState.STOPPED, RuntimeSessionState.RUNNING))
    }

    private fun validLaunchRequest() = RuntimeLaunchRequest(
        protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
        gameId = "game-1",
        fingerprint = GameFingerprint(
            "android-port-sha256-v1",
            mapOf("structure.v1" to "a".repeat(64)),
        ),
        contentUri = "content://io.github.megajava505.androidport.games/game-1/build-1",
        entryPoint = "www/index.html",
        inputProfileId = "rpg-maker.default",
    )
}
