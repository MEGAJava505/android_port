package io.github.megajava505.androidport.runtimeapi

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RuntimeCatalogCodecTest {
    @Test
    fun `round trips and publishes entries in deterministic order`() {
        val catalog = catalog(
            entries = listOf(
                entry("web-rpgm", "2.0.0"),
                entry("renpy-8", "1.0.0"),
            ),
        )
        val output = ByteArrayOutputStream()

        RuntimeCatalogCodec.write(output, catalog)

        assertEquals(
            catalog.copy(entries = catalog.entries.sortedWith(compareBy({ it.runtimeId }, { it.runtimeVersion }))),
            RuntimeCatalogCodec.read(ByteArrayInputStream(output.toByteArray())),
        )
    }

    @Test
    fun `rejects trailing bytes and oversized streams`() {
        val output = ByteArrayOutputStream()
        RuntimeCatalogCodec.write(output, catalog())

        assertFailsWith<IOException> {
            RuntimeCatalogCodec.read(ByteArrayInputStream(output.toByteArray() + 1))
        }
        assertFailsWith<IOException> {
            RuntimeCatalogCodec.read(ByteArrayInputStream(ByteArray(512 * 1024 + 1)))
        }
    }

    @Test
    fun `validator rejects duplicate entries, expired catalogs and non HTTPS URLs`() {
        val duplicate = catalog(entries = listOf(entry("web-rpgm", "1.0.0"), entry("web-rpgm", "1.0.0")))
        assertTrue(RuntimeCatalogValidator.validate(duplicate).any { it.code == "duplicate" })
        assertTrue(
            RuntimeCatalogValidator.validate(catalog(packageUrl = "http://example.test/runtime.aprt"))
                .any { it.code == "invalid-url" },
        )
        assertTrue(
            RuntimeCatalogValidator.validate(catalog(expiresAtEpochMillis = 1))
                .any { it.code == "invalid-expiry" },
        )
    }

    private fun catalog(
        entries: List<RuntimeCatalogEntry> = listOf(entry("web-rpgm", "1.0.0")),
        packageUrl: String = "https://example.test/runtime.aprt",
        expiresAtEpochMillis: Long = NOW + 60_000,
    ) = RuntimeCatalog(
        schemaVersion = RUNTIME_CATALOG_SCHEMA_VERSION,
        catalogId = "stable",
        generatedAtEpochMillis = NOW,
        expiresAtEpochMillis = expiresAtEpochMillis,
        entries = if (entries.size == 1 && entries.single().packageUrl != packageUrl) {
            entries.map { it.copy(packageUrl = packageUrl) }
        } else {
            entries
        },
    )

    private fun entry(runtimeId: String, runtimeVersion: String) = RuntimeCatalogEntry(
        runtimeId = runtimeId,
        runtimeVersion = runtimeVersion,
        packageSha256 = "a".repeat(64),
        packageBytes = 128,
        packageUrl = "https://example.test/runtime.aprt",
        releaseNotes = "test",
    )

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
