# ===============================================================================
# Antigravity Limits — Package Isolation & Acceptance Verification Suite
# ===============================================================================
# Verifies the extracted distributable package under strict isolation:
# 1. Stripped PATH (no system Python, PYTHONHOME/PYTHONPATH cleared, isolated APPDATA).
# 2. Real shipped launcher reuse flow (preserves existing PID, returns exit 0).
# 3. Real shipped launcher unverified listener conflict (fails closed, listener untouched).
# 4. Real shipped launcher missing bundled runtime fails closed (no fallback).
# 5. Unicode & spaced paths execution via shipped launcher.
# 6. Repair/reinstall credential preservation and authenticated operation via launcher.
# 7. Uninstall credential preservation vs clean uninstall purge.
# ===============================================================================

import datetime, uuid
import ctypes
import ctypes.wintypes
from contextlib import contextmanager
from pathlib import Path
import os, sys, time, json, zipfile, tempfile, shutil, hashlib
import socket, subprocess

_PROCESS_SYNCHRONIZE = 0x00100000
_PROCESS_TERMINATE = 0x0001
_TH32CS_SNAPPROCESS = 0x00000002
_WAIT_OBJECT_0 = 0
_WAIT_TIMEOUT = 258
_INVALID_HANDLE_VALUE = ctypes.c_void_p(-1).value
_ULONG_PTR = ctypes.c_size_t


class _PROCESSENTRY32W(ctypes.Structure):
    _fields_ = [
        ("dwSize", ctypes.wintypes.DWORD),
        ("cntUsage", ctypes.wintypes.DWORD),
        ("th32ProcessID", ctypes.wintypes.DWORD),
        ("th32DefaultHeapID", _ULONG_PTR),
        ("th32ModuleID", ctypes.wintypes.DWORD),
        ("cntThreads", ctypes.wintypes.DWORD),
        ("th32ParentProcessID", ctypes.wintypes.DWORD),
        ("pcPriClassBase", ctypes.wintypes.LONG),
        ("dwFlags", ctypes.wintypes.DWORD),
        ("szExeFile", ctypes.wintypes.WCHAR * 260),
    ]


class SpawnedProcessTree:
    """Track and reap only descendants observed beneath one test launcher PID."""

    def __init__(self, root_process):
        if os.name != "nt":
            raise RuntimeError("Packaged process-tree tests require Windows")
        self.root_process = root_process
        self.root_pid = int(root_process.pid)
        self._kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
        self._kernel32.CreateToolhelp32Snapshot.argtypes = [
            ctypes.wintypes.DWORD, ctypes.wintypes.DWORD
        ]
        self._kernel32.CreateToolhelp32Snapshot.restype = ctypes.wintypes.HANDLE
        self._kernel32.Process32FirstW.argtypes = [
            ctypes.wintypes.HANDLE, ctypes.POINTER(_PROCESSENTRY32W)
        ]
        self._kernel32.Process32FirstW.restype = ctypes.wintypes.BOOL
        self._kernel32.Process32NextW.argtypes = [
            ctypes.wintypes.HANDLE, ctypes.POINTER(_PROCESSENTRY32W)
        ]
        self._kernel32.Process32NextW.restype = ctypes.wintypes.BOOL
        self._kernel32.OpenProcess.argtypes = [
            ctypes.wintypes.DWORD, ctypes.wintypes.BOOL, ctypes.wintypes.DWORD
        ]
        self._kernel32.OpenProcess.restype = ctypes.wintypes.HANDLE
        self._kernel32.WaitForSingleObject.argtypes = [
            ctypes.wintypes.HANDLE, ctypes.wintypes.DWORD
        ]
        self._kernel32.WaitForSingleObject.restype = ctypes.wintypes.DWORD
        self._kernel32.TerminateProcess.argtypes = [
            ctypes.wintypes.HANDLE, ctypes.wintypes.UINT
        ]
        self._kernel32.TerminateProcess.restype = ctypes.wintypes.BOOL
        self._kernel32.CloseHandle.argtypes = [ctypes.wintypes.HANDLE]
        self._kernel32.CloseHandle.restype = ctypes.wintypes.BOOL
        self._handles = {}
        self._depth = {}
        self._capture_error = None

    def _snapshot_parent_map(self):
        snapshot = self._kernel32.CreateToolhelp32Snapshot(
            _TH32CS_SNAPPROCESS, 0
        )
        if snapshot == _INVALID_HANDLE_VALUE:
            raise ctypes.WinError(ctypes.get_last_error())
        parent_by_pid = {}
        try:
            entry = _PROCESSENTRY32W()
            entry.dwSize = ctypes.sizeof(entry)
            ok = self._kernel32.Process32FirstW(
                snapshot, ctypes.byref(entry)
            )
            while ok:
                parent_by_pid[int(entry.th32ProcessID)] = int(
                    entry.th32ParentProcessID
                )
                ok = self._kernel32.Process32NextW(
                    snapshot, ctypes.byref(entry)
                )
        finally:
            self._kernel32.CloseHandle(snapshot)
        return parent_by_pid

    def observe(self):
        """Open wait/terminate handles for the launcher's currently live tree."""
        parent_by_pid = self._snapshot_parent_map()
        known_depth = {self.root_pid: 0, **self._depth}
        changed = True
        while changed:
            changed = False
            for pid, parent_pid in parent_by_pid.items():
                if pid in known_depth or parent_pid not in known_depth:
                    continue
                depth = known_depth[parent_pid] + 1
                known_depth[pid] = depth
                changed = True
                if pid in self._handles:
                    continue
                handle = self._kernel32.OpenProcess(
                    _PROCESS_SYNCHRONIZE | _PROCESS_TERMINATE,
                    False,
                    pid,
                )
                if not handle:
                    error = ctypes.get_last_error()
                    if error == 87:  # PID exited between snapshot and OpenProcess.
                        continue
                    self._capture_error = error
                    raise ctypes.WinError(error)
                self._handles[pid] = handle
                self._depth[pid] = depth

    def add_verified_pid(self, pid):
        """Track the collector PID read from this test's isolated lock file."""
        pid = int(pid)
        if pid <= 0 or pid == self.root_pid or pid in self._handles:
            return
        handle = self._kernel32.OpenProcess(
            _PROCESS_SYNCHRONIZE | _PROCESS_TERMINATE, False, pid
        )
        if not handle:
            error = ctypes.get_last_error()
            if error == 87:
                return
            raise ctypes.WinError(error)
        self._handles[pid] = handle
        self._depth[pid] = 1
        self.observe()

    def _is_signaled(self, handle):
        return self._kernel32.WaitForSingleObject(handle, 0) == _WAIT_OBJECT_0

    def finish(self, timeout_seconds=15):
        """Terminate any remaining captured descendants, then wait for every PID."""
        for pid, handle in sorted(
            self._handles.items(),
            key=lambda item: self._depth.get(item[0], 0),
            reverse=True,
        ):
            if self._is_signaled(handle):
                continue
            if not self._kernel32.TerminateProcess(handle, 1):
                error = ctypes.get_last_error()
                if not self._is_signaled(handle):
                    raise ctypes.WinError(error)
        timeout_ms = int(timeout_seconds * 1000)
        still_running = []
        for pid, handle in self._handles.items():
            if self._kernel32.WaitForSingleObject(handle, timeout_ms) != _WAIT_OBJECT_0:
                still_running.append(pid)
        if self.root_process.poll() is None:
            self.root_process.wait(timeout=timeout_seconds)
        if still_running:
            raise AssertionError(
                "Spawned process tree did not exit; refusing temporary-tree deletion"
            )

    def close(self):
        for handle in self._handles.values():
            self._kernel32.CloseHandle(handle)
        self._handles.clear()


@contextmanager
def isolated_package_tempdir():
    """Delete an isolated package tree only after owned launcher trees exit."""
    root = Path(tempfile.mkdtemp())
    process_trees = []
    try:
        yield root, process_trees
    finally:
        try:
            for tree in process_trees:
                tree.finish()
            delays = (0.0, 0.1, 0.25, 0.5, 1.0, 2.0, 4.0, 8.0, 16.0)
            for attempt, delay in enumerate(delays):
                if delay:
                    time.sleep(delay)
                try:
                    if root.exists():
                        shutil.rmtree(root)
                    break
                except OSError as exc:
                    if getattr(exc, "winerror", None) not in (5, 32):
                        raise
                    if any(
                        tree.root_process.poll() is None
                        or any(
                            not tree._is_signaled(handle)
                            for handle in tree._handles.values()
                        )
                        for tree in process_trees
                    ):
                        raise AssertionError(
                            "Refusing cleanup retry before all spawned PIDs exit"
                        ) from exc
                    if attempt == len(delays) - 1:
                        raise
        finally:
            for tree in process_trees:
                tree.close()

# Real LOCALAPPDATA for safety checks
REAL_LOCALAPPDATA = Path(os.getenv("LOCALAPPDATA", "")).resolve()

def assert_isolated_storage(env, test_root):
    isolated = Path(env["LOCALAPPDATA"]).resolve()
    expected = (Path(test_root) / "localappdata").resolve()
    assert isolated == expected, "Isolated LOCALAPPDATA does not match expected test root"
    assert isolated != REAL_LOCALAPPDATA, "Isolated LOCALAPPDATA equals real LOCALAPPDATA"
    assert str(isolated).casefold().startswith(str(Path(test_root).resolve()).casefold()), "Isolated path not under test root"


# Timeout for launcher subprocess
# The launcher readiness loop allows up to 12 status probes, each with a
# 3-second process wait plus a 500ms interval; keep the harness bound above it.
LAUNCHER_TIMEOUT_SECONDS = 60

# Evidence base directory (must exist before RUN_DIR)
EVIDENCE_DIR = Path(__file__).resolve().parent.parent / "evidence" / "2026-09-04_public_readiness" / "test_reports"

# Unique run identifier and directories
RUN_ID = datetime.datetime.now(datetime.UTC).strftime("%Y%m%dT%H%M%S") + "_" + uuid.uuid4().hex[:8]
RUN_DIR = EVIDENCE_DIR / RUN_ID
RUN_DIR.mkdir(parents=True, exist_ok=True)
LOG_FILE = RUN_DIR / "package_isolation_test.log"

# Set trace dir env
os.environ["ANTIGRAVITY_TEST_TRACE_DIR"] = str(RUN_DIR / "traces")

# Argument parser for selective test execution
import argparse
parser = argparse.ArgumentParser()
parser.add_argument("--test", type=int, choices=range(1,8), help="Run only specified test (1-7)")
args, unknown = parser.parse_known_args()
SELECTED_TEST = args.test

# Paths for zip and root
ROOT_DIR = Path(__file__).resolve().parent.parent
ZIP_PATH = Path(os.getenv("ANTIGRAVITY_TEST_PACKAGE", "")) if os.getenv("ANTIGRAVITY_TEST_PACKAGE") else ROOT_DIR / "build" / "artifacts_staging" / "antigravity-limits-collector-windows-v1.0.zip"

def log(msg: str):
    try:
        print(msg)
    except UnicodeEncodeError:
        print(msg.encode(sys.stdout.encoding or "ascii", errors="replace").decode(sys.stdout.encoding or "ascii"))
    with open(LOG_FILE, "a", encoding="utf-8") as f:
        f.write(msg + "\n")

def make_isolated_env(td: Path) -> dict:
    env = {
        "SystemRoot": os.environ.get("SystemRoot", r"C:\Windows"),
        "PATH": (
            r"C:\Windows\System32;"
            r"C:\Windows;"
            r"C:\Windows\System32\WindowsPowerShell\v1.0"
        ),
        "LOCALAPPDATA": str(td / "localappdata"),
        "APPDATA": str(td / "appdata"),
        "TEMP": str(td / "temp"),
        "TMP": str(td / "temp"),
    }
    for k in ["PYTHONHOME", "PYTHONPATH", "PYTHONSTARTUP"]:
        env.pop(k, None)
    os.makedirs(env["LOCALAPPDATA"], exist_ok=True)
    os.makedirs(env["APPDATA"], exist_ok=True)
    os.makedirs(env["TEMP"], exist_ok=True)
    return env

def run_launcher(cmd, env, label, process_trees, collector_lock_path=None):
    invocation_dir = RUN_DIR / label
    invocation_dir.mkdir(parents=True, exist_ok=False)

    trace_dir = invocation_dir / "traces"
    trace_dir.mkdir(parents=True, exist_ok=False)

    child_env = env.copy()
    child_env["ANTIGRAVITY_TEST_TRACE_DIR"] = str(
        trace_dir
    )

    stdout_path = invocation_dir / "stdout.log"
    stderr_path = invocation_dir / "stderr.log"

    with stdout_path.open("w", encoding="utf-8") as stdout_file, \
         stderr_path.open("w", encoding="utf-8") as stderr_file:
        process = subprocess.Popen(
            cmd,
            stdin=subprocess.DEVNULL,
            stdout=stdout_file,
            stderr=stderr_file,
            env=child_env,
            creationflags=getattr(
                subprocess,
                "CREATE_NO_WINDOW",
                0,
            ),
        )
        process_tree = SpawnedProcessTree(process)
        process_trees.append(process_tree)
        try:
            return_code = process.wait(timeout=LAUNCHER_TIMEOUT_SECONDS)
        except subprocess.TimeoutExpired as timeout_error:
            if collector_lock_path and Path(collector_lock_path).is_file():
                try:
                    lock_data = json.loads(
                        Path(collector_lock_path).read_text(encoding="utf-8")
                    )
                    process_tree.add_verified_pid(int(lock_data["pid"]))
                except (OSError, ValueError, KeyError, json.JSONDecodeError):
                    pass
            process_tree.observe()
            if process.poll() is None:
                process.terminate()
                process.wait(timeout=5)
            process_tree.finish()
            trace_stages = []
            trace_file = trace_dir / "powershell_trace.jsonl"
            if trace_file.is_file():
                try:
                    for line in trace_file.read_text(encoding="utf-8").splitlines()[-32:]:
                        record = json.loads(line)
                        stage = record.get("stage")
                        if isinstance(stage, str):
                            trace_stages.append(stage)
                except (OSError, ValueError, json.JSONDecodeError):
                    trace_stages.append("trace_unreadable")
            if trace_stages:
                log(
                    f"{label}: timeout trace "
                    f"ps={','.join(trace_stages)}"
                )
                timeout_error.args = (f"{timeout_error}{detail}",)
            raise

        if collector_lock_path and Path(collector_lock_path).is_file():
            try:
                lock_data = json.loads(
                    Path(collector_lock_path).read_text(encoding="utf-8")
                )
                process_tree.add_verified_pid(int(lock_data["pid"]))
            except (OSError, ValueError, KeyError, json.JSONDecodeError):
                pass

    completed = subprocess.CompletedProcess(cmd, return_code)
    completed.spawned_process_tree = process_tree
    return completed

def reserve_free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.bind(("127.0.0.1", 0))
        return int(s.getsockname()[1])

def stop_isolated_test_collector(
    *,
    bundled_python: Path,
    collector_script: Path,
    env: dict,
    expected_port: int,
    expected_test_root: Path,
):
    if expected_port == 8765:
        raise AssertionError(
            "Refusing test cleanup on operator port 8765"
        )

    assert_isolated_storage(env, expected_test_root)

    script_path = Path(collector_script).resolve()
    runtime_path = Path(bundled_python).resolve()
    root_path = Path(expected_test_root).resolve()

    root_text = str(root_path).casefold()
    if not str(script_path).casefold().startswith(root_text):
        raise AssertionError(
            "Refusing cleanup: collector is outside test root"
        )
    if not str(runtime_path).casefold().startswith(root_text):
        raise AssertionError(
            "Refusing cleanup: runtime is outside test root"
        )

    result = subprocess.run(
        [
            str(runtime_path),
            str(script_path),
            "--stop",
            "--port",
            str(expected_port),
        ],
        env=env,
        stdin=subprocess.DEVNULL,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
        timeout=10,
        check=False,
    )

    if result.returncode != 0:
        raise AssertionError(
            "Isolated production shutdown failed; "
            "target was left untouched"
        )

    assert_port_has_no_listener(expected_port)
def assert_port_has_no_listener(port: int):
    check = subprocess.run([
        "powershell.exe", "-Command",
        f"Get-NetTCPConnection -LocalAddress 127.0.0.1 -LocalPort {port} -State Listen -ErrorAction SilentlyContinue"
    ], capture_output=True, text=True)
    if check.stdout.strip():
        raise AssertionError(f"Port {port} still has a listener after cleanup")



def verify_packaged_source_parity():
    with zipfile.ZipFile(ZIP_PATH) as package:
        for filename in (
            "LaunchHiddenCollector.bat",
            "LimitsCollectorSetup.bat",
            "LimitsCollectorControl.bat",
            "LimitsCollectorControl.ps1",
            "ManageWindowsCollectorTask.ps1",
            "start_and_verify_collector.ps1",
            "antigravity_collector.py",
        ):
            packaged = package.read(
                f"collector/{filename}"
            )
            current = (
                ROOT_DIR / "collector" / filename
            ).read_bytes()

            assert packaged == current, (
                f"Packaged source is stale: {filename}"
            )

    log("PACKAGED_SOURCE_PARITY: PASS")


def launcher_command(path: Path, port: int) -> list[str]:
    return ["cmd.exe", "/d", "/c", "call", str(path), "-Port", str(port)]


def launcher_failure_reason(extract_dir: Path) -> str:
    evidence = extract_dir / "evidence" / "collector_readiness_evidence.json"
    assert evidence.is_file(), "Launcher did not reach the readiness script"
    report = json.loads(evidence.read_text(encoding="utf-8-sig"))
    assert report["verified"] is False
    return report["failure_reason"]


def test_launcher_reuse():
    with isolated_package_tempdir() as (test_root, process_trees):
        extract_dir = test_root / "dist"

        with zipfile.ZipFile(ZIP_PATH) as package:
            package.extractall(extract_dir)

        collector_dir = extract_dir / "collector"
        bundled_python = (
            collector_dir / "runtime" / "python.exe"
        )
        collector_script = (
            collector_dir / "antigravity_collector.py"
        )
        launcher_path = (
            collector_dir / "LaunchHiddenCollector.bat"
        )

        test_port = reserve_free_port()
        assert test_port != 8765

        env = make_isolated_env(test_root)
        assert_isolated_storage(env, test_root)

        command = launcher_command(launcher_path, test_port)

        lock_path = (
            Path(env["LOCALAPPDATA"])
            / "AntigravityLimits"
            / "collector.lock"
        )

        running_pid = None
        try:
            first = run_launcher(
                command,
                env,
                "test2_first",
                process_trees,
                lock_path,
            )
            assert first.returncode == 0
            assert lock_path.is_file()

            first_lock = json.loads(
                lock_path.read_text(encoding="utf-8")
            )
            running_pid = int(first_lock["pid"])
            first.spawned_process_tree.add_verified_pid(running_pid)

            reuse = run_launcher(
                command,
                env,
                "test2_reuse",
                process_trees,
                lock_path,
            )
            assert reuse.returncode == 0
            assert lock_path.is_file()

            second_lock = json.loads(
                lock_path.read_text(encoding="utf-8")
            )
            reused_pid = int(second_lock["pid"])

            assert reused_pid == running_pid
            log(f"FIRST_PID={running_pid}")
            log(f"REUSED_PID={reused_pid}")
        finally:
            # A timed-out launcher may create the lock before
            # Python receives its result. Re-read only the isolated lock.
            if lock_path.is_file():
                stop_isolated_test_collector(
                    bundled_python=bundled_python,
                    collector_script=collector_script,
                    env=env,
                    expected_port=test_port,
                    expected_test_root=test_root,
                )

            assert_port_has_no_listener(test_port)



def test_bundled_runtime_execution():
    with tempfile.TemporaryDirectory() as td:
        extract_dir = Path(td) / "dist"
        with zipfile.ZipFile(ZIP_PATH) as z:
            z.extractall(extract_dir)
        collector_dir = extract_dir / "collector"
        bundled_py = collector_dir / "runtime" / "python.exe"
        assert bundled_py.exists(), "Bundled python.exe missing"
        env = make_isolated_env(Path(td))
        assert_isolated_storage(env, Path(td))
        probe = "import sys; print(f'ISOLATED_OK: Python {sys.version_info[0]}.{sys.version_info[1]}.{sys.version_info[2]}')"
        res = subprocess.run([str(bundled_py), "-c", probe], capture_output=True, text=True, env=env, timeout=10)
        log(f"Stdout: {res.stdout.strip()}")
        assert res.returncode == 0 and "ISOLATED_OK: Python 3.12" in res.stdout, f"Runtime failed rc={res.returncode}, err={res.stderr}"


def test_listener_conflict_fail_closed():
    with isolated_package_tempdir() as (test_root, process_trees):
        extract_dir = test_root / "dist"
        with zipfile.ZipFile(ZIP_PATH) as z:
            z.extractall(extract_dir)
        collector_dir = extract_dir / "collector"
        test_port = reserve_free_port()
        sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        sock.bind(("127.0.0.1", test_port))
        sock.listen(1)
        env = make_isolated_env(test_root)
        assert_isolated_storage(env, test_root)
        launcher_path = collector_dir / "LaunchHiddenCollector.bat"
        cmd = launcher_command(launcher_path, test_port)
        try:
            res = run_launcher(cmd, env, "test3_conflict", process_trees)
            log(f"Conflict exit: {res.returncode}")
            assert res.returncode != 0, "Launcher did not fail closed on conflict"
            assert "occupied but no verified collector lock" in launcher_failure_reason(extract_dir).lower()
            test_sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
            conn = test_sock.connect_ex(("127.0.0.1", test_port))
            test_sock.close()
            assert conn == 0, "Listener terminated unexpectedly"
        finally:
            sock.close()
            assert_port_has_no_listener(test_port)


def test_missing_runtime_refuses_fallback():
    with isolated_package_tempdir() as (test_root, process_trees):
        extract_dir = test_root / "dist"
        with zipfile.ZipFile(ZIP_PATH) as z:
            z.extractall(extract_dir)
        collector_dir = extract_dir / "collector"
        shutil.rmtree(collector_dir / "runtime")

        env = make_isolated_env(test_root)
        assert_isolated_storage(env, test_root)

        persisted_pythonw = Path(sys.executable).with_name("pythonw.exe")
        assert persisted_pythonw.is_file(), persisted_pythonw

        storage = Path(env["LOCALAPPDATA"]) / "AntigravityLimits"
        storage.mkdir(parents=True, exist_ok=True)
        (storage / "python_interpreter.txt").write_text(
            str(persisted_pythonw),
            encoding="utf-8",
        )

        test_port = reserve_free_port()
        launcher_path = collector_dir / "LaunchHiddenCollector.bat"
        cmd = launcher_command(launcher_path, test_port)
        res = run_launcher(cmd, env, "test4_missing", process_trees)
        log(f"Missing runtime exit: {res.returncode}")
        assert res.returncode != 0, "Launcher did not fail closed when runtime missing"
        assert "runtime" in launcher_failure_reason(extract_dir).lower()
        assert_port_has_no_listener(test_port)


def test_unicode_and_spaced_path_execution():
    with isolated_package_tempdir() as (test_root, process_trees):
        unicode_dir = test_root / "Antigravity Limits v1.0 測試"
        with zipfile.ZipFile(ZIP_PATH) as z:
            z.extractall(unicode_dir)
        collector_dir = unicode_dir / "collector"
        launcher_path = collector_dir / "LaunchHiddenCollector.bat"
        test_port = reserve_free_port()
        env = make_isolated_env(test_root)
        assert_isolated_storage(env, test_root)
        cmd = launcher_command(launcher_path, test_port)
        running_pid = None
        isolated_lock = Path(env["LOCALAPPDATA"]) / "AntigravityLimits" / "collector.lock"
        try:
            res = run_launcher(
                cmd, env, "test5_unicode", process_trees, isolated_lock
            )
            log(f"Unicode launch exit: {res.returncode}")
            assert res.returncode == 0, "Unicode launch failed"
            lock = isolated_lock
            assert lock.exists(), "Lock missing after unicode launch"
            lock_data = json.loads(lock.read_text(encoding="utf-8"))
            running_pid = int(lock_data.get("pid"))
            res.spawned_process_tree.add_verified_pid(running_pid)
            log(f"Unicode PID: {running_pid}")
        finally:
            if not running_pid and isolated_lock.is_file():
                try:
                    running_pid = int(json.loads(isolated_lock.read_text(encoding="utf-8")).get("pid", 0))
                except Exception:
                    pass
            if running_pid:
                stop_isolated_test_collector(
                    bundled_python=collector_dir / "runtime" / "python.exe",
                    collector_script=collector_dir / "antigravity_collector.py",
                    env=env,
                    expected_port=test_port,
                    expected_test_root=test_root,
                )
            assert_port_has_no_listener(test_port)


def test_repair_reinstall_credential_preservation():
    with isolated_package_tempdir() as (test_root, process_trees):
        install_dir = test_root / "app"
        with zipfile.ZipFile(ZIP_PATH) as z:
            z.extractall(install_dir)
        collector_dir = install_dir / "collector"
        bundled_py = collector_dir / "runtime" / "python.exe"
        script_py = collector_dir / "antigravity_collector.py"
        env = make_isolated_env(test_root)
        assert_isolated_storage(env, test_root)
        storage = Path(env["LOCALAPPDATA"]) / "AntigravityLimits"
        storage.mkdir(parents=True, exist_ok=True)
        test_port = reserve_free_port()

        # Create real isolated DPAPI token
        create_result = subprocess.run(
            [
                str(bundled_py),
                "-c",
                (
                    "import sys;"
                    f"sys.path.insert(0, {str(collector_dir)!r});"
                    "import antigravity_collector as c;"
                    "c.get_or_create_bridge_token();"
                    "print('REAL_DPAPI_CREATED')"
                ),
            ],
            cwd=collector_dir,
            env=env,
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=30,
            check=True,
        )
        assert create_result.stdout.strip() == "REAL_DPAPI_CREATED"

        sec_file = storage / "bridge.sec"
        assert sec_file.is_file()
        before_hash = hashlib.sha256(sec_file.read_bytes()).hexdigest()

        # Reinstall / upgrade (re-extract over same dir)
        with zipfile.ZipFile(ZIP_PATH) as z:
            z.extractall(install_dir)
        after_hash = hashlib.sha256(sec_file.read_bytes()).hexdigest()
        assert after_hash == before_hash, "bridge.sec altered after reinstall"

        # Launch via the Windows launcher
        launcher_path = collector_dir / "LaunchHiddenCollector.bat"
        cmd = launcher_command(launcher_path, test_port)
        running_pid = None
        isolated_lock = Path(env["LOCALAPPDATA"]) / "AntigravityLimits" / "collector.lock"
        try:
            launch_res = run_launcher(
                cmd, env, "test6_launch", process_trees, isolated_lock
            )
            log(f"Launch exit: {launch_res.returncode}")
            assert launch_res.returncode == 0, "VBS launch failed for repair/reinstall test"
            lock = isolated_lock
            lock_data = json.loads(lock.read_text(encoding="utf-8"))
            running_pid = int(lock_data.get("pid"))
            launch_res.spawned_process_tree.add_verified_pid(running_pid)
            time.sleep(2)
            # Keep this valid even if a Windows launcher or diagnostic renderer
            # normalizes line breaks. Compound statements such as ``with`` cannot
            # legally follow a semicolon in Python's ``-c`` input.
            probe_code = ";".join([
                "import sys",
                f"sys.path.insert(0, {str(collector_dir)!r})",
                "import urllib.request, antigravity_collector",
                "token=antigravity_collector.get_or_create_bridge_token()",
                f"req=urllib.request.Request('http://127.0.0.1:{test_port}/quota', headers={{'Authorization': f'Bearer {{token}}'}})",
                "resp=urllib.request.urlopen(req, timeout=5)",
                "status=resp.status",
                "resp.close()",
                "print(f'AUTHENTICATED_HTTP_{status}')",
            ])
            probe_res = subprocess.run(
                [str(bundled_py), "-c", probe_code],
                cwd=collector_dir,
                capture_output=True,
                text=True,
                env=env,
                timeout=10,
            )
            log(f"Probe stdout: {probe_res.stdout.strip()}")
            if probe_res.stderr.strip():
                log(f"Probe stderr: {probe_res.stderr.strip()}")
            assert probe_res.returncode == 0 and "AUTHENTICATED_HTTP_200" in probe_res.stdout, f"Probe failed rc={probe_res.returncode}"

            # Uninstall preserving creds
            subprocess.run([str(bundled_py), str(script_py), "--uninstall"], capture_output=True, text=True, env=env, timeout=30)
            assert sec_file.is_file() and hashlib.sha256(sec_file.read_bytes()).hexdigest() == before_hash, "Credentials lost after uninstall"
        finally:
            if running_pid:
                stop_isolated_test_collector(
                    bundled_python=collector_dir / "runtime" / "python.exe",
                    collector_script=collector_dir / "antigravity_collector.py",
                    env=env,
                    expected_port=test_port,
                    expected_test_root=test_root,
                )
            assert_port_has_no_listener(test_port)


def test_uninstall_credential_preservation_vs_purge():
    with tempfile.TemporaryDirectory() as td:
        extract_dir = Path(td) / "dist"
        with zipfile.ZipFile(ZIP_PATH) as z:
            z.extractall(extract_dir)
        collector_dir = extract_dir / "collector"
        bundled_py = collector_dir / "runtime" / "python.exe"
        script_py = collector_dir / "antigravity_collector.py"
        env = make_isolated_env(Path(td))
        assert_isolated_storage(env, Path(td))
        storage = Path(env["LOCALAPPDATA"]) / "AntigravityLimits"
        storage.mkdir(parents=True, exist_ok=True)

        # Create real isolated DPAPI token
        create_result = subprocess.run(
            [
                str(bundled_py),
                "-c",
                (
                    "import sys;"
                    f"sys.path.insert(0, {str(collector_dir)!r});"
                    "import antigravity_collector as c;"
                    "c.get_or_create_bridge_token();"
                    "print('REAL_DPAPI_CREATED')"
                ),
            ],
            cwd=collector_dir,
            env=env,
            text=True,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=30,
            check=True,
        )
        assert create_result.stdout.strip() == "REAL_DPAPI_CREATED"

        sec_file = storage / "bridge.sec"
        assert sec_file.is_file()
        before_hash = hashlib.sha256(sec_file.read_bytes()).hexdigest()

        # Standard uninstall: preserves credentials
        res_std = subprocess.run([str(bundled_py), str(script_py), "--uninstall"], capture_output=True, text=True, env=env, timeout=30)
        assert res_std.returncode == 0
        assert sec_file.is_file() and hashlib.sha256(sec_file.read_bytes()).hexdigest() == before_hash, "Standard uninstall deleted or modified bridge.sec"

        # Clean uninstall: purges credentials
        res_clean = subprocess.run([str(bundled_py), str(script_py), "--uninstall-clean"], capture_output=True, text=True, env=env, timeout=30)
        assert res_clean.returncode == 0
        assert not sec_file.exists(), "Clean uninstall did not purge bridge.sec"


def sanitize_error(msg: str) -> str:
    lines = msg.strip().splitlines()
    return lines[0] if lines else "Error"


def run_tests():
    verify_packaged_source_parity()

    cases = [
        (1, "Bundled runtime execution with stripped PATH", test_bundled_runtime_execution),
        (2, "Launcher reuse flow on active instance via the Windows launcher", test_launcher_reuse),
        (3, "Launcher on port with pre-existing unverified listener", test_listener_conflict_fail_closed),
        (4, "Missing bundled runtime fails closed refusing external fallback", test_missing_runtime_refuses_fallback),
        (5, "Unicode & spaced path execution via the Windows launcher", test_unicode_and_spaced_path_execution),
        (6, "Repair/reinstall credential preservation & authenticated probe via the Windows launcher", test_repair_reinstall_credential_preservation),
        (7, "Uninstall credential preservation vs clean uninstall purge", test_uninstall_credential_preservation_vs_purge),
    ]

    results = {}

    if SELECTED_TEST is not None:
        for number, name, operation in cases:
            if number != SELECTED_TEST:
                log(f"[TEST {number}] NOT RUN")
                results[number] = {"name": name, "status": "NOT RUN"}

        selected_case = next((c for c in cases if c[0] == SELECTED_TEST), None)
        if selected_case is None:
            log(f"[TEST {SELECTED_TEST}] FOCUSED EXECUTION NOT IMPLEMENTED")
            raise SystemExit(2)

        number, name, operation = selected_case
        try:
            operation()
            log(f"[TEST {number}] PASS")
            results[number] = {"name": name, "status": "PASS"}
            raise SystemExit(0)
        except Exception as error:
            log(f"[TEST {number}] FAIL: {type(error).__name__}: {error}")
            results[number] = {"name": name, "status": "FAIL", "error": sanitize_error(str(error))}
            raise SystemExit(1)

    # Full suite execution
    log("\n=======================================================")
    log("Running Package Isolation Verification Suite (7 Tests)")
    log("=======================================================")

    def run_case(number, name, operation):
        log(f"\n[TEST {number}] {name}...")
        try:
            operation()
            results[number] = {"name": name, "status": "PASS"}
            log(f"PASS: [TEST {number}] {name}")
        except Exception as exc:
            results[number] = {
                "name": name,
                "status": "FAIL",
                "error": sanitize_error(str(exc)),
            }
            log(f"FAIL: [TEST {number}] {name}: {type(exc).__name__}: {exc}")

    for number, name, operation in cases:
        run_case(number, name, operation)

    passed_count = sum(v["status"] == "PASS" for v in results.values())
    total_count = len(cases)
    failed = [item for item in results.values() if item["status"] == "FAIL"]

    summary_json = json.dumps({
        "tests": results,
        "passed": passed_count,
        "total": total_count,
        "PUBLICATION_STATUS": "HELD",
    }, indent=2)

    log("\n=======================================================")
    log(f"Package Isolation Verification Complete: {passed_count}/{total_count} PASSED")
    log(summary_json)
    log(f"Evidence log retained at: {LOG_FILE}")
    log("=======================================================\n")

    raise SystemExit(1 if failed else 0)


if __name__ == "__main__":
    run_tests()
