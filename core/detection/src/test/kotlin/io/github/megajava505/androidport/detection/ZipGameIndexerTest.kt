package io.github.megajava505.androidport.detection

import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.outputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ZipGameIndexerTest {
    @Test
    fun `indexes metadata and rejects traversal without extracting`() {
        withZip(
            "www/index.html" to "<html/>",
            "www/js/rpg_core.js" to "// marker",
            "../outside.dll" to "bad",
        ) { zip ->
            val index = ZipGameIndexer.index(zip)
            val result = DetectorPipeline.default().detect(index)

            assertEquals(2, index.files.size)
            assertEquals("unsafe-archive-path", index.warnings.single().code)
            assertEquals(EngineKind.RPG_MAKER_MV, result.primary.engine)
        }
    }

    @Test
    fun `stops when entry count exceeds limit`() {
        withZip("one.txt" to "1", "two.txt" to "2") { zip ->
            val error = assertFailsWith<ArchiveLimitException> {
                ZipGameIndexer.index(zip, ArchiveLimits(maxEntries = 1))
            }
            assertTrue(error.message.orEmpty().contains("more than 1"))
        }
    }

    private fun withZip(vararg entries: Pair<String, String>, block: (ZipFile) -> Unit) {
        val path = Files.createTempFile("android-port-test", ".zip")
        try {
            ZipOutputStream(path.outputStream()).use { output ->
                entries.forEach { (name, contents) ->
                    output.putNextEntry(ZipEntry(name))
                    output.write(contents.toByteArray())
                    output.closeEntry()
                }
            }
            ZipFile(path.toFile()).use(block)
        } finally {
            Files.deleteIfExists(path)
        }
    }
}
