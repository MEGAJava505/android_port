package io.github.megajava505.androidport.runtimeapi

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RuntimeVersionPinsCodecTest {
    @Test
    fun `round trips bounded runtime version selections`() {
        val expected = RuntimeVersionPins(
            mapOf(
                "renpy-8" to "1.4.0",
                "wine-box64" to "2.0.0-beta.1",
            ),
        )
        val output = ByteArrayOutputStream()

        RuntimeVersionPinsCodec.write(output, expected)

        assertEquals(expected, RuntimeVersionPinsCodec.read(ByteArrayInputStream(output.toByteArray())))
    }

    @Test
    fun `rejects invalid versions and trailing data`() {
        assertFailsWith<IOException> {
            RuntimeVersionPinsCodec.write(
                ByteArrayOutputStream(),
                RuntimeVersionPins(mapOf("renpy-8" to "latest")),
            )
        }
        val output = ByteArrayOutputStream()
        RuntimeVersionPinsCodec.write(output, RuntimeVersionPins(emptyMap()))
        assertFailsWith<IOException> {
            RuntimeVersionPinsCodec.read(ByteArrayInputStream(output.toByteArray() + 1))
        }
    }
}
