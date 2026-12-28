"""Exercise the real Claude snapshot class without starting the collector."""
import ast
import json
import logging
import socket
import tempfile
import unittest
import urllib.request
from pathlib import Path
from types import SimpleNamespace
from typing import Any, Dict, Optional
from unittest import mock

NOW = 1_800_000_000_000
SOURCE = Path(__file__).with_name("antigravity_collector.py")


class TestClaudeManualSnapshot(unittest.TestCase):
    def setUp(self):
        folder = self.enterContext(tempfile.TemporaryDirectory())
        self.file = Path(folder) / "claude_snapshot.json"
        tree = ast.parse(SOURCE.read_text(encoding="utf-8"))
        cls = next(n for n in tree.body if isinstance(n, ast.ClassDef)
                   and n.name == "ClaudeCodeQuotaManager")
        # Inject only the storage path and clock; never import the live server.
        ns = dict(Path=Path, json=json, Optional=Optional, Dict=Dict, Any=Any,
                  logger=logging.getLogger(__name__),
                  time=SimpleNamespace(time=lambda: NOW / 1000),
                  CodexPlanSnapshotManager=SimpleNamespace(
                      get_snapshot_file=lambda: self.file.with_name("codex.json")))
        exec(compile(ast.Module(body=[cls], type_ignores=[]), str(SOURCE), "exec"), ns)
        self.manager = ns["ClaudeCodeQuotaManager"]
        real_read = Path.read_text

        def manual_file_only(path, *args, **kwargs):
            self.assertEqual(path, self.file, "unexpected filesystem read")
            return real_read(path, *args, **kwargs)

        self.enterContext(mock.patch.object(Path, "read_text", manual_file_only))
        failure = AssertionError("unexpected network or home directory access")
        for target in ("urllib.request.Request", "urllib.request.urlopen",
                       "urllib.request.build_opener", "socket.socket",
                       "socket.create_connection", "pathlib.Path.home"):
            self.enterContext(mock.patch(target, side_effect=failure))

    def write(self, **values):
        self.file.write_text(json.dumps(values), encoding="utf-8")

    def test_missing_is_unavailable_and_shape_is_preserved(self):
        for refresh in (False, True):
            snapshot = self.manager.get_snapshot(force_refresh=refresh)
            self.assertEqual(set(snapshot), {"schema_version", "observed_at_epoch_ms",
                             "source_status", "source", "plan", "five_hour", "weekly"})
            self.assertEqual(snapshot["source_status"], "UNAVAILABLE")
            for legend in ("five_hour", "weekly"):
                self.assertEqual(snapshot[legend], dict(available=False,
                                 remaining_percentage=None, reset_at_epoch_ms=None,
                                 source_status="UNAVAILABLE"))

    def test_invalid_json_and_wrong_root_type_are_unavailable(self):
        for contents in ("{broken", "null", "[]", "1"):
            with self.subTest(contents=contents):
                self.file.write_text(contents, encoding="utf-8")
                self.assertEqual(self.manager.get_snapshot()["source_status"], "UNAVAILABLE")

    def test_bad_metadata_and_bad_remaining_are_unavailable(self):
        fixtures = (
            dict(weekly_remaining=54),
            dict(captured_at_epoch_ms=NOW + 1, weekly_remaining=54),
            dict(captured_at_epoch_ms=NOW, ttl_seconds=False, weekly_remaining=54),
            dict(captured_at_epoch_ms=NOW, ttl_seconds=0, weekly_remaining=54),
            dict(captured_at_epoch_ms=NOW, weekly_remaining="54", five_hour_remaining=101),
            dict(captured_at_epoch_ms=NOW, weekly_remaining=False, five_hour_remaining=-1),
        )
        for values in fixtures:
            with self.subTest(values=values):
                self.write(**values)
                self.assertEqual(self.manager.get_snapshot()["source_status"], "UNAVAILABLE")

    def test_expired_snapshot_retains_values_as_stale(self):
        self.write(captured_at_epoch_ms=NOW - 1001, ttl_seconds=1, weekly_remaining=9,
                   weekly_reset_ms=NOW + 16_000)
        snap = self.manager.get_snapshot()
        self.assertEqual(snap["source_status"], "STALE")
        self.assertEqual(snap["weekly"], dict(available=True, remaining_percentage=9,
                         reset_at_epoch_ms=NOW + 16_000, source_status="STALE"))
        self.assertFalse(snap["five_hour"]["available"])

    def test_usable_snapshot_and_explicit_save_clear(self):
        self.assertTrue(self.manager.set_snapshot(0, 70, "Claude Pro",
                                                 five_hour_reset_ms=NOW + 1200))
        snap = self.manager.get_snapshot()
        self.assertEqual(snap["observed_at_epoch_ms"], NOW)
        self.assertEqual(snap["source_status"], "LIVE")
        self.assertEqual(snap["source"], "Manual Claude snapshot via bridge")
        self.assertEqual(snap["plan"], "Pro")
        self.assertEqual(snap["five_hour"]["remaining_percentage"], 0)
        self.assertEqual(snap["five_hour"]["reset_at_epoch_ms"], NOW + 1200)
        self.assertEqual(snap["weekly"]["remaining_percentage"], 70)
        self.assertTrue(self.manager.clear_snapshot())
        self.assertEqual(self.manager.get_snapshot()["source_status"], "UNAVAILABLE")

    def test_force_refresh_compatible_and_no_provider_helpers(self):
        self.assertFalse(hasattr(self.manager, "fetch_oauth_usage"))
        self.assertFalse(hasattr(self.manager, "get_credentials_path"))
        for refresh, remain in ((False, 41), (True, 42), (False, 43)):
            self.write(captured_at_epoch_ms=NOW, weekly_remaining=remain, weekly_reset_ms=True)
            snap = self.manager.get_snapshot(force_refresh=refresh)
            self.assertEqual(snap["weekly"]["remaining_percentage"], remain)
            self.assertIsNone(snap["weekly"]["reset_at_epoch_ms"])


class TestClaudeUninstallModes(unittest.TestCase):
    def test_uninstall_preserves_and_clean_uninstall_removes_claude_snapshot_and_credentials(self):
        import sys
        col_dir = str(SOURCE.parent)
        if col_dir not in sys.path:
            sys.path.insert(0, col_dir)
        import antigravity_collector as c

        with tempfile.TemporaryDirectory() as td:
            storage = Path(td)
            cred_file = storage / "bridge.sec"
            snap_file = storage / "claude_snapshot.json"
            cred_file.write_bytes(b"SYNTHETIC_CREDENTIAL_FIXTURE")
            snap_file.write_text(json.dumps({"captured_at_epoch_ms": NOW, "weekly_remaining": 70}), encoding="utf-8")

            with mock.patch.object(c, "get_secure_storage_dir", return_value=storage), \
                 mock.patch.object(c, "stop_running_collector"), \
                 mock.patch.object(c, "run_windows_task_manager", return_value=True), \
                 mock.patch.object(c, "uninstall_startup_shortcut", return_value=True), \
                 mock.patch.object(c.global_pairing_manager, "clear_pairing_state"):
                # 1. Ordinary --uninstall preserves both synthetic credential fixture and claude_snapshot.json
                self.assertTrue(c.uninstall_collector(remove_credentials=False))
                self.assertTrue(cred_file.exists(), "ordinary uninstall must preserve bridge.sec")
                self.assertTrue(snap_file.exists(), "ordinary uninstall must preserve claude_snapshot.json")

                # 2. --uninstall-clean purges both synthetic credential fixture and claude_snapshot.json
                self.assertTrue(c.uninstall_collector(remove_credentials=True))
                self.assertFalse(cred_file.exists(), "clean uninstall must remove bridge.sec")
                self.assertFalse(snap_file.exists(), "clean uninstall must remove claude_snapshot.json")


if __name__ == "__main__":
    unittest.main()
