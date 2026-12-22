"""Regression coverage for independent depleted and replenishing quota windows."""
import unittest
from unittest.mock import patch
from collector.antigravity_collector import QuotaFetcher


class QuotaWindowTests(unittest.TestCase):
    def test_fallback_preserves_zero_weekly_and_dynamic_five_hour(self):
        fetcher = QuotaFetcher()
        for fraction in (0, .17, .59, 1):
            with self.subTest(fraction=fraction), patch.object(
                fetcher, "_fetch_tier_and_model", return_value=("Pro", "server-default")
            ):
                result = fetcher._normalize_user_status({
                    "userTier": {"name": "Pro"},
                    "quotas": {
                        "claude_weekly": {"remainingFraction": 0},
                        "claude_5h": {"remainingFraction": fraction},
                        "gemini_weekly": {"remainingFraction": .23},
                    },
                }, 1, {}, {}, False)
                self.assertEqual(result["claude_gpt"]["weekly"]["remaining_percentage"], 0)
                self.assertTrue(result["claude_gpt"]["weekly"]["available"])
                self.assertEqual(result["claude_gpt"]["five_hour"]["remaining_percentage"], round(fraction * 100))
                self.assertEqual(result["gemini"]["weekly"]["remaining_percentage"], 23)


if __name__ == "__main__":
    unittest.main()
