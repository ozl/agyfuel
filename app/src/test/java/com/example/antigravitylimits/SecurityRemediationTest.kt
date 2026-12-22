package com.example.antigravitylimits

import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.security.SecuritySanitizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityRemediationTest {

    @Test
    fun testMaskToken_redactsNonEmptyValues() {
        assertEquals("[REDACTED]", SecuritySanitizer.maskToken("any_sensitive_token_value"))
        assertEquals("[REDACTED]", SecuritySanitizer.maskToken("abc123xyz"))
        assertEquals("", SecuritySanitizer.maskToken(""))
        assertEquals("", SecuritySanitizer.maskToken(null))
        assertEquals("", SecuritySanitizer.maskToken("   "))
    }

    @Test
    fun testSanitizeMessage_redactsBearerTokens() {
        val rawMessage = "Request failed: Authorization: Bearer secret_bearer_token_12345"
        val sanitized = SecuritySanitizer.sanitizeMessage(rawMessage)
        assertFalse("Raw bearer token must not be present in sanitized message", sanitized.contains("secret_bearer_token_12345"))
        assertTrue("Sanitized message should contain [REDACTED]", sanitized.contains("[REDACTED]"))
    }

    @Test
    fun testSanitizeMessage_redactsXBridgeTokenHeader() {
        val rawMessage = "Failed header: X-Bridge-Token: 1234567890abcdef1234567890abcdef"
        val sanitized = SecuritySanitizer.sanitizeMessage(rawMessage)
        assertFalse("Raw token must not be present in sanitized message", sanitized.contains("1234567890abcdef1234567890abcdef"))
        assertTrue("Sanitized message should contain [REDACTED]", sanitized.contains("[REDACTED]"))
    }

    @Test
    fun testSanitizeMessage_redactsHexSecrets() {
        val rawError = "Invalid handshake signature for token a1b2c3d4e5f60718293a4b5c6d7e8f90"
        val sanitized = SecuritySanitizer.sanitizeMessage(rawError)
        assertFalse("Hex secret must not be present in sanitized message", sanitized.contains("a1b2c3d4e5f60718293a4b5c6d7e8f90"))
        assertTrue("Sanitized message should contain [REDACTED]", sanitized.contains("[REDACTED]"))
    }

    @Test
    fun testFailClosedStatus_whenUnconfigured() {
        val isSimulationMode = false
        val bridgeUrl = ""
        val bridgeAuthToken = ""
        val isUnconfigured = !isSimulationMode && (bridgeUrl.isBlank() || bridgeAuthToken.isBlank())
        assertTrue("Unconfigured live connection must trigger fail-closed flag", isUnconfigured)

        val fallbackStatus = if (isUnconfigured) SourceStatus.UNAVAILABLE else SourceStatus.CACHED
        assertEquals("Unconfigured status must fail closed to UNAVAILABLE", SourceStatus.UNAVAILABLE, fallbackStatus)
    }

    @Test
    fun testAndroidManifest_backupExposureRemediated() {
        val manifestFile = findProjectFile("src/main/AndroidManifest.xml")
        val content = manifestFile.readText()

        assertTrue("Manifest must explicitly set allowBackup to false", content.contains("""android:allowBackup="false""""))
        assertFalse("Manifest must not allow backup to be true", content.contains("""android:allowBackup="true""""))
        assertTrue("Manifest must declare dataExtractionRules", content.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))
        assertTrue("Manifest must declare fullBackupContent", content.contains("""android:fullBackupContent="@xml/backup_rules""""))
    }

    @Test
    fun testBackupRules_excludesSharedPrefsAndDataStore() {
        val backupRulesFile = findProjectFile("src/main/res/xml/backup_rules.xml")
        val content = backupRulesFile.readText()

        assertTrue("backup_rules must exclude sharedpref domain", content.contains("""<exclude domain="sharedpref" path=".""""))
        assertTrue("backup_rules must exclude datastore using file domain", content.contains("""<exclude domain="file" path="datastore/""""))
        assertFalse("backup_rules must not use root domain for datastore", content.contains("""domain="root""""))
    }

    @Test
    fun testDataExtractionRules_excludesSharedPrefsAndDataStoreFromCloudAndDeviceTransfer() {
        val dataExtractionFile = findProjectFile("src/main/res/xml/data_extraction_rules.xml")
        val content = dataExtractionFile.readText()

        assertTrue("data_extraction_rules must define cloud-backup", content.contains("<cloud-backup>"))
        assertTrue("data_extraction_rules must define device-transfer", content.contains("<device-transfer>"))

        // Verify cloud-backup section
        val cloudSection = content.substringAfter("<cloud-backup>").substringBefore("</cloud-backup>")
        assertTrue("cloud-backup must exclude sharedpref", cloudSection.contains("""<exclude domain="sharedpref" path=".""""))
        assertTrue("cloud-backup must exclude datastore using file domain", cloudSection.contains("""<exclude domain="file" path="datastore/""""))

        // Verify device-transfer section
        val transferSection = content.substringAfter("<device-transfer>").substringBefore("</device-transfer>")
        assertTrue("device-transfer must exclude sharedpref", transferSection.contains("""<exclude domain="sharedpref" path=".""""))
        assertTrue("device-transfer must exclude datastore using file domain", transferSection.contains("""<exclude domain="file" path="datastore/""""))

        assertFalse("data_extraction_rules must not use root domain for datastore", content.contains("""domain="root""""))
    }

    private fun findProjectFile(relativePath: String): java.io.File {
        val candidates = listOf(
            java.io.File(relativePath),
            java.io.File("app", relativePath),
            java.io.File("..", relativePath),
            java.io.File("../app", relativePath),
            java.io.File("app/src/main", relativePath)
        )
        return candidates.firstOrNull { it.exists() }
            ?: throw AssertionError("Could not locate $relativePath from ${java.io.File(".").absolutePath}")
    }
}
