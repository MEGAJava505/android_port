package io.github.megajava505.androidport.detection

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

enum class PeSubsystem {
    NATIVE,
    WINDOWS_GUI,
    WINDOWS_CONSOLE,
    EFI,
    OTHER,
    UNKNOWN,
}

enum class GraphicsApiHint {
    DIRECT3D_9,
    DIRECT3D_10,
    DIRECT3D_11,
    DIRECT3D_12,
    DXGI,
    OPENGL,
    VULKAN,
}

data class PeMetadata(
    val architecture: GuestArchitecture,
    val subsystem: PeSubsystem,
    val hasClrHeader: Boolean,
    val importedDlls: Set<String>,
    val graphicsApis: Set<GraphicsApiHint>,
    val usesMediaFoundation: Boolean,
    val partial: Boolean,
)

object PeAnalyzer {
    const val MAX_ANALYSIS_BYTES = 8 * 1024 * 1024
    private const val MAX_IMPORT_DESCRIPTORS = 256
    private const val MAX_DLL_NAME_BYTES = 260

    fun analyze(input: InputStream, maxBytes: Int = MAX_ANALYSIS_BYTES): PeMetadata? {
        require(maxBytes in 512..MAX_ANALYSIS_BYTES)
        val content = input.readNBytes(maxBytes + 1)
        val partial = content.size > maxBytes
        return analyze(content.copyOf(minOf(content.size, maxBytes)), partial)
    }

    fun analyze(content: ByteArray, partial: Boolean = false): PeMetadata? {
        if (content.size < 64 || content.u16(0) != DOS_SIGNATURE) return null
        val peOffset = content.i32(PE_POINTER_OFFSET) ?: return null
        if (peOffset < 0 || peOffset > content.size - MIN_PE_HEADER) return null
        if (content.u32(peOffset) != PE_SIGNATURE) return null

        val machine = content.u16(peOffset + 4) ?: return null
        val sectionCount = content.u16(peOffset + 6) ?: return null
        val optionalHeaderSize = content.u16(peOffset + 20) ?: return null
        val optionalOffset = peOffset + 24
        if (!content.has(optionalOffset, optionalHeaderSize)) return null

        val optionalMagic = content.u16(optionalOffset) ?: return null
        val dataDirectoryOffset = when (optionalMagic) {
            PE32_MAGIC -> optionalOffset + 96
            PE32_PLUS_MAGIC -> optionalOffset + 112
            else -> return null
        }
        val subsystem = parseSubsystem(content.u16(optionalOffset + 68))
        val numberOfDirectoriesOffset = when (optionalMagic) {
            PE32_MAGIC -> optionalOffset + 92
            else -> optionalOffset + 108
        }
        val directoryCount = content.i32(numberOfDirectoriesOffset)?.coerceAtLeast(0) ?: 0

        val sectionsOffset = optionalOffset + optionalHeaderSize
        val sections = parseSections(content, sectionsOffset, sectionCount)
        val imports = if (directoryCount > IMPORT_DIRECTORY_INDEX) {
            val importDirectory = readDirectory(content, dataDirectoryOffset, IMPORT_DIRECTORY_INDEX)
            parseImports(content, importDirectory, sections)
        } else {
            emptySet()
        }
        val hasClr = directoryCount > CLR_DIRECTORY_INDEX &&
            readDirectory(content, dataDirectoryOffset, CLR_DIRECTORY_INDEX)?.rva?.let { it != 0L } == true

        return PeMetadata(
            architecture = parseArchitecture(machine),
            subsystem = subsystem,
            hasClrHeader = hasClr,
            importedDlls = imports,
            graphicsApis = inferGraphics(imports),
            usesMediaFoundation = imports.any { it in MEDIA_FOUNDATION_DLLS },
            partial = partial,
        )
    }

    private fun parseImports(
        content: ByteArray,
        directory: DataDirectory?,
        sections: List<Section>,
    ): Set<String> {
        if (directory == null || directory.rva == 0L) return emptySet()
        val tableOffset = rvaToOffset(directory.rva, sections) ?: return emptySet()
        val imports = linkedSetOf<String>()

        for (index in 0 until MAX_IMPORT_DESCRIPTORS) {
            val descriptor = tableOffset + index * IMPORT_DESCRIPTOR_SIZE
            if (!content.has(descriptor, IMPORT_DESCRIPTOR_SIZE)) break
            val originalThunk = content.u32(descriptor) ?: break
            val timeDateStamp = content.u32(descriptor + 4) ?: break
            val forwarderChain = content.u32(descriptor + 8) ?: break
            val nameRva = content.u32(descriptor + 12) ?: break
            val firstThunk = content.u32(descriptor + 16) ?: break
            if (originalThunk == 0L && timeDateStamp == 0L && forwarderChain == 0L && nameRva == 0L && firstThunk == 0L) {
                break
            }
            val nameOffset = rvaToOffset(nameRva, sections) ?: continue
            readAscii(content, nameOffset, MAX_DLL_NAME_BYTES)
                ?.lowercase(Locale.ROOT)
                ?.let(imports::add)
        }
        return imports
    }

    private fun parseSections(content: ByteArray, offset: Int, count: Int): List<Section> = buildList {
        for (index in 0 until count.coerceAtMost(96)) {
            val sectionOffset = offset + index * SECTION_HEADER_SIZE
            if (!content.has(sectionOffset, SECTION_HEADER_SIZE)) break
            add(
                Section(
                    virtualSize = content.u32(sectionOffset + 8) ?: 0,
                    virtualAddress = content.u32(sectionOffset + 12) ?: 0,
                    rawSize = content.u32(sectionOffset + 16) ?: 0,
                    rawOffset = content.u32(sectionOffset + 20) ?: 0,
                ),
            )
        }
    }

    private fun rvaToOffset(rva: Long, sections: List<Section>): Int? {
        val section = sections.firstOrNull { current ->
            val span = maxOf(current.virtualSize, current.rawSize)
            rva >= current.virtualAddress && rva < current.virtualAddress + span
        } ?: return null
        val offset = section.rawOffset + (rva - section.virtualAddress)
        return offset.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
    }

    private fun readDirectory(content: ByteArray, base: Int, index: Int): DataDirectory? {
        val offset = base + index * DATA_DIRECTORY_SIZE
        if (!content.has(offset, DATA_DIRECTORY_SIZE)) return null
        return DataDirectory(content.u32(offset) ?: 0, content.u32(offset + 4) ?: 0)
    }

    private fun inferGraphics(imports: Set<String>): Set<GraphicsApiHint> = buildSet {
        if ("d3d9.dll" in imports) add(GraphicsApiHint.DIRECT3D_9)
        if ("d3d10.dll" in imports || "d3d10_1.dll" in imports) add(GraphicsApiHint.DIRECT3D_10)
        if ("d3d11.dll" in imports) add(GraphicsApiHint.DIRECT3D_11)
        if ("d3d12.dll" in imports) add(GraphicsApiHint.DIRECT3D_12)
        if ("dxgi.dll" in imports) add(GraphicsApiHint.DXGI)
        if ("opengl32.dll" in imports) add(GraphicsApiHint.OPENGL)
        if ("vulkan-1.dll" in imports) add(GraphicsApiHint.VULKAN)
    }

    private fun parseArchitecture(machine: Int): GuestArchitecture = when (machine) {
        IMAGE_FILE_MACHINE_I386 -> GuestArchitecture.X86
        IMAGE_FILE_MACHINE_AMD64 -> GuestArchitecture.X86_64
        IMAGE_FILE_MACHINE_ARM64 -> GuestArchitecture.ARM64
        else -> GuestArchitecture.UNKNOWN
    }

    private fun parseSubsystem(value: Int?): PeSubsystem = when (value) {
        1 -> PeSubsystem.NATIVE
        2 -> PeSubsystem.WINDOWS_GUI
        3 -> PeSubsystem.WINDOWS_CONSOLE
        10, 11, 12, 13 -> PeSubsystem.EFI
        null, 0 -> PeSubsystem.UNKNOWN
        else -> PeSubsystem.OTHER
    }

    private fun readAscii(content: ByteArray, offset: Int, maxLength: Int): String? {
        if (offset !in content.indices) return null
        val end = (offset until minOf(content.size, offset + maxLength))
            .firstOrNull { content[it] == 0.toByte() }
            ?: return null
        if (end == offset) return null
        return content.copyOfRange(offset, end).toString(Charsets.US_ASCII)
    }

    private fun ByteArray.has(offset: Int, length: Int): Boolean =
        offset >= 0 && length >= 0 && offset <= size - length

    private fun ByteArray.u16(offset: Int): Int? =
        if (has(offset, 2)) ByteBuffer.wrap(this, offset, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xffff else null

    private fun ByteArray.i32(offset: Int): Int? =
        if (has(offset, 4)) ByteBuffer.wrap(this, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int else null

    private fun ByteArray.u32(offset: Int): Long? = i32(offset)?.toLong()?.and(0xffff_ffffL)

    private data class DataDirectory(val rva: Long, val size: Long)
    private data class Section(
        val virtualSize: Long,
        val virtualAddress: Long,
        val rawSize: Long,
        val rawOffset: Long,
    )

    private const val DOS_SIGNATURE = 0x5a4d
    private const val PE_SIGNATURE = 0x0000_4550L
    private const val PE_POINTER_OFFSET = 0x3c
    private const val MIN_PE_HEADER = 24
    private const val PE32_MAGIC = 0x10b
    private const val PE32_PLUS_MAGIC = 0x20b
    private const val IMAGE_FILE_MACHINE_I386 = 0x014c
    private const val IMAGE_FILE_MACHINE_AMD64 = 0x8664
    private const val IMAGE_FILE_MACHINE_ARM64 = 0xaa64
    private const val SECTION_HEADER_SIZE = 40
    private const val DATA_DIRECTORY_SIZE = 8
    private const val IMPORT_DIRECTORY_INDEX = 1
    private const val CLR_DIRECTORY_INDEX = 14
    private const val IMPORT_DESCRIPTOR_SIZE = 20
    private val MEDIA_FOUNDATION_DLLS = setOf("mf.dll", "mfplat.dll", "mfreadwrite.dll")
}
