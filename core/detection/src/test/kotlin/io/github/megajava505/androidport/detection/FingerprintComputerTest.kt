package io.github.megajava505.androidport.detection

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FingerprintComputerTest {
    @Test
    fun `structure hash is independent of enumeration order`() {
        val first = GameFileIndex.fromFiles(listOf(GameFile("Game.exe", 3), GameFile("Data/file.bin", 7)))
        val second = GameFileIndex.fromFiles(listOf(GameFile("Data/file.bin", 7), GameFile("Game.exe", 3)))

        assertEquals(FingerprintComputer.structureHash(first), FingerprintComputer.structureHash(second))
    }

    @Test
    fun `structure hash changes when a characteristic size changes`() {
        val first = GameFileIndex.fromFiles(listOf(GameFile("Game.exe", 3)))
        val second = GameFileIndex.fromFiles(listOf(GameFile("Game.exe", 4)))

        assertNotEquals(FingerprintComputer.structureHash(first), FingerprintComputer.structureHash(second))
    }

    @Test
    fun `adds content hash only for selected files`() {
        val bytes = mapOf(
            "Game.exe" to "exe".toByteArray(),
            "Data/large.asset" to "asset".toByteArray(),
        )
        val index = GameFileIndex.fromFiles(bytes.map { (path, value) -> GameFile(path, value.size.toLong()) })
        val report = FingerprintComputer.compute(
            index = index,
            entryPoint = "Game.exe",
            reader = GameContentReader { path -> bytes[path]?.let(::ByteArrayInputStream) },
        )

        assertEquals("android-port-sha256-v1", report.fingerprint.algorithm)
        assertTrue("structure.v1" in report.fingerprint.values)
        assertTrue("file:game.exe" in report.fingerprint.values)
        assertTrue("file:data/large.asset" !in report.fingerprint.values)
    }

    @Test
    fun `does not retain a truncated file hash`() {
        val index = GameFileIndex.fromFiles(listOf(GameFile("Game.exe", null)))
        val report = FingerprintComputer.compute(
            index = index,
            entryPoint = "Game.exe",
            reader = GameContentReader { ByteArrayInputStream(ByteArray(5)) },
            limits = FingerprintLimits(maxBytesPerFile = 4, maxTotalBytes = 4),
        )

        assertEquals(setOf("structure.v1"), report.fingerprint.values.keys)
        assertEquals("fingerprint-file-too-large", report.warnings.single().code)
    }

    @Test
    fun `content version includes every fingerprint value in canonical order`() {
        val first = GameFingerprint(
            algorithm = "android-port-sha256-v1",
            values = linkedMapOf("structure.v1" to "a".repeat(64), "file:main.lua" to "b".repeat(64)),
        )
        val reordered = GameFingerprint(
            algorithm = first.algorithm,
            values = linkedMapOf("file:main.lua" to "b".repeat(64), "structure.v1" to "a".repeat(64)),
        )
        val changed = first.copy(values = first.values + ("file:main.lua" to "c".repeat(64)))

        assertEquals(
            FingerprintComputer.contentVersionId(first),
            FingerprintComputer.contentVersionId(reordered),
        )
        assertNotEquals(
            FingerprintComputer.contentVersionId(first),
            FingerprintComputer.contentVersionId(changed),
        )
    }
}
