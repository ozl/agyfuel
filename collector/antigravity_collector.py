"""
Antigravity Live Quota Bridge Collector for Windows.

Discovers local Antigravity Language Server process, probes Connect RPC endpoints,
normalizes quota data into Schema v1 JSON format, and exposes a hardened, authenticated
HTTP bridge endpoint bound strictly to loopback (127.0.0.1).
"""

import argparse
import sys
import ctypes
if sys.platform == "win32":
    from ctypes import wintypes
import datetime
import getpass
import hashlib
import hmac
import http.server
import json
import logging
import os
from pathlib import Path
import re
import secrets
import socket
import socketserver
import ssl
import subprocess
import threading
import time
from typing import Any, Dict, List, Optional, Tuple, Protocol
import urllib.error
import urllib.parse
import urllib.request
import uuid
import shlex
import ipaddress
import tempfile
import webbrowser
import html
try:
    from collector.agy_statusline_history import get_token_history_snapshot
except ImportError:  # Direct scheduled-task execution places collector/ on sys.path.
    from agy_statusline_history import get_token_history_snapshot


_explicit_storage_dir: Optional[Path] = None


class RejectAuthenticatedRedirects(urllib.request.HTTPRedirectHandler):
    """Never forward bridge/organization authentication to a redirected destination."""

    def redirect_request(self, req, fp, code, msg, headers, newurl):
        raise urllib.error.HTTPError(req.full_url, code, "Authenticated redirects are disabled", headers, fp)


def open_direct_authenticated_request(request, *, timeout, context=None, loopback_only=False):
    """Use explicit destinations, no inherited proxies and no redirects for secret-bearing requests."""
    url = urllib.parse.urlsplit(request.full_url)
    if url.username or url.password or url.fragment:
        raise ValueError("Invalid authenticated destination")
    if loopback_only:
        if url.scheme not in ("http", "https") or url.hostname != "127.0.0.1" or not url.port:
            raise ValueError("Language-server requests require numeric IPv4 loopback")
    elif (url.scheme != "https" or url.hostname != "api.openai.com" or
          url.port not in (None, 443) or url.path != "/v1/organization/costs"):
        raise ValueError("Organization usage requests require the configured OpenAI endpoint")
    handlers = [urllib.request.ProxyHandler({}), RejectAuthenticatedRedirects()]
    if context is not None:
        if not loopback_only:
            raise ValueError("Custom TLS context is restricted to loopback RPC")
        handlers.append(urllib.request.HTTPSHandler(context=context))
    return urllib.request.build_opener(*handlers).open(request, timeout=timeout)


def validate_collector_bind_host(host: str, allow_insecure: bool = False) -> str:
    """Reject every non-loopback bind by default, including specific LAN addresses."""
    normalized = "127.0.0.1" if host == "localhost" else host
    try:
        address = ipaddress.ip_address(normalized)
    except ValueError:
        raise ValueError("Bind host must be a numeric IPv4 address or localhost") from None
    if address.version != 4:
        raise ValueError("IPv6 binding is not supported by this IPv4 bridge server")
    if not address.is_loopback and not allow_insecure:
        raise ValueError("Non-loopback binding requires explicit insecure-interface opt-in")
    return str(address)


def set_explicit_storage_dir(path_str: Optional[str]) -> Optional[Path]:
    """
    Validates and sets an explicit storage directory override.
    Must be absolute, valid, and non-empty. Fails closed immediately on invalid path.
    """
    global _explicit_storage_dir
    if not path_str:
        _explicit_storage_dir = None
        return None

    raw_path = str(path_str).strip()
    if not raw_path:
        _explicit_storage_dir = None
        return None

    if re.search(r"%[^%]+%|\$\{[^}]+\}", raw_path):
        raise RuntimeError(
            f"Explicit storage directory '{raw_path}' contains unresolved environment variables; "
            "refusing execution."
        )

    raw_p = Path(raw_path)
    if not raw_p.is_absolute():
        raise RuntimeError(f"Explicit storage directory '{raw_path}' must be absolute; refusing execution.")

    p = raw_p.resolve()
    _explicit_storage_dir = p
    return _explicit_storage_dir


def get_secure_storage_dir(create: bool = True) -> Path:
    global _explicit_storage_dir
    if _explicit_storage_dir is not None:
        storage_dir = _explicit_storage_dir
    elif sys.platform != "win32":
        # Linux/WSL2: XDG_CONFIG_HOME (default: ~/.config)
        xdg = os.getenv("XDG_CONFIG_HOME", "").strip()
        base_path = Path(xdg) if xdg else Path.home() / ".config"
        storage_dir = base_path / "AntigravityLimits"
    else:
        raw_base = os.getenv("LOCALAPPDATA") or os.path.expanduser("~")
        expanded_base = os.path.expanduser(os.path.expandvars(raw_base))
        if re.search(r"%[^%]+%|\$\{[^}]+\}", expanded_base):
            raise RuntimeError(
                "Secure storage path contains an unresolved environment variable; "
                "refusing to create a relative or literal-variable directory."
            )
        base_path = Path(expanded_base)
        if not base_path.is_absolute():
            raise RuntimeError("Secure storage base path must be absolute.")
        storage_dir = base_path / "AntigravityLimits"
    if create:
        storage_dir.mkdir(parents=True, exist_ok=True)
    return storage_dir


def get_agent_status_snapshot() -> dict:
    """Read an optional provider-neutral agent snapshot without scraping processes/UI."""
    unavailable = {"schemaVersion": 1, "available": False, "machine": None, "sessions": []}
    try:
        path = get_secure_storage_dir(create=False) / "agent_status.json"
        if not path.is_file() or path.stat().st_size > 65536:
            return unavailable
        payload = json.loads(path.read_text(encoding="utf-8"))
        if not isinstance(payload, dict) or payload.get("schemaVersion") != 1:
            return unavailable
        sessions = payload.get("sessions", [])
        if not payload.get("available") or not isinstance(sessions, list):
            return unavailable
        safe_sessions = []
        for session in sessions[:50]:
            if not isinstance(session, dict):
                continue
            required = ("id", "providerId", "displayName", "transport", "state", "updatedAt")
            if not all(isinstance(session.get(key), str) and session[key].strip() for key in required):
                continue
            if session["transport"].lower() not in ("native", "acp"):
                continue
            if session["state"].lower() not in ("running", "idle", "waiting", "failed", "stopped"):
                continue
            safe_sessions.append({
                "id": session["id"], "providerId": session["providerId"],
                "displayName": session["displayName"], "transport": session["transport"].lower(),
                "state": session["state"].lower(),
                "needsDecision": bool(session.get("needsDecision", False)),
                "updatedAt": session["updatedAt"],
                "resumeUrl": _safe_agent_resume_url(session.get("resumeUrl")),
            })
        return {"schemaVersion": 1, "available": True,
                "machine": payload.get("machine") if isinstance(payload.get("machine"), str) else None,
                "sessions": safe_sessions}
    except (OSError, ValueError, TypeError, json.JSONDecodeError):
        return unavailable


def _safe_agent_resume_url(value):
    if not isinstance(value, str) or len(value) > 512 or any(ch.isspace() for ch in value):
        return None
    return value if value.startswith(("https://", "antigravity://")) else None


_logging_initialized = False


def _setup_collector_logging(enable_file_logging: bool = False):
    global _logging_initialized
    # Close any existing handlers to release open file handles (especially on Windows)
    root_logger = logging.getLogger()
    for h in list(root_logger.handlers):
        try:
            h.close()
        except Exception:
            pass
        root_logger.removeHandler(h)

    handlers = []
    if sys.stderr is not None:
        handlers.append(logging.StreamHandler(sys.stderr))
    if enable_file_logging:
        try:
            log_file = get_secure_storage_dir(create=True) / "collector.log"
            handlers.append(logging.FileHandler(log_file, encoding="utf-8"))
        except Exception:
            pass
    if not handlers:
        handlers.append(logging.NullHandler())

    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s [%(levelname)s] %(message)s",
        datefmt="%Y-%m-%d %H:%M:%S",
        handlers=handlers,
        force=True
    )
    _logging_initialized = True


# Import time: console/null logging only, zero disk writes or directory creation
_setup_collector_logging(enable_file_logging=False)
logger = logging.getLogger("AntigravityCollector")


def run_hidden_subprocess(cmd_args: List[str], timeout: float = 8.0) -> str:
    """
    Executes a subprocess completely hidden on Windows with zero console windows.
    Guarantees:
    - shell=False
    - CREATE_NO_WINDOW (0x08000000)
    - STARTF_USESHOWWINDOW with SW_HIDE (0)
    - Standard stream redirection avoiding console allocation
    """
    startupinfo = None
    creationflags = 0
    if sys.platform == "win32":
        startupinfo = subprocess.STARTUPINFO()
        startupinfo.dwFlags |= subprocess.STARTF_USESHOWWINDOW
        startupinfo.wShowWindow = subprocess.SW_HIDE
        creationflags = subprocess.CREATE_NO_WINDOW

    return subprocess.check_output(
        cmd_args,
        startupinfo=startupinfo,
        creationflags=creationflags,
        stderr=subprocess.DEVNULL,
        timeout=timeout
    ).decode("utf-8", errors="replace").strip()


# ============================================================================
# Platform Classification & Adapter Protocols
# ============================================================================

WINDOWS_NATIVE = "WINDOWS_NATIVE"
LINUX_NATIVE = "LINUX_NATIVE"
WSL2 = "WSL2"
UNSUPPORTED = "UNSUPPORTED"

# WSL2 Topology variants
WSL2_TOPOLOGY_A = "WSL2_TOPOLOGY_A"  # Antigravity runs inside WSL2
WSL2_TOPOLOGY_B = "WSL2_TOPOLOGY_B"  # Antigravity runs on Windows host, collector inside WSL2

READ_ONLY_NO_FILE_LOG_COMMANDS = {
    "platform_status",
    "status",
    "endpoint_validation",
}


def detect_platform(proc_version_path: Optional[Path] = None, os_name: Optional[str] = None) -> str:
    """
    Detects platform environment from kernel/proc evidence, not merely env vars.
    Strictly distinguishes confirmed WSL2 kernel evidence from ambiguous or older Microsoft signatures.
    Dependency injectable via proc_version_path and os_name for tests.
    """
    current_os = os_name if os_name is not None else sys.platform
    if current_os == "win32":
        return WINDOWS_NATIVE

    if current_os.startswith("linux"):
        # Check /proc/version or /proc/sys/kernel/osrelease
        version_file = proc_version_path if proc_version_path is not None else Path("/proc/version")
        version_text = ""
        try:
            if version_file.exists():
                version_text = version_file.read_text(encoding="utf-8", errors="replace").lower()
        except Exception:
            pass

        if not version_text and proc_version_path is None:
            try:
                osrelease = Path("/proc/sys/kernel/osrelease")
                if osrelease.exists():
                    version_text = osrelease.read_text(encoding="utf-8", errors="replace").lower()
            except Exception:
                pass

        if version_text:
            # Confirmed WSL2 kernel evidence: contains "microsoft-standard-wsl2" or "wsl2"
            if "wsl2" in version_text:
                return WSL2
            # Ambiguous or older Microsoft WSL (WSL1) evidence: fails closed as UNSUPPORTED
            elif "microsoft" in version_text:
                logger.warning("Detected ambiguous or unsupported Microsoft kernel signature without confirmed WSL2 standard kernel. Rejecting as unsupported.")
                return UNSUPPORTED

        return LINUX_NATIVE

    return UNSUPPORTED


# ============================================================================
# Collector Exception Types
# ============================================================================

class SecureStoreUnavailable(RuntimeError):
    """Raised when no verified secure credential backend is available."""


class CollectorStartupError(RuntimeError):
    """Raised when the collector cannot start due to a configuration or security failure."""


class SecureCredentialStore(Protocol):
    def read(self, name: str) -> Optional[str]: ...
    def write(self, name: str, value: str) -> None: ...
    def delete(self, name: str) -> None: ...


class ProcessDiscovery(Protocol):
    def find_language_servers(self) -> List[Tuple[int, Optional[str]]]: ...


class InstanceIdentity(Protocol):
    def acquire(self, port: int) -> bool: ...
    def verify(self, pid: int, metadata: Optional[Dict[str, Any]] = None, expected_port: Optional[int] = None) -> bool: ...


class ServiceManager(Protocol):
    def install(self) -> bool: ...
    def start(self) -> bool: ...
    def stop(self) -> bool: ...
    def uninstall(self, remove_credentials: bool = False) -> bool: ...


class WindowsSecureCredentialStore:
    """Windows implementation backed by DPAPI; delegates to existing DPAPI functions."""
    def read(self, name: str) -> Optional[str]:
        if name == "bridge_token":
            try:
                return get_or_create_bridge_token()
            except Exception:
                return None
        elif name == "openai_admin_key":
            return get_openai_admin_key()
        return None

    def write(self, name: str, value: str) -> None:
        if name == "bridge_token":
            storage_file = get_secure_storage_dir() / "bridge.sec"
            encrypted_blob = WindowsDPAPI.encrypt(value.encode("utf-8"))
            storage_file.write_bytes(encrypted_blob)
        elif name == "openai_admin_key":
            set_openai_admin_key(value)

    def delete(self, name: str) -> None:
        if name == "bridge_token":
            storage_file = get_secure_storage_dir() / "bridge.sec"
            storage_file.unlink(missing_ok=True)
        elif name == "openai_admin_key":
            set_openai_admin_key("")


class LinuxSecureCredentialStore:
    """
    Linux secure credential store.
    Fails closed if maintained Secret Service / Keyring backend is unconfigured or unavailable.
    NEVER silently falls back to plaintext storage on disk or in environment profiles.
    Delegates all operations to the configured backend.
    """
    def __init__(self, backend: Any = None):
        self._backend = backend

    def _require_backend(self) -> Any:
        if self._backend is None:
            raise RuntimeError(
                "Linux Secret Service backend is not configured; "
                "plaintext fallback is prohibited."
            )
        return self._backend

    def read(self, name: str) -> Optional[str]:
        backend = self._require_backend()
        return backend.read(name)

    def write(self, name: str, value: str) -> None:
        backend = self._require_backend()
        backend.write(name, value)

    def delete(self, name: str) -> None:
        backend = self._require_backend()
        backend.delete(name)


class LinuxKeyringBackend:
    """Secret Service/keyring adapter; unavailable keyring fails closed."""
    SERVICE_NAME = "antigravity-limits"

    # Backends that fail verification or store credentials insecurely
    INSECURE_BACKENDS = (
        "PlaintextKeyring", "NullKeyring", "FailKeyring", "ChrootKeyring", "WindowsKeychain"
    )

    def __init__(self, username: Optional[str] = None):
        self.username = username or os.getenv("USER") or os.getenv("LOGNAME") or "default"

    @classmethod
    def validate_supported_secure_backend(cls, backend: Any) -> Any:
        if backend is None:
            raise SecureStoreUnavailable("No keyring backend configured.")

        # Must support get_password, set_password, and delete_password as callables
        for method_name in ("get_password", "set_password", "delete_password"):
            method = getattr(backend, method_name, None)
            if not callable(method):
                raise SecureStoreUnavailable(
                    f"Keyring backend '{type(backend).__name__}' does not implement callable '{method_name}'."
                )

        # Explicitly supported: verified SecretService backend type from keyring package
        try:
            import keyring.backends.SecretService as secret_service_module
            supported_type = getattr(secret_service_module, "Keyring", None)
        except Exception:
            supported_type = None

        if supported_type is None or not isinstance(backend, supported_type):
            backend_name = type(backend).__name__
            raise SecureStoreUnavailable(
                f"Keyring backend '{backend_name}' is not an explicitly supported secure backend. "
                "Plaintext, composite, unknown, or unverified backends are rejected. "
                "Install and start a verified Secret Service (e.g. gnome-keyring) or use Windows DPAPI."
            )

        return backend

    def _keyring(self):
        """
        Returns a verified keyring backend.
        Merely importing the keyring package is insufficient — the backend inspection is
        mandatory and must return an explicitly verified secure backend. Fails closed if not.
        """
        try:
            import keyring
        except ImportError as exc:
            raise SecureStoreUnavailable(
                "Python keyring package is not installed; secure storage unavailable."
            ) from exc

        get_backend = getattr(keyring, "get_keyring", None)
        if not callable(get_backend):
            raise SecureStoreUnavailable("Cannot verify credential backend: keyring.get_keyring is not available.")

        try:
            backend = get_backend()
        except Exception as exc:
            raise SecureStoreUnavailable(
                f"Unable to inspect Secret Service keyring backend: {exc}"
            ) from exc

        return self.validate_supported_secure_backend(backend)

    def read(self, name: str) -> Optional[str]:
        backend = self._keyring()
        try:
            value = backend.get_password(self.SERVICE_NAME, f"{self.username}:{name}")
            return value if value else None
        except SecureStoreUnavailable:
            raise
        except Exception as exc:
            raise RuntimeError(f"Keyring read operation failed for {name}: {type(exc).__name__}") from exc

    def write(self, name: str, value: str) -> None:
        backend = self._keyring()
        try:
            backend.set_password(self.SERVICE_NAME, f"{self.username}:{name}", value)
        except SecureStoreUnavailable:
            raise
        except Exception as exc:
            raise RuntimeError(f"Keyring write operation failed for {name}: {type(exc).__name__}") from exc

    def delete(self, name: str) -> None:
        backend = self._keyring()
        try:
            backend.delete_password(self.SERVICE_NAME, f"{self.username}:{name}")
        except SecureStoreUnavailable:
            raise
        except Exception as exc:
            # Secret Service reports a missing item as an error; deletion remains idempotent.
            exc_str = str(exc).lower()
            if "not found" not in exc_str and "no such" not in exc_str:
                raise RuntimeError(f"Keyring delete operation failed for {name}: {type(exc).__name__}") from exc


class WindowsProcessDiscovery:
    """Discovers Antigravity Language Server via Windows CIM/PowerShell."""
    def find_language_servers(self) -> List[Tuple[int, Optional[str]]]:
        return LanguageServerDiscovery.find_candidates()


class LinuxProcessDiscovery:
    """
    Read-only /proc discovery scoped to the current UID and Antigravity executable paths.
    Port ownership and creation-time verification remain separate acceptance gates.
    """
    def __init__(self, current_uid: Optional[int] = None, proc_root: Optional[Path] = None):
        self.current_uid = current_uid if current_uid is not None else (os.getuid() if hasattr(os, "getuid") else None)
        self.proc_root = proc_root if proc_root is not None else Path("/proc")

    def find_language_servers(self) -> List[Tuple[int, Optional[str]]]:
        candidates: List[Tuple[int, Optional[str]]] = []
        if not self.proc_root.exists():
            return candidates
        for entry in self.proc_root.iterdir():
            if not entry.name.isdigit():
                continue
            try:
                pid = int(entry.name)
                if self.current_uid is not None and entry.stat().st_uid != self.current_uid:
                    continue
                exe_path = os.path.realpath(os.readlink(entry / "exe"))
                cmdline = (entry / "cmdline").read_bytes().replace(b"\x00", b" ").decode("utf-8", "replace")
                identity = f"{exe_path} {cmdline}".lower()
                if "antigravity" not in identity or "language_server" not in identity:
                    continue
                match = re.search(r"(?:--csrf_token[=\s]+|csrf_token=)([A-Za-z0-9_-]+)", cmdline)
                candidates.append((pid, match.group(1) if match else None))
            except (FileNotFoundError, PermissionError, OSError, ValueError):
                continue
        return sorted(candidates)


class WindowsInstanceIdentity:
    """Instance identity and single-instance lock implementation for Windows."""
    def __init__(self, port: int = 8765):
        self._lock = SingleInstanceLock(port=port)

    def acquire(self, port: int) -> bool:
        self._lock.port = port
        return self._lock.acquire()

    def verify(self, pid: int, metadata: Optional[Dict[str, Any]] = None, expected_port: Optional[int] = None) -> bool:
        return is_verified_collector_process(pid, lock_metadata=metadata, expected_port=expected_port)


def run_windows_task_manager(action: str, port: int = 8765, storage_dir: Optional[str] = None) -> bool:
    """Executes ManageWindowsCollectorTask.ps1 for scheduled task installation, repair, status, and uninstall."""
    if sys.platform != "win32":
        return False
    script_dir = Path(__file__).resolve().parent
    task_ps1 = script_dir / "ManageWindowsCollectorTask.ps1"
    if not task_ps1.exists():
        logger.error(f"Task manager script {task_ps1} not found; scheduled task operation cannot proceed.")
        return False

    cmd = [
        "powershell.exe",
        "-NoProfile",
        "-NonInteractive",
        "-File",
        str(task_ps1),
        "-Action",
        action,
        "-Port",
        str(port),
    ]
    target_storage = storage_dir if storage_dir is not None else (str(_explicit_storage_dir) if _explicit_storage_dir is not None else "")
    if target_storage:
        cmd.extend(["-StorageDir", target_storage])
    try:
        res = subprocess.run(cmd, capture_output=True, text=True, check=False)
        if res.returncode == 0:
            logger.info(f"Windows task manager '{action}' succeeded.")
            return True
        else:
            logger.warning(f"Windows task manager '{action}' returned exit code {res.returncode}: {res.stderr.strip() or res.stdout.strip()}")
            return False
    except Exception as exc:
        logger.warning(f"Failed to execute Windows task manager '{action}': {exc}")
        return False


class WindowsServiceManager:
    """Windows service management via Task Scheduler and repair routines."""
    def install(self) -> bool:
        task_ok = run_windows_task_manager("Install", 8765)
        # Ensure legacy shortcut is removed to prevent duplicate runs
        uninstall_startup_shortcut()
        return task_ok

    def start(self) -> bool:
        return repair_collector(8765)

    def stop(self) -> bool:
        return stop_running_collector()

    def uninstall(self, remove_credentials: bool = False) -> bool:
        return uninstall_collector(remove_credentials=remove_credentials)


class LinuxServiceManager:
    """
    Linux service management via systemd user service (~/.config/systemd/user/).
    Never uses root system services.
    The unit remains user-scoped; no root/system service is ever created.
    """
    SERVICE_NAME = "antigravity-limits-collector.service"

    def __init__(self, service_dir: Optional[Path] = None, runner: Any = None):
        self.service_dir = service_dir or (Path.home() / ".config" / "systemd" / "user")
        self.service_file = self.service_dir / self.SERVICE_NAME
        self.runner = runner or subprocess.run

    def _systemctl(self, *args: str) -> bool:
        try:
            result = self.runner(["systemctl", "--user", *args], check=False, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            return result.returncode == 0
        except (OSError, subprocess.SubprocessError):
            return False

    def install(self) -> bool:
        try:
            self.service_dir.mkdir(parents=True, exist_ok=True)
            command = f"{shlex.quote(sys.executable)} {shlex.quote(str(Path(__file__).resolve()))} --host 127.0.0.1 --port 8765"
            content = "[Unit]\nDescription=Antigravity Limits Collector\nAfter=default.target\n\n[Service]\nExecStart=" + command + "\nRestart=on-failure\n\n[Install]\nWantedBy=default.target\n"
            self.service_file.write_text(content, encoding="utf-8")
            os.chmod(self.service_file, 0o600)
            return self._systemctl("daemon-reload") and self._systemctl("enable", self.SERVICE_NAME)
        except (OSError, ValueError):
            return False

    def start(self) -> bool:
        return self._systemctl("start", self.SERVICE_NAME)

    def stop(self) -> bool:
        return self._systemctl("stop", self.SERVICE_NAME)

    def uninstall(self, remove_credentials: bool = False) -> bool:
        stopped = self._systemctl("disable", "--now", self.SERVICE_NAME)
        try:
            self.service_file.unlink(missing_ok=True)
            reloaded = self._systemctl("daemon-reload")
        except OSError:
            return False
        if remove_credentials:
            try:
                LinuxSecureCredentialStore(LinuxKeyringBackend()).delete("bridge_token")
            except Exception:
                return False
        return stopped and reloaded


def get_platform_status(platform_override: Optional[str] = None, wsl_topology_override: Optional[str] = None) -> Dict[str, Any]:
    """
    Returns fail-closed platform capability status payload.
    Does not report collectorSupported=true until automated acceptance suite passes.
    """
    plat = platform_override if platform_override is not None else detect_platform()
    if plat == WINDOWS_NATIVE:
        return {
            "platform": WINDOWS_NATIVE,
            "collectorSupported": True,
            "credentialStore": "WINDOWS_DPAPI",
            "processDiscovery": "WINDOWS_CIM_POWERSHELL",
            "serviceManager": "WINDOWS_STARTUP_VBS",
            "reason": "Production Windows collector implementation active"
        }
    elif plat == LINUX_NATIVE:
        return {
            "platform": LINUX_NATIVE,
            "collectorSupported": False,
            "credentialStore": "LINUX_SECRET_SERVICE_REQUIRED",
            "processDiscovery": "LINUX_PROC_UID_SCOPED",
            "serviceManager": "SYSTEMD_USER",
            "reason": "Linux adapters are implemented but require distribution acceptance and a live Secret Service backend"
        }
    elif plat == WSL2:
        topology = wsl_topology_override if wsl_topology_override is not None else WSL2_TOPOLOGY_A
        return {
            "platform": WSL2,
            "wslTopology": topology,
            "collectorSupported": False,
            "credentialStore": "LINUX_SECRET_SERVICE_REQUIRED",
            "processDiscovery": "LINUX_PROC_UID_SCOPED",
            "serviceManager": "SYSTEMD_USER",
            "reason": (
                "WSL2 topology A adapters are implemented but require guest acceptance and Secret Service"
                if topology == WSL2_TOPOLOGY_A else
                "WSL2 topology B (Antigravity on Windows, collector in WSL2) requires proven Windows-host handoff and verified transport"
            )
        }
    else:
        return {
            "platform": UNSUPPORTED,
            "collectorSupported": False,
            "credentialStore": "UNSUPPORTED",
            "processDiscovery": "UNSUPPORTED",
            "serviceManager": "UNSUPPORTED",
            "reason": f"Platform '{sys.platform}' is not supported"
        }


# ============================================================================
# Windows DPAPI Encrypted Credential Storage
# ============================================================================

if sys.platform == "win32":
    class DATA_BLOB(ctypes.Structure):
        _fields_ = [
            ('cbData', wintypes.DWORD),
            ('pbData', ctypes.POINTER(ctypes.c_byte))
        ]


    class WindowsDPAPI:
        """Provides native Windows DPAPI encryption/decryption tied to the user profile."""

        @staticmethod
        def encrypt(data_bytes: bytes) -> bytes:
            if not data_bytes:
                return b""
            in_blob = DATA_BLOB(len(data_bytes), ctypes.cast(ctypes.create_string_buffer(data_bytes), ctypes.POINTER(ctypes.c_byte)))
            out_blob = DATA_BLOB()
            flags = 0  # Bound to current Windows user
            if not ctypes.windll.crypt32.CryptProtectData(
                ctypes.byref(in_blob),
                "AntigravityBridgeToken",
                None,
                None,
                None,
                flags,
                ctypes.byref(out_blob)
            ):
                raise ctypes.WinError()
            try:
                encrypted_bytes = ctypes.string_at(out_blob.pbData, out_blob.cbData)
                return encrypted_bytes
            finally:
                ctypes.windll.kernel32.LocalFree(out_blob.pbData)

        @staticmethod
        def decrypt(cipher_bytes: bytes) -> bytes:
            if not cipher_bytes:
                return b""
            in_blob = DATA_BLOB(len(cipher_bytes), ctypes.cast(ctypes.create_string_buffer(cipher_bytes), ctypes.POINTER(ctypes.c_byte)))
            out_blob = DATA_BLOB()
            if not ctypes.windll.crypt32.CryptUnprotectData(
                ctypes.byref(in_blob),
                None,
                None,
                None,
                None,
                0,
                ctypes.byref(out_blob)
            ):
                raise ctypes.WinError()
            try:
                decrypted_bytes = ctypes.string_at(out_blob.pbData, out_blob.cbData)
                return decrypted_bytes
            finally:
                ctypes.windll.kernel32.LocalFree(out_blob.pbData)
else:
    class DATA_BLOB:  # type: ignore[no-redef]
        pass

    class WindowsDPAPI:  # type: ignore[no-redef]
        """Stub: not available on Linux. Never called when platform dispatches correctly."""
        @staticmethod
        def encrypt(data_bytes: bytes) -> bytes:
            raise SecureStoreUnavailable("WindowsDPAPI is only available on Windows")

        @staticmethod
        def decrypt(cipher_bytes: bytes) -> bytes:
            raise SecureStoreUnavailable("WindowsDPAPI is only available on Windows")



def _get_or_create_linux_bridge_token() -> str:
    """
    Linux/WSL2 bridge token via LinuxSecureCredentialStore + LinuxKeyringBackend.
    Fails closed if Secret Service is unavailable — no plaintext fallback.
    Preserves an existing token if the backend already holds one.
    """
    try:
        store = LinuxSecureCredentialStore(LinuxKeyringBackend())
        existing = store.read("bridge_token")
        if existing:
            logger.info("Loaded existing bridge token from Linux Secret Service keyring.")
            return existing
        # No existing token — generate and persist
        new_token = secrets.token_hex(16)
        store.write("bridge_token", new_token)
        logger.info("Initialized bridge token in Linux Secret Service keyring.")
        return new_token
    except SecureStoreUnavailable as exc:
        raise CollectorStartupError(
            "Secure credential storage unavailable on this Linux/WSL2 system. "
            "Install and start a Secret Service daemon (gnome-keyring, kwallet) and "
            "ensure python3-keyring and python3-secretstorage are installed."
        ) from exc


def get_or_create_bridge_token() -> str:
    """
    Retrieves or creates the bridge auth token.
    - Windows: DPAPI-encrypted binary file (user-scoped, not portable).
    - Linux/WSL2: Linux Secret Service via keyring; fails closed if unavailable.
    Fails closed if encrypted file exists but decryption fails (no silent rotation).
    """
    if sys.platform != "win32":
        return _get_or_create_linux_bridge_token()

    storage_file = get_secure_storage_dir() / "bridge.sec"
    if storage_file.exists():
        try:
            encrypted_data = storage_file.read_bytes()
            if encrypted_data:
                decrypted = WindowsDPAPI.decrypt(encrypted_data).decode("utf-8").strip()
                if decrypted:
                    return decrypted
        except Exception as e:
            logger.error(f"DPAPI decryption failed for existing token file: {e}. Failing closed without rotation.")
            raise RuntimeError(f"DPAPI credential decryption failure: {e}. Refusing to rotate credentials automatically.")

    new_token = secrets.token_hex(16)
    try:
        encrypted_blob = WindowsDPAPI.encrypt(new_token.encode("utf-8"))
        storage_file.write_bytes(encrypted_blob)
        logger.info("Initialized secure DPAPI-encrypted bridge token.")
    except Exception as e:
        logger.error(f"Failed to persist DPAPI encrypted token: {e}")
        raise

    return new_token


def rotate_bridge_token() -> str:
    """Rotates the bridge token and writes new DPAPI-encrypted credential."""
    storage_file = get_secure_storage_dir() / "bridge.sec"
    new_token = secrets.token_hex(16)
    encrypted_blob = WindowsDPAPI.encrypt(new_token.encode("utf-8"))
    storage_file.write_bytes(encrypted_blob)
    logger.info("Rotated bridge authentication token in DPAPI storage.")
    return new_token


# ============================================================================
# OpenAI Admin Key & Budget DPAPI Storage (Server-Side Only)
# ============================================================================

def get_openai_admin_key() -> Optional[str]:
    """
    Retrieves OpenAI Administration API key from OPENAI_ADMIN_API_KEY environment variable
    or Windows DPAPI-encrypted storage file (openai_admin.sec).
    This key is NEVER sent to the Android client or exposed over HTTP.
    """
    env_key = os.getenv("OPENAI_ADMIN_API_KEY", "").strip()
    if env_key:
        return env_key
    storage_file = get_secure_storage_dir() / "openai_admin.sec"
    if storage_file.exists():
        try:
            encrypted_data = storage_file.read_bytes()
            if encrypted_data:
                decrypted = WindowsDPAPI.decrypt(encrypted_data).decode("utf-8").strip()
                if decrypted:
                    return decrypted
        except Exception as e:
            logger.warning(f"Could not decrypt DPAPI openai_admin.sec: {e}")
    return None


def set_openai_admin_key(key: str) -> bool:
    """Stores OpenAI Administration API key securely in Windows DPAPI storage."""
    storage_file = get_secure_storage_dir() / "openai_admin.sec"
    clean_key = key.strip()
    if not clean_key:
        if storage_file.exists():
            storage_file.unlink(missing_ok=True)
        return True
    try:
        encrypted_blob = WindowsDPAPI.encrypt(clean_key.encode("utf-8"))
        storage_file.write_bytes(encrypted_blob)
        logger.info("Saved DPAPI-encrypted OpenAI Admin key.")
        return True
    except Exception as e:
        logger.error(f"Failed to persist DPAPI OpenAI Admin key: {e}")
        return False


def get_openai_budget_usd() -> Optional[float]:
    """
    Retrieves optional operator-configured budget limit from OPENAI_API_BUDGET_USD
    environment variable or secure config. If absent, returns None (no fabricated default).
    """
    env_val = os.getenv("OPENAI_API_BUDGET_USD", "").strip()
    if env_val:
        try:
            return float(env_val)
        except ValueError:
            pass
    budget_file = get_secure_storage_dir() / "openai_budget.json"
    if budget_file.exists():
        try:
            data = json.loads(budget_file.read_text(encoding="utf-8"))
            val = data.get("budget_limit_usd")
            if val is not None:
                return float(val)
        except Exception:
            pass
    return None


def set_openai_budget_usd(budget: Optional[float]) -> bool:
    """Stores optional OpenAI monthly budget limit in configuration."""
    budget_file = get_secure_storage_dir() / "openai_budget.json"
    if budget is None:
        if budget_file.exists():
            budget_file.unlink(missing_ok=True)
        return True
    try:
        budget_file.write_text(json.dumps({"budget_limit_usd": budget}), encoding="utf-8")
        return True
    except Exception as e:
        logger.error(f"Failed to save budget limit: {e}")
        return False


# ============================================================================
# Codex Plan Snapshot Manager (Operator Manual Snapshots)
# ============================================================================

class CodexPlanSnapshotManager:
    """
    Manages operator-provided snapshots for Codex / ChatGPT plan limits.
    Read-only snapshot store with strict timestamping, TTL, and Unknown/Stale fallback.
    Never scrapes web/desktop UI, never automates browser sessions, and never uses session cookies.
    """
    @staticmethod
    def get_snapshot_file() -> Path:
        return get_secure_storage_dir() / "codex_snapshot.json"

    @staticmethod
    def get_snapshot() -> Dict[str, Any]:
        snap_file = CodexPlanSnapshotManager.get_snapshot_file()
        if not snap_file.exists():
            return {
                "remaining_percentage": None,
                "reset_at_epoch_ms": None,
                "captured_at_epoch_ms": None,
                "source": "None",
                "source_status": "UNKNOWN"
            }
        try:
            data = json.loads(snap_file.read_text(encoding="utf-8"))
            rem_pct = data.get("remaining_percentage")
            reset_ms = data.get("reset_at_epoch_ms")
            cap_ms = data.get("captured_at_epoch_ms")
            source = data.get("source", "Manual Codex snapshot via bridge")
            ttl_sec = data.get("ttl_seconds", 86400 * 7)

            now_ms = int(time.time() * 1000)
            is_stale = False
            if cap_ms and (now_ms - cap_ms > ttl_sec * 1000):
                is_stale = True
            if reset_ms and now_ms > reset_ms:
                is_stale = True

            status = "STALE" if is_stale else "LIVE"
            if rem_pct is None:
                status = "UNKNOWN"

            return {
                "remaining_percentage": rem_pct,
                "reset_at_epoch_ms": reset_ms,
                "captured_at_epoch_ms": cap_ms,
                "source": source,
                "source_status": status
            }
        except Exception as e:
            logger.warning(f"Failed to read Codex snapshot: {e}")
            return {
                "remaining_percentage": None,
                "reset_at_epoch_ms": None,
                "captured_at_epoch_ms": None,
                "source": "None",
                "source_status": "UNKNOWN"
            }

    @staticmethod
    def set_snapshot(remaining_pct: Optional[int], reset_epoch_ms: Optional[int], source: str = "Manual Codex snapshot via bridge", ttl_seconds: int = 604800) -> bool:
        snap_file = CodexPlanSnapshotManager.get_snapshot_file()
        payload = {
            "remaining_percentage": remaining_pct,
            "reset_at_epoch_ms": reset_epoch_ms,
            "captured_at_epoch_ms": int(time.time() * 1000),
            "source": source,
            "ttl_seconds": ttl_seconds
        }
        try:
            snap_file.write_text(json.dumps(payload, indent=2), encoding="utf-8")
            logger.info("Saved operator Codex plan snapshot.")
            return True
        except Exception as e:
            logger.error(f"Failed to save Codex snapshot: {e}")
            return False

    @staticmethod
    def clear_snapshot() -> bool:
        snap_file = CodexPlanSnapshotManager.get_snapshot_file()
        if snap_file.exists():
            snap_file.unlink(missing_ok=True)
            logger.info("Cleared Codex plan snapshot.")
        return True


# ============================================================================
# Standalone Claude Code Plan Quota Manager (Manual Operator Snapshots Only)
# ============================================================================

class ClaudeCodeQuotaManager:
    """Reads only a local operator-supplied Claude usage snapshot."""

    @staticmethod
    def get_snapshot_file() -> Path:
        return CodexPlanSnapshotManager.get_snapshot_file().parent / "claude_snapshot.json"

    @staticmethod
    def _unavailable_window() -> Dict[str, Any]:
        return {
            "available": False,
            "remaining_percentage": None,
            "reset_at_epoch_ms": None,
            "source_status": "UNAVAILABLE",
        }

    @staticmethod
    def _unavailable_snapshot(now_ms: Optional[int] = None) -> Dict[str, Any]:
        return {
            "schema_version": 1,
            "observed_at_epoch_ms": now_ms if now_ms is not None else int(time.time() * 1000),
            "source_status": "UNAVAILABLE",
            "source": "None",
            "plan": None,
            "five_hour": ClaudeCodeQuotaManager._unavailable_window(),
            "weekly": ClaudeCodeQuotaManager._unavailable_window(),
        }

    @staticmethod
    def _normalize_plan(raw_sub: Optional[str]) -> Optional[str]:
        if not raw_sub or not isinstance(raw_sub, str):
            return None
        cleaned = raw_sub.strip()
        if not cleaned:
            return None
        low = cleaned.lower()
        if "max" in low:
            return "Max"
        if "pro" in low:
            return "Pro"
        if "team" in low:
            return "Team"
        if "enterprise" in low:
            return "Enterprise"
        return cleaned.title()

    @classmethod
    def get_manual_snapshot(cls) -> Optional[Dict[str, Any]]:
        snap_file = cls.get_snapshot_file()
        try:
            data = json.loads(snap_file.read_text(encoding="utf-8"))
            if not isinstance(data, dict):
                return None
            captured_ms = data.get("captured_at_epoch_ms")
            ttl_sec = data.get("ttl_seconds", 604800)
            now_ms = int(time.time() * 1000)
            if (
                type(captured_ms) is not int or not 0 < captured_ms <= now_ms
                or type(ttl_sec) is not int or ttl_sec <= 0
            ):
                return None
            status = "STALE" if now_ms - captured_ms > ttl_sec * 1000 else "LIVE"

            def _win(rem_val, reset_val):
                if type(rem_val) is not int or not 0 <= rem_val <= 100:
                    return cls._unavailable_window()
                return {
                    "available": True,
                    "remaining_percentage": rem_val,
                    "reset_at_epoch_ms": reset_val if type(reset_val) is int and reset_val > 0 else None,
                    "source_status": status,
                }

            five_hour = _win(data.get("five_hour_remaining"), data.get("five_hour_reset_ms"))
            weekly = _win(data.get("weekly_remaining"), data.get("weekly_reset_ms"))
            if not five_hour["available"] and not weekly["available"]:
                return None
            return {
                "schema_version": 1,
                "observed_at_epoch_ms": captured_ms,
                "source_status": status,
                "source": data.get("source") if isinstance(data.get("source"), str) and data["source"].strip() else "Manual Claude snapshot via bridge",
                "plan": cls._normalize_plan(data.get("plan")),
                "five_hour": five_hour,
                "weekly": weekly,
            }
        except (OSError, ValueError, RecursionError):
            return None

    @classmethod
    def get_snapshot(cls, force_refresh: bool = False) -> Dict[str, Any]:
        # Retain force_refresh for callers; every read checks the manual file.
        return cls.get_manual_snapshot() or cls._unavailable_snapshot()

    @classmethod
    def set_snapshot(
        cls,
        five_hour_remaining: Optional[int],
        weekly_remaining: Optional[int],
        plan: Optional[str] = None,
        five_hour_reset_ms: Optional[int] = None,
        weekly_reset_ms: Optional[int] = None,
        source: str = "Manual Claude snapshot via bridge",
        ttl_seconds: int = 604800,
    ) -> bool:
        snap_file = cls.get_snapshot_file()
        payload = {
            "five_hour_remaining": five_hour_remaining,
            "weekly_remaining": weekly_remaining,
            "plan": plan,
            "five_hour_reset_ms": five_hour_reset_ms,
            "weekly_reset_ms": weekly_reset_ms,
            "captured_at_epoch_ms": int(time.time() * 1000),
            "source": source,
            "ttl_seconds": ttl_seconds,
        }
        try:
            snap_file.write_text(json.dumps(payload, indent=2), encoding="utf-8")
            logger.info("Saved operator Claude Code plan snapshot.")
            return True
        except Exception as e:
            logger.error(f"Failed to save Claude snapshot: {e}")
            return False

    @classmethod
    def clear_snapshot(cls) -> bool:
        snap_file = cls.get_snapshot_file()
        if snap_file.exists():
            snap_file.unlink(missing_ok=True)
            logger.info("Cleared Claude Code plan snapshot.")
        return True


# ============================================================================
# OpenAI API Spend Snapshot Manager (Manual Snapshots / Offline Fallback)
# ============================================================================

class OpenAiSpendSnapshotManager:
    """
    Manages operator-provided manual snapshots for OpenAI API spend/usage.
    Used when organization-admin API key is unavailable.
    """
    @staticmethod
    def get_snapshot_file() -> Path:
        return get_secure_storage_dir() / "openai_spend_snapshot.json"

    @staticmethod
    def get_snapshot(budget_usd: Optional[float] = None) -> Dict[str, Any]:
        snap_file = OpenAiSpendSnapshotManager.get_snapshot_file()
        now_ms = int(time.time() * 1000)
        eff_budget = budget_usd if budget_usd is not None else get_openai_budget_usd()
        if not snap_file.exists():
            return {
                "spend_usd": None,
                "budget_limit_usd": eff_budget,
                "currency": "USD",
                "period_start_epoch_ms": None,
                "period_end_epoch_ms": None,
                "observed_at_epoch_ms": now_ms,
                "source": "None",
                "source_status": "UNAVAILABLE",
                "error_message": "Organization usage access unavailable"
            }
        try:
            data = json.loads(snap_file.read_text(encoding="utf-8"))
            spend = data.get("spend_usd")
            budget = data.get("budget_limit_usd", eff_budget)
            currency = data.get("currency", "USD")
            cap_ms = data.get("captured_at_epoch_ms")
            source = data.get("source", "Manual Snapshot")
            ttl_sec = data.get("ttl_seconds", 86400 * 7)

            is_stale = False
            if cap_ms and (now_ms - cap_ms > ttl_sec * 1000):
                is_stale = True

            status = "STALE" if is_stale else "LIVE"
            if spend is None:
                status = "UNAVAILABLE"

            return {
                "spend_usd": spend,
                "budget_limit_usd": budget,
                "currency": currency,
                "period_start_epoch_ms": data.get("period_start_epoch_ms"),
                "period_end_epoch_ms": data.get("period_end_epoch_ms"),
                "observed_at_epoch_ms": cap_ms or now_ms,
                "source": source,
                "source_status": status,
                "error_message": None if spend is not None else "Organization usage access unavailable"
            }
        except Exception as e:
            logger.warning(f"Failed to read OpenAI spend snapshot: {e}")
            return {
                "spend_usd": None,
                "budget_limit_usd": eff_budget,
                "currency": "USD",
                "period_start_epoch_ms": None,
                "period_end_epoch_ms": None,
                "observed_at_epoch_ms": now_ms,
                "source": "None",
                "source_status": "UNAVAILABLE",
                "error_message": "Organization usage access unavailable"
            }

    @staticmethod
    def set_snapshot(spend_usd: Optional[float], budget_usd: Optional[float] = None, currency: str = "USD", source: str = "Manual Snapshot", ttl_seconds: int = 604800) -> bool:
        snap_file = OpenAiSpendSnapshotManager.get_snapshot_file()
        now_ms = int(time.time() * 1000)
        payload = {
            "spend_usd": spend_usd,
            "budget_limit_usd": budget_usd,
            "currency": currency,
            "captured_at_epoch_ms": now_ms,
            "source": source,
            "ttl_seconds": ttl_seconds
        }
        try:
            snap_file.write_text(json.dumps(payload, indent=2), encoding="utf-8")
            logger.info("Saved operator OpenAI spend snapshot.")
            return True
        except Exception as e:
            logger.error(f"Failed to save OpenAI spend snapshot: {e}")
            return False

    @staticmethod
    def clear_snapshot() -> bool:
        snap_file = OpenAiSpendSnapshotManager.get_snapshot_file()
        if snap_file.exists():
            snap_file.unlink(missing_ok=True)
            logger.info("Cleared OpenAI spend snapshot.")
        return True


# ============================================================================
# OpenAI Usage & Costs Fetcher (Direct HTTPS, Sanitized DTO)
# ============================================================================

class OpenAiUsageFetcher:
    """
    Fetches and sanitizes OpenAI Organization Costs/Usage over direct HTTPS.
    Keeps admin key exclusively on backend; falls back to manual snapshots when unconfigured.
    """
    def __init__(self):
        self.cached_summary: Optional[Dict[str, Any]] = None
        self.last_fetch_ms: int = 0
        self.cache_ttl_sec: int = 120

    def fetch_sanitized_usage(self, admin_key: Optional[str], budget_usd: Optional[float] = None) -> Dict[str, Any]:
        now_ms = int(time.time() * 1000)
        if not admin_key or not admin_key.strip():
            # Manual snapshot fallback when live organization admin key is unconfigured
            return OpenAiSpendSnapshotManager.get_snapshot(budget_usd)

        # Cache check
        if self.cached_summary and (now_ms - self.last_fetch_ms < self.cache_ttl_sec * 1000):
            res = dict(self.cached_summary)
            res["budget_limit_usd"] = budget_usd
            return res

        # Billing period: 1st of current UTC month to now
        now_dt = datetime.datetime.now(datetime.timezone.utc)
        start_dt = datetime.datetime(now_dt.year, now_dt.month, 1, tzinfo=datetime.timezone.utc)
        start_time_sec = int(start_dt.timestamp())
        end_time_sec = int(now_dt.timestamp())

        start_epoch_ms = start_time_sec * 1000
        end_epoch_ms = end_time_sec * 1000

        url = f"https://api.openai.com/v1/organization/costs?start_time={start_time_sec}&end_time={end_time_sec}"
        headers = {
            "Authorization": f"Bearer {admin_key.strip()}",
            "Content-Type": "application/json"
        }
        req = urllib.request.Request(url, headers=headers, method="GET")

        try:
            with open_direct_authenticated_request(req, timeout=8.0) as resp:
                if resp.status == 200:
                    raw_data = resp.read()
                    parsed = json.loads(raw_data.decode("utf-8"))
                    total_amount = 0.0
                    data_items = parsed.get("data", [])
                    currency = "USD"
                    for item in data_items:
                        amt_obj = item.get("amount", {})
                        if isinstance(amt_obj, dict):
                            val = amt_obj.get("value", 0.0)
                            if isinstance(val, (int, float)):
                                total_amount += float(val)
                            curr = amt_obj.get("currency")
                            if curr and isinstance(curr, str):
                                currency = curr.upper()
                        elif isinstance(amt_obj, (int, float)):
                            total_amount += float(amt_obj)

                    summary = {
                        "spend_usd": round(total_amount, 2),
                        "budget_limit_usd": budget_usd,
                        "currency": currency,
                        "period_start_epoch_ms": start_epoch_ms,
                        "period_end_epoch_ms": end_epoch_ms,
                        "observed_at_epoch_ms": now_ms,
                        "source_status": "LIVE",
                        "error_message": None
                    }
                    self.cached_summary = summary
                    self.last_fetch_ms = now_ms
                    return summary
                else:
                    return {
                        "spend_usd": None,
                        "budget_limit_usd": budget_usd,
                        "currency": "USD",
                        "period_start_epoch_ms": start_epoch_ms,
                        "period_end_epoch_ms": end_epoch_ms,
                        "observed_at_epoch_ms": now_ms,
                        "source_status": "ERROR",
                        "error_message": "credentials insufficient for organization usage"
                    }
        except urllib.error.HTTPError as he:
            logger.warning(f"OpenAI usage fetch HTTP error: {he.code}")
            if he.code in (400, 401, 403):
                err_msg = "credentials insufficient for organization usage"
            elif he.code >= 500:
                err_msg = "OpenAI service temporarily unavailable"
            else:
                err_msg = "credentials insufficient for organization usage"
            return {
                "spend_usd": None,
                "budget_limit_usd": budget_usd,
                "currency": "USD",
                "period_start_epoch_ms": start_epoch_ms,
                "period_end_epoch_ms": end_epoch_ms,
                "observed_at_epoch_ms": now_ms,
                "source_status": "ERROR",
                "error_message": err_msg
            }
        except Exception as e:
            logger.warning(f"OpenAI usage fetch connection error: {e}")
            if self.cached_summary:
                cached = dict(self.cached_summary)
                cached["source_status"] = "CACHED"
                cached["budget_limit_usd"] = budget_usd
                return cached
            return {
                "spend_usd": None,
                "budget_limit_usd": budget_usd,
                "currency": "USD",
                "period_start_epoch_ms": start_epoch_ms,
                "period_end_epoch_ms": end_epoch_ms,
                "observed_at_epoch_ms": now_ms,
                "source_status": "ERROR",
                "error_message": "Failed to connect to OpenAI API"
            }


# ============================================================================
# Helpers & Process Discovery
# ============================================================================

class ISO8601Helper:
    @staticmethod
    def parse_to_epoch_ms(date_str: Optional[str]) -> Optional[int]:
        if not date_str or not isinstance(date_str, str):
            return None
        try:
            clean_str = date_str.replace("Z", "+00:00")
            dt = datetime.datetime.fromisoformat(clean_str)
            return int(dt.timestamp() * 1000)
        except Exception:
            return None


class LanguageServerDiscovery:
    """
    Discovers Antigravity Language Server process, port, and in-memory CSRF token.
    Strictly scoped to Antigravity installations and the current Windows user SID and session.
    """

    @staticmethod
    def is_valid_executable_path(path: Optional[str]) -> bool:
        if not path or not isinstance(path, str):
            return False
        clean_path = path.lower().replace("/", "\\")
        return "antigravity" in clean_path

    @staticmethod
    def validate_candidate(
        exec_path: Optional[str],
        proc_session_id: Optional[int],
        current_session_id: Optional[int],
        proc_owner_sid: Optional[str],
        current_user_sid: Optional[str]
    ) -> bool:
        """Validates that candidate satisfies path, session, and exact SID ownership."""
        if not LanguageServerDiscovery.is_valid_executable_path(exec_path):
            return False
        if proc_session_id is None or current_session_id is None or proc_session_id != current_session_id:
            return False
        if not proc_owner_sid or not current_user_sid or proc_owner_sid != current_user_sid:
            return False
        return True

    @staticmethod
    def _windows_process_rows():
        """Read process identity and OS-provided arguments without a shell."""
        if sys.platform != "win32":
            return
        kernel = ctypes.WinDLL("kernel32", use_last_error=True)
        advapi = ctypes.WinDLL("advapi32", use_last_error=True)
        query = ctypes.WinDLL("ntdll").NtQueryInformationProcess
        handle = wintypes.HANDLE
        dword = wintypes.DWORD

        class ProcessEntry(ctypes.Structure):
            _fields_ = [
                ("size", dword), ("usage", dword), ("pid", dword),
                ("heap", ctypes.c_size_t), ("module", dword), ("threads", dword),
                ("parent", dword), ("priority", wintypes.LONG), ("flags", dword),
                ("name", wintypes.WCHAR * 260),
            ]

        class UnicodeString(ctypes.Structure):
            _fields_ = [("length", wintypes.USHORT), ("maximum", wintypes.USHORT),
                        ("buffer", ctypes.c_void_p)]

        kernel.CreateToolhelp32Snapshot.argtypes = [dword, dword]
        kernel.CreateToolhelp32Snapshot.restype = handle
        kernel.OpenProcess.argtypes = [dword, wintypes.BOOL, dword]
        kernel.OpenProcess.restype = handle
        kernel.GetCurrentProcess.restype = handle
        kernel.CloseHandle.argtypes = [handle]
        kernel.ProcessIdToSessionId.argtypes = [dword, ctypes.POINTER(dword)]
        kernel.QueryFullProcessImageNameW.argtypes = [
            handle, dword, wintypes.LPWSTR, ctypes.POINTER(dword)
        ]
        advapi.OpenProcessToken.argtypes = [handle, dword, ctypes.POINTER(handle)]
        advapi.GetTokenInformation.argtypes = [
            handle, ctypes.c_int, ctypes.c_void_p, dword, ctypes.POINTER(dword)
        ]
        advapi.GetLengthSid.argtypes = [ctypes.c_void_p]
        advapi.GetLengthSid.restype = dword
        query.argtypes = [handle, dword, ctypes.c_void_p, dword, ctypes.POINTER(dword)]
        query.restype = wintypes.LONG
        for step in (kernel.Process32FirstW, kernel.Process32NextW):
            step.argtypes = [handle, ctypes.POINTER(ProcessEntry)]

        def owner_sid(process):
            token = handle()
            if not advapi.OpenProcessToken(process, 8, ctypes.byref(token)):
                return None
            try:
                size = dword()
                advapi.GetTokenInformation(token, 1, None, 0, ctypes.byref(size))
                if not 0 < size.value <= 4096:
                    return None
                data = ctypes.create_string_buffer(size.value)
                if not advapi.GetTokenInformation(token, 1, data, size, ctypes.byref(size)):
                    return None
                sid = ctypes.c_void_p.from_buffer(data).value
                return ctypes.string_at(sid, advapi.GetLengthSid(sid)) if sid else None
            finally:
                kernel.CloseHandle(token)

        current_session = dword()
        current_sid = owner_sid(kernel.GetCurrentProcess())
        if not current_sid or not kernel.ProcessIdToSessionId(os.getpid(), ctypes.byref(current_session)):
            return

        snapshot = kernel.CreateToolhelp32Snapshot(2, 0)
        if snapshot == ctypes.c_void_p(-1).value:
            return
        try:
            entry = ProcessEntry()
            entry.size = ctypes.sizeof(entry)
            found = kernel.Process32FirstW(snapshot, ctypes.byref(entry))
            while found:
                if entry.name.casefold() == "language_server.exe":
                    process = kernel.OpenProcess(0x1000, False, entry.pid)
                    if process:
                        try:
                            session = dword()
                            if kernel.ProcessIdToSessionId(entry.pid, ctypes.byref(session)):
                                path = ctypes.create_unicode_buffer(32768)
                                capacity = dword(len(path))
                                if kernel.QueryFullProcessImageNameW(process, 0, path, ctypes.byref(capacity)):
                                    if LanguageServerDiscovery.validate_candidate(
                                        path.value, session.value, current_session.value,
                                        owner_sid(process), current_sid,
                                    ):
                                        size = dword()
                                        # ProcessCommandLineInformation returns argv from Windows,
                                        # including legacy flags only when actually present.
                                        query(process, 60, None, 0, ctypes.byref(size))
                                        command_line = ""
                                        if ctypes.sizeof(UnicodeString) <= size.value <= 131072:
                                            data = ctypes.create_string_buffer(size.value)
                                            if query(process, 60, data, size, ctypes.byref(size)) == 0:
                                                value = UnicodeString.from_buffer(data)
                                                start = ctypes.addressof(data)
                                                if (value.buffer and value.length % 2 == 0
                                                        and start <= value.buffer
                                                        and value.buffer + value.length <= start + len(data)):
                                                    command_line = ctypes.wstring_at(value.buffer, value.length // 2)
                                        yield int(entry.pid), command_line
                        finally:
                            kernel.CloseHandle(process)
                found = kernel.Process32NextW(snapshot, ctypes.byref(entry))
        finally:
            kernel.CloseHandle(snapshot)

    @staticmethod
    def find_candidates() -> List[Tuple[int, Optional[str]]]:
        """Find same-user, same-session Antigravity language servers."""
        try:
            candidates = []
            for pid, command_line in LanguageServerDiscovery._windows_process_rows():
                match = re.search(r'--csrf_token[=\s]+([a-zA-Z0-9_-]+)', command_line)
                if match is None:
                    match = re.search(r'csrf_token=([a-zA-Z0-9_-]+)', command_line)
                candidates.append((pid, match.group(1) if match else None))
            return candidates
        except (OSError, ValueError, ctypes.ArgumentError):
            logger.debug("Native language server discovery failed")
            return []

    @staticmethod
    def find_process(fetcher: Optional['QuotaFetcher'] = None) -> Tuple[Optional[int], Optional[str]]:
        """
        Finds the unique language_server PID and extracts CSRF token.
        If multiple candidates exist, disambiguates by endpoint identity/readiness probing.
        """
        candidates = LanguageServerDiscovery.find_candidates()
        if not candidates:
            return None, None
        if len(candidates) == 1:
            return candidates[0]

        if fetcher:
            valid = []
            for pid, csrf in candidates:
                ports = LanguageServerDiscovery.find_listening_ports(pid)
                for port in ports:
                    if fetcher.probe_identity(port, csrf):
                        valid.append((pid, csrf))
                        break
            if len(valid) == 1:
                return valid[0]
            logger.warning(f"Multiple ambiguous language_server processes found ({len(valid)} validated). Rejecting ambiguity.")
            return None, None

        logger.warning(f"Multiple unvalidated language_server processes found ({len(candidates)}). Rejecting ambiguity.")
        return None, None

    @staticmethod
    def find_listening_ports(pid: int) -> List[int]:
        """Finds loopback TCP ports listening on 127.0.0.1 owned by target PID."""
        if not isinstance(pid, int) or isinstance(pid, bool) or pid <= 0:
            return []

        # 1. Native Windows TCP table query (fastest, zero console/subprocess allocation)
        if sys.platform == "win32":
            try:
                class MIB_TCPROW_OWNER_PID(ctypes.Structure):
                    _fields_ = [
                        ("dwState", wintypes.DWORD),
                        ("dwLocalAddr", wintypes.DWORD),
                        ("dwLocalPort", wintypes.DWORD),
                        ("dwRemoteAddr", wintypes.DWORD),
                        ("dwRemotePort", wintypes.DWORD),
                        ("dwOwningPid", wintypes.DWORD)
                    ]
                size = wintypes.DWORD(0)
                ctypes.windll.iphlpapi.GetExtendedTcpTable(None, ctypes.byref(size), True, 2, 5, 0)
                buf = ctypes.create_string_buffer(size.value)
                if ctypes.windll.iphlpapi.GetExtendedTcpTable(buf, ctypes.byref(size), True, 2, 5, 0) == 0:
                    num_entries = ctypes.cast(buf, ctypes.POINTER(wintypes.DWORD)).contents.value
                    offset = ctypes.sizeof(wintypes.DWORD)
                    row_size = ctypes.sizeof(MIB_TCPROW_OWNER_PID)
                    native_ports = []
                    for i in range(num_entries):
                        row = MIB_TCPROW_OWNER_PID.from_buffer_copy(buf, offset + i * row_size)
                        if row.dwOwningPid == pid and row.dwState == 2:  # MIB_TCP_STATE_LISTEN
                            if row.dwLocalAddr in (0x0100007F, 0):  # 127.0.0.1 or 0.0.0.0
                                native_ports.append(socket.ntohs(row.dwLocalPort))
                    if native_ports:
                        return list(set(native_ports))
            except Exception as e:
                logger.debug(f"Native TCP table query error: {e}")

        # 2. Hidden PowerShell fallback without shell=True
        try:
            valid_pid = int(pid)
            ps_cmd = f"Get-NetTCPConnection -OwningProcess {valid_pid} -State Listen -ErrorAction SilentlyContinue | Where-Object {{ $_.LocalAddress -eq '127.0.0.1' }} | Select-Object -ExpandProperty LocalPort"
            cmd_args = [
                "powershell",
                "-NoProfile",
                "-NonInteractive",
                "-WindowStyle",
                "Hidden",
                "-Command",
                ps_cmd
            ]
            output = run_hidden_subprocess(cmd_args)
            ports = [int(p.strip()) for p in output.splitlines() if p.strip().isdigit()]
            return list(set(ports))
        except Exception:
            return []


# ============================================================================
# Quota Fetcher & Normalization (Zero Synthetic Data)
# ============================================================================

class QuotaFetcher:
    """Probes Antigravity Connect RPC endpoints and normalizes response without fabrication."""

    def __init__(self):
        self.ssl_ctx = ssl.create_default_context()
        self.ssl_ctx.check_hostname = False
        self.ssl_ctx.verify_mode = ssl.CERT_NONE

    def probe_identity(self, port: int, csrf_token: Optional[str]) -> bool:
        """Probes endpoint to verify authentic Antigravity Language Server."""
        headers = {
            "Content-Type": "application/json",
            "Connect-Protocol-Version": "1"
        }
        if csrf_token:
            headers["X-Codeium-Csrf-Token"] = csrf_token
        payload = {
            "metadata": {
                "ideName": "antigravity",
                "extensionName": "antigravity",
                "locale": "en",
                "ideVersion": "unknown"
            }
        }
        for is_https in (True, False):
            proto = "https" if is_https else "http"
            url = f"{proto}://127.0.0.1:{port}/exa.language_server_pb.LanguageServerService/RetrieveUserQuotaSummary"
            resp = self._make_request(url, payload, headers, is_https)
            if resp is not None:
                return True
        return False

    def _make_request(self, url: str, payload: Dict[str, Any], headers: Dict[str, str], is_https: bool) -> Optional[Dict[str, Any]]:
        req_data = json.dumps(payload).encode("utf-8")
        req = urllib.request.Request(url, data=req_data, headers=headers, method="POST")
        try:
            ctx = self.ssl_ctx if is_https else None
            with open_direct_authenticated_request(req, context=ctx, timeout=4.0, loopback_only=True) as resp:
                if resp.status == 200:
                    raw_body = resp.read()
                    return json.loads(raw_body.decode("utf-8"))
        except Exception:
            return None
        return None

    def fetch_live_quota(self, port: int, csrf_token: Optional[str]) -> Optional[Dict[str, Any]]:
        headers = {
            "Content-Type": "application/json",
            "Connect-Protocol-Version": "1"
        }
        if csrf_token:
            headers["X-Codeium-Csrf-Token"] = csrf_token

        payload = {
            "metadata": {
                "ideName": "antigravity",
                "extensionName": "antigravity",
                "locale": "en",
                "ideVersion": "unknown"
            }
        }

        # Try HTTPS first, fallback to HTTP
        for is_https in (True, False):
            proto = "https" if is_https else "http"
            url_quota = f"{proto}://127.0.0.1:{port}/exa.language_server_pb.LanguageServerService/RetrieveUserQuotaSummary"

            quota_resp = self._make_request(url_quota, payload, headers, is_https)
            if quota_resp:
                tier_name, active_model, available_models = self._fetch_tier_and_model(port, headers, payload, is_https)
                return self._normalize_quota_summary(quota_resp, tier_name, active_model, available_models)

            # Secondary probe: GetUserStatus
            url_status = f"{proto}://127.0.0.1:{port}/exa.language_server_pb.LanguageServerService/GetUserStatus"
            status_resp = self._make_request(url_status, payload, headers, is_https)
            if status_resp and "userStatus" in status_resp:
                return self._normalize_user_status(status_resp["userStatus"], port, headers, payload, is_https)

        return None

    def _fetch_tier_and_model(self, port: int, headers: Dict[str, str], payload: Dict[str, Any], is_https: bool) -> Tuple[Optional[str], Optional[str], Optional[List[Dict[str, Any]]]]:
        proto = "https" if is_https else "http"
        tier_name = None
        active_model = None
        available_models: List[Dict[str, Any]] = []

        try:
            url_status = f"{proto}://127.0.0.1:{port}/exa.language_server_pb.LanguageServerService/GetUserStatus"
            status_resp = self._make_request(url_status, payload, headers, is_https)
            if status_resp and "userStatus" in status_resp:
                user_status = status_resp["userStatus"]
                user_tier = user_status.get("userTier", {})
                if isinstance(user_tier, dict) and user_tier.get("name"):
                    tier_name = user_tier["name"]
                elif user_status.get("planStatus", {}).get("planInfo", {}).get("planName"):
                    tier_name = user_status["planStatus"]["planInfo"]["planName"]
        except Exception:
            pass

        try:
            url_cascade = f"{proto}://127.0.0.1:{port}/exa.language_server_pb.LanguageServerService/GetCascadeModelConfigData"
            cascade_resp = self._make_request(url_cascade, payload, headers, is_https)
            if cascade_resp:
                override = cascade_resp.get("defaultOverrideModelConfig", {})
                target_model_key = None
                if isinstance(override, dict):
                    moa = override.get("modelOrAlias")
                    if isinstance(moa, dict):
                        target_model_key = moa.get("model") or moa.get("alias")
                    elif isinstance(moa, str):
                        target_model_key = moa

                client_configs = cascade_resp.get("clientModelConfigs", [])
                for cfg in client_configs:
                    moa = cfg.get("modelOrAlias", {})
                    m_key = moa.get("model") or moa.get("alias") if isinstance(moa, dict) else moa
                    m_id = cfg.get("modelId") or cfg.get("label") or m_key
                    if m_id and isinstance(m_id, str) and m_id.strip():
                        clean_id = m_id.strip()
                        label = cfg.get("label") or clean_id
                        available_models.append({
                            "id": clean_id,
                            "displayName": label,
                            "isAvailable": True
                        })
                    if target_model_key and m_key == target_model_key:
                        active_model = cfg.get("modelId") or cfg.get("label") or target_model_key
                    elif not target_model_key and cfg.get("isRecommended") and not active_model:
                        active_model = cfg.get("modelId") or cfg.get("label")
        except Exception:
            pass

        models_result = available_models if available_models else None
        return tier_name, active_model, models_result

    def _extract_bucket_values(self, bucket: Dict[str, Any]) -> Tuple[Optional[int], Optional[int]]:
        """Parses direct remainingFraction or nested remaining.remainingFraction."""
        rem_frac = bucket.get("remainingFraction")
        if rem_frac is None and isinstance(bucket.get("remaining"), dict):
            rem_frac = bucket["remaining"].get("remainingFraction")

        rem_pct = None
        if rem_frac is not None and isinstance(rem_frac, (int, float)):
            rem_pct = max(0, min(100, int(round(rem_frac * 100))))

        reset_time_str = bucket.get("resetTime") or bucket.get("reset_time")
        reset_epoch_ms = ISO8601Helper.parse_to_epoch_ms(reset_time_str)

        return rem_pct, reset_epoch_ms

    def _normalize_quota_summary(self, resp: Dict[str, Any], tier_name: Optional[str], active_model: Optional[str], available_models: Optional[List[Dict[str, Any]]] = None) -> Optional[Dict[str, Any]]:
        """Normalizes RetrieveUserQuotaSummary into Schema v1 format without fabrication."""
        if not tier_name or not isinstance(tier_name, str) or not tier_name.strip():
            logger.warning("Collector rejected live snapshot: tier_name is missing or blank")
            return None
        if not active_model or not isinstance(active_model, str) or not active_model.strip():
            logger.warning("Collector rejected live snapshot: active_model is missing or blank")
            return None

        clean_tier = tier_name.strip()
        clean_model = active_model.strip()

        if clean_tier.lower() in ("unknown tier", "unknown"):
            logger.warning("Collector rejected live snapshot: synthesized unknown tier is not permitted")
            return None

        groups = resp.get("groups") or resp.get("response", {}).get("groups", [])
        now_ms = int(time.time() * 1000)

        gemini_weekly: Dict[str, Any] = {"available": False, "remaining_percentage": None, "reset_at_epoch_ms": None}
        gemini_5h: Dict[str, Any] = {"available": False, "remaining_percentage": None, "reset_at_epoch_ms": None}
        claude_weekly: Dict[str, Any] = {"available": False, "remaining_percentage": None, "reset_at_epoch_ms": None}
        claude_5h: Dict[str, Any] = {"available": False, "remaining_percentage": None, "reset_at_epoch_ms": None}

        for group in groups:
            group_name = group.get("displayName", "").lower()
            buckets = group.get("buckets", [])

            is_gemini_group = "gemini" in group_name
            is_claude_group = "claude" in group_name or "gpt" in group_name or "3p" in group_name

            for b in buckets:
                window = b.get("window", "").lower()
                bucket_id = b.get("bucketId", "").lower()
                rem_pct, reset_epoch_ms = self._extract_bucket_values(b)

                is_weekly = window == "weekly" or "weekly" in bucket_id
                is_5h = window == "5h" or "5h" in bucket_id or "5_hour" in bucket_id or "five" in bucket_id

                if is_gemini_group or "gemini" in bucket_id:
                    if is_weekly and rem_pct is not None:
                        gemini_weekly = {"available": True, "remaining_percentage": rem_pct, "reset_at_epoch_ms": reset_epoch_ms}
                    elif is_5h and rem_pct is not None:
                        gemini_5h = {"available": True, "remaining_percentage": rem_pct, "reset_at_epoch_ms": reset_epoch_ms}

                if is_claude_group or "3p" in bucket_id or "claude" in bucket_id:
                    if is_weekly and rem_pct is not None:
                        claude_weekly = {"available": True, "remaining_percentage": rem_pct, "reset_at_epoch_ms": reset_epoch_ms}
                    elif is_5h and rem_pct is not None:
                        claude_5h = {"available": True, "remaining_percentage": rem_pct, "reset_at_epoch_ms": reset_epoch_ms}

        out: Dict[str, Any] = {
            "schema_version": 1,
            "source": "antigravity_ide_language_server",
            "observed_at_epoch_ms": now_ms,
            "source_status": "LIVE",
            "tier_name": clean_tier,
            "active_model": clean_model,
            "gemini": {
                "weekly": gemini_weekly,
                "five_hour": gemini_5h
            },
            "claude_gpt": {
                "weekly": claude_weekly,
                "five_hour": claude_5h
            }
        }
        if available_models:
            out["available_models"] = available_models
        return out

    def _normalize_user_status(self, user_status: Dict[str, Any], port: int, headers: Dict[str, str], payload: Dict[str, Any], is_https: bool) -> Optional[Dict[str, Any]]:
        """Fallback normalization from GetUserStatus without fabricating numbers."""
        now_ms = int(time.time() * 1000)
        tier_name = None
        user_tier = user_status.get("userTier", {})
        if isinstance(user_tier, dict) and user_tier.get("name"):
            tier_name = user_tier["name"]

        model_fetch_res = self._fetch_tier_and_model(port, headers, payload, is_https)
        val_list = list(model_fetch_res) if isinstance(model_fetch_res, (list, tuple)) else []
        active_model = val_list[1] if len(val_list) > 1 else None
        available_models = val_list[2] if len(val_list) > 2 else None

        if not tier_name or not isinstance(tier_name, str) or not tier_name.strip():
            logger.warning("Collector fallback rejected: tier_name is missing or blank")
            return None
        if not active_model or not isinstance(active_model, str) or not active_model.strip():
            logger.warning("Collector fallback rejected: active_model is missing or blank")
            return None

        clean_tier = tier_name.strip()
        clean_model = active_model.strip()

        if clean_tier.lower() in ("unknown tier", "unknown"):
            logger.warning("Collector fallback rejected: synthesized unknown tier is not permitted")
            return None

        # Parse real quota buckets if present in user_status, otherwise fail-closed (available: false)
        gemini_weekly: Dict[str, Any] = {"available": False, "remaining_percentage": None, "reset_at_epoch_ms": None}
        gemini_5h: Dict[str, Any] = {"available": False, "remaining_percentage": None, "reset_at_epoch_ms": None}
        claude_weekly: Dict[str, Any] = {"available": False, "remaining_percentage": None, "reset_at_epoch_ms": None}
        claude_5h: Dict[str, Any] = {"available": False, "remaining_percentage": None, "reset_at_epoch_ms": None}

        for key in ("quotaStatus", "quotas", "buckets", "planStatus"):
            section = user_status.get(key)
            if isinstance(section, dict):
                for b_name, b_val in section.items():
                    if isinstance(b_val, dict):
                        rem_pct, reset_epoch_ms = self._extract_bucket_values(b_val)
                        if rem_pct is not None:
                            if "gemini" in b_name.lower() and "5" in b_name:
                                gemini_5h = {"available": True, "remaining_percentage": rem_pct, "reset_at_epoch_ms": reset_epoch_ms}
                            elif "gemini" in b_name.lower() and "week" in b_name:
                                gemini_weekly = {"available": True, "remaining_percentage": rem_pct, "reset_at_epoch_ms": reset_epoch_ms}
                            elif any(pool in b_name.lower() for pool in ("claude", "gpt", "3p")):
                                normalized_name = b_name.lower()
                                if "week" in normalized_name:
                                    claude_weekly = {"available": True, "remaining_percentage": rem_pct, "reset_at_epoch_ms": reset_epoch_ms}
                                elif any(window in normalized_name for window in ("5h", "5_hour", "five_hour")):
                                    claude_5h = {"available": True, "remaining_percentage": rem_pct, "reset_at_epoch_ms": reset_epoch_ms}

        out: Dict[str, Any] = {
            "schema_version": 1,
            "source": "antigravity_ide_language_server_fallback",
            "observed_at_epoch_ms": now_ms,
            "source_status": "LIVE",
            "tier_name": clean_tier,
            "active_model": clean_model,
            "gemini": {
                "weekly": gemini_weekly,
                "five_hour": gemini_5h
            },
            "claude_gpt": {
                "weekly": claude_weekly,
                "five_hour": claude_5h
            }
        }
        if available_models:
            out["available_models"] = available_models
        return out


# ============================================================================
# Collector Service
# ============================================================================

class CollectorService:
    """Manages background polling, discovery, and state caching."""

    def __init__(self, poll_interval: int = 60):
        self.poll_interval = poll_interval
        self.fetcher = QuotaFetcher()
        self.openai_fetcher = OpenAiUsageFetcher()
        self.latest_snapshot: Optional[Dict[str, Any]] = None
        self.last_observed_epoch_ms: int = 0
        self.is_live: bool = False
        self.lock = threading.Lock()
        self.stop_event = threading.Event()

    def start(self):
        self.thread = threading.Thread(target=self._run_loop, daemon=True)
        self.thread.start()
        logger.info(f"Collector polling thread started (interval: {self.poll_interval}s)")

    def stop(self):
        self.stop_event.set()

    def get_token_history_snapshot(self) -> Dict[str, Any]:
        """Returns the CLI-only token history summary; never creates the storage folder."""
        return get_token_history_snapshot(get_secure_storage_dir(create=False) / "token_history.sqlite3")

    def get_codex_snapshot(self) -> Dict[str, Any]:
        """Returns sanitized CODEX plan and OpenAI API usage snapshot."""
        now_ms = int(time.time() * 1000)
        plan_snap = CodexPlanSnapshotManager.get_snapshot()
        api_snap = self.openai_fetcher.fetch_sanitized_usage(get_openai_admin_key(), get_openai_budget_usd())
        return {
            "schema_version": 1,
            "observed_at_epoch_ms": now_ms,
            "source_status": "LIVE",
            "codex_plan": plan_snap,
            "openai_api": api_snap
        }

    def get_claude_snapshot(self) -> Dict[str, Any]:
        """Returns sanitized standalone Claude Code plan quota snapshot."""
        return ClaudeCodeQuotaManager.get_snapshot()

    def get_snapshot(self) -> Dict[str, Any]:
        with self.lock:
            codex_plan = CodexPlanSnapshotManager.get_snapshot()
            openai_api = self.openai_fetcher.fetch_sanitized_usage(get_openai_admin_key(), get_openai_budget_usd())
            codex_section = {
                "plan_limits": codex_plan,
                "api_usage": openai_api
            }

            if self.latest_snapshot:
                snapshot = dict(self.latest_snapshot)
                if not self.is_live:
                    snapshot["source_status"] = "CACHED"
                snapshot["codex"] = codex_section
                return snapshot

            # Fail-closed offline snapshot
            return {
                "schema_version": 1,
                "source": "antigravity_bridge_collector",
                "observed_at_epoch_ms": 0,
                "source_status": "UNAVAILABLE",
                "tier_name": "Unavailable",
                "active_model": None,
                "gemini": {
                    "weekly": {"available": False, "remaining_percentage": None, "reset_at_epoch_ms": None},
                    "five_hour": {"available": False, "remaining_percentage": None, "reset_at_epoch_ms": None}
                },
                "claude_gpt": {
                    "weekly": {"available": False, "remaining_percentage": None, "reset_at_epoch_ms": None},
                    "five_hour": {"available": False, "remaining_percentage": None, "reset_at_epoch_ms": None}
                },
                "codex": codex_section
            }

    def poll_once(self) -> bool:
        pid, csrf_token = LanguageServerDiscovery.find_process(self.fetcher)
        if not pid:
            with self.lock:
                self.is_live = False
            return False

        ports = LanguageServerDiscovery.find_listening_ports(pid)
        if not ports:
            with self.lock:
                self.is_live = False
            return False

        for port in ports:
            snapshot = self.fetcher.fetch_live_quota(port, csrf_token)
            if snapshot:
                with self.lock:
                    self.latest_snapshot = snapshot
                    self.last_observed_epoch_ms = snapshot["observed_at_epoch_ms"]
                    self.is_live = True
                logger.info("Successfully fetched and normalized live quota snapshot")
                return True

        with self.lock:
            self.is_live = False
        return False

    def _run_loop(self):
        while not self.stop_event.is_set():
            self.poll_once()
            self.stop_event.wait(self.poll_interval)


# ============================================================================
# HTTP Bridge Server (Hardened & Authenticated)
# ============================================================================

def get_persisted_python_interpreter() -> str:
    """Returns the resolved pythonw.exe or python.exe path for this installation."""
    script_dir = Path(__file__).resolve().parent
    for sub in ["python", "runtime"]:
        cand_w = script_dir / sub / "pythonw.exe"
        if cand_w.exists():
            return str(cand_w)
        cand = script_dir / sub / "python.exe"
        if cand.exists():
            return str(cand)

    python_dir = Path(sys.executable).parent
    pythonw_candidate = python_dir / "pythonw.exe"
    return str(pythonw_candidate) if pythonw_candidate.exists() else sys.executable


def save_persisted_python_interpreter(interpreter_path: Optional[str] = None) -> bool:
    """Persists the exact python interpreter path for zero-console VBS controller execution."""
    target_path = interpreter_path or get_persisted_python_interpreter()
    try:
        storage_dir = get_secure_storage_dir()
        storage_dir.mkdir(parents=True, exist_ok=True)
        (storage_dir / "python_interpreter.txt").write_text(target_path, encoding="utf-8")
        return True
    except Exception as e:
        logger.error(f"Failed to save python interpreter path: {e}")
        return False


def install_startup_shortcut(script_path: str, port: int) -> bool:
    startup_dir = Path(os.getenv("APPDATA", "")) / "Microsoft" / "Windows" / "Start Menu" / "Programs" / "Startup"
    if not startup_dir.exists():
        logger.error(f"Startup directory does not exist: {startup_dir}")
        return False

    vbs_path = startup_dir / "AntigravityLimitsBridge.vbs"
    tmp_vbs = startup_dir / f"AntigravityLimitsBridge_{uuid.uuid4().hex[:8]}.tmp"
    python_exe = get_persisted_python_interpreter()
    script_abs = Path(script_path).resolve()

    try:
        # 1. Write new launcher content to temporary sibling file
        vbs_content = f'''Set WshShell = CreateObject("WScript.Shell")
WshShell.Run """{python_exe}"" ""{script_abs}"" --host 127.0.0.1 --port {port}", 0, False
'''
        tmp_vbs.write_text(vbs_content, encoding="utf-8")

        # 2. Persist and validate exact interpreter path
        if not save_persisted_python_interpreter(python_exe):
            logger.error("Failed to persist python interpreter path. Aborting startup shortcut installation.")
            tmp_vbs.unlink(missing_ok=True)
            return False

        storage_dir = get_secure_storage_dir()
        interpreter_file = storage_dir / "python_interpreter.txt"
        if not interpreter_file.exists() or interpreter_file.read_text(encoding="utf-8").strip() != python_exe:
            logger.error("Persisted python interpreter verification failed.")
            tmp_vbs.unlink(missing_ok=True)
            return False

        # 3. Atomically replace the Startup VBS
        tmp_vbs.replace(vbs_path)
        logger.info(f"Installed background auto-start script to: {vbs_path}")
        return True
    except Exception as e:
        logger.error(f"Failed to install startup shortcut: {e}")
        try:
            tmp_vbs.unlink(missing_ok=True)
        except Exception:
            pass
        return False


def uninstall_startup_shortcut() -> bool:
    startup_dir = Path(os.getenv("APPDATA", "")) / "Microsoft" / "Windows" / "Start Menu" / "Programs" / "Startup"
    vbs_path = startup_dir / "AntigravityLimitsBridge.vbs"
    if vbs_path.exists():
        try:
            vbs_path.unlink()
            logger.info(f"Removed startup script: {vbs_path}")
            return True
        except Exception as e:
            logger.error(f"Failed to delete startup script: {e}")
            return False
    logger.info("Startup script was not installed.")
    return True


def uninstall_collector(remove_credentials: bool = False) -> bool:
    """
    Uninstalls collector: stops running process, removes scheduled task / startup shortcut,
    and optionally purges DPAPI credentials/storage if requested.
    Preserves bridge.sec credentials by default for safe upgrade/reinstall.
    """
    logger.info("Initiating collector uninstallation...")
    # 1. Stop background process
    stop_running_collector()

    # 2. Remove scheduled task and legacy startup shortcut
    task_removed = run_windows_task_manager("Uninstall")
    shortcut_removed = uninstall_startup_shortcut()

    # 3. Clean pairing and lock files
    global_pairing_manager.clear_pairing_state()
    storage_dir = get_secure_storage_dir()
    lock_file = storage_dir / "collector.lock"
    if lock_file.exists():
        try:
            lock_file.unlink(missing_ok=True)
        except Exception:
            pass

    # 4. If remove_credentials requested, purge bridge.sec and storage directory
    if remove_credentials:
        logger.info("Purging local credentials and secure storage per operator request...")
        for fname in ["bridge.sec", "openai.sec", "budget.json", "codex_snapshot.json", "claude_snapshot.json", "openai_snapshot.json", "python_interpreter.txt", "collector.log"]:
            p = storage_dir / fname
            if p.exists():
                try:
                    p.unlink(missing_ok=True)
                except Exception as e:
                    logger.warning(f"Could not remove {p}: {e}")
        try:
            storage_dir.rmdir()
        except Exception:
            pass
        logger.info("Collector credentials and storage completely removed.")
    else:
        logger.info("Collector stopped and startup removed. Credentials preserved in secure storage.")

    return task_removed or shortcut_removed


def _is_pid_alive_native(pid: int) -> bool:
    """Checks if process PID exists and is running at the OS level."""
    if not isinstance(pid, int) or isinstance(pid, bool) or pid <= 0:
        return False
    if sys.platform == "win32":
        try:
            kernel32 = ctypes.windll.kernel32
            SYNCHRONIZE = 0x00100000
            PROCESS_QUERY_LIMITED_INFORMATION = 0x1000
            handle = kernel32.OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION | SYNCHRONIZE, False, pid)
            if handle:
                try:
                    exit_code = wintypes.DWORD()
                    if kernel32.GetExitCodeProcess(handle, ctypes.byref(exit_code)):
                        return exit_code.value == 259  # STILL_ACTIVE
                    return True
                finally:
                    kernel32.CloseHandle(handle)
            return False
        except Exception:
            return False
    else:
        try:
            os.kill(pid, 0)
            return True
        except OSError:
            return False


def is_port_listening(port: int, host: str = "127.0.0.1") -> bool:
    """Checks if a TCP port is currently listening on specified host."""
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        s.settimeout(0.5)
        try:
            return s.connect_ex((host, port)) == 0
        except Exception:
            return False


def is_verified_collector_process(
    pid: int,
    lock_metadata: Optional[Dict[str, Any]] = None,
    require_listening_port: bool = False,
    expected_port: Optional[int] = None
) -> bool:
    """
    Verifies that target PID is an authentic, running Antigravity collector instance
    belonging to the current Windows user SID, logon session, running Python, and
    matching exact process creation time, exact canonical script path, loopback server arguments,
    and listening port ownership.
    Fail closed on ANY check failure or exception.
    """
    if not isinstance(pid, int) or isinstance(pid, bool) or pid <= 0:
        return False

    if sys.platform != "win32":
        return _is_pid_alive_native(pid)

    kernel32 = ctypes.windll.kernel32
    advapi32 = ctypes.windll.advapi32

    # 1. Open process handle with limited query information
    SYNCHRONIZE = 0x00100000
    PROCESS_QUERY_LIMITED_INFORMATION = 0x1000
    h_proc = kernel32.OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION | SYNCHRONIZE, False, pid)
    if not h_proc:
        return False

    try:
        # 2. Check Process Creation Time (exact FILETIME)
        class FILETIME(ctypes.Structure):
            _fields_ = [("dwLowDateTime", wintypes.DWORD), ("dwHighDateTime", wintypes.DWORD)]
        kernel32.GetProcessTimes.argtypes = [
            wintypes.HANDLE,
            ctypes.POINTER(FILETIME),
            ctypes.POINTER(FILETIME),
            ctypes.POINTER(FILETIME),
            ctypes.POINTER(FILETIME)
        ]
        kernel32.GetProcessTimes.restype = wintypes.BOOL

        c_t, e_t, k_t, u_t = FILETIME(), FILETIME(), FILETIME(), FILETIME()
        if not kernel32.GetProcessTimes(h_proc, ctypes.byref(c_t), ctypes.byref(e_t), ctypes.byref(k_t), ctypes.byref(u_t)):
            logger.warning(f"GetProcessTimes failed for PID {pid}.")
            return False

        proc_create_time_ns = (c_t.dwHighDateTime << 32) | c_t.dwLowDateTime
        if not proc_create_time_ns:
            logger.warning(f"Process PID {pid} returned null creation FILETIME.")
            return False

        if lock_metadata and lock_metadata.get("proc_create_time_ns") is not None:
            expected_ns = lock_metadata.get("proc_create_time_ns")
            if proc_create_time_ns != expected_ns:
                logger.warning(f"Process PID {pid} creation time ({proc_create_time_ns}) != expected ({expected_ns}). Rejecting reused PID.")
                return False
        elif lock_metadata:
            logger.warning(f"Lock metadata lacks exact proc_create_time_ns for PID {pid}.")
            return False

        # 3. Check Session ID
        proc_session_id = wintypes.DWORD()
        curr_session_id = wintypes.DWORD()
        if not kernel32.ProcessIdToSessionId(pid, ctypes.byref(proc_session_id)) or \
           not kernel32.ProcessIdToSessionId(kernel32.GetCurrentProcessId(), ctypes.byref(curr_session_id)):
            logger.warning(f"ProcessIdToSessionId query failed for PID {pid}.")
            return False

        if proc_session_id.value != curr_session_id.value:
            logger.warning(f"Process PID {pid} session ({proc_session_id.value}) != current ({curr_session_id.value}).")
            return False

        # 4. Check Executable Image Name (must be python.exe or pythonw.exe)
        image_buf = (ctypes.c_wchar * 1024)()
        buf_size = wintypes.DWORD(1024)
        if not kernel32.QueryFullProcessImageNameW(h_proc, 0, image_buf, ctypes.byref(buf_size)):
            logger.warning(f"QueryFullProcessImageNameW failed for PID {pid}.")
            return False

        image_name = image_buf.value.lower()
        if not (image_name.endswith("python.exe") or image_name.endswith("pythonw.exe")):
            logger.warning(f"Process PID {pid} executable image '{image_name}' is not Python.")
            return False

        # 5. Check User SID
        advapi32.OpenProcessToken.argtypes = [wintypes.HANDLE, wintypes.DWORD, ctypes.POINTER(wintypes.HANDLE)]
        advapi32.OpenProcessToken.restype = wintypes.BOOL
        advapi32.GetTokenInformation.argtypes = [wintypes.HANDLE, wintypes.DWORD, ctypes.c_void_p, wintypes.DWORD, ctypes.POINTER(wintypes.DWORD)]
        advapi32.GetTokenInformation.restype = wintypes.BOOL
        advapi32.ConvertSidToStringSidW.argtypes = [ctypes.c_void_p, ctypes.POINTER(ctypes.c_wchar_p)]
        advapi32.ConvertSidToStringSidW.restype = wintypes.BOOL

        def get_sid_for_handle(handle: wintypes.HANDLE) -> Optional[str]:
            TOKEN_QUERY = 0x0008
            h_token = wintypes.HANDLE()
            if not advapi32.OpenProcessToken(handle, TOKEN_QUERY, ctypes.byref(h_token)):
                return None
            try:
                class SID_AND_ATTRIBUTES(ctypes.Structure):
                    _fields_ = [("Sid", ctypes.c_void_p), ("Attributes", wintypes.DWORD)]
                class TOKEN_USER(ctypes.Structure):
                    _fields_ = [("User", SID_AND_ATTRIBUTES)]
                buf = (ctypes.c_byte * 256)()
                ret_len = wintypes.DWORD()
                if not advapi32.GetTokenInformation(h_token, 1, buf, 256, ctypes.byref(ret_len)):
                    return None
                token_user = TOKEN_USER.from_buffer(buf)
                p_str = ctypes.c_wchar_p()
                if not advapi32.ConvertSidToStringSidW(token_user.User.Sid, ctypes.byref(p_str)):
                    return None
                sid_val = p_str.value
                kernel32.LocalFree(p_str)
                return sid_val
            finally:
                kernel32.CloseHandle(h_token)

        target_sid = get_sid_for_handle(h_proc)
        curr_h_proc = kernel32.GetCurrentProcess()
        curr_sid = get_sid_for_handle(curr_h_proc)
        if not target_sid or not curr_sid or target_sid != curr_sid:
            logger.warning(f"Process PID {pid} SID does not match current user SID.")
            return False

        # 6. Check Command Line: Exact Canonical Script Path and Server Arguments
        try:
            sys_root = os.environ.get("SystemRoot", r"C:\Windows")
            powershell_exe = os.path.join(sys_root, "System32", "WindowsPowerShell", "v1.0", "powershell.exe")
            if not os.path.isfile(powershell_exe):
                powershell_exe = "powershell.exe"
            query_script = Path(__file__).resolve().parent / "query_process_command_line.ps1"
            if not query_script.is_file():
                return False
            out = run_hidden_subprocess([powershell_exe, "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-File", str(query_script), "-ProcessId", str(pid)])
            cmdline = out.strip() if out else ""
            if not cmdline:
                logger.warning(f"Unable to query command line for PID {pid}.")
                return False

            try:
                tokens = shlex.split(cmdline, posix=False)
            except Exception:
                tokens = cmdline.split()
            tokens = [t.strip().strip('"').strip("'") for t in tokens if t.strip()]

            canonical_script = str(Path(lock_metadata["canonical_script_path"]).resolve()).lower() if (lock_metadata and lock_metadata.get("canonical_script_path")) else str(Path(__file__).resolve()).lower()
            target_port = expected_port if expected_port is not None else (int(lock_metadata.get("port", 8765)) if lock_metadata else 8765)

            if expected_port is not None and lock_metadata and "port" in lock_metadata:
                if int(lock_metadata["port"]) != expected_port:
                    logger.warning(f"Lock metadata port {lock_metadata['port']} != expected {expected_port}.")
                    return False

            # Require exact canonical script path match across argument tokens
            has_exact_script = False
            for t in tokens:
                try:
                    if str(Path(t).resolve()).lower() == canonical_script:
                        has_exact_script = True
                        break
                except Exception:
                    pass

            if not has_exact_script:
                logger.warning(f"Process PID {pid} command line does not match exact canonical script '{canonical_script}': {cmdline}")
                return False

            # Verify server arguments: --host 127.0.0.1 and --port <target_port>
            host_val = None
            port_val = None
            storage_dir_val = None
            for idx, token in enumerate(tokens):
                t_lower = token.lower()
                if t_lower == "--host" and idx + 1 < len(tokens):
                    host_val = tokens[idx + 1]
                elif t_lower.startswith("--host="):
                    host_val = token.split("=", 1)[1]
                elif t_lower == "--port" and idx + 1 < len(tokens):
                    port_val = tokens[idx + 1]
                elif t_lower.startswith("--port="):
                    port_val = token.split("=", 1)[1]
                elif t_lower == "--storage-dir" and idx + 1 < len(tokens):
                    storage_dir_val = tokens[idx + 1]
                elif t_lower.startswith("--storage-dir="):
                    storage_dir_val = token.split("=", 1)[1]

            if host_val != "127.0.0.1":
                logger.warning(f"Process PID {pid} host argument '{host_val}' != 127.0.0.1.")
                return False

            if port_val != str(target_port):
                logger.warning(f"Process PID {pid} port argument '{port_val}' != {target_port}.")
                return False

            if lock_metadata and "storage_dir" in lock_metadata:
                expected_storage = lock_metadata["storage_dir"].strip().lower()
                if storage_dir_val:
                    actual_storage = str(Path(storage_dir_val).resolve()).lower()
                else:
                    actual_storage = str(get_secure_storage_dir(create=False).resolve()).lower()
                if actual_storage != expected_storage:
                    logger.warning(f"Process PID {pid} storage-dir '{actual_storage}' != expected '{expected_storage}'.")
                    return False

        except Exception as e:
            logger.debug(f"Command line validation error for PID {pid}: {e}")
            return False

        # 7. Check Port Ownership
        if require_listening_port:
            if not is_port_listening(target_port):
                logger.warning(f"Port {target_port} is not listening for PID {pid}.")
                return False
            owned_ports = LanguageServerDiscovery.find_listening_ports(pid)
            if target_port not in owned_ports:
                logger.warning(f"Port {target_port} is listening but PID {pid} is not the owner (owned: {owned_ports}).")
                return False
        else:
            if is_port_listening(target_port):
                owned_ports = LanguageServerDiscovery.find_listening_ports(pid)
                if target_port not in owned_ports:
                    logger.warning(f"Port {target_port} is listening but PID {pid} is not the owner (owned: {owned_ports}).")
                    return False

        return True
    except Exception as e:
        logger.debug(f"Process verification exception for PID {pid}: {e}")
        return False
    finally:
        kernel32.CloseHandle(h_proc)


class SingleInstanceLock:
    """Guarantees strictly one collector process instance is running at a time using atomic OS primitives and lifetime mutex."""

    def __init__(self, lock_file: Optional[Path] = None, port: int = 8765):
        self.lock_file = lock_file or (get_secure_storage_dir(create=False) / "collector.lock")
        self.port = port
        self.owner_nonce: Optional[str] = None
        self.is_locked: bool = False
        self.h_mutex = None

    def acquire(self) -> bool:
        if self.is_locked:
            return True

        # 1. Mutex acquisition on Windows (Strict Fail-Closed)
        if sys.platform == "win32":
            kernel32 = ctypes.windll.kernel32
            kernel32.CreateMutexW.argtypes = [ctypes.c_void_p, wintypes.BOOL, wintypes.LPCWSTR]
            kernel32.CreateMutexW.restype = wintypes.HANDLE
            kernel32.GetLastError.argtypes = []
            kernel32.GetLastError.restype = wintypes.DWORD

            ERROR_ALREADY_EXISTS = 183
            mutex_name = f"Local\\AntigravityLimits_{hashlib.sha256(str(self.lock_file.resolve()).lower().encode()).hexdigest()[:16]}"
            try:
                h_mutex = kernel32.CreateMutexW(None, True, mutex_name)
                err = kernel32.GetLastError()
            except Exception as e:
                logger.error(f"Named mutex creation failed with exception: {e}")
                return False

            if not h_mutex or err == ERROR_ALREADY_EXISTS:
                if h_mutex:
                    kernel32.CloseHandle(h_mutex)
                logger.warning("Named mutex acquisition failed or already held by another collector.")
                return False
            self.h_mutex = h_mutex

        # 2. Inspect existing lock file if present
        if self.lock_file.exists():
            try:
                content = self.lock_file.read_text(encoding="utf-8").strip()
                if content:
                    try:
                        meta = json.loads(content)
                        pid = int(meta.get("pid", 0))
                        nonce = meta.get("owner_nonce")
                    except Exception:
                        pid = int(content) if content.isdigit() else 0
                        meta = None
                        nonce = None

                    if self.owner_nonce and nonce == self.owner_nonce and pid == os.getpid():
                        self.is_locked = True
                        return True

                    if pid > 0:
                        if _is_pid_alive_native(pid):
                            # Live PID: Fail closed, keep lock, deny acquisition
                            if is_verified_collector_process(pid, meta):
                                logger.warning(f"Another verified collector instance is already running with PID {pid}")
                            else:
                                logger.warning(f"Live unverified process PID {pid} holds lock file. Denying acquisition.")
                            if self.h_mutex:
                                ctypes.windll.kernel32.CloseHandle(self.h_mutex)
                                self.h_mutex = None
                            return False
                        else:
                            # Dead PID: safe to remove stale lock file
                            try:
                                self.lock_file.unlink(missing_ok=True)
                            except Exception:
                                pass
                    else:
                        if is_port_listening(self.port):
                            logger.warning(f"Malformed lock file while port {self.port} is listening. Denying acquisition.")
                            if self.h_mutex:
                                ctypes.windll.kernel32.CloseHandle(self.h_mutex)
                                self.h_mutex = None
                            return False
                        else:
                            try:
                                self.lock_file.unlink(missing_ok=True)
                            except Exception:
                                pass
            except Exception as e:
                logger.error(f"Error inspecting lock file: {e}")
                if is_port_listening(self.port):
                    if self.h_mutex:
                        ctypes.windll.kernel32.CloseHandle(self.h_mutex)
                        self.h_mutex = None
                    return False

        # 3. Exact process creation FILETIME on Windows (Strict Fail-Closed)
        proc_create_time_ns = None
        if sys.platform == "win32":
            try:
                class FILETIME(ctypes.Structure):
                    _fields_ = [("dwLowDateTime", wintypes.DWORD), ("dwHighDateTime", wintypes.DWORD)]
                c_t, e_t, k_t, u_t = FILETIME(), FILETIME(), FILETIME(), FILETIME()
                h_curr = ctypes.windll.kernel32.OpenProcess(0x1000, False, os.getpid())
                if h_curr:
                    res = ctypes.windll.kernel32.GetProcessTimes(h_curr, ctypes.byref(c_t), ctypes.byref(e_t), ctypes.byref(k_t), ctypes.byref(u_t))
                    ctypes.windll.kernel32.CloseHandle(h_curr)
                    if res:
                        proc_create_time_ns = (c_t.dwHighDateTime << 32) | c_t.dwLowDateTime
            except Exception as e:
                logger.error(f"Failed to query process creation time: {e}")

            if proc_create_time_ns is None or proc_create_time_ns == 0:
                logger.error("Unable to obtain exact process creation FILETIME on Windows. Denying lock acquisition.")
                if self.h_mutex:
                    try:
                        ctypes.windll.kernel32.CloseHandle(self.h_mutex)
                    except Exception:
                        pass
                    self.h_mutex = None
                return False

        # Fail closed if target port is already listening (unrelated occupant safeguard)
        if is_port_listening(self.port):
            logger.warning(f"Target port {self.port} is already listening. Denying lock acquisition.")
            if self.h_mutex:
                try:
                    ctypes.windll.kernel32.CloseHandle(self.h_mutex)
                except Exception:
                    pass
                self.h_mutex = None
            return False

        # 4. Atomic creation using O_CREAT | O_EXCL
        nonce = uuid.uuid4().hex
        try:
            self.lock_file.parent.mkdir(parents=True, exist_ok=True)
            fd = os.open(str(self.lock_file), os.O_CREAT | os.O_EXCL | os.O_RDWR)
            try:
                current_storage = str(get_secure_storage_dir(create=False).resolve()).lower()
                payload = json.dumps({
                    "pid": os.getpid(),
                    "created_at_epoch": time.time(),
                    "proc_create_time_ns": proc_create_time_ns,
                    "canonical_script_path": str(Path(__file__).resolve()).lower(),
                    "port": self.port,
                    "storage_dir": current_storage,
                    "owner_nonce": nonce,
                    "script": "antigravity_collector.py"
                }, indent=2)
                os.write(fd, payload.encode("utf-8"))
            finally:
                os.close(fd)

            self.owner_nonce = nonce
            self.is_locked = True
            return True
        except (FileExistsError, OSError) as e:
            logger.warning(f"Single-instance lock acquisition collision: {e}")
            if self.h_mutex:
                try:
                    ctypes.windll.kernel32.CloseHandle(self.h_mutex)
                except Exception:
                    pass
                self.h_mutex = None
            return False

    def release(self):
        if not self.is_locked:
            return

        try:
            if self.lock_file.exists():
                content = self.lock_file.read_text(encoding="utf-8").strip()
                if content:
                    try:
                        meta = json.loads(content)
                        if meta.get("owner_nonce") == self.owner_nonce and int(meta.get("pid", 0)) == os.getpid():
                            self.lock_file.unlink(missing_ok=True)
                            logger.info("Released single-instance lock.")
                    except Exception:
                        pass
        except Exception as e:
            logger.warning(f"Failed to release lock file safely: {e}")
        finally:
            if sys.platform == "win32" and self.h_mutex:
                try:
                    ctypes.windll.kernel32.CloseHandle(self.h_mutex)
                except Exception:
                    pass
                self.h_mutex = None
            self.is_locked = False
            self.owner_nonce = None

    @staticmethod
    def get_verified_owner(
        lock_file: Optional[Path] = None,
        require_listening: bool = False,
        expected_port: Optional[int] = None
    ) -> Optional[Dict[str, Any]]:
        file_path = lock_file or (get_secure_storage_dir(create=False) / "collector.lock")
        if not file_path.exists():
            return None
        try:
            content = file_path.read_text(encoding="utf-8").strip()
            if not content:
                return None
            try:
                meta = json.loads(content)
                pid = int(meta.get("pid", 0))
            except Exception:
                pid = int(content) if content.isdigit() else 0
                meta = {"pid": pid}

            if expected_port is not None and "port" in meta:
                if int(meta["port"]) != expected_port:
                    return None

            if pid > 0 and is_verified_collector_process(pid, meta, require_listening_port=require_listening, expected_port=expected_port):
                meta["pid"] = pid
                return meta
        except Exception:
            pass
        return None

    @staticmethod
    def get_running_pid(
        lock_file: Optional[Path] = None,
        require_listening: bool = False,
        expected_port: Optional[int] = None
    ) -> Optional[int]:
        owner = SingleInstanceLock.get_verified_owner(lock_file, require_listening=require_listening, expected_port=expected_port)
        return owner["pid"] if owner else None


def stop_running_collector(lock_file: Optional[Path] = None, timeout_sec: float = 5.0) -> bool:
    """Stops running background collector process if and only if its identity is verified."""
    target_lock_file = lock_file or (get_secure_storage_dir(create=False) / "collector.lock")
    if not target_lock_file.exists():
        logger.info("No active collector instance found.")
        return True

    try:
        content = target_lock_file.read_text(encoding="utf-8").strip()
    except Exception as e:
        logger.error(f"Failed to read lock file: {e}")
        if is_port_listening(8765):
            return False
        target_lock_file.unlink(missing_ok=True)
        return True

    if not content:
        if is_port_listening(8765):
            return False
        target_lock_file.unlink(missing_ok=True)
        return True

    meta = None
    pid = 0
    try:
        meta = json.loads(content)
        pid = int(meta.get("pid", 0))
    except Exception:
        pid = int(content) if content.isdigit() else 0

    if pid <= 0:
        if is_port_listening(8765):
            logger.error("Lock file has invalid PID while port 8765 is occupied. Refusing to delete lock.")
            return False
        target_lock_file.unlink(missing_ok=True)
        return True

    # Check if PID is alive at OS level
    if _is_pid_alive_native(pid):
        # Live PID: check verified identity
        if is_verified_collector_process(pid, meta):
            try:
                if sys.platform == "win32":
                    run_hidden_subprocess(["taskkill", "/F", "/PID", str(pid)])
                else:
                    os.kill(pid, 15)

                start_wait = time.time()
                while time.time() - start_wait < timeout_sec:
                    if not _is_pid_alive_native(pid):
                        target_lock_file.unlink(missing_ok=True)
                        logger.info(f"Stopped collector process PID {pid}")
                        return True
                    time.sleep(0.1)

                logger.error(f"Collector process PID {pid} did not exit within {timeout_sec}s timeout.")
                return False
            except Exception as e:
                logger.error(f"Failed to stop collector process PID {pid}: {e}")
                return False
        else:
            logger.warning(f"Target PID {pid} is running but failed identity verification. Refusing to stop or delete lock.")
            return False
    else:
        # Dead PID: safe to remove stale lock
        target_lock_file.unlink(missing_ok=True)
        logger.info(f"Removed stale lock for terminated PID {pid}.")
        return True


def show_gui_pairing_code(code: str) -> None:
    """Displays 6-digit one-time pairing code via native Windows GUI dialog without recurring consoles."""
    msg = (
        f"Your One-Time 6-Digit Pairing Code is:\n\n"
        f"        {code}\n\n"
        f"• Enter this in the AGY / NEXUS Android app.\n"
        f"• Valid for 5 minutes.\n"
        f"• Automatically expires after single use."
    )
    title = "Antigravity Limits - Pairing Code"
    if sys.platform == "win32":
        try:
            MB_ICONINFORMATION = 0x40
            MB_TOPMOST = 0x40000
            ctypes.windll.user32.MessageBoxW(0, msg, title, MB_ICONINFORMATION | MB_TOPMOST)
            return
        except Exception:
            pass
    print(f"\n=======================================================\n{msg}\n=======================================================\n")


def show_gui_pairing_error(port: int = 8765) -> None:
    """Displays native Windows GUI error dialog when collector is offline/unverified during pairing attempt."""
    msg = (
        f"Antigravity Limits Collector is not running or unverified on port {port}.\n\n"
        f"Please start or repair the background collector first before generating a pairing code."
    )
    title = "Antigravity Limits - Collector Offline"
    if sys.platform == "win32":
        try:
            MB_ICONERROR = 0x10
            MB_TOPMOST = 0x40000
            ctypes.windll.user32.MessageBoxW(0, msg, title, MB_ICONERROR | MB_TOPMOST)
            return
        except Exception:
            pass
    print(f"\n[ERROR] {msg}\n")


def repair_collector(port: int = 8765, timeout_sec: float = 5.0) -> bool:
    """
    Executes fail-closed clean recovery sequence and restarts hidden collector instance.
    Returns True only when the replacement instance and port ownership are verified.
    Cleans up the launched child process and matching lock on timeout.
    """
    logger.info("Executing collector repair sequence...")

    # 1. Stop existing verified collector
    if not stop_running_collector(timeout_sec=timeout_sec):
        logger.error("Collector repair aborted: unable to stop existing verified collector instance.")
        return False

    # 2. Bounded wait for port release
    start_port_wait = time.time()
    while time.time() - start_port_wait < timeout_sec:
        if not is_port_listening(port):
            break
        time.sleep(0.2)
    else:
        logger.error(f"Collector repair aborted: port {port} is still occupied after stopping collector.")
        return False

    # 3. Clean pairing state and stale dead lock
    global_pairing_manager.clear_pairing_state()
    lock_file = get_secure_storage_dir() / "collector.lock"
    if lock_file.exists():
        try:
            content = lock_file.read_text(encoding="utf-8").strip()
            if content:
                meta = json.loads(content)
                pid = int(meta.get("pid", 0))
                if pid <= 0 or not _is_pid_alive_native(pid):
                    lock_file.unlink(missing_ok=True)
            else:
                lock_file.unlink(missing_ok=True)
        except Exception:
            pass

    # 4. Refresh / verify bridge token and startup registration
    get_or_create_bridge_token()
    task_repaired = run_windows_task_manager("Repair", port)
    # Also ensure legacy shortcut is purged on repair
    uninstall_startup_shortcut()
    if not task_repaired:
        logger.error("Collector repair aborted: failed to repair canonical scheduled task.")
        return False

    # 5. Launch exactly one hidden pythonw collector
    python_exe = get_persisted_python_interpreter()
    script_abs = Path(__file__).resolve()

    child_proc = None
    child_pid = None

    if sys.platform == "win32":
        startupinfo = subprocess.STARTUPINFO()
        startupinfo.dwFlags |= subprocess.STARTF_USESHOWWINDOW
        startupinfo.wShowWindow = subprocess.SW_HIDE
        creationflags = subprocess.CREATE_NO_WINDOW | subprocess.DETACHED_PROCESS
        try:
            child_proc = subprocess.Popen(
                [python_exe, str(script_abs), "--host", "127.0.0.1", "--port", str(port)],
                startupinfo=startupinfo,
                creationflags=creationflags,
                stdin=subprocess.DEVNULL,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                close_fds=True
            )
            child_pid = child_proc.pid
            logger.info(f"Launched repaired background collector instance PID {child_pid}.")
        except Exception as e:
            logger.error(f"Failed to launch repaired background collector: {e}")
            return False
    else:
        try:
            child_proc = subprocess.Popen(
                [python_exe, str(script_abs), "--host", "127.0.0.1", "--port", str(port)],
                stdin=subprocess.DEVNULL,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL
            )
            child_pid = child_proc.pid
        except Exception as e:
            logger.error(f"Failed to launch background collector: {e}")
            return False

    # 6. Verify new instance started, acquired lock, and owns port
    start_verify = time.time()
    while time.time() - start_verify < timeout_sec:
        owner = SingleInstanceLock.get_verified_owner(require_listening=True)
        if owner and is_port_listening(port):
            logger.info(f"Collector repair successful. Verified instance PID {owner['pid']} is active on port {port}.")
            return True
        time.sleep(0.2)

    logger.error("Collector repair timeout: replacement collector was not verified within timeout window. Cleaning up launched child.")

    # Terminate ONLY the newly launched child process on timeout
    if child_proc is not None:
        try:
            child_proc.terminate()
            child_proc.wait(timeout=2.0)
        except Exception:
            try:
                child_proc.kill()
                child_proc.wait(timeout=1.0)
            except Exception:
                pass

    # Clean only matching lock metadata for the child process
    if lock_file.exists() and child_pid is not None:
        try:
            content = lock_file.read_text(encoding="utf-8").strip()
            if content:
                meta = json.loads(content)
                if int(meta.get("pid", 0)) == child_pid:
                    lock_file.unlink(missing_ok=True)
        except Exception:
            pass

    return False


# ============================================================================
# Zero-Dependency Pure Python QR Code (Model 2) Byte Mode Generator & Viewer
# ============================================================================

_QR_EXP = [0] * 512
_QR_LOG = [0] * 256
_x_val = 1
for _i in range(255):
    _QR_EXP[_i] = _x_val
    _QR_EXP[_i + 255] = _x_val
    _QR_LOG[_x_val] = _i
    _x_val = (_x_val << 1) ^ (0x11d if (_x_val & 0x80) else 0)

def _gf_mul(a: int, b: int) -> int:
    if a == 0 or b == 0:
        return 0
    return _QR_EXP[_QR_LOG[a] + _QR_LOG[b]]

def _rs_generator_poly(nsym: int) -> List[int]:
    g = [1]
    for i in range(nsym):
        root = _QR_EXP[i]
        new_g = [0] * (len(g) + 1)
        for j in range(len(g)):
            new_g[j] ^= _gf_mul(g[j], root)
            new_g[j + 1] ^= g[j]
        g = new_g
    return g

def _rs_encode(data: bytes, nsym: int) -> List[int]:
    gen = _rs_generator_poly(nsym)
    res = list(data) + [0] * nsym
    for i in range(len(data)):
        coef = res[i]
        if coef != 0:
            for j in range(len(gen)):
                res[i + j] ^= _gf_mul(gen[len(gen) - 1 - j], coef)
    return res[len(data):]

# Table: (total_cw, ec_cw_per_block, b1, d1, b2, d2)
_QR_VERSION_SPECS_M = {
    1:  (26, 16, 1, 10, 0, 0),
    2:  (44, 16, 1, 28, 0, 0),
    3:  (70, 26, 1, 44, 0, 0),
    4:  (100, 18, 2, 32, 0, 0),
    5:  (134, 24, 2, 43, 0, 0),
    6:  (172, 16, 4, 27, 0, 0),
    7:  (196, 18, 4, 31, 0, 0),
    8:  (242, 22, 2, 38, 2, 39),
    9:  (292, 22, 3, 36, 2, 37),
    10: (346, 26, 4, 43, 1, 44),
}

_QR_ALIGNMENT_LOCATIONS = {
    1: [],
    2: [6, 18],
    3: [6, 22],
    4: [6, 26],
    5: [6, 30],
    6: [6, 34],
    7: [6, 22, 38],
    8: [6, 24, 42],
    9: [6, 26, 46],
    10: [6, 28, 50],
}

_QR_FORMAT_INFO_M = {
    0: 0x5412, 1: 0x5125, 2: 0x5e7c, 3: 0x5b4b,
    4: 0x45f9, 5: 0x40ce, 6: 0x4f97, 7: 0x4aa0
}

# BCH (18, 6) version information bits for QR versions 7..10
_QR_VERSION_INFO = {
    7:  0x07C94,
    8:  0x085BC,
    9:  0x09A99,
    10: 0x0A4D3
}

def _choose_qr_version(data_len: int) -> int:
    for ver in range(1, 11):
        total_cw, ec_cw, b1, d1, b2, d2 = _QR_VERSION_SPECS_M[ver]
        total_data_cw = (b1 * d1) + (b2 * d2)
        overhead_bits = 4 + (8 if ver < 10 else 16)
        max_bytes = (total_data_cw * 8 - overhead_bits) // 8
        if data_len <= max_bytes:
            return ver
    raise ValueError(f"Payload length {data_len} bytes exceeds maximum capacity of QR Version 10 (EC-M).")

def _encode_qr_codewords(data: bytes, version: int) -> List[int]:
    total_cw, ec_cw, b1, d1, b2, d2 = _QR_VERSION_SPECS_M[version]
    total_data_cw = (b1 * d1) + (b2 * d2)
    bits = [0, 1, 0, 0]  # 4-bit byte mode indicator
    count_len = 8 if version < 10 else 16
    for i in range(count_len - 1, -1, -1):
        bits.append((len(data) >> i) & 1)
    for b in data:
        for i in range(7, -1, -1):
            bits.append((b >> i) & 1)
    max_bits = total_data_cw * 8
    term_len = min(4, max_bits - len(bits))
    bits.extend([0] * term_len)
    if len(bits) % 8 != 0:
        bits.extend([0] * (8 - (len(bits) % 8)))
    codewords = []
    for i in range(0, len(bits), 8):
        byte_val = 0
        for bit in bits[i:i+8]:
            byte_val = (byte_val << 1) | bit
        codewords.append(byte_val)
    pad_bytes = [0xEC, 0x11]
    pad_idx = 0
    while len(codewords) < total_data_cw:
        codewords.append(pad_bytes[pad_idx % 2])
        pad_idx += 1
    return codewords

def _build_interleaved_qr_blocks(data_cw: List[int], version: int) -> List[int]:
    total_cw, ec_cw_per_block, b1, d1, b2, d2 = _QR_VERSION_SPECS_M[version]
    data_blocks = []
    ec_blocks = []
    offset = 0
    for _ in range(b1):
        block = data_cw[offset : offset + d1]
        offset += d1
        data_blocks.append(block)
        ec_blocks.append(_rs_encode(bytes(block), ec_cw_per_block))
    for _ in range(b2):
        block = data_cw[offset : offset + d2]
        offset += d2
        data_blocks.append(block)
        ec_blocks.append(_rs_encode(bytes(block), ec_cw_per_block))
    interleaved = []
    max_data_len = max(len(b) for b in data_blocks)
    for i in range(max_data_len):
        for block in data_blocks:
            if i < len(block):
                interleaved.append(block[i])
    for i in range(ec_cw_per_block):
        for ec in ec_blocks:
            interleaved.append(ec[i])
    return interleaved

class _QRMatrixBuilder:
    def __init__(self, version: int):
        self.version = version
        self.size = (version - 1) * 4 + 21
        self.matrix = [[0] * self.size for _ in range(self.size)]
        self.reserved = [[False] * self.size for _ in range(self.size)]

    def place_finder(self, row: int, col: int):
        for r in range(-1, 8):
            for c in range(-1, 8):
                mr, mc = row + r, col + c
                if 0 <= mr < self.size and 0 <= mc < self.size:
                    if 0 <= r <= 6 and 0 <= c <= 6:
                        val = 1 if (r in (0, 6) or c in (0, 6) or (2 <= r <= 4 and 2 <= c <= 4)) else 0
                    else:
                        val = 0
                    self.matrix[mr][mc] = val
                    self.reserved[mr][mc] = True

    def place_alignment(self, row: int, col: int):
        for r in range(-2, 3):
            for c in range(-2, 3):
                mr, mc = row + r, col + c
                if not self.reserved[mr][mc]:
                    val = 1 if (abs(r) == 2 or abs(c) == 2 or (r == 0 and c == 0)) else 0
                    self.matrix[mr][mc] = val
                    self.reserved[mr][mc] = True

    def setup_function_patterns(self):
        self.place_finder(0, 0)
        self.place_finder(0, self.size - 7)
        self.place_finder(self.size - 7, 0)
        for i in range(8, self.size - 8):
            val = 1 if (i % 2 == 0) else 0
            if not self.reserved[6][i]:
                self.matrix[6][i] = val
                self.reserved[6][i] = True
            if not self.reserved[i][6]:
                self.matrix[i][6] = val
                self.reserved[i][6] = True
        coords = _QR_ALIGNMENT_LOCATIONS.get(self.version, [])
        for r in coords:
            for c in coords:
                if (r < 9 and c < 9) or (r < 9 and c >= self.size - 9) or (r >= self.size - 9 and c < 9):
                    continue
                self.place_alignment(r, c)
        self.matrix[4 * self.version + 9][8] = 1
        self.reserved[4 * self.version + 9][8] = True
        for c in range(9):
            self.reserved[8][c] = True
        for r in range(9):
            self.reserved[r][8] = True
        for c in range(self.size - 8, self.size):
            self.reserved[8][c] = True
        for r in range(self.size - 8, self.size):
            self.reserved[r][8] = True

        # Place 18-bit version information for version >= 7
        if self.version >= 7:
            bits = _QR_VERSION_INFO.get(self.version, 0)
            for i in range(18):
                bit = (bits >> i) & 1
                # Top-right block (r: 0..5, c: size-11..size-9)
                r1 = i // 3
                c1 = self.size - 11 + (i % 3)
                self.matrix[r1][c1] = bit
                self.reserved[r1][c1] = True
                # Bottom-left block (r: size-11..size-9, c: 0..5)
                r2 = self.size - 11 + (i % 3)
                c2 = i // 3
                self.matrix[r2][c2] = bit
                self.reserved[r2][c2] = True

    def place_data(self, data_cw: List[int]):
        bits = []
        for cw in data_cw:
            for i in range(7, -1, -1):
                bits.append((cw >> i) & 1)
        bit_idx = 0
        up = True
        right = self.size - 1
        while right > 0:
            if right == 6:
                right -= 1
            rows = range(self.size - 1, -1, -1) if up else range(self.size)
            for r in rows:
                for c in (right, right - 1):
                    if not self.reserved[r][c]:
                        if bit_idx < len(bits):
                            self.matrix[r][c] = bits[bit_idx]
                            bit_idx += 1
                        else:
                            self.matrix[r][c] = 0
            up = not up
            right -= 2

    def apply_mask(self, mask_num: int = 0):
        for r in range(self.size):
            for c in range(self.size):
                if not self.reserved[r][c]:
                    invert = ((r + c) % 2 == 0) if mask_num == 0 else (r % 2 == 0)
                    if invert:
                        self.matrix[r][c] ^= 1

    def place_format_info(self, mask_num: int = 0):
        bits = _QR_FORMAT_INFO_M[mask_num]
        format_bits = [((bits >> i) & 1) for i in range(14, -1, -1)]
        seq1 = [
            (8, 0), (8, 1), (8, 2), (8, 3), (8, 4), (8, 5), (8, 7), (8, 8),
            (7, 8), (5, 8), (4, 8), (3, 8), (2, 8), (1, 8), (0, 8)
        ]
        for i, (r, c) in enumerate(seq1):
            self.matrix[r][c] = format_bits[i]
        seq2 = [
            (self.size - 1, 8), (self.size - 2, 8), (self.size - 3, 8), (self.size - 4, 8),
            (self.size - 5, 8), (self.size - 6, 8), (self.size - 7, 8),
            (8, self.size - 8), (8, self.size - 7), (8, self.size - 6), (8, self.size - 5),
            (8, self.size - 4), (8, self.size - 3), (8, self.size - 2), (8, self.size - 1)
        ]
        for i, (r, c) in enumerate(seq2):
            self.matrix[r][c] = format_bits[i]

def generate_qr_matrix(payload_text: str) -> List[List[bool]]:
    """Generates a scannable 2D boolean matrix (True=black, False=white) for the payload text."""
    payload_bytes = payload_text.encode("utf-8")
    version = _choose_qr_version(len(payload_bytes))
    data_cw = _encode_qr_codewords(payload_bytes, version)
    interleaved_cw = _build_interleaved_qr_blocks(data_cw, version)
    builder = _QRMatrixBuilder(version)
    builder.setup_function_patterns()
    builder.place_data(interleaved_cw)
    builder.apply_mask(0)
    builder.place_format_info(0)
    return [[bool(cell) for cell in row] for row in builder.matrix]

def render_qr_ascii(matrix: List[List[bool]], quiet_zone: int = 2) -> str:
    """Renders QR matrix as Windows cp1252/terminal safe ASCII art using '##' and '  '."""
    n = len(matrix)
    lines = []
    white_row = "  " * (n + quiet_zone * 2)
    for _ in range(quiet_zone):
        lines.append(white_row)
    for row in matrix:
        row_str = "  " * quiet_zone + "".join("##" if cell else "  " for cell in row) + "  " * quiet_zone
        lines.append(row_str)
    for _ in range(quiet_zone):
        lines.append(white_row)
    return "\n".join(lines)

def render_qr_svg(matrix: List[List[bool]], quiet_zone: int = 4) -> str:
    """Renders QR matrix as scalable vector graphics SVG XML markup."""
    n = len(matrix)
    dim = n + quiet_zone * 2
    svg_parts = [
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {dim} {dim}" width="280" height="280" shape-rendering="crispEdges">',
        f'  <rect width="{dim}" height="{dim}" fill="#ffffff"/>'
    ]
    for r in range(n):
        for c in range(n):
            if matrix[r][c]:
                svg_parts.append(f'  <rect x="{c + quiet_zone}" y="{r + quiet_zone}" width="1" height="1" fill="#000000"/>')
    svg_parts.append('</svg>')
    return "\n".join(svg_parts)

def validate_pairing_endpoint(endpoint_str: str) -> str:
    """
    Validates pairing endpoint scheme, authority, and host structure.
    Rejects embedded credentials, unsupported schemes, and invalid hosts.
    """
    if not isinstance(endpoint_str, str):
        raise ValueError("Endpoint must be a string.")
    cleaned = endpoint_str.strip()
    if not cleaned:
        raise ValueError("Endpoint cannot be empty.")
    parsed = urllib.parse.urlparse(cleaned)
    if parsed.scheme.lower() not in ("http", "https"):
        raise ValueError(f"Unsupported scheme '{parsed.scheme}'. Endpoint must use https:// or http://.")
    if parsed.username or parsed.password or ("@" in (parsed.netloc or "")):
        raise ValueError("Endpoint must not contain userinfo/credentials (@).")
    host = parsed.hostname
    if not host:
        raise ValueError("Endpoint has no valid host.")
    # If scheme is http, strictly require loopback
    if parsed.scheme.lower() == "http" and not is_loopback_endpoint(cleaned):
        raise ValueError(f"HTTP scheme is only permitted for loopback (127.0.0.1/localhost). Remote hosts require HTTPS.")
    return cleaned

class PairingViewerSession:
    """
    Manages an explicitly owned, isolated pairing HTML viewer session.
    Uses a dedicated per-operation directory, records the exact generated file,
    validates strict directory containment before removal, and bounds lifetime
    with an active timer daemon thread so the last generated pairing file does
    not remain indefinitely.
    """
    _active_sessions: List["PairingViewerSession"] = []
    _lock = threading.Lock()

    def __init__(self, ttl_seconds: int = 300, base_dir: Optional[Path] = None):
        self.ttl_seconds = max(10, int(ttl_seconds))
        target_base = Path(base_dir) if base_dir else Path(tempfile.gettempdir())
        # Private per-operation isolated directory
        self.operation_directory = target_base / f"antigravity_pair_op_{secrets.token_hex(8)}"
        self.operation_directory.mkdir(parents=True, exist_ok=True)
        self.generated_file: Optional[Path] = None
        self._timer: Optional[threading.Timer] = None

    def create_viewer_file(self, content: str) -> Path:
        filename = f"antigravity_pair_{secrets.token_hex(6)}.html"
        target_file = self.operation_directory / filename
        target_file.write_text(content, encoding="utf-8")
        self.generated_file = target_file
        return target_file

    def validate_containment(self, target: Path) -> Path:
        resolved_target = target.resolve()
        resolved_dir = self.operation_directory.resolve()
        if resolved_target.parent != resolved_dir:
            raise RuntimeError(
                f"Cleanup target outside operation directory: {resolved_target} not in {resolved_dir}"
            )
        return resolved_target

    def cleanup(self) -> bool:
        """Removes the explicitly owned generated file and per-operation directory."""
        if self._timer:
            self._timer.cancel()
            self._timer = None

        cleaned = False
        try:
            if self.generated_file and self.generated_file.exists():
                owned_file = self.validate_containment(self.generated_file)
                owned_file.unlink(missing_ok=True)
                cleaned = True
            if self.operation_directory.exists():
                try:
                    self.operation_directory.rmdir()
                except OSError:
                    pass
        except Exception as e:
            logger.warning(f"Error during owned pairing session cleanup: {e}")

        with PairingViewerSession._lock:
            if self in PairingViewerSession._active_sessions:
                PairingViewerSession._active_sessions.remove(self)
        return cleaned

    def start_bounded_timer(self):
        """Starts a background daemon timer to ensure automatic cleanup upon TTL expiration."""
        self._timer = threading.Timer(self.ttl_seconds, self.cleanup)
        self._timer.daemon = True
        self._timer.start()
        with PairingViewerSession._lock:
            PairingViewerSession._active_sessions.append(self)

    def wait_until_expiry(self, poll_interval: float = 0.5):
        """
        Blocks the current thread until TTL expires or cleanup is invoked,
        allowing graceful user-interruption via SIGINT (Ctrl+C).
        Always triggers cleanup when finished.
        """
        start_time = time.time()
        try:
            while time.time() - start_time < self.ttl_seconds:
                if not self.generated_file or not self.generated_file.exists():
                    break
                remaining = self.ttl_seconds - (time.time() - start_time)
                time.sleep(min(poll_interval, max(0.05, remaining)))
        except KeyboardInterrupt:
            pass
        finally:
            self.cleanup()

    @classmethod
    def cleanup_all_active_sessions(cls):
        with cls._lock:
            sessions = list(cls._active_sessions)
        for s in sessions:
            s.cleanup()


def open_local_qr_viewer(
    payload_dict: Dict[str, Any],
    qr_matrix: List[List[bool]],
    ttl_seconds: int = 300,
    base_dir: Optional[Path] = None
) -> Tuple[Path, PairingViewerSession]:
    """
    Writes an isolated, zero-cloud offline HTML viewer inside a private per-operation
    directory, starts a bounded lifetime daemon timer, and opens it in default viewer.
    Returns (out_file, session).
    """
    svg_markup = render_qr_svg(qr_matrix, quiet_zone=4)
    raw_endpoint = payload_dict.get("endpoint", "")
    safe_endpoint = html.escape(str(raw_endpoint), quote=True)
    raw_code = payload_dict.get("code", "")
    safe_code = html.escape(str(raw_code), quote=True)
    exp = int(payload_dict.get("exp", 0))
    exp_str = html.escape(time.strftime("%Y-%m-%d %H:%M:%S UTC", time.gmtime(exp)), quote=True)

    html_content = f"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Antigravity Limits — Ephemeral Pairing QR</title>
<style>
  body {{ font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #0f172a; color: #f8fafc; display: flex; flex-direction: column; align-items: center; justify-content: center; min-height: 100vh; margin: 0; padding: 20px; box-sizing: border-box; }}
  .card {{ background: #1e293b; border-radius: 16px; padding: 28px; box-shadow: 0 10px 25px rgba(0,0,0,0.5); max-width: 380px; width: 100%; text-align: center; border: 1px solid #334155; }}
  h2 {{ margin-top: 0; color: #38bdf8; font-size: 20px; }}
  .qr-container {{ background: #ffffff; padding: 16px; border-radius: 12px; display: inline-block; margin: 16px 0; }}
  .code {{ font-size: 28px; font-weight: bold; letter-spacing: 4px; color: #facc15; margin: 8px 0; }}
  .meta {{ font-size: 12px; color: #94a3b8; word-break: break-all; margin-top: 8px; line-height: 1.5; }}
  .badge {{ display: inline-block; padding: 4px 10px; background: #0369a1; color: #e0f2fe; border-radius: 9999px; font-size: 11px; font-weight: 600; margin-bottom: 12px; }}
</style>
</head>
<body>
<div class="card">
  <span class="badge">EPHEMERAL PAIRING (5-MIN TTL)</span>
  <h2>Scan with Android App</h2>
  <div class="qr-container">
    {svg_markup}
  </div>
  <div class="code">{safe_code}</div>
  <div class="meta">
    <strong>Endpoint:</strong> {safe_endpoint}<br>
    <strong>Expires:</strong> {exp_str}<br>
    <em>Single-use. Review address on device and tap Pair.</em>
  </div>
</div>
</body>
</html>
"""
    session = PairingViewerSession(ttl_seconds=ttl_seconds, base_dir=base_dir)
    out_file = session.create_viewer_file(html_content)

    opened = False
    try:
        opened = webbrowser.open(out_file.as_uri())
    except Exception as e:
        session.cleanup()
        logger.error(f"Failed to launch browser for local QR viewer: {e}")
        raise RuntimeError(f"Browser launch failed for local QR viewer: {e}") from e

    if not opened:
        session.cleanup()
        raise RuntimeError(f"Browser failed to open local QR viewer at {out_file.name}")

    session.start_bounded_timer()
    return out_file, session

def is_loopback_endpoint(endpoint_str: str) -> bool:
    """Returns True if the given endpoint hostname resolves to local loopback (127.0.0.1/localhost/::1)."""
    try:
        parsed = urllib.parse.urlparse(endpoint_str)
        host = parsed.hostname or ""
        host_lower = host.lower().strip()
        if not host_lower or host_lower in ("localhost", "127.0.0.1", "::1"):
            return True
        try:
            ip = ipaddress.ip_address(host_lower)
            return ip.is_loopback
        except ValueError:
            return False
    except Exception:
        return False

# ============================================================================
# One-Time Pairing Manager (Zero Secret Disclosure Enrollment)
# ============================================================================

class PairingManager:
    """
    Manages short-lived, single-use pairing codes for zero-token-leak enrollment.
    Enforces a 5-minute (300s) maximum lifetime and strict attempt limits (max 3).
    Stores only salted SHA-256 hash on disk, never plaintext code.
    """

    def __init__(self, lifetime_seconds: int = 300, max_attempts: int = 3):
        self.lifetime_seconds = lifetime_seconds
        self.max_attempts = max_attempts
        self._pair_file: Optional[Path] = None
        self.lock = threading.Lock()
        # Wrong guesses across all remote clients that cancel a code.
        self.max_total_attempts = 10
        self._client_attempts: Dict[Tuple[str, str], int] = {}

    @property
    def pair_file(self) -> Path:
        if self._pair_file is None:
            self._pair_file = get_secure_storage_dir(create=False) / "pair.json"
        return self._pair_file

    @pair_file.setter
    def pair_file(self, value: Path) -> None:
        self._pair_file = value

    def generate_code(self) -> str:
        code, _ = self.generate_code_and_expiry()
        return code

    def generate_code_and_expiry(self) -> Tuple[str, int]:
        """Generates a secure 6-digit numeric pairing code and saves its salted hash, returning (digits, exp_epoch_seconds)."""
        with self.lock:
            digits = "".join(secrets.choice("0123456789") for _ in range(6))
            salt = secrets.token_hex(16)
            code_hash = hashlib.sha256((salt + digits).encode("utf-8")).hexdigest()
            expires_at = int(time.time() + self.lifetime_seconds)
            payload = {
                "salt": salt,
                "hash": code_hash,
                "expires_at": expires_at,
                "attempts": 0,
                "max_attempts": self.max_attempts
            }
            try:
                self.pair_file.parent.mkdir(parents=True, exist_ok=True)
                self.pair_file.write_text(json.dumps(payload), encoding="utf-8")
            except Exception as e:
                logger.error(f"Failed to write pairing state: {e}")
            return digits, expires_at

    def clear_pairing_state(self) -> None:
        """Removes any active or stale pairing state file."""
        with self.lock:
            try:
                if self.pair_file.exists():
                    self.pair_file.unlink(missing_ok=True)
            except Exception:
                pass

    def is_active(self) -> bool:
        with self.lock:
            if not self.pair_file.exists():
                return False
            try:
                data = json.loads(self.pair_file.read_text(encoding="utf-8"))
                now = time.time()
                if now > data.get("expires_at", 0) or data.get("attempts", 0) >= data.get("max_attempts", 3):
                    self.pair_file.unlink(missing_ok=True)
                    return False
                return bool(data.get("hash") and data.get("salt"))
            except Exception:
                self.pair_file.unlink(missing_ok=True)
                return False

    def validate_and_consume(self, submitted_code: Optional[str], client_id: Optional[str] = None) -> bool:
        """
        Validates pairing code and immediately consumes/invalidates it if matched or exhausted.
        With client_id, max_attempts applies to that client alone, so one stranger's wrong guesses
        cannot cancel the owner's code; max_total_attempts across all clients still does.
        """
        with self.lock:
            if not submitted_code:
                return False

            code_clean = str(submitted_code).strip()
            if not re.match(r"^[0-9]{6}$", code_clean):
                return False

            if not self.pair_file.exists():
                return False

            try:
                data = json.loads(self.pair_file.read_text(encoding="utf-8"))
            except Exception:
                self.pair_file.unlink(missing_ok=True)
                return False

            salt = data.get("salt")
            stored_hash = data.get("hash")
            expires_at = data.get("expires_at", 0)
            attempts = data.get("attempts", 0)
            max_attempts = data.get("max_attempts", self.max_attempts)

            now = time.time()
            if not salt or not stored_hash or now > expires_at:
                if self.pair_file.exists():
                    self.pair_file.unlink(missing_ok=True)
                return False

            if client_id is None:
                attempts += 1
                data["attempts"] = attempts
            else:
                key = (salt, client_id)
                # Counts for earlier codes are dropped, so this stays small.
                self._client_attempts = {k: v for k, v in self._client_attempts.items() if k[0] == salt}
                if self._client_attempts.get(key, 0) >= max_attempts:
                    return False
                self._client_attempts[key] = self._client_attempts.get(key, 0) + 1
                attempts = data["remote_attempts"] = data.get("remote_attempts", 0) + 1
                max_attempts = self.max_total_attempts

            computed_hash = hashlib.sha256((salt + code_clean).encode("utf-8")).hexdigest()
            is_valid = hmac.compare_digest(stored_hash, computed_hash)

            if is_valid:
                # Single-use consumption
                self.pair_file.unlink(missing_ok=True)
                return True

            if attempts >= max_attempts:
                # Invalidate on exceeding max attempts
                self.pair_file.unlink(missing_ok=True)
            else:
                self.pair_file.write_text(json.dumps(data), encoding="utf-8")

            return False


def compute_token_fingerprint(token: str) -> str:
    """
    Computes non-reversible truncated SHA-256 fingerprint for token-level rate limit bucketing.
    Never exposes or returns raw token or full reversible secret data.
    """
    if not token:
        return "tok_anonymous"
    digest = hashlib.sha256(b"antigravity_token_rate_bucket:" + token.encode("utf-8")).hexdigest()
    return f"tok_{digest[:16]}"


class OriginRateLimiter:
    """Thread-safe rolling window rate limiter with bounded memory and automatic expiry."""
    def __init__(self, max_requests: int = 60, window_seconds: float = 60.0, max_tracked_ips: int = 10000):
        self.max_requests = max_requests
        self.window_seconds = window_seconds
        self.max_tracked_ips = max_tracked_ips
        self._lock = threading.Lock()
        self._requests: Dict[str, List[float]] = {}
        self._last_cleanup = time.time()

    def is_allowed(self, bucket_key: str) -> Tuple[bool, int]:
        """
        Check if request for bucket_key is allowed.
        Returns (is_allowed, retry_after_seconds).
        """
        now = time.time()
        with self._lock:
            if now - self._last_cleanup > 30.0 or len(self._requests) > self.max_tracked_ips:
                self._cleanup(now)

            timestamps = self._requests.get(bucket_key, [])
            cutoff = now - self.window_seconds
            valid_timestamps = [t for t in timestamps if t > cutoff]

            if len(valid_timestamps) >= self.max_requests:
                earliest = valid_timestamps[0]
                retry_after = max(1, int(earliest + self.window_seconds - now))
                self._requests[bucket_key] = valid_timestamps
                return False, retry_after

            valid_timestamps.append(now)
            self._requests[bucket_key] = valid_timestamps
            return True, 0

    def _cleanup(self, now: float):
        cutoff = now - self.window_seconds
        to_delete = []
        for key, timestamps in self._requests.items():
            valid = [t for t in timestamps if t > cutoff]
            if not valid:
                to_delete.append(key)
            else:
                self._requests[key] = valid
        for key in to_delete:
            del self._requests[key]
        self._last_cleanup = now

    def reset(self):
        """Reset internal rate limit tracking state (for testing)."""
        with self._lock:
            self._requests.clear()
            self._last_cleanup = time.time()


# Global rate limiter instance for origin /quota endpoint (60 req / 60 sec)
global_quota_rate_limiter = OriginRateLimiter(max_requests=60, window_seconds=60.0)
global_pair_rate_limiter = OriginRateLimiter(max_requests=10, window_seconds=60.0)
# All clients together: rotating addresses must not multiply the pairing guesses.
global_pair_total_limiter = OriginRateLimiter(max_requests=30, window_seconds=60.0)

# Global pairing manager instance
global_pairing_manager = PairingManager()


# A connection that stays silent this long is closed.
SOCKET_TIMEOUT_SECONDS = 15.0
# A request body must arrive completely within this time, however slowly it trickles in.
REQUEST_BODY_SECONDS = 10.0
MAX_CONNECTIONS = 64


class HardenedTCPServer(socketserver.ThreadingTCPServer):
    """Threaded server that answers 503 instead of starting unlimited threads."""
    allow_reuse_address = True
    daemon_threads = True

    def __init__(self, server_address, handler_class, max_connections: int = MAX_CONNECTIONS):
        self._slots = threading.BoundedSemaphore(max_connections)
        super().__init__(server_address, handler_class)

    def process_request(self, request, client_address):
        if not self._slots.acquire(blocking=False):
            try:
                request.settimeout(1.0)
                request.sendall(b"HTTP/1.0 503 Service Unavailable\r\nRetry-After: 5\r\nContent-Length: 0\r\n\r\n")
            except OSError:
                pass
            self.shutdown_request(request)
            return
        try:
            super().process_request(request, client_address)
        except BaseException:
            self._slots.release()
            raise

    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            self._slots.release()

def _same_token(submitted: str, expected: str) -> bool:
    """Constant-time comparison on bytes: compare_digest raises on non-ASCII text."""
    return hmac.compare_digest(submitted.encode("utf-8", "replace"), expected.encode("utf-8", "replace"))


def create_request_handler(
    collector: CollectorService,
    auth_token: str,
    pairing_mgr: Optional[PairingManager] = None,
    quota_limiter: Optional[OriginRateLimiter] = None
):
    mgr = pairing_mgr or global_pairing_manager
    limiter = quota_limiter or global_quota_rate_limiter
    token_bucket = compute_token_fingerprint(auth_token)

    class BridgeHttpHandler(http.server.BaseHTTPRequestHandler):
        timeout = SOCKET_TIMEOUT_SECONDS

        def _content_length(self) -> int:
            """Declared body size, or 0 (rejected with 400) when it is missing or not a plain number."""
            value = self.headers.get("Content-Length", "").strip()
            return int(value) if re.fullmatch(r"[0-9]{1,10}", value) else 0

        def _read_body(self, length: int) -> bytes:
            """Reads the whole body or raises TimeoutError."""
            deadline = time.monotonic() + REQUEST_BODY_SECONDS
            body = b""
            while len(body) < length:
                remaining = deadline - time.monotonic()
                if remaining <= 0:
                    raise TimeoutError("request body too slow")
                self.connection.settimeout(remaining)
                chunk = self.rfile.read1(length - len(body))
                if not chunk:
                    break
                body += chunk
            self.connection.settimeout(self.timeout)
            return body
        def _get_client_ip(self) -> str:
            # The connection's own address only; no header is trusted to name the client. Behind a tunnel
            # or local proxy every client therefore shares one pairing allowance.
            return self.client_address[0] if self.client_address else "127.0.0.1"

        def _check_auth(self) -> bool:
            auth_header = self.headers.get("Authorization", "")
            if auth_header.startswith("Bearer "):
                token = auth_header[7:].strip()
                if _same_token(token, auth_token):
                    return True
            x_token = self.headers.get("X-Bridge-Token", "").strip()
            if x_token and _same_token(x_token, auth_token):
                return True
            return False

        def do_OPTIONS(self):
            self.send_response(204)
            self.end_headers()

        def do_POST(self):
            parsed_path = urllib.parse.urlparse(self.path).path
            # Strict route restriction: accept unauthenticated pairing requests only on exact POST /pair
            if parsed_path != "/pair" or self.path != "/pair":
                self.send_response(404)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.end_headers()
                self.wfile.write(json.dumps({"error": "Endpoint not found"}).encode("utf-8"))
                return

            pair_allowed, pair_retry = global_pair_rate_limiter.is_allowed(self._get_client_ip())
            if pair_allowed:
                pair_allowed, pair_retry = global_pair_total_limiter.is_allowed("all")
            if not pair_allowed:
                self.send_response(429)
                self.send_header("Retry-After", str(pair_retry))
                self.end_headers()
                return

            content_len = self._content_length()
            if content_len <= 0 or content_len > 1024:  # Strict 1 KB limit
                self.send_response(413 if content_len > 1024 else 400)
                self.end_headers()
                return

            try:
                raw_body = self._read_body(content_len).decode("utf-8")
                req_data = json.loads(raw_body)
                pairing_code = req_data.get("pairing_code") or req_data.get("code")

                if mgr and mgr.validate_and_consume(pairing_code, self._get_client_ip()):
                    logger.info("One-time pairing exchange SUCCEEDED")
                    body = json.dumps({
                        "status": "paired",
                        "token": auth_token,
                        "schema_version": 1
                    }).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json; charset=utf-8")
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)
                    return
            except TimeoutError:
                self.send_response(408)
                self.end_headers()
                return
            except Exception as e:
                logger.debug(f"Pairing request parse error: {e}")

            logger.warning("One-time pairing exchange REJECTED (invalid, expired, or exhausted)")
            body = json.dumps({
                "error": "Unauthorized: Invalid, expired, or exhausted pairing code",
                "schema_version": 1
            }).encode("utf-8")
            self.send_response(401)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return

        def do_HEAD(self):
            # Enforce authentication on HEAD requests
            if not self._check_auth():
                self.send_response(401)
                self.send_header("Content-Type", "application/json")
                self.end_headers()
                return

            parsed_path = urllib.parse.urlparse(self.path).path
            if parsed_path in ("/quota", "/"):
                allowed, retry_after = limiter.is_allowed(token_bucket)
                if not allowed:
                    self.send_response(429)
                    self.send_header("Content-Type", "application/json; charset=utf-8")
                    self.send_header("Retry-After", str(retry_after))
                    self.end_headers()
                    return
                self.send_response(200)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.end_headers()
            elif parsed_path == "/codex":
                self.send_response(200)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.end_headers()
            elif parsed_path == "/health":
                self.send_response(200)
                self.send_header("Content-Type", "application/json")
                self.end_headers()
            elif parsed_path == "/agent-status":
                self.send_response(200)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.end_headers()
            else:
                self.send_response(404)
                self.end_headers()

        def do_GET(self):
            try:
                # Enforce authentication on all GET endpoints
                if not self._check_auth():
                    self.send_response(401)
                    self.send_header("Content-Type", "application/json")
                    self.end_headers()
                    self.wfile.write(json.dumps({"error": "Unauthorized: Invalid or missing bridge token"}).encode("utf-8"))
                    return

                parsed_path = urllib.parse.urlparse(self.path).path
                if parsed_path == "/token-history":
                    snapshot = collector.get_token_history_snapshot()
                    body = json.dumps(snapshot, separators=(",", ":")).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json; charset=utf-8")
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)
                    return

                if parsed_path in ("/quota", "/"):
                    allowed, retry_after = limiter.is_allowed(token_bucket)
                    if not allowed:
                        logger.warning(f"Origin rate limit exceeded on /quota (HTTP 429, retry-after: {retry_after}s)")
                        body = json.dumps({
                            "error": "Too Many Requests",
                            "message": "Origin quota rate limit exceeded. Max 60 requests per 60 seconds.",
                            "retry_after": retry_after,
                            "schema_version": 1
                        }).encode("utf-8")
                        self.send_response(429)
                        self.send_header("Content-Type", "application/json; charset=utf-8")
                        self.send_header("Retry-After", str(retry_after))
                        self.send_header("Content-Length", str(len(body)))
                        self.end_headers()
                        self.wfile.write(body)
                        return

                    snapshot = collector.get_snapshot()
                    body = json.dumps(snapshot, indent=2).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json; charset=utf-8")
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)

                elif parsed_path == "/codex":
                    snapshot = collector.get_codex_snapshot()
                    body = json.dumps(snapshot, indent=2).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json; charset=utf-8")
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)

                elif parsed_path == "/claude":
                    snapshot = collector.get_claude_snapshot()
                    body = json.dumps(snapshot, indent=2).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json; charset=utf-8")
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)

                elif parsed_path == "/health":
                    health_data = {
                        "status": "ok",
                        "source_status": "LIVE" if collector.is_live else "OFFLINE",
                        "last_observed_epoch_ms": collector.last_observed_epoch_ms
                    }
                    body = json.dumps(health_data).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json")
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)

                elif parsed_path == "/agent-status":
                    body = json.dumps(get_agent_status_snapshot()).encode("utf-8")
                    self.send_response(200)
                    self.send_header("Content-Type", "application/json; charset=utf-8")
                    self.send_header("Content-Length", str(len(body)))
                    self.end_headers()
                    self.wfile.write(body)

                else:
                    self.send_response(404)
                    self.send_header("Content-Type", "application/json")
                    self.end_headers()
                    self.wfile.write(json.dumps({"error": "Endpoint not found"}).encode("utf-8"))
            except Exception as e:
                logger.exception(f"Unhandled exception in do_GET: {e}")
                try:
                    self.send_response(500)
                    self.send_header("Content-Type", "application/json")
                    self.end_headers()
                    self.wfile.write(json.dumps({"error": "Internal Server Error"}).encode("utf-8"))
                except Exception:
                    pass

        def log_message(self, format, *args):
            try:
                addr = self.client_address[0] if self.client_address else "unknown"
                logger.debug(f"{addr} - - [{self.log_date_time_string()}] {format % args}")
            except Exception:
                pass

        def log_error(self, format, *args):
            try:
                addr = self.client_address[0] if self.client_address else "unknown"
                logger.error(f"{addr} - - [{self.log_date_time_string()}] {format % args}")
            except Exception:
                pass

    return BridgeHttpHandler


def get_collector_status_payload(port: int = 8765, lock_file: Optional[Path] = None) -> Dict[str, Any]:
    """Builds truthful status payload requiring verified process identity and exact port ownership."""
    owner = SingleInstanceLock.get_verified_owner(lock_file=lock_file, require_listening=True, expected_port=port)
    is_running = owner is not None
    verified_pid = owner["pid"] if owner else None
    return {
        "running": is_running,
        "verified": is_running,
        "pid": verified_pid,
        "port": port,
        "pairing_active": global_pairing_manager.is_active()
    }


def main():
    parser = argparse.ArgumentParser(description="Antigravity Live Quota Bridge Collector for Windows")
    parser.add_argument("--host", default="127.0.0.1", help="Host address to bind HTTP bridge (default: 127.0.0.1)")
    parser.add_argument("--port", type=int, default=8765, help="Port to bind HTTP bridge (default: 8765)")
    parser.add_argument("--interval", type=int, default=60, help="Polling interval in seconds (default: 60)")
    parser.add_argument("--dry-run", action="store_true", help="Fetch once and output normalized JSON without starting HTTP server")
    parser.add_argument("--rotate-token", action="store_true", help="Rotate DPAPI bridge token")
    parser.add_argument("--pair", action="store_true", help="Generate single-use pairing code for Android app")
    parser.add_argument("--gui-pair", action="store_true", help="Generate single-use pairing code and show in native GUI dialog")
    parser.add_argument("--qr-pair", action="store_true", help="Generate single-use pairing code, render local scannable QR image and output ephemeral QR JSON payload")
    parser.add_argument("--endpoint", type=str, default="", help="Custom endpoint address for pairing payload (e.g. https://your-domain.example/quota)")
    parser.add_argument("--validate-pairing-endpoint", type=str, default="", help="Validate a candidate pairing endpoint string and exit with status 0 (valid) or 1 (invalid)")
    parser.add_argument("--validation-output-file", type=str, default="", help="Write validation error or normalized endpoint to specified file")
    parser.add_argument("--allow-loopback", action="store_true", help="Allow loopback endpoint (127.0.0.1/localhost) in pairing QR (requires adb reverse or local proxy)")
    parser.add_argument("--no-browser", action="store_true", help="Do not auto-open default browser with local temporary QR viewer")
    parser.add_argument("--stop", action="store_true", help="Stop running background collector instance")
    parser.add_argument("--repair", action="store_true", help="Repair collector service and restart clean hidden instance")
    parser.add_argument("--install-startup", action="store_true", help="Install silent auto-start script into Windows Startup folder")
    parser.add_argument("--uninstall-startup", action="store_true", help="Remove auto-start script from Windows Startup folder")
    parser.add_argument("--uninstall", action="store_true", help="Stop collector and remove Windows Startup shortcut (preserves DPAPI credentials)")
    parser.add_argument("--uninstall-clean", action="store_true", help="Stop collector, remove startup, and purge all local credentials/storage")
    parser.add_argument("--show-config", action="store_true", help="Show bridge endpoint URLs and DPAPI status (no secret disclosure)")
    parser.add_argument("--allow-insecure-all-interfaces", action="store_true", help="Unsafe development override to bind 0.0.0.0")

    # OpenAI Admin Key & Budget Configuration
    parser.add_argument("--configure-openai-key", "--set-openai-admin-key", dest="configure_openai_key", action="store_true", help="Securely set DPAPI-encrypted OpenAI Administration API Key via masked interactive prompt (no command line arguments)")
    parser.add_argument("--clear-openai-admin-key", action="store_true", help="Remove stored OpenAI Administration API Key")
    parser.add_argument("--set-openai-budget", type=float, metavar="USD", help="Set optional monthly OpenAI API budget limit in USD")
    parser.add_argument("--clear-openai-budget", action="store_true", help="Clear configured OpenAI budget limit")

    # OpenAI Spend Snapshot Configuration (Manual Mode)
    parser.add_argument("--set-openai-spend-snapshot", action="store_true", help="Set manual operator snapshot for OpenAI API spend")
    parser.add_argument("--clear-openai-spend-snapshot", action="store_true", help="Clear OpenAI API spend snapshot")
    parser.add_argument("--openai-spend", type=float, metavar="USD", help="OpenAI current spend amount in USD")
    parser.add_argument("--openai-budget-limit", type=float, metavar="USD", help="OpenAI monthly budget limit in USD")
    parser.add_argument("--openai-source", type=str, default="Manual Snapshot", help="Source label for OpenAI spend snapshot")
    parser.add_argument("--openai-currency", type=str, default="USD", help="Currency code (default: USD)")
    parser.add_argument("--openai-ttl", type=int, default=604800, help="Snapshot validity TTL in seconds (default: 7 days)")

    # Codex Plan Snapshot Configuration
    parser.add_argument("--set-codex-snapshot", action="store_true", help="Set manual operator snapshot for Codex plan limits")
    parser.add_argument("--clear-codex-snapshot", action="store_true", help="Clear Codex plan snapshot")
    parser.add_argument("--codex-remaining", type=int, metavar="0-100", help="Codex plan remaining percentage (0-100)")
    parser.add_argument("--codex-reset-time", type=str, metavar="ISO/EPOCH", help="Codex plan reset time (ISO 8601 string or epoch ms)")
    parser.add_argument("--codex-source", type=str, default="Manual Codex snapshot via bridge", help="Source label for Codex snapshot")
    # Claude Code Plan Snapshot Configuration
    parser.add_argument("--set-claude-snapshot", action="store_true", help="Set manual operator snapshot for standalone Claude Code plan limits")
    parser.add_argument("--clear-claude-snapshot", action="store_true", help="Clear standalone Claude Code plan snapshot")
    parser.add_argument("--claude-5h", type=int, metavar="0-100", help="Claude Code 5-hour remaining percentage (0-100)")
    parser.add_argument("--claude-weekly", type=int, metavar="0-100", help="Claude Code weekly remaining percentage (0-100)")
    parser.add_argument("--claude-plan", type=str, default="", help="Claude Code plan tier label (e.g. Pro, Max)")
    parser.add_argument("--claude-5h-reset", type=str, metavar="ISO/EPOCH", help="Claude Code 5-hour reset time (ISO 8601 or epoch ms)")
    parser.add_argument("--claude-weekly-reset", type=str, metavar="ISO/EPOCH", help="Claude Code weekly reset time (ISO 8601 or epoch ms)")
    parser.add_argument("--claude-ttl", type=int, default=604800, help="Claude Code manual snapshot TTL in seconds (default: 7 days)")
    parser.add_argument("--storage-dir", type=str, default="", help="Custom absolute directory path for secure storage and locks (test isolation)")
    # Status and Control Configuration
    parser.add_argument("--status-json", action="store_true", help="Print collector status as JSON")
    parser.add_argument("--status-file", type=str, default="", help="Write status JSON directly to specified file path")
    parser.add_argument("--platform-status-json", action="store_true", help="Print platform capability and portability status as JSON")

    args = parser.parse_args()

    if args.storage_dir:
        set_explicit_storage_dir(args.storage_dir)

    if args.platform_status_json:
        plat_status = get_platform_status()
        print(json.dumps(plat_status, indent=2))
        sys.exit(0)

    if args.status_json or args.status_file:
        status_payload = get_collector_status_payload(port=args.port)
        payload_str = json.dumps(status_payload, indent=2)
        if args.status_file:
            try:
                Path(args.status_file).write_text(payload_str, encoding="utf-8")
            except Exception as e:
                logger.error(f"Failed to write status file: {e}")
                sys.exit(1)
        if args.status_json or not args.status_file:
            print(payload_str)
        sys.exit(0)

    if args.validate_pairing_endpoint:
        candidate = args.validate_pairing_endpoint.strip()
        try:
            validated = validate_pairing_endpoint(candidate)
            if not args.allow_loopback and not validated.lower().startswith("https://"):
                err_msg = "Remote endpoint must use HTTPS (e.g. https://limits.your-domain.example/quota)."
                if args.validation_output_file:
                    try:
                        Path(args.validation_output_file).write_text(err_msg, encoding="utf-8")
                    except Exception:
                        pass
                print(f"[ERROR] {err_msg}", file=sys.stderr)
                sys.exit(1)
            if args.validation_output_file:
                try:
                    Path(args.validation_output_file).write_text(validated, encoding="utf-8")
                except Exception:
                    pass
            print(validated)
            sys.exit(0)
        except Exception as e:
            err_msg = str(e)
            if args.validation_output_file:
                try:
                    Path(args.validation_output_file).write_text(err_msg, encoding="utf-8")
                except Exception:
                    pass
            print(f"[ERROR] Invalid pairing endpoint: {err_msg}", file=sys.stderr)
            sys.exit(1)

    _setup_collector_logging(enable_file_logging=True)

    if args.stop:
        success = stop_running_collector()
        sys.exit(0 if success else 1)

    if args.repair:
        success = repair_collector(args.port)
        sys.exit(0 if success else 1)

    if args.gui_pair:
        owner = SingleInstanceLock.get_verified_owner(require_listening=True, expected_port=args.port)
        if not owner:
            show_gui_pairing_error(args.port)
            sys.exit(1)
        code = global_pairing_manager.generate_code()
        show_gui_pairing_code(code)
        sys.exit(0)

    try:
        args.host = validate_collector_bind_host(args.host, args.allow_insecure_all_interfaces)
    except ValueError as exc:
        logger.error("Invalid bridge bind configuration: %s", exc)
        sys.exit(1)

    if args.configure_openai_key:
        existing_key = get_openai_admin_key()
        if existing_key:
            print("Note: An OpenAI key is already configured. Proceeding will replace the existing key in this collector storage.")
        try:
            key = getpass.getpass("Enter OpenAI Admin API Key (masked): ").strip()
        except (EOFError, KeyboardInterrupt):
            print("\nKey entry cancelled.")
            sys.exit(1)
        if not key:
            print("Error: Key cannot be empty.")
            sys.exit(1)
        set_openai_admin_key(key)
        print("OpenAI Admin API Key saved in DPAPI encrypted storage.")
        sys.exit(0)

    if args.clear_openai_admin_key:
        set_openai_admin_key("")
        print("OpenAI Admin API Key cleared from DPAPI storage.")
        sys.exit(0)

    if args.set_openai_budget is not None:
        set_openai_budget_usd(args.set_openai_budget)
        print(f"OpenAI API budget limit set to ${args.set_openai_budget:.2f} USD.")
        sys.exit(0)

    if args.clear_openai_budget:
        set_openai_budget_usd(None)
        print("OpenAI API budget limit cleared.")
        sys.exit(0)

    if args.set_openai_spend_snapshot:
        OpenAiSpendSnapshotManager.set_snapshot(
            spend_usd=args.openai_spend,
            budget_usd=args.openai_budget_limit,
            currency=args.openai_currency,
            source=args.openai_source,
            ttl_seconds=args.openai_ttl
        )
        print("OpenAI API spend snapshot saved.")
        sys.exit(0)

    if args.clear_openai_spend_snapshot:
        OpenAiSpendSnapshotManager.clear_snapshot()
        print("OpenAI API spend snapshot cleared.")
        sys.exit(0)

    if args.set_codex_snapshot:
        rem = args.codex_remaining
        if rem is not None and (rem < 0 or rem > 100):
            print("Error: --codex-remaining must be between 0 and 100")
            sys.exit(1)
        reset_ms = None
        if args.codex_reset_time:
            if args.codex_reset_time.isdigit():
                reset_ms = int(args.codex_reset_time)
            else:
                reset_ms = ISO8601Helper.parse_to_epoch_ms(args.codex_reset_time)
        CodexPlanSnapshotManager.set_snapshot(rem, reset_ms, args.codex_source, args.codex_ttl)
        print("Codex plan snapshot saved.")
        sys.exit(0)

    if args.clear_codex_snapshot:
        CodexPlanSnapshotManager.clear_snapshot()
        print("Codex plan snapshot cleared.")
        sys.exit(0)

    if args.set_claude_snapshot:
        for flag, val in (("--claude-5h", args.claude_5h), ("--claude-weekly", args.claude_weekly)):
            if val is not None and (val < 0 or val > 100):
                print(f"Error: {flag} must be between 0 and 100")
                sys.exit(1)
        def _parse_reset(raw):
            if not raw:
                return None
            return int(raw) if raw.isdigit() else ISO8601Helper.parse_to_epoch_ms(raw)
        ClaudeCodeQuotaManager.set_snapshot(
            five_hour_remaining=args.claude_5h,
            weekly_remaining=args.claude_weekly,
            plan=args.claude_plan or None,
            five_hour_reset_ms=_parse_reset(args.claude_5h_reset),
            weekly_reset_ms=_parse_reset(args.claude_weekly_reset),
            ttl_seconds=args.claude_ttl,
        )
        print("Claude Code plan snapshot saved.")
        sys.exit(0)

    if args.clear_claude_snapshot:
        ClaudeCodeQuotaManager.clear_snapshot()
        print("Claude Code plan snapshot cleared.")
        sys.exit(0)

    if args.rotate_token:
        rotate_bridge_token()
        print("Token rotated in DPAPI storage.")
        sys.exit(0)

    if args.pair:
        owner = SingleInstanceLock.get_verified_owner(require_listening=True, expected_port=args.port)
        if not owner:
            print(f"[ERROR] Antigravity Limits Collector is not running or unverified on port {args.port}. Start or repair the collector first.")
            sys.exit(1)
        code = global_pairing_manager.generate_code()
        print(f"\n=======================================================")
        print(f"  ONE-TIME PAIRING CODE : {code}")
        print(f"  Valid for 5 minutes (single-use, max 3 attempts)")
        print(f"=======================================================\n")
        sys.exit(0)

    if args.qr_pair:
        owner = SingleInstanceLock.get_verified_owner(require_listening=True, expected_port=args.port)
        if not owner:
            print(f"[ERROR] Antigravity Limits Collector is not running or unverified on port {args.port}. Start or repair the collector first.")
            sys.exit(1)

        endpoint = args.endpoint.strip() if args.endpoint else f"http://127.0.0.1:{args.port}/quota"

        # Validate endpoint structure, scheme, and credentials
        try:
            endpoint = validate_pairing_endpoint(endpoint)
        except ValueError as ve:
            print(f"[ERROR] Invalid pairing endpoint: {ve}")
            sys.exit(1)

        # Validate endpoint loopback reachability
        if is_loopback_endpoint(endpoint) and not args.allow_loopback:
            print(f"[ERROR] Loopback address '{endpoint}' cannot be reached directly by phone over Wi-Fi without 'adb reverse' or reverse proxy.")
            print("Provide a reachable endpoint with --endpoint (e.g. https://limits.your-domain.example/quota) or pass --allow-loopback to proceed.")
            sys.exit(1)

        code, exp = global_pairing_manager.generate_code_and_expiry()
        qr_payload = {
            "endpoint": endpoint,
            "code": code,
            "exp": exp
        }
        payload_compact = json.dumps(qr_payload, separators=(",", ":"))
        qr_matrix = generate_qr_matrix(payload_compact)
        ascii_qr = render_qr_ascii(qr_matrix, quiet_zone=2)

        print("\n" + ascii_qr + "\n")
        print(f"=======================================================")
        print(f"  ONE-TIME PAIRING CODE : {code}")
        print(f"  Endpoint              : {endpoint}")
        print(f"  Expires (UTC)         : {time.strftime('%Y-%m-%d %H:%M:%S', time.gmtime(exp))}")
        print(f"=======================================================")
        print(json.dumps(qr_payload, indent=2))

        if not args.no_browser:
            session = None
            try:
                # Derive remaining lifetime directly from code payload expiration
                remaining_ttl = max(10, int(exp - time.time()))
                html_path, session = open_local_qr_viewer(qr_payload, qr_matrix, ttl_seconds=remaining_ttl)
                print(f"\n[+] Local QR viewer opened: {html_path.name}")
                print(f"[*] Viewer active until code expiration ({remaining_ttl}s remaining). Press Ctrl+C to close and clean up.")
                session.wait_until_expiry()
            except Exception as e:
                print(f"\n[ERROR] Unable to open local browser viewer: {e}")
                if session is not None:
                    session.cleanup()
                sys.exit(1)
            finally:
                if session is not None:
                    session.cleanup()

        sys.exit(0)

    if args.uninstall_startup:
        task_removed = run_windows_task_manager("Uninstall", args.port)
        shortcut_removed = uninstall_startup_shortcut()
        sys.exit(0 if (task_removed or shortcut_removed) else 1)

    if args.uninstall or args.uninstall_clean:
        success = uninstall_collector(remove_credentials=args.uninstall_clean)
        sys.exit(0 if success else 1)

    token = get_or_create_bridge_token()

    if args.install_startup:
        task_ok = run_windows_task_manager("Install", args.port)
        uninstall_startup_shortcut()
        sys.exit(0 if task_ok else 1)

    if args.show_config:
        oa_key = get_openai_admin_key()
        budget = get_openai_budget_usd()
        codex_snap = CodexPlanSnapshotManager.get_snapshot()
        spend_snap = OpenAiSpendSnapshotManager.get_snapshot()
        print("\n=== Antigravity Limits Bridge Config ===")
        print(f"Local Loopback /quota : http://127.0.0.1:{args.port}/quota")
        print(f"Local Loopback /codex : http://127.0.0.1:{args.port}/codex")
        print("Bridge Auth Token     : [CONFIGURED] (Protected by Windows DPAPI)")
        print(f"Credential Storage    : {get_secure_storage_dir() / 'bridge.sec'}")
        print(f"OpenAI Admin Key      : {'[CONFIGURED]' if oa_key else '[NOT CONFIGURED]'}")
        print(f"OpenAI Budget USD     : {f'${budget:.2f}' if budget is not None else '[NOT CONFIGURED]'}")
        print(f"Codex Plan Snapshot   : {codex_snap.get('source_status')} ({codex_snap.get('remaining_percentage')}% remaining)")
        print(f"OpenAI Spend Snapshot : {spend_snap.get('source_status')} (Spend: {spend_snap.get('spend_usd')})")
        print("\n=== Remote Cloudflare HTTPS Route ===")
        print("https://your-domain.example/quota")
        print("======================================\n")
        return

    # Enforce Single-Instance Lock for live collector server
    instance_lock = SingleInstanceLock(port=args.port)
    if not instance_lock.acquire():
        logger.error("Collector server cannot start: another instance is already running.")
        sys.exit(1)

    collector = CollectorService(poll_interval=args.interval)

    if args.dry_run:
        logger.info("Executing dry-run probe...")
        success = collector.poll_once()
        snapshot = collector.get_snapshot()
        print(json.dumps(snapshot, indent=2))
        instance_lock.release()
        sys.exit(0 if success else 1)

    # Normal startup has no active pairing state
    global_pairing_manager.clear_pairing_state()

    collector.start()

    handler_class = create_request_handler(collector, token, global_pairing_manager)
    server = HardenedTCPServer((args.host, args.port), handler_class)

    logger.info(f"Antigravity Live Bridge running on http://{args.host}:{args.port}/quota and /codex (Auth: DPAPI-enforced)")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        logger.info("Shutting down collector...")
    except Exception as e:
        logger.exception(f"Unhandled error in collector server: {e}")
    finally:
        collector.stop()
        server.server_close()
        instance_lock.release()


if __name__ == "__main__":
    try:
        main()
    except Exception as e:
        logger.exception(f"Fatal error in main: {e}")
        sys.exit(1)
