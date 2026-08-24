package io.github.megajava505.androidport.runtimewine

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest

internal data class PackagedBox64Status(
    val ready: Boolean,
    val code: String,
    val detail: String,
)

internal class PackagedBox64Verifier {
    fun verify(binary: Path, expectedSha256: String): PackagedBox64Status = runCatching {
        if (!EXPECTED_SHA256.matches(expectedSha256)) {
            return rejected("box64-expected-digest-invalid", "compiled Box64 digest is invalid")
        }
        if (
            Files.isSymbolicLink(binary) ||
            !Files.isRegularFile(binary, LinkOption.NOFOLLOW_LINKS)
        ) {
            return rejected("box64-apk-artifact-missing", "packaged Box64 executable is unavailable")
        }
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(binary).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count > 0) digest.update(buffer, 0, count)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (actual != expectedSha256) {
            return rejected("box64-apk-digest-mismatch", "installed Box64 bytes do not match the verified build")
        }
        PackagedBox64Status(true, "box64-apk-ready", "packaged Box64 digest verified")
    }.getOrElse { error ->
        rejected("box64-apk-io-error", error.javaClass.simpleName)
    }

    private fun rejected(code: String, detail: String) = PackagedBox64Status(false, code, detail.take(256))

    private companion object {
        val EXPECTED_SHA256 = Regex("^[0-9a-f]{64}$")
    }
}
