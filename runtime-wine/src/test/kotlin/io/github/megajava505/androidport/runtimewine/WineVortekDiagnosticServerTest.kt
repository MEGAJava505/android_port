package io.github.megajava505.androidport.runtimewine

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WineVortekDiagnosticServerTest {
    @Test
    fun nativeStatesDecodeWithoutPromotingErrors() {
        assertEquals(
            WineVortekDiagnosticState.LISTENING,
            WineVortekDiagnosticServer.decode(1),
        )
        assertEquals(
            WineVortekDiagnosticState.ERROR_PEER,
            WineVortekDiagnosticServer.decode(-12),
        )
        assertEquals(
            WineVortekDiagnosticState.UNKNOWN,
            WineVortekDiagnosticServer.decode(999),
        )
        assertTrue(WineVortekDiagnosticState.LISTENING.listenerReady)
        assertFalse(WineVortekDiagnosticState.CONTEXT_ACTIVE.listenerReady)
    }

    @Test
    fun socketMustBeAbsentAndExactlyOneSessionBelowRoot() {
        val root = Files.createTempDirectory("vortek-root").toFile()
        try {
            val session = File(root, "s1").apply { assertTrue(mkdir()) }
            val socket = File(session, "v.sock")
            assertTrue(WineVortekDiagnosticServer.isContainedSocketPath(root, socket))
            assertFalse(
                WineVortekDiagnosticServer.isContainedSocketPath(root, File(root, "v.sock")),
            )
            assertFalse(
                WineVortekDiagnosticServer.isContainedSocketPath(session, File(session, "wrong.sock")),
            )
            assertTrue(socket.createNewFile())
            assertFalse(WineVortekDiagnosticServer.isContainedSocketPath(root, socket))
        } finally {
            root.deleteRecursively()
        }
    }
}
