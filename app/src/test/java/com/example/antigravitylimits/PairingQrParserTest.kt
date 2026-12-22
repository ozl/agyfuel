package com.example.antigravitylimits

import com.example.antigravitylimits.ui.onboarding.PairingQrParser
import com.example.antigravitylimits.ui.onboarding.PairingQrResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingQrParserTest {

    private val validEpoch = 1725453600L
    private val nowEpoch = 1725453000L // 600s before expiration

    @Test
    fun testValidStandardPayload_succeeds() {
        val json = """
            {
              "endpoint": "https://limits.your-domain.example/quota",
              "code": "123456",
              "exp": $validEpoch
            }
        """.trimIndent()

        val result = PairingQrParser.parse(json, currentEpochSeconds = nowEpoch)
        assertTrue(result is PairingQrResult.Valid)
        val valid = result as PairingQrResult.Valid
        assertEquals("https://limits.your-domain.example/quota", valid.address)
        assertEquals("123456", valid.code)
        assertEquals(validEpoch, valid.expirationEpochSeconds)
    }

    @Test
    fun testValidLocalhostPayload_succeeds() {
        val json = """
            {
              "endpoint": "http://127.0.0.1:8765/quota",
              "code": "654321"
            }
        """.trimIndent()

        val result = PairingQrParser.parse(json, currentEpochSeconds = nowEpoch)
        assertTrue(result is PairingQrResult.Valid)
        val valid = result as PairingQrResult.Valid
        assertEquals("http://127.0.0.1:8765/quota", valid.address)
        assertEquals("654321", valid.code)
        assertEquals(null, valid.expirationEpochSeconds)
    }

    @Test
    fun testAddressAliasAndExpiresAtAlias_succeeds() {
        val json = """
            {
              "address": "https://limits.your-domain.example/quota",
              "pairing_code": "987654",
              "expires_at": $validEpoch
            }
        """.trimIndent()

        val result = PairingQrParser.parse(json, currentEpochSeconds = nowEpoch)
        assertTrue(result is PairingQrResult.Valid)
        val valid = result as PairingQrResult.Valid
        assertEquals("https://limits.your-domain.example/quota", valid.address)
        assertEquals("987654", valid.code)
        assertEquals(validEpoch, valid.expirationEpochSeconds)
    }

    @Test
    fun testExpiredPayload_rejected() {
        val json = """
            {
              "endpoint": "https://limits.your-domain.example/quota",
              "code": "123456",
              "exp": $validEpoch
            }
        """.trimIndent()

        // Current time is after expiration
        val result = PairingQrParser.parse(json, currentEpochSeconds = validEpoch + 10)
        assertTrue(result is PairingQrResult.Invalid)
        val invalid = result as PairingQrResult.Invalid
        assertTrue(invalid.reason.contains("expired", ignoreCase = true))
    }

    @Test
    fun testEmptyOrBlankPayload_rejected() {
        assertTrue(PairingQrParser.parse(null) is PairingQrResult.Invalid)
        assertTrue(PairingQrParser.parse("") is PairingQrResult.Invalid)
        assertTrue(PairingQrParser.parse("   ") is PairingQrResult.Invalid)
    }

    @Test
    fun testOversizedPayload_rejected() {
        val longPadding = "a".repeat(1025)
        val json = """
            {
              "endpoint": "https://limits.your-domain.example/quota",
              "code": "123456",
              "pad": "$longPadding"
            }
        """.trimIndent()

        val result = PairingQrParser.parse(json, currentEpochSeconds = nowEpoch)
        assertTrue(result is PairingQrResult.Invalid)
        val invalid = result as PairingQrResult.Invalid
        assertTrue(invalid.reason.contains("maximum size limit", ignoreCase = true))
    }

    @Test
    fun testMalformedJson_rejected() {
        val malformed = "not valid json { hello world"
        val result = PairingQrParser.parse(malformed)
        assertTrue(result is PairingQrResult.Invalid)
        val invalid = result as PairingQrResult.Invalid
        assertTrue(invalid.reason.contains("Expected JSON", ignoreCase = true))
    }

    @Test
    fun testMissingEndpoint_rejected() {
        val json = """
            {
              "code": "123456",
              "exp": $validEpoch
            }
        """.trimIndent()

        val result = PairingQrParser.parse(json, currentEpochSeconds = nowEpoch)
        assertTrue(result is PairingQrResult.Invalid)
        val invalid = result as PairingQrResult.Invalid
        assertTrue(invalid.reason.contains("Missing 'endpoint'", ignoreCase = true))
    }

    @Test
    fun testDisallowedEndpoint_rejected() {
        // Disallowed plaintext HTTP remote host
        val json = """
            {
              "endpoint": "http://192.168.1.50:8765/quota",
              "code": "123456"
            }
        """.trimIndent()

        val result = PairingQrParser.parse(json, currentEpochSeconds = nowEpoch)
        assertTrue(result is PairingQrResult.Invalid)
        val invalid = result as PairingQrResult.Invalid
        assertTrue(invalid.reason.contains("Invalid endpoint address", ignoreCase = true))
    }

    @Test
    fun testMissingOrInvalidCode_rejected() {
        // Missing code
        val jsonNoCode = """
            {
              "endpoint": "https://limits.your-domain.example/quota"
            }
        """.trimIndent()
        val res1 = PairingQrParser.parse(jsonNoCode)
        assertTrue(res1 is PairingQrResult.Invalid)

        // Invalid code (not 6 digits)
        val jsonAlphaCode = """
            {
              "endpoint": "https://limits.your-domain.example/quota",
              "code": "12A456"
            }
        """.trimIndent()
        val res2 = PairingQrParser.parse(jsonAlphaCode)
        assertTrue(res2 is PairingQrResult.Invalid)

        val jsonShortCode = """
            {
              "endpoint": "https://limits.your-domain.example/quota",
              "code": "123"
            }
        """.trimIndent()
        val res3 = PairingQrParser.parse(jsonShortCode)
        assertTrue(res3 is PairingQrResult.Invalid)
    }

    @Test
    fun testSecretDisclosureAttempt_strictlyForbidden() {
        val jsonWithToken = """
            {
              "endpoint": "https://limits.your-domain.example/quota",
              "code": "123456",
              "token": "d981881643c7b282046db27f87a8b417"
            }
        """.trimIndent()

        val result = PairingQrParser.parse(jsonWithToken, currentEpochSeconds = nowEpoch)
        assertTrue(result is PairingQrResult.Invalid)
        val invalid = result as PairingQrResult.Invalid
        assertTrue(invalid.reason.contains("prohibited credential keys", ignoreCase = true))
    }

    @Test
    fun testInvalidExpirationFormat_rejected() {
        val json = """
            {
              "endpoint": "https://limits.your-domain.example/quota",
              "code": "123456",
              "exp": "tomorrow"
            }
        """.trimIndent()

        val result = PairingQrParser.parse(json, currentEpochSeconds = nowEpoch)
        assertTrue(result is PairingQrResult.Invalid)
        val invalid = result as PairingQrResult.Invalid
        assertTrue(invalid.reason.contains("Invalid 'exp' expiration format", ignoreCase = true))
    }

    @Test
    fun testExpirationExactBoundary_rejectedWhenCurrentEqualsOrExceedsExp() {
        val json = """
            {
              "endpoint": "https://limits.your-domain.example/quota",
              "code": "123456",
              "exp": $validEpoch
            }
        """.trimIndent()

        // Exact boundary: currentEpochSeconds == validEpoch must be rejected
        val resExact = PairingQrParser.parse(json, currentEpochSeconds = validEpoch)
        assertTrue(resExact is PairingQrResult.Invalid)
        assertTrue((resExact as PairingQrResult.Invalid).reason.contains("expired", ignoreCase = true))

        // Just 1 second before expiration: accepted
        val resValid = PairingQrParser.parse(json, currentEpochSeconds = validEpoch - 1)
        assertTrue(resValid is PairingQrResult.Valid)
    }

    @Test
    fun testMalformedJsonTypes_scalarsExpectedInsteadOfObjectsOrArrays() {
        // Object in endpoint field
        val jsonObjEndpoint = """
            {
              "endpoint": {"url": "https://limits.your-domain.example/quota"},
              "code": "123456"
            }
        """.trimIndent()
        val res1 = PairingQrParser.parse(jsonObjEndpoint)
        assertTrue(res1 is PairingQrResult.Invalid)
        assertTrue((res1 as PairingQrResult.Invalid).reason.contains("Endpoint must be text", ignoreCase = true))

        // Array in code field
        val jsonArrayCode = """
            {
              "endpoint": "https://limits.your-domain.example/quota",
              "code": ["1", "2", "3", "4", "5", "6"]
            }
        """.trimIndent()
        val res2 = PairingQrParser.parse(jsonArrayCode)
        assertTrue(res2 is PairingQrResult.Invalid)
        assertTrue((res2 as PairingQrResult.Invalid).reason.contains("Pairing code must be text", ignoreCase = true))

        // Object in exp field
        val jsonObjExp = """
            {
              "endpoint": "https://limits.your-domain.example/quota",
              "code": "123456",
              "exp": {"time": 1725453600}
            }
        """.trimIndent()
        val res3 = PairingQrParser.parse(jsonObjExp, currentEpochSeconds = nowEpoch)
        assertTrue(res3 is PairingQrResult.Invalid)
        assertTrue((res3 as PairingQrResult.Invalid).reason.contains("Invalid 'exp' expiration format", ignoreCase = true))
    }

    @Test
    fun testMultibyteUtf8Payload_byteLimitEnforced() {
        // Multi-byte Unicode characters (e.g. 4-byte emojis or 3-byte characters)
        // 400 3-byte characters = 1200 UTF-8 bytes (exceeds 1024 bytes limit, while String length is ~450)
        val multibytePadding = "€".repeat(400)
        val json = """
            {
              "endpoint": "https://limits.your-domain.example/quota",
              "code": "123456",
              "pad": "$multibytePadding"
            }
        """.trimIndent()

        val result = PairingQrParser.parse(json, currentEpochSeconds = nowEpoch)
        assertTrue(result is PairingQrResult.Invalid)
        val invalid = result as PairingQrResult.Invalid
        assertTrue(invalid.reason.contains("maximum size limit", ignoreCase = true))
    }
}
