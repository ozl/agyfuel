"""
Focused unit tests for collector/package_distributable.py.
Validates:
1. Existing collector_stage containing a sentinel survives packaging.
2. Packaging failure preserves an existing destination ZIP byte-for-byte.
3. Successful packaging produces expected entries and removes only its own temporary directory.
4. Invalid version tags fail before creating output or touching filesystem.
5. Default and explicit output-directory behavior remain supported.
"""

import ast
import hashlib
import os
import shutil
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

# Add collector directory to sys.path
COLLECTOR_DIR = Path(__file__).resolve().parent
if str(COLLECTOR_DIR) not in sys.path:
    sys.path.insert(0, str(COLLECTOR_DIR))

import package_distributable


class TestPackageDistributable(unittest.TestCase):
    def setUp(self):
        self.test_dir = Path(tempfile.mkdtemp(prefix="test-packager-")).resolve()
        self.output_dir = (self.test_dir / "output").resolve()
        self.output_dir.mkdir(parents=True, exist_ok=True)

        # Create a synthetic embeddable runtime zip fixture
        self.synthetic_embed_zip = self.test_dir / "synthetic_embed.zip"
        with zipfile.ZipFile(self.synthetic_embed_zip, "w") as z:
            z.writestr("python.exe", b"fake python binary")
            z.writestr("pythonw.exe", b"fake pythonw binary")
            z.writestr("python312.dll", b"fake python dll")
            z.writestr("python312._pth", b"python312.zip\r\n.\r\n\r\n#import site\r\n")

        self.synthetic_hash = hashlib.sha256(self.synthetic_embed_zip.read_bytes()).hexdigest().lower()

    def tearDown(self):
        shutil.rmtree(self.test_dir, ignore_errors=True)

    def test_invalid_version_tag_fails_before_filesystem_action(self):
        """Invalid version tags must raise ValueError before writing files or creating temp dirs."""
        invalid_tags = [
            "1.0.0",               # Missing leading 'v'
            "v1",                  # Missing minor version
            "v1.0.0/../../etc",    # Directory traversal
            "v1.0.0\\test",        # Backslash path separator
            "C:\\v1.0.0",          # Drive-qualified
            "",                    # Empty
            "v1.0.0;rm -rf",       # Shell injection attempt
            "v1.0.0 foo",          # Space
        ]
        for tag in invalid_tags:
            with self.subTest(tag=tag):
                with self.assertRaises(ValueError):
                    package_distributable.build_package(version_tag=tag, output_dir=self.output_dir)

        # Confirm output directory remains completely empty
        self.assertEqual(list(self.output_dir.iterdir()), [])

    def test_existing_collector_stage_with_sentinel_survives(self):
        """Existing collector_stage in output_dir containing a sentinel file must not be deleted or modified."""
        pre_existing_stage = self.output_dir / "collector_stage"
        pre_existing_stage.mkdir(parents=True, exist_ok=True)
        sentinel = pre_existing_stage / "sentinel.txt"
        sentinel.write_text("PRE_EXISTING_SENTINEL_DATA", encoding="utf-8")

        with patch.object(package_distributable, "EMBED_ZIP", self.synthetic_embed_zip), \
             patch.object(package_distributable, "EXPECTED_EMBED_SHA256", self.synthetic_hash):
            out_zip = package_distributable.build_package(version_tag="v1.0.0", output_dir=self.output_dir)

        self.assertTrue(out_zip.exists())
        self.assertTrue(sentinel.exists(), "Sentinel file inside pre-existing collector_stage was destroyed!")
        self.assertEqual(sentinel.read_text(encoding="utf-8"), "PRE_EXISTING_SENTINEL_DATA")

    def test_packaging_failure_preserves_existing_destination_zip(self):
        """If failure occurs during assembly, an existing destination ZIP must remain byte-for-byte identical."""
        dest_zip = self.output_dir / "antigravity-limits-collector-windows-v1.0.0.zip"
        original_bytes = b"PRE_EXISTING_HISTORICAL_ZIP_BYTES_NOT_TO_BE_OVERWRITTEN_ON_FAILURE"
        dest_zip.write_bytes(original_bytes)
        original_hash = hashlib.sha256(original_bytes).hexdigest()

        # Simulate failure during copying by making a core file trigger an exception
        with patch.object(package_distributable, "EMBED_ZIP", self.synthetic_embed_zip), \
             patch.object(package_distributable, "EXPECTED_EMBED_SHA256", self.synthetic_hash), \
             patch("shutil.copy2", side_effect=IOError("Simulated disk error")):
            with self.assertRaises(IOError):
                package_distributable.build_package(version_tag="v1.0.0", output_dir=self.output_dir)

        # Ensure original file is intact with identical bytes
        self.assertTrue(dest_zip.exists())
        self.assertEqual(dest_zip.read_bytes(), original_bytes)
        self.assertEqual(hashlib.sha256(dest_zip.read_bytes()).hexdigest(), original_hash)

        # Ensure no orphan temporary build directory was left behind in output_dir
        leftovers = [p.name for p in self.output_dir.iterdir() if p.name.startswith(".collector-build-")]
        self.assertEqual(leftovers, [], "Temporary build directory was not cleaned up on failure!")

    def test_corrupt_archive_entry_triggers_error_and_preserves_destination(self):
        """If candidate archive fails testzip integrity test, replace does not occur."""
        dest_zip = self.output_dir / "antigravity-limits-collector-windows-v1.0.0.zip"
        original_bytes = b"INTACT_PREVIOUS_PACKAGE"
        dest_zip.write_bytes(original_bytes)

        # Mock ZipFile.testzip to simulate a CRC or archive header corruption
        with patch.object(package_distributable, "EMBED_ZIP", self.synthetic_embed_zip), \
             patch.object(package_distributable, "EXPECTED_EMBED_SHA256", self.synthetic_hash), \
             patch.object(zipfile.ZipFile, "testzip", return_value="collector/corrupt_file.py"):
            with self.assertRaises(ValueError) as ctx:
                package_distributable.build_package(version_tag="v1.0.0", output_dir=self.output_dir)
            self.assertIn("Corrupt archive entry", str(ctx.exception))

        self.assertEqual(dest_zip.read_bytes(), original_bytes)

    def test_successful_packaging_produces_expected_entries_and_cleans_temporary_dirs(self):
        """Successful packaging must generate a healthy archive and leave no temporary files."""
        with patch.object(package_distributable, "EMBED_ZIP", self.synthetic_embed_zip), \
             patch.object(package_distributable, "EXPECTED_EMBED_SHA256", self.synthetic_hash):
            out_zip = package_distributable.build_package(version_tag="v1.0.0", output_dir=self.output_dir)

        self.assertTrue(out_zip.exists())
        self.assertEqual(out_zip.name, "antigravity-limits-collector-windows-v1.0.0.zip")

        # Verify archive can be opened and testzip returns None
        with zipfile.ZipFile(out_zip, "r") as z:
            self.assertIsNone(z.testzip())
            namelist = z.namelist()
            self.assertIn("collector/antigravity_collector.py", namelist)
            self.assertIn("collector/README.md", namelist)
            self.assertIn("collector/docs/USER_MANUAL.md", namelist)
            self.assertNotIn("collector/query_language_servers.ps1", namelist)
            self.assertIn("collector/query_process_command_line.ps1", namelist)
            self.assertIn("collector/runtime/python.exe", namelist)

        # Verify only the resulting zip exists in output_dir (no leftover temp directories)
        contents = list(self.output_dir.iterdir())
        self.assertEqual(contents, [out_zip])

    def test_language_server_script_is_unused_because_discovery_is_native(self):
        """Fails if the collector needs the script again while the package leaves it out."""
        source = (COLLECTOR_DIR / "antigravity_collector.py").read_text(encoding="utf-8")
        self.assertNotIn("query_language_servers", source)
        finder = next(node for node in ast.walk(ast.parse(source))
                      if isinstance(node, ast.FunctionDef) and node.name == "find_candidates")
        called = {getattr(node.func, "attr", getattr(node.func, "id", None))
                  for node in ast.walk(finder) if isinstance(node, ast.Call)}
        self.assertIn("_windows_process_rows", called)
        self.assertNotIn("run_hidden_subprocess", called)

    def test_every_local_module_the_collector_imports_is_packaged(self):
        """A sibling module imported by the collector but left out of the ZIP breaks the installed package."""
        tree = ast.parse((COLLECTOR_DIR / "antigravity_collector.py").read_text(encoding="utf-8"))
        imported = set()
        for node in ast.walk(tree):
            if isinstance(node, ast.Import):
                imported.update(alias.name for alias in node.names)
            elif isinstance(node, ast.ImportFrom) and node.module:
                imported.add(node.module)
        local = {name.removeprefix("collector.").split(".")[0] for name in imported}
        local = {name for name in local if (COLLECTOR_DIR / f"{name}.py").is_file()}

        with patch.object(package_distributable, "EMBED_ZIP", self.synthetic_embed_zip), \
             patch.object(package_distributable, "EXPECTED_EMBED_SHA256", self.synthetic_hash):
            out_zip = package_distributable.build_package(version_tag="v1.0.0", output_dir=self.output_dir)

        with zipfile.ZipFile(out_zip) as archive:
            packaged = set(archive.namelist())
        self.assertIn("agy_statusline_history", local)
        self.assertEqual(sorted(n for n in local if f"collector/{n}.py" not in packaged), [])

    def test_packaged_runtime_searches_the_collector_folder_and_stays_isolated(self):
        """The embeddable runtime only searches what its ._pth lists, so the collector folder must be there."""
        with patch.object(package_distributable, "EMBED_ZIP", self.synthetic_embed_zip), \
             patch.object(package_distributable, "EXPECTED_EMBED_SHA256", self.synthetic_hash):
            out_zip = package_distributable.build_package(version_tag="v1.0.0", output_dir=self.output_dir)

        with zipfile.ZipFile(out_zip) as archive:
            path_file = archive.read("collector/runtime/python312._pth")
        # Exactly one added entry: site stays disabled and nothing else becomes importable.
        self.assertEqual(path_file, b"python312.zip\r\n.\r\n\r\n#import site\r\n..\r\n")

    def test_identical_inputs_produce_byte_identical_archives(self):
        """Filesystem timestamps and output location must not change package bytes."""
        second_output = self.test_dir / "second-output"
        second_output.mkdir()

        with patch.object(package_distributable, "EMBED_ZIP", self.synthetic_embed_zip), \
             patch.object(package_distributable, "EXPECTED_EMBED_SHA256", self.synthetic_hash):
            first_zip = package_distributable.build_package("v1.0.0", self.output_dir)

            second_zip = package_distributable.build_package("v1.0.0", second_output)

        self.assertEqual(first_zip.read_bytes(), second_zip.read_bytes())
        self.assertEqual(
            hashlib.sha256(first_zip.read_bytes()).hexdigest(),
            hashlib.sha256(second_zip.read_bytes()).hexdigest(),
        )
        with zipfile.ZipFile(first_zip) as archive:
            self.assertTrue(archive.infolist())
            self.assertTrue(all(info.date_time == package_distributable.DETERMINISTIC_ZIP_TIMESTAMP for info in archive.infolist()))

    def test_default_output_dir_targets_staging_base(self):
        """Omitting output_dir must default to STAGING_BASE without throwing errors."""
        mock_staging = self.test_dir / "default_staging"
        with patch.object(package_distributable, "STAGING_BASE", mock_staging), \
             patch.object(package_distributable, "EMBED_ZIP", self.synthetic_embed_zip), \
             patch.object(package_distributable, "EXPECTED_EMBED_SHA256", self.synthetic_hash):
            out_zip = package_distributable.build_package(version_tag="v1.0.0")

    def test_candidate_hash_failure_preserves_destination(self):
        """If calculating candidate hash fails before replacement, destination remains intact."""
        dest_zip = self.output_dir / "antigravity-limits-collector-windows-v1.0.0.zip"
        original_bytes = b"PRESERVED_DESTINATION_BEFORE_HASH_FAILURE"
        dest_zip.write_bytes(original_bytes)

        # Mock hashlib.sha256 to raise an exception when hashing the candidate
        real_sha256 = hashlib.sha256
        def fail_on_candidate(data=b""):
            # Check if called from candidate read
            if data and b"collector" in data:
                raise IOError("Simulated hash read failure")
            return real_sha256(data)

        with patch.object(package_distributable, "EMBED_ZIP", self.synthetic_embed_zip), \
             patch.object(package_distributable, "EXPECTED_EMBED_SHA256", self.synthetic_hash), \
             patch("hashlib.sha256", side_effect=fail_on_candidate):
            with self.assertRaises(IOError):
                package_distributable.build_package(version_tag="v1.0.0", output_dir=self.output_dir)

        self.assertEqual(dest_zip.read_bytes(), original_bytes)
        leftovers = [p.name for p in self.output_dir.iterdir() if p.name.startswith(".collector-build-")]
        self.assertEqual(leftovers, [])

    def test_candidate_inventory_missing_entry_rejects_replacement(self):
        """If candidate archive is missing expected entries, replacement is rejected and destination preserved."""
        dest_zip = self.output_dir / "antigravity-limits-collector-windows-v1.0.0.zip"
        original_bytes = b"ORIGINAL_BYTES_SAFE"
        dest_zip.write_bytes(original_bytes)

        # Remove a file from core_files copy by simulating missing core file
        real_copy2 = shutil.copy2
        def omit_one_file(src, dst):
            if "start_and_verify_collector.ps1" in str(src):
                return  # Skip copying this file
            return real_copy2(src, dst)

        with patch.object(package_distributable, "EMBED_ZIP", self.synthetic_embed_zip), \
             patch.object(package_distributable, "EXPECTED_EMBED_SHA256", self.synthetic_hash), \
             patch("shutil.copy2", side_effect=omit_one_file):
            with self.assertRaises(ValueError) as ctx:
                package_distributable.build_package(version_tag="v1.0.0", output_dir=self.output_dir)
            self.assertIn("missing expected entries", str(ctx.exception))

        self.assertEqual(dest_zip.read_bytes(), original_bytes)
        leftovers = [p.name for p in self.output_dir.iterdir() if p.name.startswith(".collector-build-")]
        self.assertEqual(leftovers, [])

    def test_candidate_inventory_unexpected_entry_rejects_replacement(self):
        """If candidate archive has unexpected entries, replacement is rejected and destination preserved."""
        dest_zip = self.output_dir / "antigravity-limits-collector-windows-v1.0.0.zip"
        original_bytes = b"ORIGINAL_BYTES_SAFE"
        dest_zip.write_bytes(original_bytes)

        real_copy2 = shutil.copy2
        def inject_extra_file(src, dst):
            res = real_copy2(src, dst)
            extra_file = Path(dst).parent / "unauthorized_extra.py"
            extra_file.write_text("extra malicious code", encoding="utf-8")
            return res

        with patch.object(package_distributable, "EMBED_ZIP", self.synthetic_embed_zip), \
             patch.object(package_distributable, "EXPECTED_EMBED_SHA256", self.synthetic_hash), \
             patch("shutil.copy2", side_effect=inject_extra_file):
            with self.assertRaises(ValueError) as ctx:
                package_distributable.build_package(version_tag="v1.0.0", output_dir=self.output_dir)
            self.assertIn("unexpected entries", str(ctx.exception))

        self.assertEqual(dest_zip.read_bytes(), original_bytes)
        leftovers = [p.name for p in self.output_dir.iterdir() if p.name.startswith(".collector-build-")]
        self.assertEqual(leftovers, [])

    def test_replacement_failure_preserves_destination_and_cleans_temporary_directory(self):
        """If os.replace fails, destination remains intact and temporary directory is cleanly removed."""
        dest_zip = self.output_dir / "antigravity-limits-collector-windows-v1.0.0.zip"
        original_bytes = b"PRESERVED_DESTINATION_BEFORE_REPLACE_FAILURE"
        dest_zip.write_bytes(original_bytes)

        with patch.object(package_distributable, "EMBED_ZIP", self.synthetic_embed_zip), \
             patch.object(package_distributable, "EXPECTED_EMBED_SHA256", self.synthetic_hash), \
             patch("os.replace", side_effect=PermissionError("Simulated locked destination")):
            with self.assertRaises(PermissionError):
                package_distributable.build_package(version_tag="v1.0.0", output_dir=self.output_dir)

        self.assertEqual(dest_zip.read_bytes(), original_bytes)
        leftovers = [p.name for p in self.output_dir.iterdir() if p.name.startswith(".collector-build-")]
        self.assertEqual(leftovers, [], "Temporary build directory was not cleaned up on os.replace failure!")

    def test_two_part_version_tag_accepted(self):
        """Release tags in vMAJOR.MINOR form (e.g. v1.0) must be accepted."""
        with patch.object(package_distributable, "EMBED_ZIP", self.synthetic_embed_zip), \
             patch.object(package_distributable, "EXPECTED_EMBED_SHA256", self.synthetic_hash):
            zip_path = package_distributable.build_package(version_tag="v1.0", output_dir=self.output_dir)
        self.assertTrue(zip_path.exists())
        self.assertEqual(zip_path.name, "antigravity-limits-collector-windows-v1.0.zip")


if __name__ == "__main__":
    unittest.main()
