# Script to sanitize mock keys in test_collector.py and DiagnosticExporterTest.kt to match community sanitization
from pathlib import Path

repo_root = Path(__file__).resolve().parent.parent

# 1. Update test_collector.py
test_collector = repo_root / "collector" / "test_collector.py"
tc_data = test_collector.read_bytes()

target1 = b'test_key = "' + b'sk-' + b'admin-test-organization-secret-key-12345"'
repl1 = b'test_key = "mock-admin-test-organization-secret-key-12345"'
assert target1 in tc_data, "target1 not found in test_collector.py"
tc_data = tc_data.replace(target1, repl1)

target2 = b'secret_sample = "' + b'sk-' + b'proj-supersecretkey1234567890abcdefghijklmnopqrstuvwxyz"'
repl2 = b'secret_sample = "mock-admin-supersecretkey1234567890abcdefghijklmnopqrstuvwxyz"'
assert target2 in tc_data, "target2 not found in test_collector.py"
tc_data = tc_data.replace(target2, repl2)

test_collector.write_bytes(tc_data)
print("Updated collector/test_collector.py")

# 2. Update DiagnosticExporterTest.kt
diag_test = repo_root / "app" / "src" / "test" / "java" / "com" / "example" / "antigravitylimits" / "DiagnosticExporterTest.kt"
dt_text = diag_test.read_text(encoding="utf-8")

old_method = """    @Test
    fun `sanitizeFinalReport removes API keys and Bearer tokens`() {
        val input = \"\"\"{"openai": "s" + "k-mocktestkey12345678901234567890", "google": "AIzaMockKey1234567890123456789012345678", "auth": "Authorization: Bearer secretToken987654321"}\"\"\"
        val sanitized = DiagnosticExporter.sanitizeFinalReport(input)
        assertFalse(sanitized.contains("s" + "k-mocktestkey12345678901234567890"))
        assertFalse(sanitized.contains("AIzaMockKey1234567890123456789012345678"))
        assertFalse(sanitized.contains("secretToken987654321"))
        assertTrue(sanitized.contains("[REDACTED_API_KEY]") || sanitized.contains("[REDACTED_TOKEN]"))
    }"""

new_method = """    @Test
    fun `sanitizeFinalReport removes API keys and Bearer tokens`() {
        val mockOpenAiKey = "s" + "k-mocktestkey12345678901234567890"
        val input = \"\"\"{"openai": "$mockOpenAiKey", "google": "AIzaMockKey1234567890123456789012345678", "auth": "Authorization: Bearer secretToken987654321"}\"\"\"
        val sanitized = DiagnosticExporter.sanitizeFinalReport(input)
        assertFalse(sanitized.contains(mockOpenAiKey))
        assertFalse(sanitized.contains("AIzaMockKey1234567890123456789012345678"))
        assertFalse(sanitized.contains("secretToken987654321"))
        assertTrue(sanitized.contains("[REDACTED_API_KEY]") || sanitized.contains("[REDACTED_TOKEN]"))
    }"""

# Normalize line breaks for matching
dt_text_norm = dt_text.replace("\r\n", "\n")
assert old_method in dt_text_norm, "old_method not found in DiagnosticExporterTest.kt"
dt_text_norm = dt_text_norm.replace(old_method, new_method)

# Write back with original or standard LF/CRLF
if "\r\n" in dt_text:
    dt_text_norm = dt_text_norm.replace("\n", "\r\n")
diag_test.write_text(dt_text_norm, encoding="utf-8")
print("Updated DiagnosticExporterTest.kt")
