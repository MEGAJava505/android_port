package io.github.megajava505.androidport.runtimeapi

import io.github.megajava505.androidport.detection.GameFingerprint
import io.github.megajava505.androidport.detection.EngineKind
import io.github.megajava505.androidport.detection.GuestArchitecture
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
    fun `validates runtime descriptor identity and protocol`() {
        val valid = RuntimeServiceDescriptor(
            protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
            runtimeId = "renpy-8",
            runtimeVersion = "8.4.1",
        )
        assertTrue(RuntimeSessionContractValidator.validate(valid).isEmpty())

        val codes = RuntimeSessionContractValidator.validate(
            valid.copy(protocolVersion = 7, runtimeVersion = "latest"),
        ).map(SessionContractViolation::code).toSet()
        assertEquals(setOf("unsupported-version", "invalid-version"), codes)
    }

    @Test
    fun `validates versioned runtime probe values`() {
        val request = RuntimeProbeRequest(
            protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
            engine = EngineKind.RPG_MAKER_VX_ACE,
            architecture = GuestArchitecture.X86,
            fingerprint = validLaunchRequest().fingerprint,
            indexedFiles = 120,
        )
        val result = RuntimeProbeResult(
            protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
            supported = true,
            score = 95,
            reasonCodes = listOf("rgss3-supported"),
        )

        assertTrue(RuntimeSessionContractValidator.validate(request).isEmpty())
        assertTrue(RuntimeSessionContractValidator.validate(result).isEmpty())
        assertEquals(
            "unsupported-version",
            RuntimeSessionContractValidator.validate(result.copy(protocolVersion = 2)).single().code,
        )
        assertTrue(
            RuntimeSessionContractValidator.validate(result.copy(supported = true, score = 0))
                .any { it.code == "supported-score" },
        )
    }

    @Test
    fun `bounds and validates save location reports`() {
        val report = RuntimeSaveLocations(
            protocolVersion = RUNTIME_SESSION_PROTOCOL_VERSION,
            sessionId = "session-1",
            locations = listOf(RuntimeSaveLocation(SaveLocationKind.FILE, "saves", writable = true)),
        )
        assertTrue(RuntimeSessionContractValidator.validate(report).isEmpty())

        val invalid = report.copy(
            locations = List(65) { RuntimeSaveLocation(SaveLocationKind.FILE, "../escape", writable = true) },
        )
        val codes = RuntimeSessionContractValidator.validate(invalid).map(SessionContractViolation::code).toSet()
        assertTrue("too-many" in codes)
        assertTrue("unsafe-path" in codes)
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
