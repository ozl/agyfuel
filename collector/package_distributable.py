# ==============================================================================
# Antigravity Limits — Distributable Collector Packager
# ==============================================================================
# Packages the collector along with the embeddable Python 3.12 runtime into
# build/artifacts_staging/antigravity-limits-collector-windows-v1.0.0.zip
# ==============================================================================

import os
import sys
import shutil
import zipfile
import hashlib
import tempfile
import json
import re
from pathlib import Path

import argparse

ROOT_DIR = Path(__file__).resolve().parent.parent
COLLECTOR_DIR = ROOT_DIR / "collector"
DOCS_DIR = ROOT_DIR / "docs"
STAGING_BASE = ROOT_DIR / "build" / "artifacts_staging"
EMBED_ZIP = COLLECTOR_DIR / "python-3.12.10-embed-amd64.zip"

EXPECTED_EMBED_SHA256 = "4acbed6dd1c744b0376e3b1cf57ce906f9dc9e95e68824584c8099a63025a3c3"
VERSION_TAG_PATTERN = re.compile(r"v\d+\.\d+(?:\.\d+)?(?:-[A-Za-z0-9]+(?:[.-][A-Za-z0-9]+)*)?")
DETERMINISTIC_ZIP_TIMESTAMP = (2020, 1, 1, 0, 0, 0)


def write_deterministic_file(archive: zipfile.ZipFile, source: Path, archive_name: str) -> None:
    """Write stable ZIP metadata so identical inputs produce identical package bytes."""
    info = zipfile.ZipInfo(filename=archive_name, date_time=DETERMINISTIC_ZIP_TIMESTAMP)
    info.compress_type = zipfile.ZIP_DEFLATED
    info.create_system = 3
    info.external_attr = 0o100644 << 16
    archive.writestr(info, source.read_bytes())

def validate_version_tag(version_tag: str) -> None:
    if not isinstance(version_tag, str) or not VERSION_TAG_PATTERN.fullmatch(version_tag):
        raise ValueError(
            f"Invalid version tag: {version_tag!r}. Must match 'vMAJOR.MINOR' or 'vMAJOR.MINOR.PATCH' (e.g. 'v1.0')."
        )

def build_package(version_tag: str = "v1.0.0", output_dir: Path | str | None = None) -> Path:
    validate_version_tag(version_tag)

    target_output_dir = Path(output_dir).resolve() if output_dir else STAGING_BASE
    target_output_dir.mkdir(parents=True, exist_ok=True)
    out_zip_name = f"antigravity-limits-collector-windows-{version_tag}.zip"
    destination_zip = target_output_dir / out_zip_name

    print(f"[*] Building bundled runtime collector package for {version_tag} into {target_output_dir}...")
    
    if not EMBED_ZIP.exists():
        raise FileNotFoundError(f"Embeddable Python runtime zip missing at {EMBED_ZIP}")

    # Provenance verification of embeddable runtime zip
    actual_embed_sha256 = hashlib.sha256(EMBED_ZIP.read_bytes()).hexdigest().lower()
    if actual_embed_sha256 != EXPECTED_EMBED_SHA256:
        raise ValueError(
            f"Provenance verification failed for {EMBED_ZIP.name}!\n"
            f"Expected: {EXPECTED_EMBED_SHA256}\n"
            f"Actual:   {actual_embed_sha256}"
        )
    print(f"[+] Runtime provenance verified: {EMBED_ZIP.name} ({actual_embed_sha256})")

    # Use an isolated temporary directory beneath target_output_dir to ensure atomic os.replace on same filesystem
    with tempfile.TemporaryDirectory(prefix=".collector-build-", dir=target_output_dir) as temporary:
        temporary_root = Path(temporary)
        temp_stage = temporary_root / "collector_stage"
        candidate_zip = temporary_root / out_zip_name

        collector_root = temp_stage / "collector"
        runtime_dir = collector_root / "runtime"
        docs_dir = collector_root / "docs"

        runtime_dir.mkdir(parents=True, exist_ok=True)
        docs_dir.mkdir(parents=True, exist_ok=True)

        # 1. Extract official embeddable Python runtime
        print("[*] Extracting Python embeddable runtime to collector/runtime/...")
        with zipfile.ZipFile(EMBED_ZIP, "r") as z:
            z.extractall(runtime_dir)

        # The runtime searches only what python312._pth lists. ".." is the collector folder, which
        # holds the collector's own modules. The file keeps the runtime isolated otherwise.
        path_file = runtime_dir / "python312._pth"
        content = path_file.read_bytes()
        if not content.endswith(b"\n"):
            content += b"\r\n"
        path_file.write_bytes(content + b"..\r\n")

        # 2. Copy collector scripts and launcher files
        core_files = [
            "antigravity_collector.py",
            "agy_statusline_history.py",
            "LimitsCollectorControl.vbs",
            "LimitsCollectorSetup.bat",
            "run_collector.bat",
            "LaunchHiddenCollector.vbs",
            "start_and_verify_collector.ps1",
            "ManageWindowsCollectorTask.ps1"
            ,"query_process_command_line.ps1"
        ]

        for f in core_files:
            src = COLLECTOR_DIR / f
            if not src.exists():
                raise FileNotFoundError(f"Required collector file missing: {src}")
            shutil.copy2(src, collector_root / f)

        # 3. Copy documentation and licenses
        shutil.copy2(ROOT_DIR / "LICENSE", collector_root / "LICENSE")
        shutil.copy2(ROOT_DIR / "README.md", collector_root / "README.md")
        shutil.copy2(DOCS_DIR / "USER_MANUAL.md", docs_dir / "USER_MANUAL.md")

        # 4. Emit durable package manifest
        package_manifest = {
            "packageName": "antigravity-limits-collector-windows",
            "version": version_tag,
            "runtimeType": "python-embeddable",
            "bundledRuntimePath": "runtime/pythonw.exe",
            "entrypoint": "antigravity_collector.py"
        }
        manifest_path = collector_root / "package_manifest.json"
        manifest_path.write_text(json.dumps(package_manifest, indent=2) + "\n", encoding="utf-8")

        # 5. Create candidate ZIP package inside the isolated temporary root
        print(f"[*] Compressing candidate archive into {candidate_zip}...")
        with zipfile.ZipFile(candidate_zip, "w", zipfile.ZIP_DEFLATED) as z_out:
            for root, directories, files in os.walk(collector_root):
                directories.sort()
                for file in sorted(files):
                    file_path = Path(root) / file
                    archive_arcname = file_path.relative_to(temp_stage).as_posix()
                    write_deterministic_file(z_out, file_path, archive_arcname)

        # 6. Verify integrity (CRCs, headers, readability)
        print(f"[*] Testing integrity and inventory of candidate archive...")
        with zipfile.ZipFile(candidate_zip, "r") as archive:
            bad_entry = archive.testzip()
            if bad_entry is not None:
                raise ValueError(f"Corrupt archive entry detected in candidate zip: {bad_entry}")

            # Derive exact expected entries from runtime archive plus mapped first-party files
            with zipfile.ZipFile(EMBED_ZIP, "r") as embed_z:
                expected_runtime_entries = {f"collector/runtime/{name}" for name in embed_z.namelist() if not name.endswith("/")}

            first_party_entries = {
                "collector/antigravity_collector.py",
                "collector/agy_statusline_history.py",
                "collector/LimitsCollectorControl.vbs",
                "collector/LimitsCollectorSetup.bat",
                "collector/run_collector.bat",
                "collector/LaunchHiddenCollector.vbs",
                "collector/start_and_verify_collector.ps1",
                "collector/ManageWindowsCollectorTask.ps1",
                "collector/query_process_command_line.ps1",
                "collector/package_manifest.json",
                "collector/LICENSE",
                "collector/README.md",
                "collector/docs/USER_MANUAL.md",
            }

            expected_entries = sorted(expected_runtime_entries | first_party_entries)
            actual_entries = sorted([name for name in archive.namelist() if not name.endswith("/")])

            if len(actual_entries) != len(set(actual_entries)):
                raise ValueError("Candidate archive contains duplicate entries!")

            missing_entries = set(expected_entries) - set(actual_entries)
            if missing_entries:
                raise ValueError(f"Candidate archive missing expected entries: {sorted(missing_entries)}")

            unexpected_entries = set(actual_entries) - set(expected_entries)
            if unexpected_entries:
                raise ValueError(f"Candidate archive contains unexpected entries: {sorted(unexpected_entries)}")

        # 6. Calculate candidate hash and size BEFORE replacing destination
        candidate_sha256 = hashlib.sha256(candidate_zip.read_bytes()).hexdigest()
        candidate_size = candidate_zip.stat().st_size

        # 7. Atomic replacement: move candidate_zip to destination_zip
        os.replace(candidate_zip, destination_zip)

    # Report captured candidate values
    print(f"[+] Successfully built: {destination_zip}")
    print(f"[+] Package SHA-256   : {candidate_sha256}")
    print(f"[+] Package Size      : {candidate_size:,} bytes")

    return destination_zip

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Package the Antigravity Limits Collector distribution.")
    parser.add_argument("--version-tag", default="v1.0.0", help="Version tag for the package (default: v1.0.0)")
    parser.add_argument("--output-dir", default=None, help="Custom output directory for the packaged zip")
    args = parser.parse_args()
    build_package(version_tag=args.version_tag, output_dir=args.output_dir)
