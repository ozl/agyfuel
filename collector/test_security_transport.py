"""Transport policy tests use mocks exclusively; no live credentials or external requests."""
import importlib.util
from pathlib import Path
import unittest
import urllib.error
import urllib.request
from unittest.mock import Mock, patch

_spec = importlib.util.spec_from_file_location("collector_security_transport", Path(__file__).with_name("antigravity_collector.py"))
collector = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(collector)


class SecurityTransportTests(unittest.TestCase):
    def test_numeric_loopback_bind_and_explicit_external_opt_in(self):
        self.assertEqual(collector.validate_collector_bind_host("localhost"), "127.0.0.1")
        self.assertEqual(collector.validate_collector_bind_host("127.0.0.2"), "127.0.0.2")
        for host in ("0.0.0.0", "192.168.1.20", "8.8.8.8", "::", "::1", "2001:db8::1", "untrusted.example"):
            with self.subTest(host=host), self.assertRaises(ValueError):
                collector.validate_collector_bind_host(host)
        self.assertEqual(collector.validate_collector_bind_host("192.168.1.20", True), "192.168.1.20")

    def test_local_rpc_disables_proxy_and_redirect_handlers(self):
        request = urllib.request.Request("https://127.0.0.1:12345/rpc", data=b"{}", headers={"X-Codeium-Csrf-Token": "fixture"})
        opener = Mock()
        with patch.object(collector.urllib.request, "build_opener", return_value=opener) as build:
            collector.open_direct_authenticated_request(request, timeout=4, loopback_only=True)
        handlers = build.call_args.args
        self.assertEqual(handlers[0].proxies, {})
        self.assertIsInstance(handlers[1], collector.RejectAuthenticatedRedirects)
        opener.open.assert_called_once_with(request, timeout=4)

    def test_redirect_never_creates_forwarded_request(self):
        handler = collector.RejectAuthenticatedRedirects()
        request = urllib.request.Request("https://api.openai.com/v1/organization/costs", headers={"Authorization": "Bearer fixture"})
        for destination in ("https://attacker.example/", "http://127.0.0.1:4444/", request.full_url):
            with self.subTest(destination=destination), self.assertRaises(urllib.error.HTTPError):
                handler.redirect_request(request, None, 302, "redirect", {}, destination)

    def test_invalid_destination_rejected_before_any_open(self):
        destinations = ("http://api.openai.com/v1/organization/costs", "https://attacker.example/v1/organization/costs",
                        "https://api.openai.com:444/v1/organization/costs", "https://api.openai.com/other",
                        "https://user:pass@api.openai.com/v1/organization/costs")
        with patch.object(collector.urllib.request, "build_opener") as build:
            for url in destinations:
                with self.subTest(url=url), self.assertRaises(ValueError):
                    collector.open_direct_authenticated_request(urllib.request.Request(url), timeout=1)
            build.assert_not_called()

    def test_loopback_context_cannot_be_used_for_external_tls(self):
        request = urllib.request.Request("https://api.openai.com/v1/organization/costs")
        with self.assertRaises(ValueError):
            collector.open_direct_authenticated_request(request, timeout=1, context=Mock())

    def test_loopback_rejects_hostnames_and_external_destinations(self):
        with patch.object(collector.urllib.request, "build_opener") as build:
            for url in ("https://localhost:1234/rpc", "https://192.168.1.1:1234/rpc", "https://127.0.0.1/rpc"):
                with self.subTest(url=url), self.assertRaises(ValueError):
                    collector.open_direct_authenticated_request(urllib.request.Request(url), timeout=1, loopback_only=True)
            build.assert_not_called()


if __name__ == "__main__":
    unittest.main()
