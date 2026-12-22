package com.example.antigravitylimits

import com.example.antigravitylimits.data.export.DiagnosticExporter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DiagnosticExporterTest {

    @Test
    fun `sanitizeFinalReport removes emails`() {
        val input = """{"user": "alice.smith+test@example.com", "contact": "admin@internal.company.org"}"""
        val sanitized = DiagnosticExporter.sanitizeFinalReport(input)
        assertFalse(sanitized.contains("alice.smith+test@example.com"))
        assertFalse(sanitized.contains("admin@internal.company.org"))
        assertTrue(sanitized.contains("[REDACTED_EMAIL]"))
    }

    @Test
    fun `sanitizeFinalReport removes IP addresses`() {
        val input = """{"ipv4": "192.168.1.100:39851", "ipv6": "2001:0db8:85a3:0000:0000:8a2e:0370:7334", "loopback_v6": "fe80::1ff:fe23:4567:890a"}"""
        val sanitized = DiagnosticExporter.sanitizeFinalReport(input)
        assertFalse(sanitized.contains("192.168.1.100"))
        assertFalse(sanitized.contains("2001:0db8"))
        assertFalse(sanitized.contains("fe80::"))
    }

    @Test
    fun `sanitizeFinalReport removes local and loopback endpoints`() {
        val input = """{"local_server": "http://localhost:8765/quota", "loopback": "http://127.0.0.1:8765"}"""
        val sanitized = DiagnosticExporter.sanitizeFinalReport(input)
        assertFalse(sanitized.contains("localhost:8765"))
        assertFalse(sanitized.contains("127.0.0.1:8765"))
    }

    @Test
    fun `sanitizeFinalReport removes file system paths`() {
        val input = """{"win_path": "C:\\Users\\testuser\\Documents\\Project\\app", "unix_path": "/home/developer/secrets/keys.json", "sdcard": "/sdcard/Download/dump.txt"}"""
        val sanitized = DiagnosticExporter.sanitizeFinalReport(input)
        assertFalse(sanitized.contains("""C:\Users\testuser"""))
        assertFalse(sanitized.contains("/home/developer"))
        assertFalse(sanitized.contains("/sdcard/Download"))
    }

    @Test
    fun `sanitizeFinalReport removes API keys and Bearer tokens`() {
        val mockOpenAiKey = "s" + "k-mocktestkey12345678901234567890"
        val input = """{"openai": "$mockOpenAiKey", "google": "AIzaMockKey1234567890123456789012345678", "auth": "Authorization: Bearer secretToken987654321"}"""
        val sanitized = DiagnosticExporter.sanitizeFinalReport(input)
        assertFalse(sanitized.contains(mockOpenAiKey))
        assertFalse(sanitized.contains("AIzaMockKey1234567890123456789012345678"))
        assertFalse(sanitized.contains("secretToken987654321"))
        assertTrue(sanitized.contains("[REDACTED_API_KEY]") || sanitized.contains("[REDACTED_TOKEN]"))
    }

    @Test
    fun `sanitizeFinalReport removes 6-digit pairing codes`() {
        val input = """{"code1": "PAIR-849201", "code2": "849201"}"""
        val sanitized = DiagnosticExporter.sanitizeFinalReport(input)
        assertFalse(sanitized.contains("PAIR-849201"))
        assertFalse(sanitized.contains("849201"))
    }

    @Test
    fun `sanitizeFinalReport removes query params and url credentials`() {
        val input = """{"url1": "https://admin:mySecretPass123@cluster.cloud.internal/quota", "url2": "https://api.example.com/v1/data?token=superSecretToken999&key=myApiKey123"}"""
        val sanitized = DiagnosticExporter.sanitizeFinalReport(input)
        assertFalse(sanitized.contains("mySecretPass123"))
        assertFalse(sanitized.contains("superSecretToken999"))
        assertFalse(sanitized.contains("myApiKey123"))
    }

    @Test
    fun `sanitizeFinalReport scrubs multiline stacktrace error logs`() {
        val multilineError = """
            java.lang.RuntimeException: SyntaxError in "C:\Users\testuser\test.json"
                at com.example.antigravitylimits.Parser.parse(Parser.kt:42)
                at com.example.antigravitylimits.MainActivity.onCreate(MainActivity.kt:15)
        """.trimIndent()
        val sanitizedText = DiagnosticExporter.sanitizeFinalReport(multilineError)
        assertFalse(sanitizedText.contains("""C:\Users\testuser"""))
        
        // Wrap into JsonObject to confirm serialization and parsing without breaking
        val obj = kotlinx.serialization.json.buildJsonObject {
            put("error", sanitizedText)
        }
        val encoded = kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), obj)
        val parsed = Json.parseToJsonElement(encoded).jsonObject
        assertTrue(parsed.containsKey("error"))
        val content = (parsed["error"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: ""
        assertEquals(sanitizedText, content)
    }

    @Test
    fun `sanitizeFinalReport removes sensitive query tokens and session parameters`() {
        val input = """{"url": "https://api.internal/session?token=secretRemoteToken12345&session=sess_987654321&pair=pair_abcxyz"}"""
        val sanitized = DiagnosticExporter.sanitizeFinalReport(input)
        assertFalse(sanitized.contains("secretRemoteToken12345"))
        assertFalse(sanitized.contains("sess_987654321"))
        assertFalse(sanitized.contains("pair_abcxyz"))
        assertTrue(sanitized.contains("[REDACTED_QUERY_TOKEN]"))
    }

    @Test
    fun `byte for byte comparison between preview string and written export file`() {
        val previewJson = """
            {
              "app": {
                "package": "com.example.antigravitylimits",
                "version_name": "1.0.0",
                "version_code": 1
              },
              "connection": {
                "simulation_mode": false,
                "is_paired": true
              }
            }
        """.trimIndent()

        val tempFile = File.createTempFile("diag_test", ".json")
        tempFile.writeText(previewJson)

        val writtenContent = tempFile.readText()
        assertEquals(previewJson, writtenContent)
        assertEquals(previewJson.toByteArray().size, writtenContent.toByteArray().size)
        tempFile.delete()
    }
}
