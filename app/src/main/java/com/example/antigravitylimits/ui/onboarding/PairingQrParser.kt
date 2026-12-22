package com.example.antigravitylimits.ui.onboarding

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

sealed interface PairingQrResult {
    data class Valid(
        val address: String,
        val code: String,
        val expirationEpochSeconds: Long? = null
    ) : PairingQrResult

    data class Invalid(val reason: String) : PairingQrResult
}

object PairingQrParser {

    private const val MAX_PAYLOAD_BYTES = 1024

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    /**
     * Parses and validates raw QR payload according to CONNECTIVITY_PREREQUISITES.md:
     * {
     *   "endpoint": "https://limits.your-domain.example/quota",
     *   "code": "123456",
     *   "exp": 1725453600
     * }
     */
    fun parse(
        rawPayload: String?,
        currentEpochSeconds: Long = System.currentTimeMillis() / 1000
    ): PairingQrResult {
        if (rawPayload.isNullOrBlank()) {
            return PairingQrResult.Invalid("Scanned QR code is empty.")
        }

        val trimmed = rawPayload.trim()
        val utf8Bytes = trimmed.toByteArray(Charsets.UTF_8)
        if (utf8Bytes.size > MAX_PAYLOAD_BYTES) {
            return PairingQrResult.Invalid("Scanned QR payload exceeds maximum size limit (1 KB).")
        }

        val jsonObject: JsonObject = try {
            jsonParser.parseToJsonElement(trimmed) as? JsonObject
                ?: return PairingQrResult.Invalid("QR payload must be a JSON object.")
        } catch (e: Exception) {
            return PairingQrResult.Invalid("Invalid QR code format. Expected JSON payload.")
        }

        // Prohibit secret tokens in QR payload (security boundary enforcement)
        val forbiddenTokenKeys = listOf("token", "bridge_token", "auth_token", "secret", "bearer")
        for (key in forbiddenTokenKeys) {
            if (jsonObject.containsKey(key)) {
                return PairingQrResult.Invalid("Forbidden: QR code contains prohibited credential keys.")
            }
        }

        // Endpoint / Address field
        val endpointField = jsonObject["endpoint"] ?: jsonObject["address"]
            ?: return PairingQrResult.Invalid("Missing 'endpoint' in pairing QR.")
        val endpointPrimitive = endpointField as? JsonPrimitive
            ?: return PairingQrResult.Invalid("Endpoint must be text.")
        if (!endpointPrimitive.isString) {
            return PairingQrResult.Invalid("Endpoint must be text.")
        }

        val endpoint = endpointPrimitive.content.trim()
        if (!OnboardingLogic.isValidCollectorAddress(endpoint)) {
            return PairingQrResult.Invalid("Invalid endpoint address. Must be https:// or loopback http://127.0.0.1.")
        }

        // Pairing code field (6-digit numeric OTP)
        val codeField = jsonObject["code"] ?: jsonObject["pairing_code"]
            ?: return PairingQrResult.Invalid("Missing 6-digit 'code' in pairing QR.")
        val codePrimitive = codeField as? JsonPrimitive
            ?: return PairingQrResult.Invalid("Pairing code must be text.")
        if (!codePrimitive.isString) {
            return PairingQrResult.Invalid("Pairing code must be text.")
        }

        val code = codePrimitive.content.trim()
        if (!OnboardingLogic.isValidPairingCode(code)) {
            return PairingQrResult.Invalid("Invalid pairing code. Must be exactly 6 digits.")
        }

        // Expiration timestamp field (optional in relaxed schemas, but validated if present)
        val expField = jsonObject["exp"] ?: jsonObject["expires_at"]
        var expEpoch: Long? = null
        if (expField != null) {
            val expPrimitive = expField as? JsonPrimitive
                ?: return PairingQrResult.Invalid("Invalid 'exp' expiration format. Must be Unix epoch timestamp in seconds.")
            expEpoch = expPrimitive.longOrNull
                ?: return PairingQrResult.Invalid("Invalid 'exp' expiration format. Must be Unix epoch timestamp in seconds.")

            if (currentEpochSeconds >= expEpoch) {
                return PairingQrResult.Invalid("Pairing QR code has expired. Generate a new code on your workstation.")
            }
        }

        return PairingQrResult.Valid(
            address = endpoint,
            code = code,
            expirationEpochSeconds = expEpoch
        )
    }
}
