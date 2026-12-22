package com.example.antigravitylimits.data.security

object SecuritySanitizer {

    private val BEARER_PATTERN = Regex("""(?i)Bearer\s+([A-Za-z0-9_\-\.+=/]+)""")
    private val TOKEN_HEADER_PATTERN = Regex("""(?i)(X-Bridge-Token|Authorization|token|auth_token|remote_token|session_token)\s*[:=]\s*["']?([A-Za-z0-9_\-\.+=/]+)["']?""")
    private val HEX_KEY_PATTERN = Regex("""(?i)\b[a-f0-9]{32,64}\b""")
    private val REMOTE_PARAM_PATTERN = Regex("""(?i)(?<=[?&](?:token|session|pair|key|auth)=)[^&\s"']+""")

    fun maskToken(token: String?): String {
        if (token.isNullOrBlank()) return ""
        return "[REDACTED]"
    }

    fun sanitizeMessage(message: String?): String {
        if (message.isNullOrBlank()) return ""
        var sanitized = BEARER_PATTERN.replace(message) { "Bearer [REDACTED]" }
        sanitized = TOKEN_HEADER_PATTERN.replace(sanitized) { matchResult ->
            val key = matchResult.groupValues[1]
            "$key: [REDACTED]"
        }
        sanitized = HEX_KEY_PATTERN.replace(sanitized) { "[REDACTED]" }
        sanitized = REMOTE_PARAM_PATTERN.replace(sanitized) { "[REDACTED_PARAM]" }
        return sanitized
    }
}
