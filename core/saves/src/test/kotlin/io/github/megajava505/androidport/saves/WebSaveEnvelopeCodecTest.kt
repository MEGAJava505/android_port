package io.github.megajava505.androidport.saves

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WebSaveEnvelopeCodecTest {
    @Test
    fun roundTripsIdentityAndStoragePayload() {
        val expected = WebSaveEnvelope(
            gameId = "game-1",
            buildId = "a".repeat(64),
            storageJson = "{\"slot\":\"save-data\"}",
        )
        val output = ByteArrayOutputStream()

        WebSaveEnvelopeCodec.write(output, expected)

        assertEquals(expected, WebSaveEnvelopeCodec.read(ByteArrayInputStream(output.toByteArray())))
    }

    @Test
    fun rejectsTrailingData() {
        val output = ByteArrayOutputStream()
        WebSaveEnvelopeCodec.write(
            output,
            WebSaveEnvelope("game-1", "b".repeat(64), "{}"),
        )

        assertFailsWith<IOException> {
            WebSaveEnvelopeCodec.read(ByteArrayInputStream(output.toByteArray() + 1))
        }
    }

    @Test
    fun rejectsInvalidIdentityBeforeWriting() {
        assertFailsWith<IOException> {
            WebSaveEnvelopeCodec.write(
                ByteArrayOutputStream(),
                WebSaveEnvelope("../game", "not-a-build", "{}"),
            )
        }
    }
}
