package io.github.megajava505.androidport.detection

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PeAnalyzerTest {
    @Test
    fun `rejects non PE data`() {
        assertNull(PeAnalyzer.analyze("not an executable".toByteArray()))
    }

    @Test
    fun `reads x64 GUI subsystem and CLR directory`() {
        val pe = minimalPe(machine = 0x8664, pe32Plus = true, subsystem = 2, clr = true)
        val metadata = assertNotNull(PeAnalyzer.analyze(pe))

        assertEquals(GuestArchitecture.X86_64, metadata.architecture)
        assertEquals(PeSubsystem.WINDOWS_GUI, metadata.subsystem)
        assertTrue(metadata.hasClrHeader)
        assertFalse(metadata.partial)
    }

    @Test
    fun `maps import RVA and infers Direct3D 11`() {
        val pe = peWithImport("d3d11.dll")
        val metadata = assertNotNull(PeAnalyzer.analyze(pe))

        assertEquals(setOf("d3d11.dll"), metadata.importedDlls)
        assertEquals(setOf(GraphicsApiHint.DIRECT3D_11), metadata.graphicsApis)
    }

    private fun minimalPe(
        machine: Int,
        pe32Plus: Boolean,
        subsystem: Int,
        clr: Boolean,
        sectionCount: Int = 0,
    ): ByteArray {
        val optionalSize = if (pe32Plus) 0xf0 else 0xe0
        val bytes = ByteArray(0x600)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putShort(0, 0x5a4d.toShort())
        buffer.putInt(0x3c, 0x80)
        buffer.putInt(0x80, 0x0000_4550)
        buffer.putShort(0x84, machine.toShort())
        buffer.putShort(0x86, sectionCount.toShort())
        buffer.putShort(0x94, optionalSize.toShort())
        val optional = 0x98
        buffer.putShort(optional, (if (pe32Plus) 0x20b else 0x10b).toShort())
        buffer.putShort(optional + 68, subsystem.toShort())
        val directoryCount = if (pe32Plus) optional + 108 else optional + 92
        val directoryBase = if (pe32Plus) optional + 112 else optional + 96
        buffer.putInt(directoryCount, 16)
        if (clr) {
            buffer.putInt(directoryBase + 14 * 8, 0x2000)
            buffer.putInt(directoryBase + 14 * 8 + 4, 72)
        }
        return bytes
    }

    private fun peWithImport(dll: String): ByteArray {
        val bytes = minimalPe(
            machine = 0x014c,
            pe32Plus = false,
            subsystem = 3,
            clr = false,
            sectionCount = 1,
        )
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val optional = 0x98
        val directoryBase = optional + 96
        buffer.putInt(directoryBase + 8, 0x1000)
        buffer.putInt(directoryBase + 12, 40)

        val section = optional + 0xe0
        buffer.putInt(section + 8, 0x400)
        buffer.putInt(section + 12, 0x1000)
        buffer.putInt(section + 16, 0x400)
        buffer.putInt(section + 20, 0x200)

        buffer.putInt(0x200, 0x1020)
        buffer.putInt(0x20c, 0x1050)
        buffer.putInt(0x210, 0x1030)
        dll.toByteArray(Charsets.US_ASCII).copyInto(bytes, 0x250)
        bytes[0x250 + dll.length] = 0
        return bytes
    }
}
