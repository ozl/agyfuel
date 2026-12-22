package com.example.antigravitylimits

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class UserManualSyncTest {

    @Test
    fun `canonical docs USER_MANUAL matches app generated assets USER_MANUAL byte for byte`() {
        val rootDir = File(".").canonicalFile.let {
            if (it.name == "app") it.parentFile else it
        }

        val canonicalManual = File(rootDir, "docs/USER_MANUAL.md")
        val generatedAssetsManual = File(rootDir, "app/build/generated/assets/manual/USER_MANUAL.md")
        val trackedSourceManual = File(rootDir, "app/src/main/assets/USER_MANUAL.md")

        assertTrue("Canonical manual must exist at ${canonicalManual.absolutePath}", canonicalManual.exists())
        org.junit.Assert.assertFalse("Source tree app/src/main/assets must not contain generated manual", trackedSourceManual.exists())

        if (generatedAssetsManual.exists()) {
            val canonicalBytes = canonicalManual.readBytes()
            val assetsBytes = generatedAssetsManual.readBytes()

            val canonicalSha = sha256(canonicalBytes)
            val assetsSha = sha256(assetsBytes)

            assertEquals("Canonical and Generated Asset USER_MANUAL.md SHA-256 must match exactly", canonicalSha, assetsSha)
            assertEquals("Byte lengths must be identical", canonicalBytes.size, assetsBytes.size)
        }
    }

    private fun sha256(bytes: ByteArray): String {
        val md = MessageDigest.getInstance("SHA-256")
        val digest = md.digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
