package io.github.megajava505.androidport.detection

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SafeRelativePathTest {
    @Test
    fun `normalizes separators and dot segments`() {
        assertEquals(
            PathResult.Valid("www/js/rmmz_core.js"),
            SafeRelativePath.normalize("./www\\js/rmmz_core.js"),
        )
    }

    @Test
    fun `rejects traversal and absolute paths`() {
        assertIs<PathResult.Invalid>(SafeRelativePath.normalize("../outside.exe"))
        assertIs<PathResult.Invalid>(SafeRelativePath.normalize("C:\\game\\Game.exe"))
        assertIs<PathResult.Invalid>(SafeRelativePath.normalize("/system/bin/file"))
    }

    @Test
    fun `index keeps a warning for rejected paths`() {
        val index = GameFileIndex.fromPaths(listOf("Game.exe", "../../escape.dll"))

        assertEquals(listOf("Game.exe"), index.files.map(GameFile::path))
        assertEquals("unsafe-path", index.warnings.single().code)
    }
}
