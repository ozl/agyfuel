import io
import json
import unittest
from unittest.mock import Mock
from collector.jev_shadow import CRITERIA, evaluate_fixture


class JevShadowTest(unittest.TestCase):
    def test_missing_access_never_calls_network(self):
        network = Mock()
        self.assertEqual("ACCESS_PENDING", evaluate_fixture("reset", api_key="", opener=network)["status"])
        network.assert_not_called()

    def test_rejects_raw_text_before_network(self):
        network = Mock()
        with self.assertRaises(ValueError):
            evaluate_fixture("my private key or phone message", api_key="test", opener=network)
        network.assert_not_called()

    def test_typed_result_is_shadow_only(self):
        body = {"answers": {"intent": {"type": "choice", "choice": "RESET_TIME",
                "confidence": .9, "probabilities": {key: 1 if key == "RESET_TIME" else 0 for key in CRITERIA}}}}
        network = Mock(return_value=io.BytesIO(json.dumps(body).encode()))
        result = evaluate_fixture("reset", api_key="test", opener=network)
        self.assertTrue(result["shadowOnly"])
        self.assertEqual("RESET_TIME", result["choice"])
        self.assertNotIn("test", json.dumps(result))

    def test_malformed_and_failed_results_do_not_pass(self):
        for payload in (b'{}', b'not-json', b'x' * 32769):
            self.assertEqual("UNAVAILABLE", evaluate_fixture("reset", api_key="test", opener=Mock(return_value=io.BytesIO(payload)))["status"])
        result = evaluate_fixture("quota", api_key="test", opener=Mock(side_effect=RuntimeError("secret")))
        self.assertNotIn("secret", json.dumps(result))
