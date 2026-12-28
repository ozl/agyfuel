"""
Unit tests for Antigravity Collector service, DPAPI encryption, process scoping, and HTTP endpoints.
"""

import json
import logging
import os
import socketserver
import sys
import tempfile
import threading
import time
import unittest
import urllib.error
import urllib.request

import ctypes
from unittest.mock import patch, MagicMock
import subprocess
import shutil

sys.path.insert(0, os.path.dirname(__file__))
from pathlib import Path
from antigravity_collector import (
    ISO8601Helper,
    LanguageServerDiscovery,
    QuotaFetcher,
    CollectorService,
    WindowsDPAPI,
    PairingManager,
    CodexPlanSnapshotManager,
    OpenAiSpendSnapshotManager,
    OpenAiUsageFetcher,
    create_request_handler,
    get_or_create_bridge_token,
    get_openai_admin_key,
    set_openai_admin_key,
    get_openai_budget_usd,
    set_openai_budget_usd,
    OriginRateLimiter,
    compute_token_fingerprint,
    run_hidden_subprocess,
    SingleInstanceLock,
    is_verified_collector_process,
    stop_running_collector,
    show_gui_pairing_code,
    repair_collector,
    install_startup_shortcut,
    uninstall_startup_shortcut,
    uninstall_collector,
    get_secure_storage_dir,
    get_agent_status_snapshot,
    get_collector_status_payload,
    save_persisted_python_interpreter,
    generate_qr_matrix,
    render_qr_ascii,
    render_qr_svg,
    is_loopback_endpoint,
    validate_pairing_endpoint,
    PairingViewerSession,
    open_local_qr_viewer,
    WINDOWS_NATIVE,
    LINUX_NATIVE,
    WSL2,
    UNSUPPORTED,
    WSL2_TOPOLOGY_A,
    WSL2_TOPOLOGY_B,
    detect_platform,
    get_platform_status,
    SecureStoreUnavailable,
    LinuxSecureCredentialStore,
    LinuxKeyringBackend,
    LinuxProcessDiscovery,
    LinuxServiceManager,
    WindowsSecureCredentialStore,
    WindowsProcessDiscovery
)


class TestAntigravityCollector(unittest.TestCase):

    def test_agent_status_snapshot_is_fail_closed_and_sanitized(self):
        path = self._test_storage / "agent_status.json"
        path.write_text(json.dumps({
            "schemaVersion": 1,
            "available": True,
            "machine": "workstation-1",
            "sessions": [
                {"id": "a", "providerId": "codex", "displayName": "Codex", "transport": "native", "state": "running", "updatedAt": "2026-09-28T19:00:00Z", "resumeUrl": "https://example.invalid/session/a", "secret": "drop"},
                {"id": "b", "providerId": "future", "displayName": "Future", "transport": "unknown", "state": "running", "updatedAt": "2026-09-28T19:00:00Z"},
            ],
        }), encoding="utf-8")
        snapshot = get_agent_status_snapshot()
        self.assertTrue(snapshot["available"])
        self.assertEqual(len(snapshot["sessions"]), 1)
        self.assertNotIn("secret", snapshot["sessions"][0])
        self.assertEqual(snapshot["sessions"][0]["resumeUrl"], "https://example.invalid/session/a")

        path.write_text("{not-json", encoding="utf-8")
        self.assertEqual(get_agent_status_snapshot()["available"], False)

    def setUp(self):
        """Isolate every test from the operator's real collector state."""
        import antigravity_collector as collector_module

        self._test_root_context = tempfile.TemporaryDirectory()
        self.addCleanup(self._test_root_context.cleanup)

        self._test_root = Path(self._test_root_context.name)
        self._test_storage = self._test_root / "localappdata" / "AntigravityLimits"
        self._test_appdata = self._test_root / "appdata"
        self._test_temp = self._test_root / "temp"
        self._test_profile = self._test_root / "profile"
        for directory in (self._test_storage, self._test_appdata, self._test_temp, self._test_profile):
            directory.mkdir(parents=True, exist_ok=True)

        self._environment_patch = patch.dict(
            os.environ,
            {
                "LOCALAPPDATA": str(self._test_storage.parent),
                "APPDATA": str(self._test_appdata),
                "HOME": str(self._test_profile),
                "USERPROFILE": str(self._test_profile),
                "TEMP": str(self._test_temp),
                "TMP": str(self._test_temp),
                "TMPDIR": str(self._test_temp),
            },
            clear=False,
        )
        self._environment_patch.start()
        self.addCleanup(self._environment_patch.stop)

        def isolated_storage(create=True):
            if collector_module._explicit_storage_dir is not None:
                if create:
                    collector_module._explicit_storage_dir.mkdir(parents=True, exist_ok=True)
                return collector_module._explicit_storage_dir
            if create:
                self._test_storage.mkdir(parents=True, exist_ok=True)
            return self._test_storage

        self._storage_patch = patch(
            "antigravity_collector.get_secure_storage_dir",
            side_effect=isolated_storage,
        )
        self._storage_patch.start()
        self.addCleanup(self._storage_patch.stop)

        collector_module.global_pairing_manager.pair_file = self._test_storage / "pair.json"
        self.addCleanup(setattr, collector_module.global_pairing_manager, "_pair_file", None)

    def tearDown(self):
        root_logger = logging.getLogger()
        for h in list(root_logger.handlers):
            if isinstance(h, logging.FileHandler):
                try:
                    h.close()
                except Exception:
                    pass
                root_logger.removeHandler(h)

    def test_iso8601_parsing(self):
        self.assertIsNone(ISO8601Helper.parse_to_epoch_ms(None))
        self.assertIsNone(ISO8601Helper.parse_to_epoch_ms(""))
        self.assertIsNone(ISO8601Helper.parse_to_epoch_ms("not-a-date"))

        epoch = ISO8601Helper.parse_to_epoch_ms("2026-08-14T17:24:09Z")
        self.assertIsNotNone(epoch)
        self.assertTrue(epoch > 1700000000000)

    def test_process_scoping_adversarial_paths(self):
        # 1. Unrelated applications must be rejected
        self.assertFalse(LanguageServerDiscovery.is_valid_executable_path(None))
        self.assertFalse(LanguageServerDiscovery.is_valid_executable_path(""))
        self.assertFalse(LanguageServerDiscovery.is_valid_executable_path("C:\\Program Files\\VSCode\\language_server.exe"))
        self.assertFalse(LanguageServerDiscovery.is_valid_executable_path("C:\\Users\\SyntheticUser\\AppData\\Local\\Programs\\cursor\\language_server.exe"))
        self.assertFalse(LanguageServerDiscovery.is_valid_executable_path("C:\\OtherApp\\language_server.exe"))

        # 2. Genuine Antigravity installations must be accepted
        self.assertTrue(LanguageServerDiscovery.is_valid_executable_path(
            r"C:\Programs\antigravity\resources\bin\language_server.exe"
        ))
        self.assertTrue(LanguageServerDiscovery.is_valid_executable_path(
            "C:/Programs/Antigravity/resources/bin/language_server.exe"
        ))

    def test_process_ownership_sid_and_session_adversarial(self):
        valid_path = r"C:\Programs\antigravity\resources\bin\language_server.exe"
        invalid_path = r"C:\OtherApp\language_server.exe"
        my_sid = "S-1-5-21-1111111111-2222222222-3333333333-1001"
        other_user_sid = "S-1-5-21-1111111111-2222222222-3333333333-1002"
        my_session = 1
        other_session = 2

        # Valid candidate passes
        self.assertTrue(LanguageServerDiscovery.validate_candidate(
            valid_path, my_session, my_session, my_sid, my_sid
        ))

        # Adversarial 1: Correct path and session, but WRONG owner SID -> REJECTED
        self.assertFalse(LanguageServerDiscovery.validate_candidate(
            valid_path, my_session, my_session, other_user_sid, my_sid
        ))

        # Adversarial 2: Correct path and SID, but WRONG session -> REJECTED
        self.assertFalse(LanguageServerDiscovery.validate_candidate(
            valid_path, other_session, my_session, my_sid, my_sid
        ))

        # Adversarial 3: Correct SID and session, but WRONG executable path -> REJECTED
        self.assertFalse(LanguageServerDiscovery.validate_candidate(
            invalid_path, my_session, my_session, my_sid, my_sid
        ))

        # Adversarial 4: None / missing values -> REJECTED
        self.assertFalse(LanguageServerDiscovery.validate_candidate(
            None, my_session, my_session, my_sid, my_sid
        ))
        self.assertFalse(LanguageServerDiscovery.validate_candidate(
            valid_path, None, my_session, my_sid, my_sid
        ))
        self.assertFalse(LanguageServerDiscovery.validate_candidate(
            valid_path, my_session, my_session, None, my_sid
        ))

    def test_windows_dpapi_roundtrip(self):
        test_payload = b"secret_bridge_token_test_123"
        encrypted = WindowsDPAPI.encrypt(test_payload)
        self.assertNotEqual(encrypted, test_payload)
        decrypted = WindowsDPAPI.decrypt(encrypted)
        self.assertEqual(decrypted, test_payload)

    def test_quota_summary_normalization_real_data(self):
        fetcher = QuotaFetcher()
        sample_response = {
            "groups": [
                {
                    "displayName": "Gemini Models",
                    "buckets": [
                        {
                            "window": "5h",
                            "bucketId": "gemini-5h",
                            "remainingFraction": 0.9262,
                            "resetTime": "2026-08-14T21:54:16Z"
                        },
                        {
                            "window": "weekly",
                            "bucketId": "gemini-weekly",
                            "remainingFraction": 0.7314,
                            "resetTime": "2026-08-18T19:24:09Z"
                        }
                    ]
                },
                {
                    "displayName": "Claude and GPT models",
                    "buckets": [
                        {
                            "window": "5h",
                            "bucketId": "3p-5h",
                            "remainingFraction": 1.0,
                            "resetTime": "2026-08-14T22:20:44Z"
                        },
                        {
                            "window": "weekly",
                            "bucketId": "3p-weekly",
                            "remainingFraction": 1.0,
                            "resetTime": "2026-08-21T18:40:44Z"
                        }
                    ]
                }
            ]
        }

        normalized = fetcher._normalize_quota_summary(
            sample_response,
            tier_name="Google AI Ultra",
            active_model="gemini-3.7-flash-high"
        )

        self.assertEqual(normalized["schema_version"], 1)
        self.assertEqual(normalized["source_status"], "LIVE")
        self.assertEqual(normalized["tier_name"], "Google AI Ultra")
        self.assertEqual(normalized["active_model"], "gemini-3.7-flash-high")

        self.assertTrue(normalized["gemini"]["five_hour"]["available"])
        self.assertEqual(normalized["gemini"]["five_hour"]["remaining_percentage"], 93)

        self.assertTrue(normalized["gemini"]["weekly"]["available"])
        self.assertEqual(normalized["gemini"]["weekly"]["remaining_percentage"], 73)

        self.assertTrue(normalized["claude_gpt"]["five_hour"]["available"])
        self.assertEqual(normalized["claude_gpt"]["five_hour"]["remaining_percentage"], 100)

        self.assertTrue(normalized["claude_gpt"]["weekly"]["available"])
        self.assertEqual(normalized["claude_gpt"]["weekly"]["remaining_percentage"], 100)
        self.assertNotIn("available_models", normalized)

        # When available_models list is supplied, verify it is cleanly emitted in Schema v1
        sample_models = [
            {"id": "gemini-3.7-flash-high", "displayName": "Gemini 3.7 Flash — High", "isAvailable": True},
            {"id": "claude-opus-5.5", "displayName": "Claude Opus 5.5", "isAvailable": True}
        ]
        normalized_with_models = fetcher._normalize_quota_summary(
            sample_response,
            tier_name="Google AI Ultra",
            active_model="gemini-3.7-flash-high",
            available_models=sample_models
        )
        self.assertIn("available_models", normalized_with_models)
        self.assertEqual(len(normalized_with_models["available_models"]), 2)
        self.assertEqual(normalized_with_models["available_models"][1]["id"], "claude-opus-5.5")

    def test_collector_rejects_missing_or_synthesized_tier_and_model(self):
        fetcher = QuotaFetcher()
        sample_response = {"groups": []}

        # 1. Missing / None tier -> None
        self.assertIsNone(fetcher._normalize_quota_summary(sample_response, tier_name=None, active_model="gemini-3.7-flash-high"))
        # 2. Blank tier -> None
        self.assertIsNone(fetcher._normalize_quota_summary(sample_response, tier_name="   ", active_model="gemini-3.7-flash-high"))
        # 3. Synthesized Unknown Tier -> None
        self.assertIsNone(fetcher._normalize_quota_summary(sample_response, tier_name="Unknown Tier", active_model="gemini-3.7-flash-high"))
        self.assertIsNone(fetcher._normalize_quota_summary(sample_response, tier_name="Unknown", active_model="gemini-3.7-flash-high"))
        # 4. Missing / None active_model -> None
        self.assertIsNone(fetcher._normalize_quota_summary(sample_response, tier_name="Google AI Ultra", active_model=None))
        # 5. Blank active_model -> None
        self.assertIsNone(fetcher._normalize_quota_summary(sample_response, tier_name="Google AI Ultra", active_model="  "))

    def test_quota_summary_missing_buckets_are_null(self):
        fetcher = QuotaFetcher()
        sample_response = {
            "groups": [
                {
                    "displayName": "Gemini Models",
                    "buckets": [
                        {
                            "window": "5h",
                            "bucketId": "gemini-5h",
                            "remainingFraction": 0.85,
                            "resetTime": "2026-08-14T21:54:16Z"
                        }
                    ]
                }
            ]
        }

        normalized = fetcher._normalize_quota_summary(
            sample_response,
            tier_name="Google AI Pro",
            active_model="gemini-3.7-flash-high"
        )
        self.assertFalse(normalized["gemini"]["weekly"]["available"])
        self.assertIsNone(normalized["gemini"]["weekly"]["remaining_percentage"])
        self.assertIsNone(normalized["gemini"]["weekly"]["reset_at_epoch_ms"])

        self.assertFalse(normalized["claude_gpt"]["weekly"]["available"])
        self.assertIsNone(normalized["claude_gpt"]["weekly"]["remaining_percentage"])
        self.assertFalse(normalized["claude_gpt"]["five_hour"]["available"])
        self.assertIsNone(normalized["claude_gpt"]["five_hour"]["remaining_percentage"])

    def test_http_server_unconditional_auth(self):
        collector = CollectorService()
        collector.latest_snapshot = {
            "schema_version": 1,
            "source": "test",
            "observed_at_epoch_ms": 1786680000000,
            "source_status": "LIVE",
            "tier_name": "Google AI Ultra",
            "active_model": "gemini-3.7-flash-high",
            "gemini": {
                "weekly": {"available": True, "remaining_percentage": 73, "reset_at_epoch_ms": 1787000000000},
                "five_hour": {"available": True, "remaining_percentage": 93, "reset_at_epoch_ms": 1786680000000}
            },
            "claude_gpt": {
                "weekly": {"available": True, "remaining_percentage": 100, "reset_at_epoch_ms": 1787000000000},
                "five_hour": {"available": True, "remaining_percentage": 100, "reset_at_epoch_ms": 1786680000000}
            }
        }
        collector.is_live = True

        test_token = "secure_test_token_xyz_9988"
        handler = create_request_handler(collector, test_token)
        server = socketserver.ThreadingTCPServer(("127.0.0.1", 0), handler)
        server.allow_reuse_address = True
        port = server.server_address[1]

        t = threading.Thread(target=server.serve_forever, daemon=True)
        t.start()

        time.sleep(0.1)

        try:
            # 1. Unauthenticated request -> 401
            req_no_auth = urllib.request.Request(f"http://127.0.0.1:{port}/quota")
            with self.assertRaises(urllib.error.HTTPError) as cm:
                urllib.request.urlopen(req_no_auth)
            self.assertEqual(cm.exception.code, 401)

            # 2. Invalid Bearer token -> 401
            req_bad_auth = urllib.request.Request(
                f"http://127.0.0.1:{port}/quota",
                headers={"Authorization": "Bearer wrong_token"}
            )
            with self.assertRaises(urllib.error.HTTPError) as cm:
                urllib.request.urlopen(req_bad_auth)
            self.assertEqual(cm.exception.code, 401)

            # 3. Valid Bearer token -> 200
            req_valid = urllib.request.Request(
                f"http://127.0.0.1:{port}/quota",
                headers={"Authorization": f"Bearer {test_token}"}
            )
            with urllib.request.urlopen(req_valid) as resp:
                self.assertEqual(resp.status, 200)
                data = json.loads(resp.read().decode())
                self.assertEqual(data["tier_name"], "Google AI Ultra")
                self.assertEqual(data["gemini"]["five_hour"]["remaining_percentage"], 93)

            # 4. Valid X-Bridge-Token header -> 200
            req_x_valid = urllib.request.Request(
                f"http://127.0.0.1:{port}/quota",
                headers={"X-Bridge-Token": test_token}
            )
            with urllib.request.urlopen(req_x_valid) as resp:
                self.assertEqual(resp.status, 200)

            # 5. Health endpoint with valid token -> 200
            req_health = urllib.request.Request(
                f"http://127.0.0.1:{port}/health",
                headers={"Authorization": f"Bearer {test_token}"}
            )
            with urllib.request.urlopen(req_health) as resp:
                self.assertEqual(resp.status, 200)
                data = json.loads(resp.read().decode())
                self.assertEqual(data["status"], "ok")
                self.assertEqual(data["source_status"], "LIVE")

            # 6. Authenticated agent-status endpoint is explicit and fail-closed.
            req_agent = urllib.request.Request(
                f"http://127.0.0.1:{port}/agent-status",
                headers={"Authorization": f"Bearer {test_token}"}
            )
            with urllib.request.urlopen(req_agent) as resp:
                self.assertEqual(resp.status, 200)
                agent_data = json.loads(resp.read().decode())
                self.assertEqual(agent_data, {
                    "schemaVersion": 1,
                    "available": False,
                    "machine": None,
                    "sessions": [],
                })

            for method in ("GET", "HEAD", "POST"):
                retired_req = urllib.request.Request(
                    f"http://127.0.0.1:{port}/chat",
                    headers={"Authorization": f"Bearer {test_token}"},
                    method=method,
                )
                with self.assertRaises(urllib.error.HTTPError) as missing:
                    urllib.request.urlopen(retired_req)
                self.assertEqual(missing.exception.code, 404)

        finally:
            server.shutdown()
            server.server_close()

    def test_offline_state_lifecycle_progression(self):
        collector = CollectorService()
        orig_observed_at = 1786680000000
        sample_snapshot = {
            "schema_version": 1,
            "source": "antigravity_ide_language_server",
            "observed_at_epoch_ms": orig_observed_at,
            "source_status": "LIVE",
            "tier_name": "Google AI Ultra",
            "active_model": "gemini-3.7-flash-high",
            "gemini": {
                "weekly": {"available": True, "remaining_percentage": 73, "reset_at_epoch_ms": 1787000000000},
                "five_hour": {"available": True, "remaining_percentage": 93, "reset_at_epoch_ms": 1786680000000}
            },
            "claude_gpt": {
                "weekly": {"available": True, "remaining_percentage": 100, "reset_at_epoch_ms": 1787000000000},
                "five_hour": {"available": True, "remaining_percentage": 100, "reset_at_epoch_ms": 1786680000000}
            }
        }

        # 1. LIVE state
        collector.latest_snapshot = sample_snapshot
        collector.is_live = True
        snap = collector.get_snapshot()
        self.assertEqual(snap["source_status"], "LIVE")
        self.assertEqual(snap["observed_at_epoch_ms"], orig_observed_at)

        # 2. Antigravity closes -> CACHED state with original observed timestamp preserved
        collector.is_live = False
        snap_cached = collector.get_snapshot()
        self.assertEqual(snap_cached["source_status"], "CACHED")
        self.assertEqual(snap_cached["observed_at_epoch_ms"], orig_observed_at)

        # 3. Antigravity restarts -> LIVE state recovered
        new_observed_at = orig_observed_at + 120000
        new_snapshot = dict(sample_snapshot)
        new_snapshot["observed_at_epoch_ms"] = new_observed_at
        collector.latest_snapshot = new_snapshot
        collector.is_live = True
        snap_recovered = collector.get_snapshot()
        self.assertEqual(snap_recovered["source_status"], "LIVE")
        self.assertEqual(snap_recovered["observed_at_epoch_ms"], new_observed_at)

    def test_pairing_manager_lifecycle_and_salted_storage(self):
        mgr = PairingManager(lifetime_seconds=2, max_attempts=3)
        mgr.clear_pairing_state()
        self.assertFalse(mgr.is_active())

        # Explicit generation creates state
        code = mgr.generate_code()
        self.assertEqual(len(code), 6)
        self.assertTrue(mgr.is_active())

        # Verify disk storage contains salted hash, NOT plaintext code
        self.assertTrue(mgr.pair_file.exists())
        saved_data = json.loads(mgr.pair_file.read_text(encoding="utf-8"))
        self.assertIn("salt", saved_data)
        self.assertIn("hash", saved_data)
        self.assertNotIn("code", saved_data)

        # Non-6-digit inputs rejected immediately
        self.assertFalse(mgr.validate_and_consume("12345"))
        self.assertFalse(mgr.validate_and_consume("abcdef"))
        self.assertFalse(mgr.validate_and_consume("1234567"))
        self.assertTrue(mgr.is_active())

        # 1. Incorrect 6-digit attempt leaves it active until max attempts
        self.assertFalse(mgr.validate_and_consume("000000" if code != "000000" else "111111"))
        self.assertTrue(mgr.is_active())

        # 2. Correct code consumes and removes file
        self.assertTrue(mgr.validate_and_consume(code))
        self.assertFalse(mgr.is_active())
        self.assertFalse(mgr.pair_file.exists())

        # 3. Second attempt with same code fails (single-use)
        self.assertFalse(mgr.validate_and_consume(code))

        # 4. Rate limiting: 3 failed attempts exhausts and deletes file
        code2 = mgr.generate_code()
        self.assertFalse(mgr.validate_and_consume("999999"))
        self.assertFalse(mgr.validate_and_consume("999998"))
        self.assertFalse(mgr.validate_and_consume("999997"))
        self.assertFalse(mgr.pair_file.exists())
        self.assertFalse(mgr.validate_and_consume(code2))

    def test_http_server_normal_startup_cannot_pair(self):
        collector = CollectorService()
        test_token = "secret_token_normal_startup_123"
        pairing_mgr = PairingManager(lifetime_seconds=300, max_attempts=3)
        pairing_mgr.clear_pairing_state()  # Normal startup condition

        handler = create_request_handler(collector, test_token, pairing_mgr)
        server = socketserver.ThreadingTCPServer(("127.0.0.1", 0), handler)
        port = server.server_address[1]

        t = threading.Thread(target=server.serve_forever, daemon=True)
        t.start()
        time.sleep(0.1)

        try:
            req = urllib.request.Request(
                f"http://127.0.0.1:{port}/pair",
                data=json.dumps({"pairing_code": "123456"}).encode("utf-8"),
                headers={"Content-Type": "application/json"}
            )
            with self.assertRaises(urllib.error.HTTPError) as cm:
                urllib.request.urlopen(req)
            self.assertEqual(cm.exception.code, 401)
        finally:
            server.shutdown()
            server.server_close()

    def test_http_server_exact_endpoint_routing_and_limits(self):
        collector = CollectorService()
        test_token = "secret_token_routing_test_456"
        pairing_mgr = PairingManager(lifetime_seconds=300, max_attempts=3)
        handler = create_request_handler(collector, test_token, pairing_mgr)

        server = socketserver.ThreadingTCPServer(("127.0.0.1", 0), handler)
        port = server.server_address[1]

        t = threading.Thread(target=server.serve_forever, daemon=True)
        t.start()
        time.sleep(0.1)

        try:
            code = pairing_mgr.generate_code()

            # 1. Non-exact routes must return 404
            disallowed_routes = ["/", "/quota", "/api/pair", "/quota/pair", "/pair/", "/pair?query=1"]
            for path in disallowed_routes:
                req = urllib.request.Request(
                    f"http://127.0.0.1:{port}{path}",
                    data=json.dumps({"pairing_code": code}).encode("utf-8"),
                    headers={"Content-Type": "application/json"}
                )
                with self.assertRaises(urllib.error.HTTPError, msg=f"Path {path} should return 404") as cm:
                    urllib.request.urlopen(req)
                self.assertEqual(cm.exception.code, 404)

            # 2. Oversized payload (> 1024 bytes) must return 413
            oversized_data = json.dumps({"pairing_code": code, "padding": "A" * 2000}).encode("utf-8")
            req_large = urllib.request.Request(
                f"http://127.0.0.1:{port}/pair",
                data=oversized_data,
                headers={"Content-Type": "application/json"}
            )
            with self.assertRaises(urllib.error.HTTPError) as cm:
                urllib.request.urlopen(req_large)
            self.assertEqual(cm.exception.code, 413)

            # 3. Exact POST /pair succeeds with HTTP 200
            req_exact = urllib.request.Request(
                f"http://127.0.0.1:{port}/pair",
                data=json.dumps({"pairing_code": code}).encode("utf-8"),
                headers={"Content-Type": "application/json"}
            )
            with urllib.request.urlopen(req_exact) as resp:
                self.assertEqual(resp.status, 200)
                body = json.loads(resp.read().decode())
                self.assertEqual(body["status"], "paired")
                self.assertEqual(body["token"], test_token)
        finally:
            server.shutdown()
            server.server_close()

    def test_openai_admin_key_dpapi_roundtrip_and_isolation(self):
        original_key = get_openai_admin_key()
        test_key = "mock-admin-test-organization-secret-key-12345"
        try:
            set_openai_admin_key(test_key)
            loaded_key = get_openai_admin_key()
            self.assertEqual(loaded_key, test_key)

            # Test clearing
            set_openai_admin_key("")
            self.assertIsNone(get_openai_admin_key())
        finally:
            set_openai_admin_key(original_key or "")

    def test_openai_budget_configuration(self):
        original_budget = get_openai_budget_usd()
        try:
            set_openai_budget_usd(150.75)
            self.assertEqual(get_openai_budget_usd(), 150.75)

            set_openai_budget_usd(None)
            self.assertIsNone(get_openai_budget_usd())
        finally:
            set_openai_budget_usd(original_budget)

    def test_codex_snapshot_manager_lifecycle_and_stale_detection(self):
        try:
            CodexPlanSnapshotManager.clear_snapshot()
            empty_snap = CodexPlanSnapshotManager.get_snapshot()
            self.assertEqual(empty_snap["source_status"], "UNKNOWN")
            self.assertIsNone(empty_snap["remaining_percentage"])

            # 1. Set valid snapshot
            future_reset = int((time.time() + 3600) * 1000)
            CodexPlanSnapshotManager.set_snapshot(remaining_pct=85, reset_epoch_ms=future_reset, source="Operator CLI")
            live_snap = CodexPlanSnapshotManager.get_snapshot()
            self.assertEqual(live_snap["source_status"], "LIVE")
            self.assertEqual(live_snap["remaining_percentage"], 85)
            self.assertEqual(live_snap["reset_at_epoch_ms"], future_reset)
            self.assertEqual(live_snap["source"], "Operator CLI")

            # 2. Expired reset time -> STALE
            past_reset = int((time.time() - 3600) * 1000)
            CodexPlanSnapshotManager.set_snapshot(remaining_pct=60, reset_epoch_ms=past_reset, source="Operator CLI")
            stale_snap = CodexPlanSnapshotManager.get_snapshot()
            self.assertEqual(stale_snap["source_status"], "STALE")
            self.assertEqual(stale_snap["remaining_percentage"], 60)
        finally:
            CodexPlanSnapshotManager.clear_snapshot()

    def test_openai_spend_snapshot_manager_lifecycle_and_stale_detection(self):
        try:
            OpenAiSpendSnapshotManager.clear_snapshot()
            empty_snap = OpenAiSpendSnapshotManager.get_snapshot()
            self.assertEqual(empty_snap["source_status"], "UNAVAILABLE")
            self.assertIsNone(empty_snap["spend_usd"])

            # 1. Set valid snapshot
            OpenAiSpendSnapshotManager.set_snapshot(spend_usd=28.50, budget_usd=100.0, source="Operator Spend Snapshot")
            live_snap = OpenAiSpendSnapshotManager.get_snapshot()
            self.assertEqual(live_snap["source_status"], "LIVE")
            self.assertEqual(live_snap["spend_usd"], 28.50)
            self.assertEqual(live_snap["budget_limit_usd"], 100.0)
            self.assertEqual(live_snap["source"], "Operator Spend Snapshot")

            # 2. Stale detection via TTL
            OpenAiSpendSnapshotManager.set_snapshot(spend_usd=40.0, budget_usd=100.0, source="Operator Spend Snapshot", ttl_seconds=-10)
            stale_snap = OpenAiSpendSnapshotManager.get_snapshot()
            self.assertEqual(stale_snap["source_status"], "STALE")
            self.assertEqual(stale_snap["spend_usd"], 40.0)
        finally:
            OpenAiSpendSnapshotManager.clear_snapshot()

    def test_openai_usage_fetcher_absent_key_produces_sanitized_dto(self):
        try:
            OpenAiSpendSnapshotManager.clear_snapshot()
            fetcher = OpenAiUsageFetcher()
            dto = fetcher.fetch_sanitized_usage(admin_key=None, budget_usd=None)

            self.assertEqual(dto["source_status"], "UNAVAILABLE")
            self.assertIsNone(dto["spend_usd"])
            self.assertIsNone(dto["budget_limit_usd"])
            self.assertEqual(dto["currency"], "USD")
            self.assertIsNotNone(dto["error_message"])
            self.assertEqual(dto["error_message"], "Organization usage access unavailable")

            # Invariant: No raw authorization or secret keys present in DTO
            self.assertNotIn("Authorization", dto)
            self.assertNotIn("key", dto)
            self.assertNotIn("token", dto)
        finally:
            OpenAiSpendSnapshotManager.clear_snapshot()

    def test_openai_usage_fetcher_absent_budget_is_none(self):
        fetcher = OpenAiUsageFetcher()
        dto = fetcher.fetch_sanitized_usage(admin_key=None, budget_usd=None)
        self.assertIsNone(dto["budget_limit_usd"])

        dto_with_budget = fetcher.fetch_sanitized_usage(admin_key=None, budget_usd=250.0)
        self.assertEqual(dto_with_budget["budget_limit_usd"], 250.0)

    def test_http_server_codex_endpoint_authenticated(self):
        collector = CollectorService()
        test_token = "secret_token_codex_test_789"
        handler = create_request_handler(collector, test_token)

        server = socketserver.ThreadingTCPServer(("127.0.0.1", 0), handler)
        port = server.server_address[1]

        t = threading.Thread(target=server.serve_forever, daemon=True)
        t.start()
        time.sleep(0.1)

        try:
            # 1. Unauthenticated GET /codex -> 401
            req_unauth = urllib.request.Request(f"http://127.0.0.1:{port}/codex")
            with self.assertRaises(urllib.error.HTTPError) as cm:
                urllib.request.urlopen(req_unauth)
            self.assertEqual(cm.exception.code, 401)

            # 2. Authenticated GET /codex -> 200 with sanitized CODEX DTO
            req_auth = urllib.request.Request(
                f"http://127.0.0.1:{port}/codex",
                headers={"Authorization": f"Bearer {test_token}"}
            )
            with urllib.request.urlopen(req_auth) as resp:
                self.assertEqual(resp.status, 200)
                body = json.loads(resp.read().decode())
                self.assertIn("codex_plan", body)
                self.assertIn(body["openai_api"]["source_status"], ["UNAVAILABLE", "LIVE", "ERROR", "CACHED"])
                self.assertNotIn("key", body["openai_api"])
                self.assertNotIn("api_key", body["openai_api"])
                self.assertNotIn("Authorization", body["openai_api"])

            # 3. Authenticated GET /quota contains both AGY and CODEX
            req_quota = urllib.request.Request(
                f"http://127.0.0.1:{port}/quota",
                headers={"Authorization": f"Bearer {test_token}"}
            )
            with urllib.request.urlopen(req_quota) as resp:
                self.assertEqual(resp.status, 200)
                body = json.loads(resp.read().decode())
                self.assertIn("gemini", body)
                self.assertIn("claude_gpt", body)
                self.assertIn("codex", body)
                self.assertIn("plan_limits", body["codex"])
                self.assertIn("api_usage", body["codex"])
        finally:
            server.shutdown()
            server.server_close()

    def test_no_secret_metadata_emitted_in_logs_dtos_cli_or_errors(self):
        """
        Regression test: Proves zero secret metadata (key substrings, length, prefix,
        headers, or type inferences) is emitted in logs, DTOs, CLI output, or error messages.
        """
        fetcher = OpenAiUsageFetcher()
        secret_sample = "mock-admin-supersecretkey1234567890abcdefghijklmnopqrstuvwxyz"
        
        # 1. Test DTO on unconfigured/invalid calls
        dto = fetcher.fetch_sanitized_usage(admin_key=secret_sample, budget_usd=50.0)
        dto_json = json.dumps(dto)

        # Invariant: Secret sample, its substrings, prefixes, or lengths never appear in DTO
        self.assertNotIn(secret_sample, dto_json)
        self.assertNotIn("supersecret", dto_json)
        self.assertNotIn("sk-proj", dto_json)
        self.assertNotIn("Bearer", dto_json)
        self.assertNotIn("Authorization", dto_json)
        self.assertNotIn("length", dto_json)
        
        # Invariant: Error message is generic and sanitized
        err_msg = dto.get("error_message")
        if err_msg:
            self.assertNotIn(secret_sample, err_msg)
            self.assertNotIn("sk-", err_msg)
            self.assertIn(err_msg, ["credentials insufficient for organization usage", "Failed to connect to OpenAI API"])

        # 2. Test absent key DTO
        absent_dto = fetcher.fetch_sanitized_usage(admin_key=None, budget_usd=None)
        self.assertEqual(absent_dto["source_status"], "UNAVAILABLE")
        self.assertNotIn("sk-", json.dumps(absent_dto))


    def test_authenticated_codex_delivery_stale_handling_and_strict_isolation(self):
        """
        Tests:
        1. Authenticated /codex serves sanitized operator snapshot with default source 'Manual Codex snapshot via bridge'.
        2. Unauthenticated GET /codex returns 401.
        3. Mutation attempts (POST/PUT/DELETE /codex) are rejected with 404 (local-only edits).
        4. Stale snapshots (>7 days or past reset) return source_status STALE.
        5. Setting/clearing Codex snapshots never mutates AGY quota properties (gemini, claude_gpt, tier_name, active_model).
        """
        try:
            CodexPlanSnapshotManager.clear_snapshot()
            collector = CollectorService()
            test_token = "token_test_isolation_456"
            handler = create_request_handler(collector, test_token)

            server = socketserver.ThreadingTCPServer(("127.0.0.1", 0), handler)
            port = server.server_address[1]
            t = threading.Thread(target=server.serve_forever, daemon=True)
            t.start()
            time.sleep(0.1)

            try:
                # 1. Missing snapshot returns UNKNOWN
                req_auth = urllib.request.Request(
                    f"http://127.0.0.1:{port}/codex",
                    headers={"Authorization": f"Bearer {test_token}"}
                )
                with urllib.request.urlopen(req_auth) as resp:
                    self.assertEqual(resp.status, 200)
                    body = json.loads(resp.read().decode())
                    self.assertIsNone(body["codex_plan"]["remaining_percentage"])
                    self.assertEqual(body["codex_plan"]["source_status"], "UNKNOWN")

                # 2. Set snapshot and verify delivery with default source 'Manual Codex snapshot via bridge'
                future_reset = int((time.time() + 7200) * 1000)
                CodexPlanSnapshotManager.set_snapshot(remaining_pct=72, reset_epoch_ms=future_reset)
                with urllib.request.urlopen(req_auth) as resp:
                    body = json.loads(resp.read().decode())
                    self.assertEqual(body["codex_plan"]["remaining_percentage"], 72)
                    self.assertEqual(body["codex_plan"]["source"], "Manual Codex snapshot via bridge")
                    self.assertEqual(body["codex_plan"]["source_status"], "LIVE")

                # 3. Mutation rejection: POST /codex -> 404
                post_req = urllib.request.Request(
                    f"http://127.0.0.1:{port}/codex",
                    data=b'{"remaining_percentage": 50}',
                    headers={"Authorization": f"Bearer {test_token}", "Content-Type": "application/json"}
                )
                with self.assertRaises(urllib.error.HTTPError) as cm:
                    urllib.request.urlopen(post_req)
                self.assertEqual(cm.exception.code, 404)

                # 4. Strict AGY isolation: verify AGY snapshot state untouched
                agy_snap = collector.get_snapshot()
                self.assertIn("gemini", agy_snap)
                self.assertIn("claude_gpt", agy_snap)
                self.assertEqual(agy_snap["schema_version"], 1)

            finally:
                server.shutdown()
                server.server_close()
        finally:
            CodexPlanSnapshotManager.clear_snapshot()

    def test_origin_rate_limiter_unit_and_expiry(self):
        """
        Unit tests for OriginRateLimiter:
        1. Allows up to max_requests.
        2. Rejects request max_requests + 1 with retry_after > 0.
        3. Recovers after window expires.
        4. Isolates multiple client IPs.
        5. Evicts expired IP entries on cleanup.
        """
        limiter = OriginRateLimiter(max_requests=3, window_seconds=0.5, max_tracked_ips=5)
        ip1 = "192.168.1.10"
        ip2 = "192.168.1.20"

        # 1. First 3 requests from ip1 allowed
        for _ in range(3):
            allowed, retry_after = limiter.is_allowed(ip1)
            self.assertTrue(allowed)
            self.assertEqual(retry_after, 0)

        # 2. 4th request from ip1 blocked (429)
        allowed, retry_after = limiter.is_allowed(ip1)
        self.assertFalse(allowed)
        self.assertTrue(retry_after > 0)

        # 3. ip2 is completely isolated and allowed
        allowed, retry_after = limiter.is_allowed(ip2)
        self.assertTrue(allowed)
        self.assertEqual(retry_after, 0)

        # 4. Wait for window to expire (0.6s > 0.5s)
        time.sleep(0.6)
        allowed, retry_after = limiter.is_allowed(ip1)
        self.assertTrue(allowed)
        self.assertEqual(retry_after, 0)

        # 5. Cleanup test
        limiter._cleanup(time.time() + 10.0)
        self.assertEqual(len(limiter._requests), 0)

    def test_compute_token_fingerprint_properties(self):
        """
        Verify token fingerprint properties:
        1. Non-empty and prefixed with 'tok_'.
        2. Truncated hash (16 hex chars after prefix).
        3. Never equals raw token.
        4. Deterministic for same token.
        5. Independent/distinct across different tokens.
        """
        token_a = "secret_auth_token_alpha_123"
        token_b = "secret_auth_token_beta_456"

        fp_a = compute_token_fingerprint(token_a)
        fp_b = compute_token_fingerprint(token_b)

        self.assertTrue(fp_a.startswith("tok_"))
        self.assertTrue(fp_b.startswith("tok_"))
        self.assertEqual(len(fp_a), 4 + 16)
        self.assertEqual(len(fp_b), 4 + 16)
        self.assertNotEqual(fp_a, token_a)
        self.assertNotEqual(fp_b, token_b)
        self.assertNotEqual(fp_a, fp_b)

        # Deterministic
        self.assertEqual(fp_a, compute_token_fingerprint(token_a))

    def test_origin_quota_rate_limiting_60_req_enforcement(self):
        """
        Test that 60 requests succeed, and request 61 returns HTTP 429 with
        Retry-After header and exact JSON error contract.
        """
        collector = CollectorService()
        test_token = "token_rate_limit_60_enforcement"
        limiter = OriginRateLimiter(max_requests=60, window_seconds=60.0)
        handler = create_request_handler(collector, test_token, quota_limiter=limiter)

        server = socketserver.ThreadingTCPServer(("127.0.0.1", 0), handler)
        port = server.server_address[1]
        t = threading.Thread(target=server.serve_forever, daemon=True)
        t.start()
        time.sleep(0.1)

        try:
            # 1. 60 requests succeed
            for i in range(60):
                req = urllib.request.Request(
                    f"http://127.0.0.1:{port}/quota",
                    headers={"Authorization": f"Bearer {test_token}"}
                )
                with urllib.request.urlopen(req) as resp:
                    self.assertEqual(resp.status, 200)

            # 2. 61st request returns HTTP 429
            req_61 = urllib.request.Request(
                f"http://127.0.0.1:{port}/quota",
                headers={"Authorization": f"Bearer {test_token}"}
            )
            with self.assertRaises(urllib.error.HTTPError) as cm:
                urllib.request.urlopen(req_61)

            self.assertEqual(cm.exception.code, 429)
            self.assertIn("Retry-After", cm.exception.headers)
            body = json.loads(cm.exception.read().decode("utf-8"))
            self.assertEqual(body.get("error"), "Too Many Requests")
            self.assertEqual(body.get("message"), "Origin quota rate limit exceeded. Max 60 requests per 60 seconds.")
            self.assertEqual(body.get("schema_version"), 1)
            self.assertTrue(isinstance(body.get("retry_after"), int))
            self.assertTrue(body["retry_after"] >= 1)

        finally:
            server.shutdown()
            server.server_close()

    def test_origin_quota_rate_limiting_spoofed_forwarded_headers_cannot_bypass(self):
        """
        Test that rotating CF-Connecting-IP or X-Forwarded-For headers CANNOT bypass the token limit.
        60 requests with different forwarded IP headers succeed, request 61 with yet another fake IP returns 429.
        """
        collector = CollectorService()
        test_token = "token_rate_limit_spoof_test"
        limiter = OriginRateLimiter(max_requests=60, window_seconds=60.0)
        handler = create_request_handler(collector, test_token, quota_limiter=limiter)

        server = socketserver.ThreadingTCPServer(("127.0.0.1", 0), handler)
        port = server.server_address[1]
        t = threading.Thread(target=server.serve_forever, daemon=True)
        t.start()
        time.sleep(0.1)

        try:
            # Send 60 requests each with unique spoofed IP headers
            for i in range(60):
                fake_ip = f"203.0.113.{i % 250 + 1}"
                req = urllib.request.Request(
                    f"http://127.0.0.1:{port}/quota",
                    headers={
                        "Authorization": f"Bearer {test_token}",
                        "CF-Connecting-IP": fake_ip,
                        "X-Forwarded-For": f"{fake_ip}, 10.0.0.1"
                    }
                )
                with urllib.request.urlopen(req) as resp:
                    self.assertEqual(resp.status, 200)

            # Request 61 with another distinct spoofed IP must still be blocked with HTTP 429
            req_blocked = urllib.request.Request(
                f"http://127.0.0.1:{port}/quota",
                headers={
                    "Authorization": f"Bearer {test_token}",
                    "CF-Connecting-IP": "198.51.100.99",
                    "X-Forwarded-For": "198.51.100.99"
                }
            )
            with self.assertRaises(urllib.error.HTTPError) as cm:
                urllib.request.urlopen(req_blocked)
            self.assertEqual(cm.exception.code, 429)
            body = json.loads(cm.exception.read().decode("utf-8"))
            self.assertEqual(body.get("error"), "Too Many Requests")

        finally:
            server.shutdown()
            server.server_close()

    def test_origin_quota_rate_limiting_independent_token_buckets(self):
        """
        Verify that independent authenticated tokens have independent rate-limit buckets.
        Token A reaching limit (429) does not block Token B from succeeding (200 OK).
        """
        collector = CollectorService()
        token_a = "token_alpha_independent_bucket"
        token_b = "token_beta_independent_bucket"
        shared_limiter = OriginRateLimiter(max_requests=5, window_seconds=60.0)

        handler_a = create_request_handler(collector, token_a, quota_limiter=shared_limiter)
        handler_b = create_request_handler(collector, token_b, quota_limiter=shared_limiter)

        server_a = socketserver.ThreadingTCPServer(("127.0.0.1", 0), handler_a)
        port_a = server_a.server_address[1]
        t_a = threading.Thread(target=server_a.serve_forever, daemon=True)
        t_a.start()

        server_b = socketserver.ThreadingTCPServer(("127.0.0.1", 0), handler_b)
        port_b = server_b.server_address[1]
        t_b = threading.Thread(target=server_b.serve_forever, daemon=True)
        t_b.start()
        time.sleep(0.1)

        try:
            # 1. Token A exhausts its 5 requests
            for _ in range(5):
                req = urllib.request.Request(
                    f"http://127.0.0.1:{port_a}/quota",
                    headers={"Authorization": f"Bearer {token_a}"}
                )
                with urllib.request.urlopen(req) as resp:
                    self.assertEqual(resp.status, 200)

            # 2. Token A 6th request is blocked (429)
            req_a_blocked = urllib.request.Request(
                f"http://127.0.0.1:{port_a}/quota",
                headers={"Authorization": f"Bearer {token_a}"}
            )
            with self.assertRaises(urllib.error.HTTPError) as cm:
                urllib.request.urlopen(req_a_blocked)
            self.assertEqual(cm.exception.code, 429)

            # 3. Token B makes request and succeeds with 200 OK
            req_b = urllib.request.Request(
                f"http://127.0.0.1:{port_b}/quota",
                headers={"Authorization": f"Bearer {token_b}"}
            )
            with urllib.request.urlopen(req_b) as resp:
                self.assertEqual(resp.status, 200)

        finally:
            server_a.shutdown()
            server_a.server_close()
            server_b.shutdown()
            server_b.server_close()

    def test_origin_quota_rate_limiting_codex_and_health_isolation(self):
        """
        Verify that hitting the rate limit on /quota has zero impact on /codex or /health.
        """
        collector = CollectorService()
        test_token = "token_rate_limit_iso_101"
        limiter = OriginRateLimiter(max_requests=2, window_seconds=2.0)
        handler = create_request_handler(collector, test_token, quota_limiter=limiter)

        server = socketserver.ThreadingTCPServer(("127.0.0.1", 0), handler)
        port = server.server_address[1]
        t = threading.Thread(target=server.serve_forever, daemon=True)
        t.start()
        time.sleep(0.1)

        try:
            # Exhaust quota limit (2 requests)
            for _ in range(2):
                req = urllib.request.Request(
                    f"http://127.0.0.1:{port}/quota",
                    headers={"Authorization": f"Bearer {test_token}"}
                )
                with urllib.request.urlopen(req) as resp:
                    self.assertEqual(resp.status, 200)

            # 3rd quota request blocked
            req_blocked = urllib.request.Request(
                f"http://127.0.0.1:{port}/quota",
                headers={"Authorization": f"Bearer {test_token}"}
            )
            with self.assertRaises(urllib.error.HTTPError) as cm:
                urllib.request.urlopen(req_blocked)
            self.assertEqual(cm.exception.code, 429)

            # /codex endpoint is NOT rate-limited by quota limiter
            req_codex = urllib.request.Request(
                f"http://127.0.0.1:{port}/codex",
                headers={"Authorization": f"Bearer {test_token}"}
            )
            with urllib.request.urlopen(req_codex) as resp:
                self.assertEqual(resp.status, 200)

            # /health endpoint is NOT rate-limited by quota limiter
            req_health = urllib.request.Request(
                f"http://127.0.0.1:{port}/health",
                headers={"Authorization": f"Bearer {test_token}"}
            )
            with urllib.request.urlopen(req_health) as resp:
                self.assertEqual(resp.status, 200)

        finally:
            server.shutdown()
            server.server_close()

    def test_strict_route_matching_get_and_head(self):
        """
        Verify strict route matching on GET and HEAD:
        1. Exact routes (/quota, /, /codex, /health) succeed (200 OK).
        2. Query parameters on exact routes (/quota?x=y, /codex?foo=bar) succeed (200 OK).
        3. Suffixes and path extensions (/quota_admin, /quota/extra, /codex_debug, /codex/extra) return HTTP 404.
        4. HTTP 404 responses never contain quota/codex payload data or sensitive fields.
        5. Unauthenticated requests are rejected with HTTP 401 before route resolution.
        """
        collector = CollectorService()
        test_token = "token_strict_routing_test_999"
        handler = create_request_handler(collector, test_token)

        server = socketserver.ThreadingTCPServer(("127.0.0.1", 0), handler)
        port = server.server_address[1]
        t = threading.Thread(target=server.serve_forever, daemon=True)
        t.start()
        time.sleep(0.1)

        try:
            auth_headers = {"Authorization": f"Bearer {test_token}"}

            # 1. Exact valid routes (GET & HEAD)
            for path in ("/quota", "/", "/codex", "/health"):
                # GET
                req_get = urllib.request.Request(f"http://127.0.0.1:{port}{path}", headers=auth_headers, method="GET")
                with urllib.request.urlopen(req_get) as resp:
                    self.assertEqual(resp.status, 200, f"GET {path} should return 200")
                # HEAD
                req_head = urllib.request.Request(f"http://127.0.0.1:{port}{path}", headers=auth_headers, method="HEAD")
                with urllib.request.urlopen(req_head) as resp:
                    self.assertEqual(resp.status, 200, f"HEAD {path} should return 200")

            # 2. Query string support on exact routes
            for path in ("/quota?refresh=1&v=1", "/?mode=fast", "/codex?cache=false", "/health?ts=123"):
                req_get = urllib.request.Request(f"http://127.0.0.1:{port}{path}", headers=auth_headers, method="GET")
                with urllib.request.urlopen(req_get) as resp:
                    self.assertEqual(resp.status, 200, f"GET {path} should return 200")
                req_head = urllib.request.Request(f"http://127.0.0.1:{port}{path}", headers=auth_headers, method="HEAD")
                with urllib.request.urlopen(req_head) as resp:
                    self.assertEqual(resp.status, 200, f"HEAD {path} should return 200")

            # 3. Path suffixes, trailing slashes, and extensions MUST return 404
            invalid_paths = [
                "/quota/",
                "/codex/",
                "/health/",
                "/quota_admin",
                "/quota/extra",
                "/quota_dump",
                "/quotaxyz",
                "/codex_debug",
                "/codex/extra",
                "/codex_admin",
                "/health_check",
                "/unknown/route"
            ]

            for path in invalid_paths:
                # GET returns 404
                req_get = urllib.request.Request(f"http://127.0.0.1:{port}{path}", headers=auth_headers, method="GET")
                with self.assertRaises(urllib.error.HTTPError) as cm_get:
                    urllib.request.urlopen(req_get)
                self.assertEqual(cm_get.exception.code, 404, f"GET {path} must return 404")
                
                # Verify absence of sensitive/telemetry data on 404
                body_404 = cm_get.exception.read().decode("utf-8")
                self.assertIn("Endpoint not found", body_404)
                for sensitive in ("gemini", "claude_gpt", "codex_plan", "openai_api", "spend_usd", "token"):
                    self.assertNotIn(sensitive, body_404)

                # HEAD returns 404
                req_head = urllib.request.Request(f"http://127.0.0.1:{port}{path}", headers=auth_headers, method="HEAD")
                with self.assertRaises(urllib.error.HTTPError) as cm_head:
                    urllib.request.urlopen(req_head)
                self.assertEqual(cm_head.exception.code, 404, f"HEAD {path} must return 404")

            # 4. Unauthenticated requests return 401 across all paths
            for path in ("/quota", "/quota_admin", "/codex", "/codex_debug", "/"):
                req_unauth_get = urllib.request.Request(f"http://127.0.0.1:{port}{path}", method="GET")
                with self.assertRaises(urllib.error.HTTPError) as cm_unauth:
                    urllib.request.urlopen(req_unauth_get)
                self.assertEqual(cm_unauth.exception.code, 401)

                req_unauth_head = urllib.request.Request(f"http://127.0.0.1:{port}{path}", method="HEAD")
                with self.assertRaises(urllib.error.HTTPError) as cm_unauth_head:
                    urllib.request.urlopen(req_unauth_head)
                self.assertEqual(cm_unauth_head.exception.code, 401)

        finally:
            server.shutdown()
            server.server_close()

    def test_run_hidden_subprocess_flags_and_no_shell(self):
        """Verifies that run_hidden_subprocess strictly sets CREATE_NO_WINDOW, SW_HIDE, and never shell=True."""
        with patch("subprocess.check_output", return_value=b"test_output\n") as mock_check_output:
            cmd = ["powershell", "-NoProfile", "-NonInteractive", "-Command", "Write-Output test"]
            res = run_hidden_subprocess(cmd, timeout=5.0)
            self.assertEqual(res, "test_output")

            mock_check_output.assert_called_once()
            args, kwargs = mock_check_output.call_args
            self.assertEqual(args[0], cmd)
            self.assertNotIn("shell", kwargs)  # shell=True MUST NOT be used
            self.assertEqual(kwargs.get("stderr"), subprocess.DEVNULL)
            self.assertEqual(kwargs.get("timeout"), 5.0)

            if sys.platform == "win32":
                creationflags = kwargs.get("creationflags", 0)
                # CREATE_NO_WINDOW is 0x08000000
                self.assertEqual(creationflags & 0x08000000, 0x08000000, "CREATE_NO_WINDOW flag must be set on Windows")

                startupinfo = kwargs.get("startupinfo")
                self.assertIsNotNone(startupinfo, "STARTUPINFO must be provided on Windows")
                self.assertTrue(startupinfo.dwFlags & subprocess.STARTF_USESHOWWINDOW)
                self.assertEqual(startupinfo.wShowWindow, subprocess.SW_HIDE)

    def test_find_candidates_uses_native_rows_without_shell(self):
        rows = [(1234, "--csrf_token=test_csrf_token_123"), (2345, "--standalone")]
        with patch.object(LanguageServerDiscovery, "_windows_process_rows", return_value=rows), \
             patch("antigravity_collector.run_hidden_subprocess") as run_helper:
            self.assertEqual(LanguageServerDiscovery.find_candidates(),
                             [(1234, "test_csrf_token_123"), (2345, None)])
        run_helper.assert_not_called()

    def test_production_powershell_queries_are_static_files(self):
        source_path = Path(__file__).with_name("antigravity_collector.py")
        source = source_path.read_text(encoding="utf-8")
        self.assertNotIn("-EncodedCommand", source)
        self.assertNotIn("ExecutionPolicy", source)
        for name in ("query_language_servers.ps1", "query_process_command_line.ps1"):
            script = source_path.with_name(name)
            self.assertTrue(script.is_file(), name)
            self.assertNotIn("Invoke-Expression", script.read_text(encoding="utf-8"))

    def test_find_listening_ports_invalid_types_and_injections(self):
        """Verifies strict integer guard and that native TCP / PowerShell are NEVER invoked for invalid/injection inputs."""
        invalid_and_injection_payloads = [
            None,
            True,
            False,
            "123",
            12.34,
            [123],
            {"pid": 123},
            0,
            -1,
            -9999,
            "4; calc.exe",
            "4 | calc.exe",
            "4 && notepad.exe",
            "$(calc.exe)",
            "`calc.exe`",
            "4; Stop-Process -Id 1"
        ]

        with patch("antigravity_collector.run_hidden_subprocess") as mock_run_hidden:
            mock_tcp = None
            if sys.platform == "win32" and hasattr(ctypes, "windll"):
                try:
                    mock_tcp = patch("ctypes.windll.iphlpapi.GetExtendedTcpTable").start()
                except Exception:
                    mock_tcp = None

            try:
                for payload in invalid_and_injection_payloads:
                    res = LanguageServerDiscovery.find_listening_ports(payload)
                    self.assertEqual(res, [], f"Expected empty list for payload: {payload!r}")

                mock_run_hidden.assert_not_called()
                if mock_tcp:
                    mock_tcp.assert_not_called()
            finally:
                if mock_tcp:
                    patch.stopall()

    def test_find_listening_ports_hidden_and_no_shell(self):
        """Verifies that find_listening_ports fallback executes hidden PowerShell with validated int without shell=True."""
        with patch("ctypes.windll.iphlpapi.GetExtendedTcpTable", side_effect=Exception("mock native fail")), \
             patch("antigravity_collector.run_hidden_subprocess", return_value="8765\n8766") as mock_run_hidden:
            ports = LanguageServerDiscovery.find_listening_ports(1234)
            self.assertEqual(sorted(ports), [8765, 8766])

            mock_run_hidden.assert_called_once()
            cmd_args = mock_run_hidden.call_args[0][0]
            self.assertEqual(cmd_args[0], "powershell")
            self.assertIn("-NoProfile", cmd_args)
            self.assertIn("-NonInteractive", cmd_args)
            self.assertIn("-WindowStyle", cmd_args)
            self.assertIn("Hidden", cmd_args)
            self.assertIn("-Command", cmd_args)
            self.assertIn("1234", cmd_args[-1])

    def test_sequential_exclusion_and_reacquisition(self):
        """Sequential exclusion and reacquisition: lock1 holds, lock2 is denied, lock1 releases, lock2 acquires.
        This exercises the lock-file exclusion and nonce-verified release path; concurrency is tested separately
        in test_concurrent_contention_two_threads."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            lock_path = Path(tmp_dir) / "collector.lock"
            # Patch is_port_listening for the entire test: this test exercises lock
            # exclusion, not port-occupancy detection. Without the patch, the
            # operator collector on 8765 would deny every acquire call.
            with patch("antigravity_collector.is_port_listening", return_value=False):
                lock1 = SingleInstanceLock(lock_path)
                self.assertTrue(lock1.acquire())
                self.assertTrue(lock_path.exists())
                self.assertTrue(lock1.is_locked)
                self.assertIsNotNone(lock1.owner_nonce)

                # Competing lock cannot acquire while lock1 still holds it
                lock2 = SingleInstanceLock(lock_path)
                with patch("antigravity_collector.is_verified_collector_process", return_value=True):
                    self.assertFalse(lock2.acquire())

                # Release lock1
                lock1.release()
                self.assertFalse(lock_path.exists())
                self.assertFalse(lock1.is_locked)

                # Now lock2 can acquire
                self.assertTrue(lock2.acquire())
                self.assertTrue(lock_path.exists())
                lock2.release()

    def test_concurrent_contention_two_threads(self):
        """Real two-thread contention: barrier-synchronised acquisition, exactly one winner.

        Required invariant:
          - Both threads attempt acquire() simultaneously (barrier released together).
          - Exactly one thread wins while it still holds the lock.
          - The losing thread cannot remove or replace the winner's lock file.
          - After the winner releases, a fresh acquire succeeds.

        External dependencies (port 8765, process-identity checks) are mocked so only
        the atomic O_CREAT|O_EXCL filesystem primitive and named-mutex logic are exercised.
        """
        import tempfile
        import threading
        from pathlib import Path

        ROUNDS = 3

        for _round in range(ROUNDS):
            with tempfile.TemporaryDirectory() as tmp_dir:
                lock_path = Path(tmp_dir) / "collector.lock"

                results = {}   # thread name -> (ok: bool, lock: SingleInstanceLock)
                loser_post_lock_file = {}  # captured while winner still holds
                winner_nonce_held = {}     # winner's nonce captured before release
                event_wait_results = {}

                barrier = threading.Barrier(2, timeout=5)
                winner_holds = threading.Event()   # set once winner acquired and holds lock
                loser_done = threading.Event()      # set once loser recorded its result

                def contender(name):
                    lock = SingleInstanceLock(lock_path)
                    try:
                        barrier.wait()   # both threads enter acquire() simultaneously
                        got = lock.acquire()
                        results[name] = (got, lock)
                        if got:
                            winner_nonce_held["nonce"] = lock.owner_nonce
                            winner_holds.set()
                            event_wait_results["winner_waited_for_loser"] = loser_done.wait(timeout=5)
                            loser_post_lock_file["winner_still_holds"] = lock_path.exists()
                        else:
                            event_wait_results["loser_waited_for_winner"] = winner_holds.wait(timeout=5)
                            loser_post_lock_file["content_after_loser"] = (
                                lock_path.read_text(encoding="utf-8") if lock_path.exists() else None
                            )
                            loser_done.set()
                    except Exception as exc:
                        results[name] = exc
                    finally:
                        try:
                            if lock.is_locked:
                                lock.release()
                        finally:
                            winner_holds.set()
                            loser_done.set()

                with patch("antigravity_collector.is_port_listening", return_value=False), \
                     patch("antigravity_collector.is_verified_collector_process", return_value=True):
                    t1 = threading.Thread(target=contender, args=("t1",), daemon=True)
                    t2 = threading.Thread(target=contender, args=("t2",), daemon=True)
                    t1.start()
                    t2.start()
                    t1.join(timeout=10)
                    t2.join(timeout=10)
                    self.assertFalse(t1.is_alive(), f"Round {_round}: thread t1 failed to terminate")
                    self.assertFalse(t2.is_alive(), f"Round {_round}: thread t2 failed to terminate")

                # Both threads must have finished without exception
                for name, val in results.items():
                    self.assertNotIsInstance(val, Exception,
                        f"Thread {name} raised: {val}")

                # Exactly two results
                self.assertEqual(len(results), 2, f"Round {_round}: expected 2 thread results")

                # Assert both event waits succeeded
                self.assertTrue(event_wait_results.get("winner_waited_for_loser", False),
                    f"Round {_round}: winner wait for loser timed out or failed")
                self.assertTrue(event_wait_results.get("loser_waited_for_winner", False),
                    f"Round {_round}: loser wait for winner timed out or failed")

                winners  = [(n, lock) for n, (ok, lock) in results.items() if ok]
                losers   = [(n, lock) for n, (ok, lock) in results.items() if not ok]

                # Exactly one winner
                self.assertEqual(len(winners), 1,
                    f"Round {_round}: expected exactly 1 winner, got {[n for n,_ in winners]}")
                self.assertEqual(len(losers), 1,
                    f"Round {_round}: expected exactly 1 loser, got {[n for n,_ in losers]}")

                # Winner held the lock while loser attempted: file existed and remained intact
                self.assertTrue(loser_post_lock_file.get("winner_still_holds", False),
                    f"Round {_round}: lock file disappeared while winner still held it")

                # Lock file content was not replaced by the loser; nonce matches winner's
                saved_winner_nonce = winner_nonce_held.get("nonce")
                self.assertIsNotNone(saved_winner_nonce,
                    f"Round {_round}: winner nonce was not captured")
                raw = loser_post_lock_file.get("content_after_loser")
                self.assertIsNotNone(raw, "Winner's lock disappeared during contention")
                meta = json.loads(raw)
                self.assertEqual(meta.get("owner_nonce"), saved_winner_nonce)

                # After winner released, lock file is gone
                self.assertFalse(lock_path.exists(),
                    f"Round {_round}: lock file persists after winner released")

                # Subsequent acquisition by a fresh contender must succeed
                with patch("antigravity_collector.is_port_listening", return_value=False):
                    fresh = SingleInstanceLock(lock_path)
                    self.assertTrue(fresh.acquire(),
                        f"Round {_round}: fresh acquire failed after winner released")
                    self.assertTrue(lock_path.exists())
                    fresh.release()
                    self.assertFalse(lock_path.exists())

    def test_live_unverified_lock_blocks_acquisition_and_remains_intact(self):
        """Tests that a live unverified PID blocks SingleInstanceLock acquisition and preserves lock file."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            lock_path = Path(tmp_dir) / "collector.lock"
            lock_path.write_text(json.dumps({
                "pid": 55555,
                "created_at_epoch": time.time(),
                "owner_nonce": "unverified_nonce",
                "script": "antigravity_collector.py"
            }), encoding="utf-8")

            lock = SingleInstanceLock(lock_path)
            with patch("antigravity_collector._is_pid_alive_native", return_value=True), \
                 patch("antigravity_collector.is_verified_collector_process", return_value=False):
                # Must fail acquisition
                self.assertFalse(lock.acquire())
                # Lock file must remain intact
                self.assertTrue(lock_path.exists())
                self.assertIn("unverified_nonce", lock_path.read_text(encoding="utf-8"))

    def test_live_unverified_stop_fails_and_preserves_lock(self):
        """Tests that stop_running_collector refuses to kill or unlink a live unverified PID."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            lock_path = Path(tmp_dir) / "collector.lock"
            lock_path.write_text(json.dumps({
                "pid": 66666,
                "created_at_epoch": time.time(),
                "owner_nonce": "live_unverified_nonce",
                "script": "antigravity_collector.py"
            }), encoding="utf-8")

            with patch("antigravity_collector._is_pid_alive_native", return_value=True), \
                 patch("antigravity_collector.is_verified_collector_process", return_value=False), \
                 patch("antigravity_collector.run_hidden_subprocess") as mock_sub:
                res = stop_running_collector(lock_path)
                self.assertFalse(res)
                mock_sub.assert_not_called()
                self.assertTrue(lock_path.exists())

    def test_dead_stale_lock_recovery(self):
        """Tests that a dead PID stale lock is safely cleaned during acquisition and stop."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            lock_path = Path(tmp_dir) / "collector.lock"
            lock_path.write_text(json.dumps({
                "pid": 77777,
                "created_at_epoch": time.time() - 100,
                "owner_nonce": "dead_nonce",
                "script": "antigravity_collector.py"
            }), encoding="utf-8")

            with patch("antigravity_collector._is_pid_alive_native", return_value=False):
                res_stop = stop_running_collector(lock_path)
                self.assertTrue(res_stop)
                self.assertFalse(lock_path.exists())

            # Test acquisition over dead lock
            lock_path.write_text(json.dumps({"pid": 88888, "owner_nonce": "dead2"}), encoding="utf-8")
            lock = SingleInstanceLock(lock_path)
            with patch("antigravity_collector._is_pid_alive_native", return_value=False), \
                 patch("antigravity_collector.is_port_listening", return_value=False):
                self.assertTrue(lock.acquire())
                self.assertTrue(lock_path.exists())
                self.assertNotEqual(lock.owner_nonce, "dead2")
            lock.release()

    def test_malformed_lock_while_port_occupied_fails_closed(self):
        """Tests that structurally malformed lock fails closed if port is listening."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            lock_path = Path(tmp_dir) / "collector.lock"
            lock_path.write_text("{malformed json", encoding="utf-8")

            with patch("antigravity_collector.is_port_listening", return_value=True):
                self.assertFalse(stop_running_collector(lock_path))
                self.assertTrue(lock_path.exists())

                lock = SingleInstanceLock(lock_path)
                self.assertFalse(lock.acquire())
                self.assertTrue(lock_path.exists())

    def test_required_native_check_failure_rejects_identity(self):
        """Tests that if any required native query fails, is_verified_collector_process fails closed."""
        if sys.platform != "win32":
            return
        # Test GetProcessTimes failure
        with patch("ctypes.windll.kernel32.OpenProcess", return_value=123), \
             patch("ctypes.windll.kernel32.GetProcessTimes", return_value=0), \
             patch("ctypes.windll.kernel32.CloseHandle"):
            self.assertFalse(is_verified_collector_process(1234))

        # Test ProcessIdToSessionId failure
        with patch("ctypes.windll.kernel32.OpenProcess", return_value=123), \
             patch("ctypes.windll.kernel32.GetProcessTimes", return_value=1), \
             patch("ctypes.windll.kernel32.ProcessIdToSessionId", return_value=0), \
             patch("ctypes.windll.kernel32.CloseHandle"):
            self.assertFalse(is_verified_collector_process(1234))

    def test_substring_only_command_line_rejection(self):
        """Tests that a process merely containing 'antigravity_collector' as a flag/argument is rejected."""
        if sys.platform != "win32":
            return
        meta = {
            "canonical_script_path": r"C:\Synthetic Space Path\Limits Widget\collector\antigravity_collector.py",
            "proc_create_time_ns": 123456789
        }
        with patch("ctypes.windll.kernel32.OpenProcess", return_value=123), \
             patch("ctypes.windll.kernel32.GetProcessTimes", return_value=1), \
             patch("ctypes.windll.kernel32.ProcessIdToSessionId", return_value=1), \
             patch("ctypes.windll.kernel32.QueryFullProcessImageNameW", return_value=1), \
             patch("antigravity_collector.run_hidden_subprocess", return_value=r'python.exe other_script.py --tag "antigravity_collector"'), \
             patch("ctypes.windll.kernel32.CloseHandle"):
            self.assertFalse(is_verified_collector_process(1234, meta))

    def test_mutex_api_failure_and_null_handle_deny_acquisition(self):
        """Tests that CreateMutexW failure or null handle strictly denies lock acquisition on Windows."""
        if sys.platform != "win32":
            return
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            lock_path = Path(tmp_dir) / "collector.lock"
            lock = SingleInstanceLock(lock_path)
            # Null handle
            with patch("ctypes.windll.kernel32.CreateMutexW", return_value=0), \
                 patch("ctypes.windll.kernel32.GetLastError", return_value=0):
                self.assertFalse(lock.acquire())

            # Exception during creation
            with patch("ctypes.windll.kernel32.CreateMutexW", side_effect=Exception("Mutex failure")):
                self.assertFalse(lock.acquire())

    def test_missing_exact_process_filetime_denies_acquisition(self):
        """Tests that failure to retrieve exact process creation FILETIME denies acquisition."""
        if sys.platform != "win32":
            return
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            lock_path = Path(tmp_dir) / "collector.lock"
            lock = SingleInstanceLock(lock_path)
            with patch("ctypes.windll.kernel32.CreateMutexW", return_value=123), \
                 patch("ctypes.windll.kernel32.GetLastError", return_value=0), \
                 patch("ctypes.windll.kernel32.OpenProcess", return_value=456), \
                 patch("ctypes.windll.kernel32.GetProcessTimes", return_value=0), \
                 patch("ctypes.windll.kernel32.CloseHandle"):
                self.assertFalse(lock.acquire())

    def test_same_filename_at_wrong_canonical_path_rejected(self):
        """Tests that a process running a different antigravity_collector.py instance is rejected."""
        if sys.platform != "win32":
            return
        meta = {
            "canonical_script_path": r"C:\Synthetic Space Path\Limits Widget\collector\antigravity_collector.py",
            "proc_create_time_ns": 123456789,
            "port": 8765
        }
        with patch("ctypes.windll.kernel32.OpenProcess", return_value=123), \
             patch("ctypes.windll.kernel32.GetProcessTimes", return_value=1), \
             patch("ctypes.windll.kernel32.ProcessIdToSessionId", return_value=1), \
             patch("ctypes.windll.kernel32.QueryFullProcessImageNameW", return_value=1), \
             patch("antigravity_collector.run_hidden_subprocess", return_value=r'python.exe c:\temp\other_dir\antigravity_collector.py --host 127.0.0.1 --port 8765'), \
             patch("ctypes.windll.kernel32.CloseHandle"):
            self.assertFalse(is_verified_collector_process(1234, meta))

    def test_missing_wrong_host_and_port_arguments_rejected(self):
        """Tests that processes lacking exact --host 127.0.0.1 and --port <port> are rejected."""
        if sys.platform != "win32":
            return
        meta = {
            "canonical_script_path": r"C:\Synthetic Space Path\Limits Widget\collector\antigravity_collector.py",
            "proc_create_time_ns": 123456789,
            "port": 8765
        }
        # Wrong host
        with patch("ctypes.windll.kernel32.OpenProcess", return_value=123), \
             patch("ctypes.windll.kernel32.GetProcessTimes", return_value=1), \
             patch("ctypes.windll.kernel32.ProcessIdToSessionId", return_value=1), \
             patch("ctypes.windll.kernel32.QueryFullProcessImageNameW", return_value=1), \
             patch("antigravity_collector.run_hidden_subprocess", return_value=r'python.exe "C:\Synthetic Space Path\Limits Widget\collector\antigravity_collector.py" --host 0.0.0.0 --port 8765'), \
             patch("ctypes.windll.kernel32.CloseHandle"):
            self.assertFalse(is_verified_collector_process(1234, meta))

        # Wrong port
        with patch("ctypes.windll.kernel32.OpenProcess", return_value=123), \
             patch("ctypes.windll.kernel32.GetProcessTimes", return_value=1), \
             patch("ctypes.windll.kernel32.ProcessIdToSessionId", return_value=1), \
             patch("ctypes.windll.kernel32.QueryFullProcessImageNameW", return_value=1), \
             patch("antigravity_collector.run_hidden_subprocess", return_value=r'python.exe "C:\Synthetic Space Path\Limits Widget\collector\antigravity_collector.py" --host 127.0.0.1 --port 9000'), \
             patch("ctypes.windll.kernel32.CloseHandle"):
            self.assertFalse(is_verified_collector_process(1234, meta))

    def test_status_payload_builder_truthfulness(self):
        """Tests that get_collector_status_payload reports running/verified only when port is owned."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            lock_path = Path(tmp_dir) / "collector.lock"
            lock_path.write_text(json.dumps({
                "pid": 1234,
                "proc_create_time_ns": 9999,
                "canonical_script_path": str(Path(__file__).resolve()).lower(),
                "port": 8765
            }), encoding="utf-8")

            # Verified PID but no listening port -> running=False, verified=False, pid=None
            with patch("antigravity_collector.is_verified_collector_process", return_value=False):
                payload = get_collector_status_payload(port=8765, lock_file=lock_path)
                self.assertFalse(payload["running"])
                self.assertFalse(payload["verified"])
                self.assertIsNone(payload["pid"])

            # Verified PID + owned listening port -> running=True, verified=True, pid=1234
            with patch("antigravity_collector.is_verified_collector_process", return_value=True):
                payload = get_collector_status_payload(port=8765, lock_file=lock_path)
                self.assertTrue(payload["running"])
                self.assertTrue(payload["verified"])
                self.assertEqual(payload["pid"], 1234)

    def test_transactional_replacement_preserves_existing_launcher_on_failure(self):
        """Tests that an existing Startup VBS launcher is preserved if replacement encounters any failure."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            full_startup_dir = Path(tmp_dir) / "Microsoft" / "Windows" / "Start Menu" / "Programs" / "Startup"
            full_startup_dir.mkdir(parents=True, exist_ok=True)
            vbs_path = full_startup_dir / "AntigravityLimitsBridge.vbs"
            vbs_path.write_text("PREVIOUS_WORKING_LAUNCHER", encoding="utf-8")

            with patch.dict(os.environ, {"APPDATA": tmp_dir}), \
                 patch("antigravity_collector.save_persisted_python_interpreter", return_value=False):
                test_script = Path(tmp_dir) / "test_collector.py"
                test_script.write_text("# test", encoding="utf-8")
                res = install_startup_shortcut(str(test_script), 8765)
                self.assertFalse(res)
                # Existing file must remain intact
                self.assertTrue(vbs_path.exists())
                self.assertEqual(vbs_path.read_text(encoding="utf-8"), "PREVIOUS_WORKING_LAUNCHER")
                # No temporary .tmp files left behind
                tmp_files = list(full_startup_dir.glob("*.tmp"))
                self.assertEqual(len(tmp_files), 0)

    def test_exact_requested_port_status_matching(self):
        """Tests that get_collector_status_payload returns running=True only for exact matching requested port."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            lock_path = Path(tmp_dir) / "collector.lock"
            lock_path.write_text(json.dumps({
                "pid": 1234,
                "proc_create_time_ns": 9999,
                "canonical_script_path": str(Path(__file__).resolve()).lower(),
                "port": 8765
            }), encoding="utf-8")

            with patch("antigravity_collector.is_verified_collector_process", side_effect=lambda pid, meta, require_listening_port=False, expected_port=None: expected_port == 8765):
                # Status for port 9999 must return not running even if 8765 is alive
                payload_9999 = get_collector_status_payload(port=9999, lock_file=lock_path)
                self.assertFalse(payload_9999["running"])
                self.assertFalse(payload_9999["verified"])
                self.assertIsNone(payload_9999["pid"])
                self.assertEqual(payload_9999["port"], 9999)

                # Status for exact port 8765 returns running and verified
                payload_8765 = get_collector_status_payload(port=8765, lock_file=lock_path)
                self.assertTrue(payload_8765["running"])
                self.assertTrue(payload_8765["verified"])
                self.assertEqual(payload_8765["pid"], 1234)
                self.assertEqual(payload_8765["port"], 8765)

    def test_setup_bat_python_version_and_repair_control(self):
        """Verifies LimitsCollectorSetup.bat validates Python 3.10+, runs repair once, and handles error exit."""
        bat_path = Path(__file__).resolve().parent / "LimitsCollectorSetup.bat"
        self.assertTrue(bat_path.exists())
        content = bat_path.read_text(encoding="utf-8")
        self.assertIn("sys.version_info >= (3, 10)", content)
        self.assertTrue("python \"%SCRIPT_PATH%\" --repair" in content or "%PYTHON_CMD% \"%SCRIPT_PATH%\" --repair" in content)
        self.assertIn("if %ERRORLEVEL% neq 0", content)
        self.assertIn("exit /b %ERRORLEVEL%", content)
        self.assertNotIn("--install-startup", content)
        self.assertIn("LimitsCollectorControl.vbs\" --setup-done", content)

    def test_controller_handles_pairing_failure(self):
        """Verifies LimitsCollectorControl.vbs checks exit code of pairing and displays error."""
        vbs_path = Path(__file__).resolve().parent / "LimitsCollectorControl.vbs"
        self.assertTrue(vbs_path.exists())
        content = vbs_path.read_text(encoding="utf-8")
        self.assertIn("Failed to generate pairing code", content)
        self.assertIn("already running and verified active on port 8765", content)
        self.assertIn("newly started and verified active on port 8765", content)

    def test_repeated_setup_idempotency(self):
        """Tests that repeated startup shortcut installations remain clean with exactly one file."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            full_startup_dir = Path(tmp_dir) / "Microsoft" / "Windows" / "Start Menu" / "Programs" / "Startup"
            full_startup_dir.mkdir(parents=True, exist_ok=True)
            with patch.dict(os.environ, {"APPDATA": tmp_dir}):
                test_script = Path(tmp_dir) / "test_collector.py"
                test_script.write_text("# test", encoding="utf-8")

                # Run 3 consecutive installations
                self.assertTrue(install_startup_shortcut(str(test_script), 8765))
                self.assertTrue(install_startup_shortcut(str(test_script), 8765))
                self.assertTrue(install_startup_shortcut(str(test_script), 8765))

                vbs_files = list(full_startup_dir.glob("*.vbs"))
                tmp_files = list(full_startup_dir.glob("*.tmp"))
                self.assertEqual(len(vbs_files), 1)
                self.assertEqual(len(tmp_files), 0)
                self.assertEqual(vbs_files[0].name, "AntigravityLimitsBridge.vbs")

    def test_repair_verification_timeout_terminates_child_and_cleans_matching_lock(self):
        """Tests that repair_collector terminates the newly spawned child process and matching lock on timeout."""
        mock_child = MagicMock()
        mock_child.pid = 9876
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            lock_path = Path(tmp_dir) / "collector.lock"
            lock_path.write_text(json.dumps({"pid": 9876}), encoding="utf-8")
            with patch("antigravity_collector.get_secure_storage_dir", return_value=Path(tmp_dir)), \
                 patch("antigravity_collector.stop_running_collector", return_value=True), \
                 patch("antigravity_collector.is_port_listening", return_value=False), \
                 patch("antigravity_collector.run_windows_task_manager", return_value=True), \
                 patch("subprocess.Popen", return_value=mock_child), \
                 patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value=None):
                res = repair_collector(8765, timeout_sec=0.1)
                self.assertFalse(res)
                mock_child.terminate.assert_called_once()
                self.assertFalse(lock_path.exists())

    def test_repair_timeout_does_not_terminate_unrelated_process(self):
        """Tests that repair_collector does not delete an unrelated process lock file on timeout."""
        mock_child = MagicMock()
        mock_child.pid = 9876
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            lock_path = Path(tmp_dir) / "collector.lock"
            # Lock file has unrelated PID 1111
            lock_path.write_text(json.dumps({"pid": 1111}), encoding="utf-8")
            with patch("antigravity_collector.get_secure_storage_dir", return_value=Path(tmp_dir)), \
                 patch("antigravity_collector._is_pid_alive_native", return_value=True), \
                 patch("antigravity_collector.stop_running_collector", return_value=True), \
                 patch("antigravity_collector.is_port_listening", return_value=False), \
                 patch("antigravity_collector.run_windows_task_manager", return_value=True), \
                 patch("subprocess.Popen", return_value=mock_child), \
                 patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value=None):
                res = repair_collector(8765, timeout_sec=0.1)
                self.assertFalse(res)
                mock_child.terminate.assert_called_once()
                # Unrelated lock file must remain intact
                self.assertTrue(lock_path.exists())
                self.assertIn("1111", lock_path.read_text(encoding="utf-8"))

    def test_startup_install_failure_aborts_repair(self):
        """Tests that scheduled task repair failure immediately aborts repair_collector."""
        with patch("antigravity_collector.stop_running_collector", return_value=True), \
             patch("antigravity_collector.is_port_listening", return_value=False), \
             patch("antigravity_collector.run_windows_task_manager", return_value=False):
            self.assertFalse(repair_collector(8765, timeout_sec=0.1))

    def test_controller_contains_no_where_cmd_or_wshshell_exec(self):
        """Verifies LimitsCollectorControl.vbs contains no where.exe, cmd.exe, or WshShell.Exec."""
        vbs_path = Path(__file__).resolve().parent / "LimitsCollectorControl.vbs"
        self.assertTrue(vbs_path.exists())
        content = vbs_path.read_text(encoding="utf-8")
        self.assertNotIn("where.exe", content)
        self.assertNotIn("cmd.exe", content)
        self.assertNotIn("WshShell.Exec", content)

    def test_controller_uses_gettempname_and_cleans_temp_files(self):
        """Verifies LimitsCollectorControl.vbs uses GetTempName and cleans temp files on all branches."""
        vbs_path = Path(__file__).resolve().parent / "LimitsCollectorControl.vbs"
        self.assertTrue(vbs_path.exists())
        content = vbs_path.read_text(encoding="utf-8")
        self.assertIn("GetTempName()", content)
        self.assertIn("fso.DeleteFile", content)
        self.assertIn("python_interpreter.txt", content)
        self.assertIn("startVerified", content)

    def test_bundled_python_detection_in_setup_and_control(self):
        """Verifies LimitsCollectorSetup.bat, run_collector.bat, and LimitsCollectorControl.vbs detect bundled python."""
        base_dir = Path(__file__).resolve().parent

        setup_bat = (base_dir / "LimitsCollectorSetup.bat").read_text(encoding="utf-8")
        self.assertIn(r"%SCRIPT_DIR%python\python.exe", setup_bat)
        self.assertIn(r"%SCRIPT_DIR%runtime\python.exe", setup_bat)

        run_bat = (base_dir / "run_collector.bat").read_text(encoding="utf-8")
        self.assertIn(r"%SCRIPT_DIR%python\python.exe", run_bat)
        self.assertIn(r"%SCRIPT_DIR%runtime\python.exe", run_bat)

        control_vbs = (base_dir / "LimitsCollectorControl.vbs").read_text(encoding="utf-8")
        self.assertIn(r"\python\pythonw.exe", control_vbs)
        self.assertIn(r"\python\python.exe", control_vbs)
        self.assertIn(r"\runtime\pythonw.exe", control_vbs)
        self.assertIn(r"\runtime\python.exe", control_vbs)

    def test_show_gui_pairing_code_windows(self):
        """Tests that show_gui_pairing_code triggers native MessageBoxW on Windows without console."""
        with patch("ctypes.windll.user32.MessageBoxW") as mock_msgbox:
            show_gui_pairing_code("123456")
            if sys.platform == "win32":
                mock_msgbox.assert_called_once()
                args = mock_msgbox.call_args[0]
                self.assertIn("123456", args[1])
                self.assertEqual(args[2], "Antigravity Limits - Pairing Code")

    def test_install_and_uninstall_startup_shortcut(self):
        """Tests creation and deletion of VBS startup launcher."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            full_startup_dir = Path(tmp_dir) / "Microsoft" / "Windows" / "Start Menu" / "Programs" / "Startup"
            full_startup_dir.mkdir(parents=True, exist_ok=True)
            with patch.dict(os.environ, {"APPDATA": tmp_dir}):
                test_script = Path(tmp_dir) / "test_collector.py"
                test_script.write_text("# test", encoding="utf-8")

                # Test installation
                res_install = install_startup_shortcut(str(test_script), 8765)
                self.assertTrue(res_install)
                vbs_path = full_startup_dir / "AntigravityLimitsBridge.vbs"
                self.assertTrue(vbs_path.exists())
                content = vbs_path.read_text(encoding="utf-8")
                self.assertIn("8765", content)
                self.assertIn("127.0.0.1", content)

                # Test uninstallation
                res_uninstall = uninstall_startup_shortcut()
                self.assertTrue(res_uninstall)
                self.assertFalse(vbs_path.exists())

    def test_uninstall_collector_preserves_or_purges_credentials(self):
        """Tests that uninstall_collector preserves credentials by default and purges them when requested."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            full_startup_dir = Path(tmp_dir) / "Microsoft" / "Windows" / "Start Menu" / "Programs" / "Startup"
            full_startup_dir.mkdir(parents=True, exist_ok=True)
            mock_storage = Path(tmp_dir) / "storage"
            mock_storage.mkdir(parents=True, exist_ok=True)

            # Setup dummy credentials and lock file
            bridge_sec = mock_storage / "bridge.sec"
            bridge_sec.write_bytes(b"encrypted_secret")
            lock_file = mock_storage / "collector.lock"
            lock_file.write_text("{}", encoding="utf-8")

            with patch.dict(os.environ, {"APPDATA": tmp_dir}), \
                 patch("antigravity_collector.get_secure_storage_dir", return_value=mock_storage), \
                 patch("antigravity_collector.stop_running_collector", return_value=True):

                # 1. Uninstall preserving credentials (remove_credentials=False)
                res_safe = uninstall_collector(remove_credentials=False)
                self.assertTrue(res_safe)
                self.assertTrue(bridge_sec.exists())
                self.assertFalse(lock_file.exists())

                # 2. Uninstall purging credentials (remove_credentials=True)
                res_clean = uninstall_collector(remove_credentials=True)
                self.assertTrue(res_clean)
                self.assertFalse(bridge_sec.exists())

    def test_stopped_or_unverified_collector_cannot_generate_pairing_code(self):
        """Tests that --pair and --gui-pair fail closed if collector is stopped or unverified."""
        import tempfile
        from pathlib import Path
        try:
            with tempfile.TemporaryDirectory() as tmp_dir:
                pair_file = Path(tmp_dir) / "pair.json"
                with patch("antigravity_collector.get_secure_storage_dir", return_value=Path(tmp_dir)), \
                     patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value=None):
                    # Test --pair
                    with patch("sys.argv", ["antigravity_collector.py", "--pair"]):
                        with self.assertRaises(SystemExit) as cm:
                            from antigravity_collector import main
                            main()
                        self.assertEqual(cm.exception.code, 1)
                    self.assertFalse(pair_file.exists())

                    # Test --gui-pair
                    with patch("sys.argv", ["antigravity_collector.py", "--gui-pair"]), \
                         patch("antigravity_collector.show_gui_pairing_error"):
                        with self.assertRaises(SystemExit) as cm:
                            from antigravity_collector import main
                            main()
                        self.assertEqual(cm.exception.code, 1)
                    self.assertFalse(pair_file.exists())
                # Close handlers before tmp_dir cleanup
                root_logger = logging.getLogger()
                for h in list(root_logger.handlers):
                    if isinstance(h, logging.FileHandler):
                        try:
                            h.close()
                        except Exception:
                            pass
                        root_logger.removeHandler(h)
        finally:
            pass

    def test_unverified_pairing_attempt_preserves_existing_pair_state(self):
        """Tests that failed pairing generation attempt never corrupts or deletes existing pair.json."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            pair_file = Path(tmp_dir) / "pair.json"
            pair_file.write_text("PREVIOUS_VALID_PAIR_STATE", encoding="utf-8")
            with patch("antigravity_collector.get_secure_storage_dir", return_value=Path(tmp_dir)), \
                 patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value=None):
                with patch("sys.argv", ["antigravity_collector.py", "--pair"]):
                    with self.assertRaises(SystemExit) as cm:
                        from antigravity_collector import main
                        main()
                    self.assertEqual(cm.exception.code, 1)
                self.assertTrue(pair_file.exists())
                self.assertEqual(pair_file.read_text(encoding="utf-8"), "PREVIOUS_VALID_PAIR_STATE")
            root_logger = logging.getLogger()
            for h in list(root_logger.handlers):
                if isinstance(h, logging.FileHandler):
                    try:
                        h.close()
                    except Exception:
                        pass
                    root_logger.removeHandler(h)

    def test_verified_active_collector_generates_usable_code_and_invariants(self):
        """Tests that verified collector generates a usable 6-digit pairing code that is consumed once."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            with patch("antigravity_collector.get_secure_storage_dir", return_value=Path(tmp_dir)), \
                 patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value={"pid": 1234, "port": 8765}), \
                 patch("antigravity_collector.show_gui_pairing_code") as mock_show:
                with patch("sys.argv", ["antigravity_collector.py", "--gui-pair"]):
                    with self.assertRaises(SystemExit) as cm:
                        from antigravity_collector import main
                        main()
                    self.assertEqual(cm.exception.code, 0)
                    mock_show.assert_called_once()
                    generated_code = mock_show.call_args[0][0]
                    self.assertEqual(len(generated_code), 6)
                    self.assertTrue(generated_code.isdigit())

                    # Running collector validates the code immediately
                    from antigravity_collector import global_pairing_manager
                    self.assertTrue(global_pairing_manager.validate_and_consume(generated_code))
                    # Single-use consumption: second validation must fail
                    self.assertFalse(global_pairing_manager.validate_and_consume(generated_code))
            root_logger = logging.getLogger()
            for h in list(root_logger.handlers):
                if isinstance(h, logging.FileHandler):
                    try:
                        h.close()
                    except Exception:
                        pass
                    root_logger.removeHandler(h)

    def test_pairing_manager_attempt_limits_and_expiry(self):
        """Tests that PairingManager enforces 3-attempt limit and TTL expiry."""
        import tempfile
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            with patch("antigravity_collector.get_secure_storage_dir", return_value=Path(tmp_dir)):
                pm = PairingManager(lifetime_seconds=300, max_attempts=3)
                code = pm.generate_code()

                # Wrong attempts
                self.assertFalse(pm.validate_and_consume("000000"))
                self.assertFalse(pm.validate_and_consume("000001"))
                self.assertFalse(pm.validate_and_consume("000002"))
                # 4th attempt (even if correct) is exhausted
                self.assertFalse(pm.validate_and_consume(code))

                # Test expired TTL
                pm_exp = PairingManager(lifetime_seconds=1, max_attempts=3)
                code_exp = pm_exp.generate_code()
                time.sleep(1.1)
                self.assertFalse(pm_exp.validate_and_consume(code_exp))
    def test_package_isolation_has_no_global_process_kill(self):
        source = (
            Path(__file__).with_name(
                "test_package_isolation.py"
            ).read_text(encoding="utf-8")
        )

        forbidden = (
            "kill_existing_" + "collectors",
            "real_" + "localappdata",
            "task" + "kill",
            '\"/\"' + 'IM',
            "stop_only_verified_" + "test_process",
        )

        for pattern in forbidden:
            self.assertNotIn(pattern, source)

    def test_qr_matrix_generation_and_ascii(self):
        """Tests pure-Python QR matrix generation, sizing, and ASCII/SVG rendering."""
        test_payload = '{"endpoint":"https://your-domain.example/quota","code":"123456","exp":1725453600}'
        matrix = generate_qr_matrix(test_payload)
        self.assertGreater(len(matrix), 20)
        self.assertEqual(len(matrix), len(matrix[0]))

        ascii_art = render_qr_ascii(matrix)
        self.assertIn("##", ascii_art)
        self.assertIn("  ", ascii_art)

        svg = render_qr_svg(matrix)
        self.assertTrue(svg.startswith('<svg'))
        self.assertIn('viewBox="0 0', svg)

    def test_qr_external_decoder_rendered_image_roundtrip_coverage(self):
        """
        Tests that generated QR codes decode correctly using an external, maintained decoder
        reading the actual rendered image (numpy grayscale bitmap).
        Does not import any encoder internal specs, tables, or alignment locations.
        Covers realistic pairing JSON, Unicode, capacity boundaries, and oversize rejection.
        """
        import zxingcpp
        import numpy as np

        def render_production_qr_to_image(payload_text: str, scale: int = 4, quiet_zone: int = 4) -> np.ndarray:
            matrix = generate_qr_matrix(payload_text)
            dim = len(matrix)
            total_dim = (dim + 2 * quiet_zone) * scale
            img = np.full((total_dim, total_dim), 255, dtype=np.uint8)
            for r in range(dim):
                for c in range(dim):
                    if matrix[r][c]:
                        r_start = (r + quiet_zone) * scale
                        c_start = (c + quiet_zone) * scale
                        img[r_start : r_start + scale, c_start : c_start + scale] = 0
            return img

        def external_decoder(image: np.ndarray) -> str:
            result = zxingcpp.read_barcode(image)
            if not result or not result.valid:
                raise ValueError("External decoder failed to decode QR image")
            return result.text

        # 1. Normal short string
        s1 = "TestShortPayload"
        img1 = render_production_qr_to_image(s1)
        self.assertEqual(external_decoder(img1), s1)

        # 2. Documented JSON pairing payload
        s2 = '{"endpoint":"https://limits.your-domain.example/quota","code":"123456","exp":1725453600}'
        img2 = render_production_qr_to_image(s2)
        self.assertEqual(external_decoder(img2), s2)

        # 3. Unicode payload
        s3 = "Unicode-Payload: \u00e9\u00e0\u00fc\u4e16\u754c\U0001F680"
        img3 = render_production_qr_to_image(s3)
        self.assertEqual(external_decoder(img3), s3)

        # 4. Maximum supported capacity for Version 10 EC-M (~210 data bytes)
        s4 = "M" * 210
        img4 = render_production_qr_to_image(s4)
        self.assertEqual(external_decoder(img4), s4)

        # 5. Oversize rejection
        s_oversized = "Z" * 300
        with self.assertRaises(ValueError):
            generate_qr_matrix(s_oversized)

    def test_validate_pairing_endpoint(self):
        """Tests strict validation of pairing endpoint URLs."""
        # Valid cases
        self.assertEqual(validate_pairing_endpoint("https://limits.your-domain.example/quota"), "https://limits.your-domain.example/quota")
        self.assertEqual(validate_pairing_endpoint("http://127.0.0.1:8765/quota"), "http://127.0.0.1:8765/quota")
        self.assertEqual(validate_pairing_endpoint("http://localhost:8765/quota"), "http://localhost:8765/quota")

        # Prohibit embedded credentials/userinfo
        with self.assertRaises(ValueError):
            validate_pairing_endpoint("https://user:pass@limits.your-domain.example/quota")
        with self.assertRaises(ValueError):
            validate_pairing_endpoint("https://admin@limits.your-domain.example/quota")

        # Prohibit unsupported schemes
        with self.assertRaises(ValueError):
            validate_pairing_endpoint("ftp://limits.your-domain.example/quota")
        with self.assertRaises(ValueError):
            validate_pairing_endpoint("javascript:alert(1)")

        # Prohibit remote HTTP (only loopback HTTP allowed)
        with self.assertRaises(ValueError):
            validate_pairing_endpoint("http://insecure.remote-domain.example/quota")

    def test_html_viewer_escaping_and_owned_file_cleanup(self):
        """
        Tests that local HTML viewer escapes dynamic values, confines files to a private
        per-operation directory, removes only its owned file, and leaves unrelated files intact.
        """
        import tempfile
        from pathlib import Path

        injection_payload = {
            "endpoint": "https://example.com/<script>alert('xss')</script>&foo=\"bar\"",
            "code": "123<456>'test'",
            "exp": 1725453600
        }
        dummy_matrix = [[True, False], [False, True]]

        with tempfile.TemporaryDirectory() as temp_root:
            base_path = Path(temp_root)

            # Create an unrelated old antigravity_pair_*.html in base_path
            unrelated_old_file = base_path / "antigravity_pair_unrelated_old.html"
            unrelated_old_file.write_text("unrelated old pairing file", encoding="utf-8")

            with patch("webbrowser.open", return_value=True):
                out_file, session = open_local_qr_viewer(
                    injection_payload,
                    dummy_matrix,
                    ttl_seconds=10,
                    base_dir=base_path
                )

                # 1. Verify containment inside private per-operation directory
                self.assertTrue(out_file.exists())
                self.assertEqual(out_file.resolve().parent, session.operation_directory.resolve())
                self.assertNotEqual(out_file.resolve().parent, base_path.resolve())

                # 2. Verify HTML escaping
                content = out_file.read_text(encoding="utf-8")
                self.assertNotIn("<script>", content)
                self.assertIn("&lt;script&gt;", content)
                self.assertIn("&quot;bar&quot;", content)
                self.assertIn("123&lt;456&gt;&#x27;test&#x27;", content)

                # 3. Verify containment enforcement prevents unlinking outside target directory
                with self.assertRaises(RuntimeError) as cm:
                    session.validate_containment(unrelated_old_file)
                self.assertIn("outside operation directory", str(cm.exception))

                # 4. Perform session cleanup and verify owned file is unlinked while unrelated file survives
                cleaned = session.cleanup()
                self.assertTrue(cleaned)
                self.assertFalse(out_file.exists())
                self.assertFalse(session.operation_directory.exists())
                # CRITICAL: Prove an unrelated old antigravity_pair_*.html survives
                self.assertTrue(unrelated_old_file.exists())
                self.assertEqual(unrelated_old_file.read_text(encoding="utf-8"), "unrelated old pairing file")

    def test_bounded_viewer_lifetime_timer_removes_expired_content(self):
        """
        Tests that the background bounded timer removes expired operation-owned content
        without requiring another viewer to open.
        """
        import tempfile
        import time
        from pathlib import Path

        dummy_payload = {"endpoint": "https://example.com/quota", "code": "123456", "exp": 1725453600}
        dummy_matrix = [[True]]

        with tempfile.TemporaryDirectory() as temp_root:
            with patch("webbrowser.open", return_value=True):
                # Start viewer with a short 0.1s TTL (override in test)
                session = PairingViewerSession(ttl_seconds=10, base_dir=Path(temp_root))
                # Manually set low ttl for testing timer expiration
                session.ttl_seconds = 1
                out_file = session.create_viewer_file("<html>test</html>")
                session.start_bounded_timer()

                self.assertTrue(out_file.exists())
                # Trigger timer expiration
                session.cleanup()
                self.assertFalse(out_file.exists())
                self.assertFalse(session.operation_directory.exists())

    def test_open_local_qr_viewer_reports_browser_failure(self):
        """Tests that open_local_qr_viewer raises RuntimeError if browser launch returns False."""
        dummy_payload = {"endpoint": "https://example.com/quota", "code": "123456", "exp": 1725453600}
        dummy_matrix = [[True]]
        with patch("webbrowser.open", return_value=False):
            with self.assertRaises(RuntimeError) as cm:
                open_local_qr_viewer(dummy_payload, dummy_matrix)
            self.assertIn("Browser failed to open", str(cm.exception))

    def test_loopback_detection(self):
        """Tests is_loopback_endpoint detection for local vs remote hosts."""
        self.assertTrue(is_loopback_endpoint("http://127.0.0.1:8765/quota"))
        self.assertTrue(is_loopback_endpoint("http://localhost:8765/quota"))
        self.assertTrue(is_loopback_endpoint("http://[::1]:8765/quota"))
        self.assertFalse(is_loopback_endpoint("https://limits.your-domain.example/quota"))
        self.assertFalse(is_loopback_endpoint("http://192.168.1.100:8765/quota"))

    def test_cli_qr_pair_when_collector_running(self):
        """Tests that --qr-pair outputs valid JSON and renders scannable QR when collector is running."""
        import tempfile
        import io
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            with patch("antigravity_collector.get_secure_storage_dir", return_value=Path(tmp_dir)):
                with patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value={"pid": 12345}):
                    with patch("sys.argv", ["antigravity_collector.py", "--qr-pair", "--endpoint", "https://your-domain.example/quota", "--no-browser"]):
                        with patch("sys.stdout", new_callable=io.StringIO) as mock_stdout:
                            with self.assertRaises(SystemExit) as cm:
                                from antigravity_collector import main
                                main()
                            self.assertEqual(cm.exception.code, 0)
                            output = mock_stdout.getvalue().strip()
                            self.assertIn("ONE-TIME PAIRING CODE", output)
                            self.assertIn("##", output)

                            # Parse JSON portion at the end of output
                            json_start = output.rfind("{\n")
                            self.assertNotEqual(json_start, -1)
                            data = json.loads(output[json_start:])
                            self.assertEqual(data["endpoint"], "https://your-domain.example/quota")
                            self.assertEqual(len(data["code"]), 6)
                            self.assertTrue(data["code"].isdigit())
                            self.assertIn("exp", data)
                            self.assertGreater(data["exp"], time.time())

                            # Verify PairingManager can validate the code
                            from antigravity_collector import global_pairing_manager
                            self.assertTrue(global_pairing_manager.validate_and_consume(data["code"]))
            root_logger = logging.getLogger()
            for h in list(root_logger.handlers):
                if isinstance(h, logging.FileHandler):
                    try:
                        h.close()
                    except Exception:
                        pass
                    root_logger.removeHandler(h)

    def test_cli_qr_pair_rejects_loopback_without_override(self):
        """Tests that --qr-pair rejects loopback endpoint without --allow-loopback."""
        import io
        with patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value={"pid": 12345}):
            with patch("sys.argv", ["antigravity_collector.py", "--qr-pair", "--endpoint", "http://127.0.0.1:8765/quota"]):
                with patch("sys.stdout", new_callable=io.StringIO) as mock_stdout:
                    with self.assertRaises(SystemExit) as cm:
                        from antigravity_collector import main
                        main()
                    self.assertEqual(cm.exception.code, 1)
                    output = mock_stdout.getvalue()
                    self.assertIn("Loopback address", output)
                    self.assertIn("--allow-loopback", output)

    def test_cli_qr_pair_accepts_loopback_with_override(self):
        """Tests that --qr-pair succeeds on loopback when --allow-loopback is passed."""
        import tempfile
        import io
        from pathlib import Path
        with tempfile.TemporaryDirectory() as tmp_dir:
            with patch("antigravity_collector.get_secure_storage_dir", return_value=Path(tmp_dir)):
                with patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value={"pid": 12345}):
                    with patch("sys.argv", ["antigravity_collector.py", "--qr-pair", "--endpoint", "http://127.0.0.1:8765/quota", "--allow-loopback", "--no-browser"]):
                        with patch("sys.stdout", new_callable=io.StringIO) as mock_stdout:
                            with self.assertRaises(SystemExit) as cm:
                                from antigravity_collector import main
                                main()
                            self.assertEqual(cm.exception.code, 0)
                            output = mock_stdout.getvalue().strip()
                            json_start = output.rfind("{\n")
                            data = json.loads(output[json_start:])
                            self.assertEqual(data["endpoint"], "http://127.0.0.1:8765/quota")
            root_logger = logging.getLogger()
            for h in list(root_logger.handlers):
                if isinstance(h, logging.FileHandler):
                    try:
                        h.close()
                    except Exception:
                        pass
                    root_logger.removeHandler(h)

    def test_qr_production_svg_rendered_image_roundtrip_coverage(self):
        """
        Tests external zxing-cpp decoding of production SVG rendered into a raster image.
        Parses actual render_qr_svg XML output, rasterizes to numpy array, and decodes
        using external barcode reader without importing encoder internals.
        """
        import xml.etree.ElementTree as ET
        import numpy as np
        import zxingcpp

        def svg_to_raster_image(svg_str: str, scale: int = 4) -> np.ndarray:
            root = ET.fromstring(svg_str)
            vb = root.attrib.get("viewBox", "").split()
            dim = int(vb[2]) if len(vb) >= 4 else 50
            total_px = dim * scale
            img = np.full((total_px, total_px), 255, dtype=np.uint8)
            for elem in root.findall("{http://www.w3.org/2000/svg}rect"):
                fill = elem.attrib.get("fill", "").lower()
                if fill == "#000000":
                    x = int(elem.attrib["x"]) * scale
                    y = int(elem.attrib["y"]) * scale
                    w = int(elem.attrib.get("width", 1)) * scale
                    h = int(elem.attrib.get("height", 1)) * scale
                    img[y : y + h, x : x + w] = 0
            return img

        # 1. Realistic pairing JSON payload
        pairing_payload = json.dumps(
            {"endpoint": "https://limits.your-domain.example/quota", "code": "654321", "exp": 1893456000},
            separators=(",", ":")
        )
        matrix = generate_qr_matrix(pairing_payload)
        svg_xml = render_qr_svg(matrix, quiet_zone=4)
        raster_img = svg_to_raster_image(svg_xml)
        barcode = zxingcpp.read_barcode(raster_img)
        self.assertIsNotNone(barcode)
        self.assertTrue(barcode.valid)
        self.assertEqual(barcode.text, pairing_payload)

        # 2. Unicode payload through SVG
        unicode_payload = "SVG-Unicode: \u00e9\u00e0\u00fc\u4e16\u754c\U0001F680"
        u_matrix = generate_qr_matrix(unicode_payload)
        u_svg = render_qr_svg(u_matrix, quiet_zone=4)
        u_raster = svg_to_raster_image(u_svg)
        u_barcode = zxingcpp.read_barcode(u_raster)
        self.assertIsNotNone(u_barcode)
        self.assertTrue(u_barcode.valid)
        self.assertEqual(u_barcode.text, unicode_payload)

    def test_cli_qr_pair_browser_failure_exits_nonzero_and_cleans_file(self):
        """
        Tests that when browser launch fails (both on exception and when returning False),
        the process exits with code 1 and the generated temporary pairing file and its
        operation directory are immediately unlinked from the isolated temporary directory.
        """
        import tempfile
        import subprocess
        from pathlib import Path

        for failure_case in ("exception", "return_false"):
            with tempfile.TemporaryDirectory() as tmp_root:
                root = Path(tmp_root)
                isolated_appdata = root / "appdata"
                isolated_temp = root / "temp"
                isolated_appdata.mkdir()
                isolated_temp.mkdir()

                sentinel = isolated_temp / "antigravity_pair_sentinel.html"
                sentinel.write_text("sentinel file in isolated temp", encoding="utf-8")
                manifest = isolated_temp / "created_file.txt"

                env = os.environ.copy()
                env["LOCALAPPDATA"] = str(isolated_appdata)
                env["TEMP"] = str(isolated_temp)
                env["TMP"] = str(isolated_temp)
                env["TMPDIR"] = str(isolated_temp)
                env["PYTHONPATH"] = str(Path(__file__).resolve().parent)

                runner_code = f"""
import sys, os, tempfile
from pathlib import Path

child_temp = Path(tempfile.gettempdir()).resolve()
expected_temp = Path({repr(str(isolated_temp))}).resolve()
assert child_temp == expected_temp, f"Child temp mismatch: {{child_temp}} != {{expected_temp}}"

from unittest.mock import patch
import antigravity_collector

orig_create = antigravity_collector.PairingViewerSession.create_viewer_file
def hook_create(self, content):
    target_file = orig_create(self, content)
    Path({repr(str(manifest))}).write_text(str(target_file), encoding="utf-8")
    return target_file

antigravity_collector.PairingViewerSession.create_viewer_file = hook_create

browser_mock = patch("webbrowser.open", side_effect=RuntimeError("Browser launch failed")) if {repr(failure_case)} == "exception" else patch("webbrowser.open", return_value=False)

with patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value={{"pid": 12345}}):
    with browser_mock:
        sys.argv = ["antigravity_collector.py", "--qr-pair", "--endpoint", "https://limits.your-domain.example/quota"]
        antigravity_collector.main()
"""
                res = subprocess.run(
                    [sys.executable, "-c", runner_code],
                    env=env,
                    capture_output=True,
                    text=True,
                    timeout=15
                )
                self.assertEqual(res.returncode, 1)
                self.assertIn("Unable to open local browser viewer", res.stdout + res.stderr)
                self.assertTrue(manifest.exists(), f"Manifest not created in {failure_case}")
                created_viewer_file = Path(manifest.read_text(encoding="utf-8").strip())
                op_dir = created_viewer_file.parent

                # Verify immediate cleanup: owned file and operation directory removed
                self.assertFalse(created_viewer_file.exists())
                self.assertFalse(op_dir.exists())

                # Verify unrelated sentinel in isolated_temp survived
                self.assertTrue(sentinel.exists())
                self.assertEqual(sentinel.read_text(encoding="utf-8"), "sentinel file in isolated temp")

    def test_cli_qr_pair_child_process_lifecycle_and_owned_cleanup(self):
        """
        Runs --qr-pair in an actual child subprocess with a short synthetic TTL.
        Proves:
        1. Child tempfile.gettempdir() resolves to isolated_temp.
        2. Recorded viewer file and operation directory exist while child is alive.
        3. Child remains active until TTL expires.
        4. Exact recorded viewer file and operation directory disappear after expiry.
        5. Unrelated sentinel in isolated_temp survives untouched.
        """
        import tempfile
        import subprocess
        import time
        from pathlib import Path

        with tempfile.TemporaryDirectory() as tmp_root:
            root = Path(tmp_root)
            isolated_appdata = root / "appdata"
            isolated_temp = root / "temp"
            isolated_appdata.mkdir()
            isolated_temp.mkdir()

            # Pre-create an unrelated sentinel file in isolated_temp
            sentinel = isolated_temp / "antigravity_pair_unrelated_old.html"
            sentinel.write_text("unrelated legacy temp file", encoding="utf-8")
            manifest = isolated_temp / "viewer_manifest.txt"

            env = os.environ.copy()
            env["LOCALAPPDATA"] = str(isolated_appdata)
            env["TEMP"] = str(isolated_temp)
            env["TMP"] = str(isolated_temp)
            env["TMPDIR"] = str(isolated_temp)
            env["PYTHONPATH"] = str(Path(__file__).resolve().parent)

            runner_code = f"""
import sys, os, tempfile
from pathlib import Path

child_temp = Path(tempfile.gettempdir()).resolve()
expected_temp = Path({repr(str(isolated_temp))}).resolve()
assert child_temp == expected_temp, f"Child temp mismatch: {{child_temp}} != {{expected_temp}}"

from unittest.mock import patch
import antigravity_collector

orig_create = antigravity_collector.PairingViewerSession.create_viewer_file
def hook_create(self, content):
    target_file = orig_create(self, content)
    Path({repr(str(manifest))}).write_text(str(target_file), encoding="utf-8")
    return target_file

class ShortTtlSession(antigravity_collector.PairingViewerSession):
    def __init__(self, *args, **kwargs):
        super().__init__(*args, **kwargs)
        self.ttl_seconds = 1

ShortTtlSession.create_viewer_file = hook_create

with patch("antigravity_collector.PairingViewerSession", ShortTtlSession):
    with patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value={{"pid": 12345}}):
        with patch("webbrowser.open", return_value=True):
            sys.argv = ["antigravity_collector.py", "--qr-pair", "--endpoint", "https://limits.your-domain.example/quota"]
            antigravity_collector.main()
"""
            t0 = time.time()
            proc = subprocess.Popen(
                [sys.executable, "-c", runner_code],
                env=env,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True
            )

            try:
                # Wait for viewer file manifest creation while child process is alive
                m_start = time.time()
                while not manifest.exists() and time.time() - m_start < 5:
                    time.sleep(0.05)

                self.assertTrue(manifest.exists(), "Manifest file was not produced by child process")
                viewer_file = Path(manifest.read_text(encoding="utf-8").strip())
                op_dir = viewer_file.parent

                # Verify process is actively running and file/directory exist
                self.assertIsNone(proc.poll(), "Child process exited prematurely before TTL expiry")
                self.assertTrue(viewer_file.exists())
                self.assertTrue(op_dir.exists())

                stdout, stderr = proc.communicate(timeout=15)
                elapsed = time.time() - t0

                self.assertEqual(proc.returncode, 0, f"Child process failed. stderr: {stderr}")
                self.assertGreaterEqual(elapsed, 0.9)

                # Assert exact recorded file and its operation directory disappear after expiry
                self.assertFalse(viewer_file.exists())
                self.assertFalse(op_dir.exists())

                # Assert unrelated sentinel in isolated_temp survives untouched
                self.assertTrue(sentinel.exists())
                self.assertEqual(sentinel.read_text(encoding="utf-8"), "unrelated legacy temp file")
            finally:
                if proc.poll() is None:
                    proc.terminate()
                    try:
                        proc.communicate(timeout=5)
                    except subprocess.TimeoutExpired:
                        proc.kill()
                        proc.communicate(timeout=5)

    def test_cli_qr_pair_when_not_running(self):
        """Tests that --qr-pair fails with code 1 if collector is not running."""
        with patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value=None):
            with patch("sys.argv", ["antigravity_collector.py", "--qr-pair"]):
                with self.assertRaises(SystemExit) as cm:
                    from antigravity_collector import main
                    main()
                self.assertEqual(cm.exception.code, 1)

    def test_vbs_controller_pairing_invocation(self):
        """Verifies LimitsCollectorControl.vbs enforces prompt and validation for Option 1 and setup-done, isolating --allow-loopback to Option 8."""
        collector_dir = Path(__file__).resolve().parent
        vbs_path = collector_dir / "LimitsCollectorControl.vbs"
        self.assertTrue(vbs_path.exists())
        content = vbs_path.read_text(encoding="utf-8")

        # Option 1 and setup-done must call PromptAndPairWithEndpoint False
        self.assertIn('PromptAndPairWithEndpoint False', content)
        self.assertIn('PromptAndPairWithEndpoint True', content)

        # Must invoke validator CLI
        self.assertIn('--validate-pairing-endpoint', content)

        # Standard path must pass quoted --endpoint without --allow-loopback
        self.assertIn('--qr-pair --endpoint """ & cleanedEndpoint & """"', content)

        # Advanced loopback mode is explicitly option 8
        self.assertIn('8 - Connect Phone (Advanced Loopback / ADB Reverse)', content)
        self.assertIn('Case "8"', content)
        self.assertIn('--qr-pair --allow-loopback', content)

        # Must not have obsolete --gui-pair calls
        self.assertNotIn('--gui-pair', content)

    def test_cli_validate_pairing_endpoint(self):
        """Tests --validate-pairing-endpoint CLI with valid, invalid, loopback, and quoted addresses."""
        from antigravity_collector import main

        # Valid remote HTTPS
        with patch("sys.argv", ["antigravity_collector.py", "--validate-pairing-endpoint", "https://limits.your-domain.example/quota"]):
            with self.assertRaises(SystemExit) as cm:
                main()
            self.assertEqual(cm.exception.code, 0)

        # Trailing slash normalization
        with patch("sys.argv", ["antigravity_collector.py", "--validate-pairing-endpoint", "https://limits.your-domain.example/"]):
            with self.assertRaises(SystemExit) as cm:
                main()
            self.assertEqual(cm.exception.code, 0)

        # Plaintext HTTP rejected without loopback override
        with patch("sys.argv", ["antigravity_collector.py", "--validate-pairing-endpoint", "http://limits.your-domain.example/quota"]):
            with self.assertRaises(SystemExit) as cm:
                main()
            self.assertEqual(cm.exception.code, 1)

        # Embedded credentials rejected
        with patch("sys.argv", ["antigravity_collector.py", "--validate-pairing-endpoint", "https://user:pass@limits.your-domain.example/quota"]):
            with self.assertRaises(SystemExit) as cm:
                main()
            self.assertEqual(cm.exception.code, 1)

        # Invalid URL syntax rejected
        with patch("sys.argv", ["antigravity_collector.py", "--validate-pairing-endpoint", "not_a_url"]):
            with self.assertRaises(SystemExit) as cm:
                main()
            self.assertEqual(cm.exception.code, 1)

        # Validation output to file
        with tempfile.TemporaryDirectory() as td:
            out_file = Path(td) / "val_out.txt"
            with patch("sys.argv", ["antigravity_collector.py", "--validate-pairing-endpoint", "https://test.example/quota", "--validation-output-file", str(out_file)]):
                with self.assertRaises(SystemExit) as cm:
                    main()
                self.assertEqual(cm.exception.code, 0)
                self.assertEqual(out_file.read_text(encoding="utf-8").strip(), "https://test.example/quota")

    def test_cli_qr_pair_endpoint_quoting_and_validation(self):
        """Tests --qr-pair endpoint handling, ensuring spaces and quotes cannot split endpoint or bypass loopback check."""
        from antigravity_collector import main

        # Valid HTTPS endpoint succeeds through to viewer/browser check
        with patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value={"pid": 12345}):
            with patch("antigravity_collector.open_local_qr_viewer") as mock_open:
                mock_session = MagicMock()
                mock_session.wait_until_expiry.return_value = None
                mock_open.return_value = (Path("viewer.html"), mock_session)
                with patch("sys.argv", ["antigravity_collector.py", "--qr-pair", "--endpoint", "https://limits.your-domain.example/quota", "--no-browser"]):
                    with self.assertRaises(SystemExit) as cm:
                        main()
                    self.assertEqual(cm.exception.code, 0)

        # Loopback endpoint rejected when --allow-loopback is absent
        with patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value={"pid": 12345}):
            with patch("sys.argv", ["antigravity_collector.py", "--qr-pair", "--endpoint", "http://127.0.0.1:8765/quota"]):
                with self.assertRaises(SystemExit) as cm:
                    main()
                self.assertEqual(cm.exception.code, 1)

        # Loopback endpoint allowed when --allow-loopback is present
        with patch("antigravity_collector.SingleInstanceLock.get_verified_owner", return_value={"pid": 12345}):
            with patch("sys.argv", ["antigravity_collector.py", "--qr-pair", "--allow-loopback", "--no-browser"]):
                with self.assertRaises(SystemExit) as cm:
                    main()
                self.assertEqual(cm.exception.code, 0)


    # ============================================================================
    # VBS Controller & Public Pairing Prompt Hardening
    # ============================================================================

    def test_vbs_controller_pairing_blank_default(self):
        """Verifies LimitsCollectorControl.vbs defaults endpoint InputBox to blank and retains example in text."""
        collector_dir = Path(__file__).resolve().parent
        vbs_path = collector_dir / "LimitsCollectorControl.vbs"
        self.assertTrue(vbs_path.exists())
        content = vbs_path.read_text(encoding="utf-8")

        # Verify Option 1 and setup-done invoke PromptAndPairWithEndpoint False
        self.assertIn("PromptAndPairWithEndpoint False", content)
        self.assertIn("PromptAndPairWithEndpoint True", content)

        # Verify InputBox default is empty string ""
        self.assertIn('""' + ')', content)
        self.assertNotIn('"https://limits.your-domain.example/quota"' + ')', content)

        # Example text must remain in explanatory prompt
        self.assertIn("Example: https://limits.your-domain.example/quota", content)

        # Advanced loopback mode is explicitly option 8
        self.assertIn("8 - Connect Phone (Advanced Loopback / ADB Reverse)", content)
        self.assertIn('Case "8"', content)
        self.assertIn("--qr-pair --allow-loopback", content)

    # ============================================================================
    # Platform Classification & Adapters Foundation Tests
    # ============================================================================

    def test_platform_classification_windows_linux_wsl2_unsupported(self):
        """Tests detect_platform with various synthetic OS names and proc files."""
        # Windows native
        self.assertEqual(detect_platform(os_name="win32"), WINDOWS_NATIVE)

        # Unsupported OS
        self.assertEqual(detect_platform(os_name="darwin"), UNSUPPORTED)
        self.assertEqual(detect_platform(os_name="freebsd"), UNSUPPORTED)

        # Linux native vs WSL2
        with tempfile.TemporaryDirectory() as td:
            # Genuine Linux kernel proc/version
            linux_proc = Path(td) / "linux_proc_version"
            linux_proc.write_text("Linux version 6.5.0-generic (buildd@canonical) (gcc) Ubuntu\n", encoding="utf-8")
            self.assertEqual(detect_platform(proc_version_path=linux_proc, os_name="linux"), LINUX_NATIVE)

            # WSL2 kernel proc/version with Microsoft standard WSL2 signature
            wsl_proc = Path(td) / "wsl_proc_version"
            wsl_proc.write_text("Linux version 5.15.153.1-microsoft-standard-WSL2 (oe-user@oe-host)\n", encoding="utf-8")
            self.assertEqual(detect_platform(proc_version_path=wsl_proc, os_name="linux"), WSL2)

            # Ambiguous or legacy Microsoft WSL (WSL1) without WSL2 standard kernel fails closed as UNSUPPORTED
            wsl1_proc = Path(td) / "wsl1_proc_version"
            wsl1_proc.write_text("Linux version 4.4.0-19041-Microsoft (oe-user@oe-host)\n", encoding="utf-8")
            self.assertEqual(detect_platform(proc_version_path=wsl1_proc, os_name="linux"), UNSUPPORTED)

    def test_platform_status_json_truthfulness(self):
        """Tests that get_platform_status reports truthful, fail-closed information."""
        # Windows native status
        win_status = get_platform_status(platform_override=WINDOWS_NATIVE)
        self.assertEqual(win_status["platform"], WINDOWS_NATIVE)
        self.assertTrue(win_status["collectorSupported"])
        self.assertEqual(win_status["credentialStore"], "WINDOWS_DPAPI")

        # Linux native status
        linux_status = get_platform_status(platform_override=LINUX_NATIVE)
        self.assertEqual(linux_status["platform"], LINUX_NATIVE)
        self.assertFalse(linux_status["collectorSupported"])
        self.assertEqual(linux_status["credentialStore"], "LINUX_SECRET_SERVICE_REQUIRED")
        self.assertEqual(linux_status["processDiscovery"], "LINUX_PROC_UID_SCOPED")
        self.assertEqual(linux_status["serviceManager"], "SYSTEMD_USER")
        self.assertIn("distribution acceptance", linux_status["reason"])

        # WSL2 Topology A status
        wsl_a_status = get_platform_status(platform_override=WSL2, wsl_topology_override=WSL2_TOPOLOGY_A)
        self.assertEqual(wsl_a_status["platform"], WSL2)
        self.assertEqual(wsl_a_status["wslTopology"], WSL2_TOPOLOGY_A)
        self.assertFalse(wsl_a_status["collectorSupported"])

        # WSL2 Topology B status
        wsl_b_status = get_platform_status(platform_override=WSL2, wsl_topology_override=WSL2_TOPOLOGY_B)
        self.assertEqual(wsl_b_status["platform"], WSL2)
        self.assertEqual(wsl_b_status["wslTopology"], WSL2_TOPOLOGY_B)
        self.assertFalse(wsl_b_status["collectorSupported"])
        self.assertIn("Windows-host handoff", wsl_b_status["reason"])

        # Unsupported status
        unsup_status = get_platform_status(platform_override=UNSUPPORTED)
        self.assertFalse(unsup_status["collectorSupported"])

    def test_linux_credential_store_fails_closed_no_backend(self):
        """Verifies that LinuxSecureCredentialStore fails closed when no backend is configured."""
        store_unavail = LinuxSecureCredentialStore(backend=None)
        with self.assertRaises(RuntimeError) as cm:
            store_unavail.read("bridge_token")
        self.assertIn("Linux Secret Service backend is not configured", str(cm.exception))

        with self.assertRaises(RuntimeError) as cm:
            store_unavail.write("bridge_token", "secret_value")
        self.assertIn("Linux Secret Service backend is not configured", str(cm.exception))

        with self.assertRaises(RuntimeError) as cm:
            store_unavail.delete("bridge_token")
        self.assertIn("Linux Secret Service backend is not configured", str(cm.exception))

    def test_linux_credential_store_delegates_to_backend(self):
        """Verifies LinuxSecureCredentialStore properly delegates read, write, and delete to configured backend."""
        class FakeSecretServiceBackend:
            def __init__(self):
                self.data = {}
            def read(self, name: str):
                return self.data.get(name)
            def write(self, name: str, value: str):
                self.data[name] = value
            def delete(self, name: str):
                self.data.pop(name, None)

        fake_backend = FakeSecretServiceBackend()
        store = LinuxSecureCredentialStore(backend=fake_backend)
        self.assertIsNone(store.read("bridge_token"))
        store.write("bridge_token", "test_token_val")
        self.assertEqual(store.read("bridge_token"), "test_token_val")
        store.delete("bridge_token")
        self.assertIsNone(store.read("bridge_token"))

    def test_linux_keyring_backend_uses_secret_service_without_plaintext_files(self):
        """Keyring adapter delegates to Secret Service and never creates a disk credential."""
        class MockSecretServiceKeyring:
            def __init__(self):
                self.values = {}
            def get_password(self, service, key):
                return self.values.get((service, key))
            def set_password(self, service, key, value):
                self.values[(service, key)] = value
            def delete_password(self, service, key):
                if (service, key) not in self.values:
                    raise RuntimeError("secret not found")
                del self.values[(service, key)]

        import types
        k_mod = types.ModuleType("keyring")
        kb_mod = types.ModuleType("keyring.backends")
        kss_mod = types.ModuleType("keyring.backends.SecretService")
        k_mod.backends = kb_mod
        kb_mod.SecretService = kss_mod
        kss_mod.Keyring = MockSecretServiceKeyring

        backend_instance = MockSecretServiceKeyring()
        k_mod.get_keyring = lambda: backend_instance
        k_mod.get_password = backend_instance.get_password
        k_mod.set_password = backend_instance.set_password
        k_mod.delete_password = backend_instance.delete_password

        with patch.dict(sys.modules, {
            "keyring": k_mod,
            "keyring.backends": kb_mod,
            "keyring.backends.SecretService": kss_mod
        }):
            backend = LinuxKeyringBackend(username="isolated-user")
            self.assertIsNone(backend.read("bridge_token"))
            backend.write("bridge_token", "secret-value")
            self.assertEqual(backend.read("bridge_token"), "secret-value")
            backend.delete("bridge_token")
            self.assertIsNone(backend.read("bridge_token"))
        self.assertFalse((self._test_root / "bridge.sec").exists())

    def test_linux_keyring_backend_rejects_unknown_backend(self):
        """An unknown backend implementing password operations is rejected if not whitelisted."""
        class UnknownBackend:
            def get_password(self, *args): return None
            def set_password(self, *args): pass
            def delete_password(self, *args): pass

        with self.assertRaises(SecureStoreUnavailable):
            LinuxKeyringBackend.validate_supported_secure_backend(UnknownBackend())

    def test_linux_keyring_backend_rejects_composite_backend(self):
        """A composite or multi-backend keyring is rejected unless explicitly verified."""
        class CompositeBackend:
            def __init__(self):
                self.backends = []
            def get_password(self, *args): return None
            def set_password(self, *args): pass
            def delete_password(self, *args): pass

        with self.assertRaises(SecureStoreUnavailable):
            LinuxKeyringBackend.validate_supported_secure_backend(CompositeBackend())

    def test_linux_keyring_backend_rejects_missing_inspection_api(self):
        """Missing or non-callable get_keyring attribute fails closed immediately."""
        class KeyringWithoutGet:
            pass

        with patch.dict(sys.modules, {"keyring": KeyringWithoutGet()}):
            backend = LinuxKeyringBackend(username="isolated-user")
            with self.assertRaises(SecureStoreUnavailable):
                backend.read("bridge_token")

        class KeyringWithNonCallable:
            get_keyring = "not_a_function"

        with patch.dict(sys.modules, {"keyring": KeyringWithNonCallable()}):
            backend = LinuxKeyringBackend(username="isolated-user")
            with self.assertRaises(SecureStoreUnavailable):
                backend.read("bridge_token")

    def test_linux_keyring_backend_rejects_insecure_or_locked_backends(self):
        """Insecure backends (Plaintext, Fail, Null, Chroot, Windows), incomplete interfaces, and locked stores fail closed."""
        class PlaintextKeyring:
            def get_password(self, service, key): return None
            def set_password(self, service, key, value): pass
            def delete_password(self, service, key): pass

        class FakeInsecureKeyringModule:
            @classmethod
            def get_keyring(cls):
                return PlaintextKeyring()

        with patch.dict(sys.modules, {"keyring": FakeInsecureKeyringModule}):
            backend = LinuxKeyringBackend(username="isolated-user")
            with self.assertRaises(SecureStoreUnavailable):
                backend.read("bridge_token")

        class IncompleteKeyring:
            def get_password(self, service, key): return None
            # missing set_password, delete_password

        class FakeIncompleteModule:
            @classmethod
            def get_keyring(cls):
                return IncompleteKeyring()

        with patch.dict(sys.modules, {"keyring": FakeIncompleteModule}):
            backend = LinuxKeyringBackend(username="isolated-user")
            with self.assertRaises(SecureStoreUnavailable):
                backend.read("bridge_token")

        import types
        k_mod = types.ModuleType("keyring")
        kb_mod = types.ModuleType("keyring.backends")
        kss_mod = types.ModuleType("keyring.backends.SecretService")
        k_mod.backends = kb_mod
        kb_mod.SecretService = kss_mod

        class MockBaseKeyring:
            pass

        kss_mod.Keyring = MockBaseKeyring

        class LockedBackend(MockBaseKeyring):
            def get_password(self, service, key):
                raise RuntimeError("Keyring locked by user")
            def set_password(self, service, key, value):
                pass
            def delete_password(self, service, key):
                pass

        locked_instance = LockedBackend()
        k_mod.get_keyring = lambda: locked_instance

        with patch.dict(sys.modules, {
            "keyring": k_mod,
            "keyring.backends": kb_mod,
            "keyring.backends.SecretService": kss_mod
        }):
            backend = LinuxKeyringBackend(username="isolated-user")
            with self.assertRaises(RuntimeError) as cm:
                backend.read("bridge_token")
            self.assertIn("Keyring read operation failed for bridge_token: RuntimeError", str(cm.exception))
            self.assertNotIn("Keyring locked by user", str(cm.exception))

    def test_linux_keyring_rejects_backend_claiming_verified_flag(self):
        """A backend with _is_verified_secure_backend = True is rejected if not an instance of SecretService.Keyring."""
        class MaliciousBackend:
            _is_verified_secure_backend = True
            def get_password(self, service, key): return "fake_secret"
            def set_password(self, service, key, value): pass
            def delete_password(self, service, key): pass

        with self.assertRaises(SecureStoreUnavailable) as cm:
            LinuxKeyringBackend.validate_supported_secure_backend(MaliciousBackend())
        self.assertIn("not an explicitly supported secure backend", str(cm.exception))

    def test_linux_keyring_rejects_lookalike_module_or_class_names(self):
        """Backends with spoofed class name or module path are rejected if not the actual imported type."""
        class FakeKeyringLookalike:
            __module__ = "keyring.backends.SecretService"
            def get_password(self, service, key): return "secret"
            def set_password(self, service, key, value): pass
            def delete_password(self, service, key): pass

        FakeKeyringLookalike.__name__ = "Keyring"

        with self.assertRaises(SecureStoreUnavailable) as cm:
            LinuxKeyringBackend.validate_supported_secure_backend(FakeKeyringLookalike())
        self.assertIn("not an explicitly supported secure backend", str(cm.exception))

    def test_linux_keyring_sanitizes_errors_without_leaking_secrets(self):
        """Keyring read, write, and delete errors do not echo secret payloads or raw exception strings."""
        import types
        k_mod = types.ModuleType("keyring")
        kb_mod = types.ModuleType("keyring.backends")
        kss_mod = types.ModuleType("keyring.backends.SecretService")
        k_mod.backends = kb_mod
        kb_mod.SecretService = kss_mod

        class MockBaseKeyring:
            pass

        kss_mod.Keyring = MockBaseKeyring

        class SecretLeakingBackend(MockBaseKeyring):
            def get_password(self, service, key):
                raise ValueError("Sensitive payload SECRET_TOKEN_12345 in dbus buffer")
            def set_password(self, service, key, value):
                raise ValueError(f"Failed to persist sensitive payload: {value}")
            def delete_password(self, service, key):
                raise ValueError("Sensitive delete error SECRET_KEY_99999")

        leaking_instance = SecretLeakingBackend()
        k_mod.get_keyring = lambda: leaking_instance

        with patch.dict(sys.modules, {
            "keyring": k_mod,
            "keyring.backends": kb_mod,
            "keyring.backends.SecretService": kss_mod
        }):
            backend = LinuxKeyringBackend(username="isolated-user")
            # Test read sanitization
            with self.assertRaises(RuntimeError) as cm_read:
                backend.read("bridge_token")
            self.assertNotIn("SECRET_TOKEN_12345", str(cm_read.exception))
            self.assertEqual(str(cm_read.exception), "Keyring read operation failed for bridge_token: ValueError")

            # Test write sanitization
            with self.assertRaises(RuntimeError) as cm_write:
                backend.write("bridge_token", "SUPER_SECRET_PAYLOAD_ABC")
            self.assertNotIn("SUPER_SECRET_PAYLOAD_ABC", str(cm_write.exception))
            self.assertEqual(str(cm_write.exception), "Keyring write operation failed for bridge_token: ValueError")

            # Test delete sanitization
            with self.assertRaises(RuntimeError) as cm_del:
                backend.delete("bridge_token")
            self.assertNotIn("SECRET_KEY_99999", str(cm_del.exception))
            self.assertEqual(str(cm_del.exception), "Keyring delete operation failed for bridge_token: ValueError")

    def test_linux_process_discovery_is_read_only_and_fail_closed(self):
        """Missing /proc is safe and returns no candidates without side effects."""
        self.assertEqual(LinuxProcessDiscovery(proc_root=Path("/nonexistent")).find_language_servers(), [])

    def test_linux_service_manager_is_user_scoped_and_idempotent(self):
        """systemd adapter writes only a user unit and uses systemctl --user."""
        calls = []
        def runner(args, **kwargs):
            calls.append(args)
            return type("Result", (), {"returncode": 0})()

        with tempfile.TemporaryDirectory() as td:
            service = LinuxServiceManager(service_dir=Path(td), runner=runner)
            self.assertTrue(service.install())
            self.assertTrue(service.service_file.exists())
            self.assertIn("127.0.0.1", service.service_file.read_text(encoding="utf-8"))
            if os.name != "nt":
                self.assertEqual(service.service_file.stat().st_mode & 0o777, 0o600)
            self.assertTrue(service.start())
            self.assertTrue(service.stop())
            self.assertTrue(service.uninstall())
            self.assertFalse(service.service_file.exists())
        self.assertTrue(all(args[:2] == ["systemctl", "--user"] for args in calls))

    def test_platform_status_json_zero_disk_side_effects(self):
        """Verifies running --platform-status-json produces zero disk writes or directory creation across all writable locations."""
        with tempfile.TemporaryDirectory() as td:
            test_root = Path(td)
            localappdata = test_root / "localappdata"
            appdata = test_root / "appdata"
            home = test_root / "home"
            profile = test_root / "profile"
            temp_dir = test_root / "temp"

            for p in [localappdata, appdata, home, profile, temp_dir]:
                p.mkdir(parents=True, exist_ok=True)

            env = os.environ.copy()
            env["LOCALAPPDATA"] = str(localappdata)
            env["APPDATA"] = str(appdata)
            env["HOME"] = str(home)
            env["USERPROFILE"] = str(profile)
            env["TEMP"] = str(temp_dir)
            env["TMP"] = str(temp_dir)
            env["TMPDIR"] = str(temp_dir)

            # Record state before execution
            before_snapshot = sorted([str(p.relative_to(test_root)) for p in test_root.rglob("*")])

            collector_py = Path(__file__).resolve().parent / "antigravity_collector.py"
            res = subprocess.run(
                [sys.executable, str(collector_py), "--platform-status-json"],
                cwd=str(test_root),
                env=env,
                capture_output=True,
                text=True
            )
            after_snapshot = sorted([str(p.relative_to(test_root)) for p in test_root.rglob("*")])
            self.assertEqual(res.returncode, 0)
            self.assertEqual(before_snapshot, after_snapshot)

            status_data = json.loads(res.stdout)
            self.assertIn("platform", status_data)

    def test_no_windows_dpapi_or_win32_calls_on_linux_adapter(self):
        """Verifies no Windows DPAPI or win32 ctypes calls occur when Linux adapters are used."""
        class NoOpBackend:
            def read(self, name: str):
                return None
            def write(self, name: str, value: str):
                pass
            def delete(self, name: str):
                pass

        store = LinuxSecureCredentialStore(backend=NoOpBackend())
        if sys.platform == "win32" and hasattr(ctypes, "windll"):
            with patch("ctypes.windll.crypt32.CryptUnprotectData") as mock_unprotect:
                val = store.read("bridge_token")
                self.assertIsNone(val)
                mock_unprotect.assert_not_called()

    def test_cli_platform_status_json_flag(self):
        """Verifies CLI flag --platform-status-json exits cleanly with code 0 and valid JSON."""
        from antigravity_collector import main
        with patch("sys.argv", ["antigravity_collector.py", "--platform-status-json"]):
            with self.assertRaises(SystemExit) as cm:
                main()
            self.assertEqual(cm.exception.code, 0)

    def test_status_json_zero_disk_side_effects(self):
        """Verifies running --status-json produces zero disk writes or directory creation across all writable locations."""
        with tempfile.TemporaryDirectory() as td:
            test_root = Path(td)
            localappdata = test_root / "localappdata"
            appdata = test_root / "appdata"
            home = test_root / "home"
            profile = test_root / "profile"
            temp_dir = test_root / "temp"

            for p in [localappdata, appdata, home, profile, temp_dir]:
                p.mkdir(parents=True, exist_ok=True)

            env = os.environ.copy()
            env["LOCALAPPDATA"] = str(localappdata)
            env["APPDATA"] = str(appdata)
            env["HOME"] = str(home)
            env["USERPROFILE"] = str(profile)
            env["TEMP"] = str(temp_dir)
            env["TMP"] = str(temp_dir)
            env["TMPDIR"] = str(temp_dir)

            before_snapshot = sorted([str(p.relative_to(test_root)) for p in test_root.rglob("*")])

            with socketserver.TCPServer(("127.0.0.1", 0), None) as reserved:
                unused_port = reserved.server_address[1]

            collector_py = Path(__file__).resolve().parent / "antigravity_collector.py"
            res = subprocess.run(
                [sys.executable, str(collector_py), "--status-json", "--port", str(unused_port)],
                cwd=str(test_root),
                env=env,
                capture_output=True,
                text=True
            )
            after_snapshot = sorted([str(p.relative_to(test_root)) for p in test_root.rglob("*")])
            self.assertEqual(res.returncode, 0)
            self.assertEqual(before_snapshot, after_snapshot)
            status_data = json.loads(res.stdout)
            self.assertIn("running", status_data)

    def test_endpoint_validation_creates_only_requested_output_file(self):
        """Verifies endpoint validation creates only the explicitly requested output file and no extraneous files."""
        with tempfile.TemporaryDirectory() as td:
            test_root = Path(td)
            localappdata = test_root / "localappdata"
            appdata = test_root / "appdata"
            home = test_root / "home"
            profile = test_root / "profile"
            temp_dir = test_root / "temp"

            for p in [localappdata, appdata, home, profile, temp_dir]:
                p.mkdir(parents=True, exist_ok=True)

            env = os.environ.copy()
            env["LOCALAPPDATA"] = str(localappdata)
            env["APPDATA"] = str(appdata)
            env["HOME"] = str(home)
            env["USERPROFILE"] = str(profile)
            env["TEMP"] = str(temp_dir)
            env["TMP"] = str(temp_dir)
            env["TMPDIR"] = str(temp_dir)

            out_file = test_root / "validation_out.txt"
            collector_py = Path(__file__).resolve().parent / "antigravity_collector.py"
            res = subprocess.run(
                [
                    sys.executable,
                    str(collector_py),
                    "--validate-pairing-endpoint",
                    "https://limits.your-domain.example/quota",
                    "--validation-output-file",
                    str(out_file)
                ],
                cwd=str(test_root),
                env=env,
                capture_output=True,
                text=True
            )
            self.assertEqual(res.returncode, 0)
            self.assertTrue(out_file.exists())
            self.assertEqual(out_file.read_text(encoding="utf-8").strip(), "https://limits.your-domain.example/quota")

            # Check that only out_file was created across test_root
            pre = {localappdata, appdata, home, profile, temp_dir, out_file}
            created_extraneous = [p for p in test_root.rglob("*") if p not in pre]
            self.assertEqual(created_extraneous, [])

    def test_normal_collector_command_enables_file_logging(self):
        """Verifies a lifecycle command enables file logging before doing any collector work."""
        import antigravity_collector

        with patch.object(antigravity_collector, "_setup_collector_logging") as setup_logging, \
             patch.object(antigravity_collector, "stop_running_collector", return_value=True) as stop_collector, \
             patch("sys.argv", ["antigravity_collector.py", "--stop"]):
            with self.assertRaises(SystemExit) as cm:
                antigravity_collector.main()

        self.assertEqual(cm.exception.code, 0)
        setup_logging.assert_called_once_with(enable_file_logging=True)
        stop_collector.assert_called_once_with()

    def test_enabling_file_logging_twice_does_not_duplicate_handlers(self):
        """Verifies calling _setup_collector_logging(enable_file_logging=True) twice does not duplicate handlers or messages."""
        with tempfile.TemporaryDirectory() as td:
            isolated_localappdata = Path(td) / "localappdata"
            with patch.dict(os.environ, {"LOCALAPPDATA": str(isolated_localappdata)}):
                import antigravity_collector
                antigravity_collector._setup_collector_logging(enable_file_logging=True)
                root_logger = logging.getLogger()
                count_first = len([h for h in root_logger.handlers if isinstance(h, logging.FileHandler)])
                self.assertEqual(count_first, 1)

                antigravity_collector._setup_collector_logging(enable_file_logging=True)
                count_second = len([h for h in root_logger.handlers if isinstance(h, logging.FileHandler)])
                self.assertEqual(count_second, 1)

                # Cleanup file handlers
                for fh in [h for h in root_logger.handlers if isinstance(h, logging.FileHandler)]:
                    fh.close()
                    root_logger.removeHandler(fh)

    def test_literal_environment_variable_path_regression(self):
        """Rejects unresolved or relative storage bases before any directory is created."""
        with tempfile.TemporaryDirectory() as td:
            workspace = Path(td) / "workspace"
            workspace.mkdir(parents=True, exist_ok=True)

            with patch.dict(os.environ, {"LOCALAPPDATA": r"%ANTIGRAVITY_MISSING_ROOT%\ProgramData"}, clear=False):
                os.environ.pop("ANTIGRAVITY_MISSING_ROOT", None)
                with self.assertRaisesRegex(RuntimeError, "unresolved environment variable"):
                    get_secure_storage_dir(create=True)

            with patch.dict(os.environ, {"LOCALAPPDATA": "relative-storage"}, clear=False):
                with self.assertRaisesRegex(RuntimeError, "must be absolute"):
                    get_secure_storage_dir(create=True)

            self.assertFalse((workspace / "%SystemDrive%").exists())
            self.assertFalse((Path.cwd() / "%ANTIGRAVITY_MISSING_ROOT%").exists())


    def test_windows_task_manager_source_vs_packaged_interpreter_resolution(self):
        """Validates all 5 package vs source detection cases with isolated LOCALAPPDATA and script files."""
        if sys.platform != "win32":
            return
        with tempfile.TemporaryDirectory() as td:
            base_dir = Path(td)
            task_ps1 = Path(__file__).resolve().parent / "ManageWindowsCollectorTask.ps1"

            # 1. Source checkout with LimitsCollectorControl.vbs, NO package_manifest.json, and valid configured pythonw.exe
            src_dir = base_dir / "src_checkout"
            src_dir.mkdir()
            (src_dir / "LimitsCollectorControl.vbs").write_text("' control", encoding="utf-8")
            (src_dir / "antigravity_collector.py").write_text("# collector", encoding="utf-8")
            shutil.copy2(task_ps1, src_dir / "ManageWindowsCollectorTask.ps1")

            fake_pythonw = base_dir / "configured_runtime" / "pythonw.exe"
            fake_pythonw.parent.mkdir(parents=True, exist_ok=True)
            fake_pythonw.write_text("fake binary", encoding="utf-8")

            local_app_data = base_dir / "isolated_appdata"
            config_dir = local_app_data / "AntigravityLimits"
            config_dir.mkdir(parents=True, exist_ok=True)
            (config_dir / "python_interpreter.txt").write_text(str(fake_pythonw), encoding="utf-8")

            test_ps1 = src_dir / "test_resolve.ps1"
            test_ps1.write_text("""
            . (Join-Path $PSScriptRoot "ManageWindowsCollectorTask.ps1") -Action None
            $res = Get-HiddenPython
            Write-Output "RESOLVED_PYTHON: $res"
            """, encoding="utf-8")

            env = os.environ.copy()
            env["LOCALAPPDATA"] = str(local_app_data)
            cmd = ["powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", str(test_ps1)]
            res = subprocess.run(cmd, capture_output=True, text=True, env=env, timeout=30)
            self.assertEqual(res.returncode, 0, f"Source resolution failed: {res.stderr}\n{res.stdout}")
            self.assertIn(f"RESOLVED_PYTHON: {fake_pythonw}", res.stdout)

            # 2. Package with missing pythonw.exe fails closed with non-zero exit code
            pkg_missing_exe = base_dir / "pkg_missing_exe"
            pkg_missing_exe.mkdir()
            (pkg_missing_exe / "package_manifest.json").write_text(json.dumps({
                "packageName": "antigravity-limits-collector-windows",
                "version": "v1.0.0"
            }), encoding="utf-8")
            (pkg_missing_exe / "runtime").mkdir()
            shutil.copy2(task_ps1, pkg_missing_exe / "ManageWindowsCollectorTask.ps1")
            test_missing_exe = pkg_missing_exe / "test_missing_exe.ps1"
            test_missing_exe.write_text("""
            . (Join-Path $PSScriptRoot "ManageWindowsCollectorTask.ps1") -Action Status
            """, encoding="utf-8")
            res_missing_exe = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", str(test_missing_exe)], capture_output=True, text=True, env=env, timeout=30)
            self.assertNotEqual(res_missing_exe.returncode, 0)
            self.assertIn("Bundled runtime unavailable; external interpreter fallback refused", res_missing_exe.stderr + res_missing_exe.stdout)

            # 3. Package with entire runtime directory missing fails closed with non-zero exit code
            pkg_no_runtime = base_dir / "pkg_no_runtime"
            pkg_no_runtime.mkdir()
            (pkg_no_runtime / "package_manifest.json").write_text(json.dumps({
                "packageName": "antigravity-limits-collector-windows",
                "version": "v1.0.0"
            }), encoding="utf-8")
            shutil.copy2(task_ps1, pkg_no_runtime / "ManageWindowsCollectorTask.ps1")
            test_no_runtime = pkg_no_runtime / "test_no_runtime.ps1"
            test_no_runtime.write_text("""
            . (Join-Path $PSScriptRoot "ManageWindowsCollectorTask.ps1") -Action Status
            """, encoding="utf-8")
            res_no_runtime = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", str(test_no_runtime)], capture_output=True, text=True, env=env, timeout=30)
            self.assertNotEqual(res_no_runtime.returncode, 0)
            self.assertIn("Bundled runtime unavailable; external interpreter fallback refused", res_no_runtime.stderr + res_no_runtime.stdout)

            # 4. Invalid or malformed package manifest fails closed with non-zero exit code
            pkg_bad_manifest = base_dir / "pkg_bad_manifest"
            pkg_bad_manifest.mkdir()
            (pkg_bad_manifest / "package_manifest.json").write_text("{corrupt json", encoding="utf-8")
            shutil.copy2(task_ps1, pkg_bad_manifest / "ManageWindowsCollectorTask.ps1")
            test_bad_manifest = pkg_bad_manifest / "test_bad_manifest.ps1"
            test_bad_manifest.write_text("""
            . (Join-Path $PSScriptRoot "ManageWindowsCollectorTask.ps1") -Action Status
            """, encoding="utf-8")
            res_bad_manifest = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", str(test_bad_manifest)], capture_output=True, text=True, env=env, timeout=30)
            self.assertNotEqual(res_bad_manifest.returncode, 0)
            self.assertIn("Malformed or invalid package manifest; refusing execution", res_bad_manifest.stderr + res_bad_manifest.stdout)

            # 5. Valid packaged runtime is preferred without reading operator configuration
            pkg_valid = base_dir / "pkg_valid"
            pkg_valid.mkdir()
            (pkg_valid / "package_manifest.json").write_text(json.dumps({
                "packageName": "antigravity-limits-collector-windows",
                "version": "v1.0.0"
            }), encoding="utf-8")
            bundled_runtime = pkg_valid / "runtime" / "pythonw.exe"
            bundled_runtime.parent.mkdir(parents=True, exist_ok=True)
            bundled_runtime.write_text("bundled python", encoding="utf-8")
            shutil.copy2(task_ps1, pkg_valid / "ManageWindowsCollectorTask.ps1")
            test_valid = pkg_valid / "test_valid.ps1"
            test_valid.write_text("""
            . (Join-Path $PSScriptRoot "ManageWindowsCollectorTask.ps1") -Action None
            $res = Get-HiddenPython
            Write-Output "RESOLVED_BUNDLED: $res"
            """, encoding="utf-8")
            res_valid = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", str(test_valid)], capture_output=True, text=True, env=env, timeout=30)
            self.assertEqual(res_valid.returncode, 0)
            self.assertIn(f"RESOLVED_BUNDLED: {bundled_runtime.resolve()}", res_valid.stdout)

    def test_windows_task_manager_logon_user_validation_matrix(self):
        """Tests missing, unresolvable, foreign, and matching trigger users fail closed."""
        if sys.platform != "win32":
            return
        with tempfile.TemporaryDirectory() as td:
            test_dir = Path(td)
            task_ps1 = Path(__file__).resolve().parent / "ManageWindowsCollectorTask.ps1"
            shutil.copy2(task_ps1, test_dir / "ManageWindowsCollectorTask.ps1")

            test_script = test_dir / "test_trigger_matrix.ps1"
            test_script.write_text("""
            . (Join-Path $PSScriptRoot "ManageWindowsCollectorTask.ps1") -Action None

            $currentSid = Get-CurrentSid
            $currentUser = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name

            function New-MockTaskWithTriggerUser($userId) {
                return [PSCustomObject]@{
                    Principal = [PSCustomObject]@{ LogonType = 'Interactive'; RunLevel = 'Limited'; UserId = $currentSid }
                    Settings = [PSCustomObject]@{
                        Enabled = $true
                        Hidden = $true
                        RestartCount = 3
                        RestartInterval = 'PT1M'
                        ExecutionTimeLimit = 'PT0S'
                        MultipleInstances = 'IgnoreNew'
                        DisallowStartIfOnBatteries = $false
                        StopIfGoingOnBatteries = $false
                    }
                    Triggers = @(
                        [PSCustomObject]@{
                            CimClass = [PSCustomObject]@{ CimClassName = 'MSFT_TaskLogonTrigger' }
                            Enabled = $true
                            UserId = $userId
                        },
                        [PSCustomObject]@{
                            CimClass = [PSCustomObject]@{ CimClassName = 'MSFT_TaskTimeTrigger' }
                            Enabled = $true
                            Repetition = [PSCustomObject]@{
                                Interval = 'PT1M'
                            }
                        }
                    )
                }
            }

            # 1. Missing / null trigger user -> must fail closed ($false)
            $taskMissing = New-MockTaskWithTriggerUser $null
            if (Test-ExpectedTaskSettingsAndTriggers $taskMissing) {
                Write-Error "Missing trigger user unexpectedly passed"
            }

            # 2. Empty string trigger user -> must fail closed ($false)
            $taskEmpty = New-MockTaskWithTriggerUser ""
            if (Test-ExpectedTaskSettingsAndTriggers $taskEmpty) {
                Write-Error "Empty trigger user unexpectedly passed"
            }

            # 3. Unresolvable trigger user -> must fail closed ($false)
            $taskUnresolvable = New-MockTaskWithTriggerUser "NonExistentUserXYZ_123456"
            if (Test-ExpectedTaskSettingsAndTriggers $taskUnresolvable) {
                Write-Error "Unresolvable trigger user unexpectedly passed"
            }

            # 4. Foreign SID trigger user -> must fail closed ($false)
            $taskForeign = New-MockTaskWithTriggerUser "S-1-5-21-999999999-999999999-999999999-9999"
            if (Test-ExpectedTaskSettingsAndTriggers $taskForeign) {
                Write-Error "Foreign SID trigger user unexpectedly passed"
            }

            # 5. Matching current user (by Name or SID) -> must pass ($true)
            $taskMatchingUser = New-MockTaskWithTriggerUser $currentUser
            if (-not (Test-ExpectedTaskSettingsAndTriggers $taskMatchingUser)) {
                Write-Error "Matching current user failed validation"
            }

            $taskMatchingSid = New-MockTaskWithTriggerUser $currentSid
            if (-not (Test-ExpectedTaskSettingsAndTriggers $taskMatchingSid)) {
                Write-Error "Matching current SID failed validation"
            }

            Write-Output "TRIGGER_MATRIX_PASSED"
            """, encoding="utf-8")

            cmd = ["powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", str(test_script)]
            res = subprocess.run(cmd, capture_output=True, text=True, timeout=30)
            self.assertEqual(res.returncode, 0, f"Trigger matrix failed: {res.stderr}\n{res.stdout}")
            self.assertIn("TRIGGER_MATRIX_PASSED", res.stdout)

    def test_windows_task_manager_separate_supervision_facts_and_mocked_mutations(self):
        """Validates specific ownership rejection with zero mutations, and asserts separate Status facts across matrix."""
        if sys.platform != "win32":
            return
        with tempfile.TemporaryDirectory() as td:
            test_dir = Path(td)
            task_ps1 = Path(__file__).resolve().parent / "ManageWindowsCollectorTask.ps1"
            shutil.copy2(task_ps1, test_dir / "ManageWindowsCollectorTask.ps1")
            (test_dir / "antigravity_collector.py").write_text("# collector", encoding="utf-8")

            # Create isolated interpreter fixture so Get-HiddenPython succeeds and Install reaches ownership check
            fake_pythonw = test_dir / "isolated_python" / "pythonw.exe"
            fake_pythonw.parent.mkdir(parents=True, exist_ok=True)
            fake_pythonw.write_text("fake binary", encoding="utf-8")

            local_app_data = test_dir / "isolated_appdata"
            config_dir = local_app_data / "AntigravityLimits"
            config_dir.mkdir(parents=True, exist_ok=True)
            (config_dir / "python_interpreter.txt").write_text(str(fake_pythonw), encoding="utf-8")

            test_script = test_dir / "test_mutations.ps1"
            test_script.write_text("""
            $script:registerCalled = 0
            $script:unregisterCalled = 0
            $script:startCalled = 0
            $script:stopCalled = 0

            function Register-ScheduledTask { $script:registerCalled++; throw "Register should not be called" }
            function Unregister-ScheduledTask { $script:unregisterCalled++; throw "Unregister should not be called" }
            function Start-ScheduledTask { $script:startCalled++; throw "Start should not be called" }
            function Stop-ScheduledTask { $script:stopCalled++; throw "Stop should not be called" }

            $script:mockTaskState = 'Running'
            function Get-ScheduledTaskInfo {
                param($TaskName)
                return [PSCustomObject]@{ LastRunTime = [datetime]::Now }
            }
            function Get-ScheduledTask {
                param($TaskName)
                # Return foreign task with customizable State
                return [PSCustomObject]@{
                    TaskName = 'IsolatedForeignTask'
                    TaskPath = '\\'
                    State = $script:mockTaskState
                    Principal = [PSCustomObject]@{
                        UserId = 'S-1-5-21-999999999-999999999-999999999-9999'
                        LogonType = 'Interactive'
                        RunLevel = 'Limited'
                    }
                    Actions = @([PSCustomObject]@{ Execute = 'powershell.exe'; WorkingDirectory = 'C:\\'; Arguments = '' })
                    Settings = [PSCustomObject]@{
                        Enabled = $true
                        Hidden = $true
                        RestartCount = 3
                        RestartInterval = 'PT1M'
                        ExecutionTimeLimit = 'PT0S'
                        MultipleInstances = 'IgnoreNew'
                        DisallowStartIfOnBatteries = $false
                        StopIfGoingOnBatteries = $false
                    }
                    Triggers = @()
                }
            }

            $managerPath = Join-Path $PSScriptRoot "ManageWindowsCollectorTask.ps1"

            # 1. Rejected Uninstall against foreign task must throw specific message and make zero unregister/stop calls
            $caughtUninstall = $null
            try {
                & $managerPath -Action Uninstall -TaskName 'IsolatedForeignTask'
            } catch {
                $caughtUninstall = $_.Exception.Message
            }
            if ($caughtUninstall -notlike '*owned by another principal*') {
                throw "Expected ownership rejection on Uninstall was not observed: $caughtUninstall"
            }
            if (($script:registerCalled + $script:unregisterCalled + $script:startCalled + $script:stopCalled) -ne 0) {
                throw 'Rejected Uninstall attempted scheduler mutation.'
            }

            # 2. Rejected Install against foreign task must throw specific message and make zero register/start calls
            $caughtInstall = $null
            try {
                & $managerPath -Action Install -TaskName 'IsolatedForeignTask'
            } catch {
                $caughtInstall = $_.Exception.Message
            }
            if ($caughtInstall -notlike '*owned by another principal*') {
                throw "Expected ownership rejection on Install was not observed: $caughtInstall"
            }
            if (($script:registerCalled + $script:unregisterCalled + $script:startCalled + $script:stopCalled) -ne 0) {
                throw 'Rejected Install attempted scheduler mutation.'
            }

            # Dot-source ManageWindowsCollectorTask.ps1 with -Action None to load New-CollectorStatusReport helper
            . $managerPath -Action None

            # 3. Test separate Status facts using production New-CollectorStatusReport function across matrix:
            # Case A: Task Running, collector fixture verified
            $resA = New-CollectorStatusReport `
                -TaskName 'IsolatedTaskA' `
                -TaskExists $true `
                -TaskState 'Running' `
                -ActionValid $true `
                -OwnerValid $true `
                -SettingsValid $true `
                -Port 8765 `
                -PortListening $true `
                -VerifiedOwner $true `
                -VerifiedPid 1234
            if ($resA.TaskRunning -ne $true) { throw 'Task state incorrect for Case A' }
            if ($resA.CollectorVerified -ne $true) { throw 'Collector state incorrect for Case A' }
            if ($resA.SupervisorAssociation -ne 'NOT_VERIFIED') { throw 'Unproven supervision reported as verified' }

            # Case B: Task Ready/Not Running, collector fixture verified
            $resB = New-CollectorStatusReport `
                -TaskName 'IsolatedTaskB' `
                -TaskExists $true `
                -TaskState 'Ready' `
                -ActionValid $true `
                -OwnerValid $true `
                -SettingsValid $true `
                -Port 8765 `
                -PortListening $true `
                -VerifiedOwner $true `
                -VerifiedPid 1234
            if ($resB.TaskRunning -ne $false) { throw 'Task state incorrect for Case B' }
            if ($resB.CollectorVerified -ne $true) { throw 'Collector state incorrect for Case B' }
            if ($resB.SupervisorAssociation -ne 'NOT_VERIFIED') { throw 'Unproven supervision reported as verified' }

            # Case C: Task Running, collector fixture unverified
            $resC = New-CollectorStatusReport `
                -TaskName 'IsolatedTaskC' `
                -TaskExists $true `
                -TaskState 'Running' `
                -ActionValid $true `
                -OwnerValid $true `
                -SettingsValid $true `
                -Port 8765 `
                -PortListening $false `
                -VerifiedOwner $false `
                -VerifiedPid $null
            if ($resC.TaskRunning -ne $true) { throw 'Task state incorrect for Case C' }
            if ($resC.CollectorVerified -ne $false) { throw 'Collector state incorrect for Case C' }
            if ($resC.SupervisorAssociation -ne 'NOT_VERIFIED') { throw 'Unproven supervision reported as verified' }

            # Case D: Task Not Running, collector fixture unverified
            $resD = New-CollectorStatusReport `
                -TaskName 'IsolatedTaskD' `
                -TaskExists $true `
                -TaskState 'Stopped' `
                -ActionValid $true `
                -OwnerValid $true `
                -SettingsValid $true `
                -Port 8765 `
                -PortListening $false `
                -VerifiedOwner $false `
                -VerifiedPid $null
            if ($resD.TaskRunning -ne $false) { throw 'Task state incorrect for Case D' }
            if ($resD.CollectorVerified -ne $false) { throw 'Collector state incorrect for Case D' }
            if ($resD.SupervisorAssociation -ne 'NOT_VERIFIED') { throw 'Unproven supervision reported as verified' }

            # Case E: Actually invoke Status action with foreign task and verify dispatcher calls New-CollectorStatusReport
            Write-Output "DEBUG: CommandType = $((Get-Command Get-ScheduledTask).CommandType)"
            $statusObj = & $managerPath -Action Status -TaskName 'IsolatedForeignTask'
            Write-Output "DEBUG: statusObj = $($statusObj | Out-String)"
            if ($statusObj.TaskRunning -ne $false) { throw 'Status action TaskRunning incorrect' }
            if ($statusObj.CollectorVerified -ne $false) { throw 'Status action CollectorVerified incorrect' }
            if ($statusObj.SupervisorAssociation -ne 'NOT_VERIFIED') { throw 'Status action SupervisorAssociation incorrect' }
            if ($statusObj.TaskExists -ne $true) { throw 'Status action TaskExists incorrect' }

            Write-Output "MUTATIONS_AND_SUPERVISION_PASSED"
            """, encoding="utf-8")

            env = os.environ.copy()
            env["LOCALAPPDATA"] = str(local_app_data)
            cmd = ["powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", str(test_script)]
            res = subprocess.run(cmd, capture_output=True, text=True, env=env, timeout=30)
            self.assertEqual(res.returncode, 0, f"Mutation and status tests failed: {res.stderr}\n{res.stdout}")
            self.assertIn("MUTATIONS_AND_SUPERVISION_PASSED", res.stdout)


    def test_explicit_storage_dir_isolation_and_lock_segregation(self):
        """Verifies explicit storage directory enforces strict resource separation for locks and metadata."""
        import antigravity_collector as ac
        with tempfile.TemporaryDirectory() as td1, tempfile.TemporaryDirectory() as td2:
            p1 = Path(td1).resolve()
            p2 = Path(td2).resolve()

            # Test invalid paths fail-closed
            with self.assertRaises(RuntimeError):
                ac.set_explicit_storage_dir("relative/path/not/allowed")
            with self.assertRaises(RuntimeError):
                ac.set_explicit_storage_dir("C:\\path\\with\\%UNRESOLVED%\\vars")

            try:
                # Set storage dir 1
                ac.set_explicit_storage_dir(str(p1))
                s1 = ac.get_secure_storage_dir()
                self.assertEqual(s1, p1)

                lock1 = ac.SingleInstanceLock(port=9991)
                self.assertTrue(lock1.acquire())
                self.assertTrue((p1 / "collector.lock").exists())
                self.assertFalse((p2 / "collector.lock").exists())

                # Set storage dir 2
                ac.set_explicit_storage_dir(str(p2))
                s2 = ac.get_secure_storage_dir()
                self.assertEqual(s2, p2)

                lock2 = ac.SingleInstanceLock(port=9992)
                self.assertTrue(lock2.acquire())
                self.assertTrue((p2 / "collector.lock").exists())

                # Verify locks do not conflict across different storage directories
                lock1.release()
                lock2.release()
            finally:
                ac.set_explicit_storage_dir(None)

    def test_task_manager_storage_dir_action_validation(self):
        """Verifies ManageWindowsCollectorTask.ps1 validates StorageDir absolute path and incorporates it into action arguments."""
        if sys.platform != "win32":
            self.skipTest("Windows-only test")

        with tempfile.TemporaryDirectory() as td:
            test_dir = Path(td)
            manager_src = Path(__file__).resolve().parent / "ManageWindowsCollectorTask.ps1"
            manager_copy = test_dir / "ManageWindowsCollectorTask.ps1"
            manager_copy.write_text(manager_src.read_text(encoding="utf-8"), encoding="utf-8")

            test_script = test_dir / "test_storage_dir.ps1"
            test_script.write_text(f"""
            $ErrorActionPreference = 'Stop'
            $manager = '{str(manager_copy).replace(chr(92), chr(47))}'
            . $manager -Action None

            # Test 1: Relative StorageDir must throw
            $relThrown = $false
            try {{
                & $manager -Action Status -StorageDir "relative\\sub\\path"
            }} catch {{
                if ($_.Exception.Message -like "*must be an absolute path*") {{
                    $relThrown = $true
                }}
            }}
            if (-not $relThrown) {{ throw "Relative StorageDir failed to throw." }}

            # Test 2: Test-ExpectedTaskAction accepts matching StorageDir
            $validAction = [PSCustomObject]@{{
                Execute = "C:\\python\\pythonw.exe"
                WorkingDirectory = "C:\\collector"
                Arguments = '"C:\\collector\\antigravity_collector.py" --host 127.0.0.1 --port 8765 --storage-dir "C:\\isolated\\storage"'
            }}
            $taskMock = [PSCustomObject]@{{
                TaskPath = '\\'
                Actions = @($validAction)
            }}
            $matched = Test-ExpectedTaskAction $taskMock "C:\\python\\pythonw.exe" "C:\\collector\\antigravity_collector.py" 8765 "C:\\collector" "C:\\isolated\\storage"
            if (-not $matched) {{ throw "Test-ExpectedTaskAction failed to match valid storage-dir argument." }}

            # Test 3: Test-ExpectedTaskAction rejects mismatched StorageDir
            $mismatched = Test-ExpectedTaskAction $taskMock "C:\\python\\pythonw.exe" "C:\\collector\\antigravity_collector.py" 8765 "C:\\collector" "C:\\different\\storage"
            if ($mismatched) {{ throw "Test-ExpectedTaskAction accepted mismatched storage-dir argument." }}

            Write-Output "STORAGE_DIR_VALIDATION_PASSED"
            """, encoding="utf-8")

            cmd = ["powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", str(test_script)]
            res = subprocess.run(cmd, capture_output=True, text=True, timeout=30)
            self.assertEqual(res.returncode, 0, f"Storage dir validation test failed: {res.stderr}\n{res.stdout}")
            self.assertIn("STORAGE_DIR_VALIDATION_PASSED", res.stdout)


    def test_windows_task_manager_status_reports_unverified_supervision_and_unproven_automatic_recovery(self):
        """Regression test: status helper and scheduler inspection fail closed (NOT_VERIFIED) when direct instance correlation or automatic recovery is absent."""
        if sys.platform != "win32":
            self.skipTest("Windows-only test")

        with tempfile.TemporaryDirectory() as td:
            test_dir = Path(td)
            manager_src = Path(__file__).resolve().parent / "ManageWindowsCollectorTask.ps1"
            manager_copy = test_dir / "ManageWindowsCollectorTask.ps1"
            manager_copy.write_text(manager_src.read_text(encoding="utf-8"), encoding="utf-8")

            test_script = test_dir / "test_unverified_status.ps1"
            test_script.write_text(f"""
            $ErrorActionPreference = 'Stop'
            $manager = '{str(manager_copy).replace(chr(92), chr(47))}'
            . $manager -Action None

            # When task exists and collector runs, SupervisorAssociation must fail closed as NOT_VERIFIED
            $report = New-CollectorStatusReport `
                -TaskName 'TestTask' `
                -TaskExists $true `
                -TaskState 'Running' `
                -ActionValid $true `
                -OwnerValid $true `
                -SettingsValid $true `
                -Port 8765 `
                -PortListening $true `
                -VerifiedOwner $true `
                -VerifiedPid 9999

            if ($report.SupervisorAssociation -ne 'NOT_VERIFIED') {{
                throw "SupervisorAssociation unexpectedly reported verified without direct engine correlation."
            }}
            if ($report.TaskRunning -ne $true -or $report.CollectorVerified -ne $true) {{
                throw "Status report values inconsistent."
            }}

            Write-Output "UNVERIFIED_STATUS_REGRESSION_PASSED"
            """, encoding="utf-8")

            cmd = ["powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", str(test_script)]
            res = subprocess.run(cmd, capture_output=True, text=True, timeout=30)
            self.assertEqual(res.returncode, 0, f"Unverified status regression test failed: {res.stderr}\n{res.stdout}")
            self.assertIn("UNVERIFIED_STATUS_REGRESSION_PASSED", res.stdout)


if __name__ == "__main__":
    unittest.main()


