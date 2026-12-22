# Native Linux Collector Architecture & Installation Guide
> Status: **EXPERIMENTAL / NOT YET INSTALLABLE**
> Target Distributions: Ubuntu 22.04 LTS (x86_64), Ubuntu 24.04 LTS (x86_64), Debian 12 "Bookworm" (x86_64)

This document details the planned architecture, security boundaries, and runtime requirements for running the Antigravity Limits Collector natively on Linux distributions.

---

## 1. System Requirements & Architecture Overview

The native Linux collector is designed to run as an unprivileged background user service under systemd --user. Root privileges or system-level systemd units are strictly prohibited to maintain least-privilege security.

### Planned Architecture:
- **Language**: Python 3.10+ (system python3 or dedicated venv).
- **Service Supervision**: systemd --user unit (~/.config/systemd/user/antigravity-limits-collector.service).
- **Bound Interface**: Strictly loopback (127.0.0.1:8765), matching Windows bridge guarantees.
- **Process Discovery**: Linux /proc filesystem inspection with strict current UID enforcement (os.getuid()), canonical binary path resolution (/proc/<pid>/exe), and in-memory CSRF token extraction from /proc/<pid>/cmdline.
- **Instance Locking**: Abstract UNIX domain socket or POSIX file lock with owner metadata.

---

## 2. Security & Credential Storage Model

Windows relies on CryptProtectData (DPAPI) to protect bridge authentication tokens and OpenAI admin keys. On Linux, **plaintext credential storage is strictly prohibited**:

1. **Secret Service / Keyring Requirement**:
   - The Linux collector requires a running D-Bus Secret Service provider (e.g. gnome-keyring, ksecretservice, or keepassxc).
   - If Secret Service / Keyring is unreachable or locked, the collector **fails closed immediately** (SecureCredentialStore raises an explicit error).
   - The collector **never** silently falls back to plaintext files in ~/.local/share or environment shell profiles (~/.bashrc, ~/.profile).
2. **Process Scoping**:
   - The collector only inspects processes where stat.st_uid == current_uid.
   - Executable path must canonically resolve to an Antigravity language server installation.

---

## 3. Remote Connectivity & Android Sync

Similar to Windows:
- An Android device on Wi-Fi cannot directly contact 127.0.0.1:8765.
- Supported routes include:
  1. **HTTPS Reverse Proxy / Cloudflare Tunnel / Tailscale HTTPS**: Forward traffic to local port 8765.
  2. **USB Port Forwarding**: `adb reverse tcp:8765 tcp:8765` over physical USB debugging.

---

## 4. Current Status & Verification Gate

The platform adapters (LinuxSecureCredentialStore, LinuxKeyringBackend, LinuxProcessDiscovery, LinuxServiceManager) and classification detection (`detect_platform()`) are implemented in collector/antigravity_collector.py.

At this checkpoint, `python collector/antigravity_collector.py --platform-status-json` returns:
```json
{
  "platform": "LINUX_NATIVE",
  "collectorSupported": false,
  "credentialStore": "LINUX_SECRET_SERVICE_REQUIRED",
  "processDiscovery": "LINUX_PROC_UID_SCOPED",
  "serviceManager": "SYSTEMD_USER",
  "reason": "Linux adapters are implemented but require distribution acceptance and a live Secret Service backend"
}
```

The adapters are present and fail closed when Secret Service is unavailable, but `collectorSupported` remains `false` until an automated Linux acceptance suite verifies credential encryption, systemd user lifecycle, and live language server detection on supported distributions.
