# WSL2 Installation Guide

This guide explains how to install and manage the **Antigravity Limits Collector** as a user-scoped systemd service inside an Ubuntu WSL2 environment. The service runs independently of any terminal window and survives AGY chat sessions ending.

## Prerequisites

- WSL2 Ubuntu distro with **systemd** enabled. Verify with:
  ```bash
  wsl.exe --list --verbose           # confirm Ubuntu, State=Running, Version=2
  wsl.exe --distribution Ubuntu --exec /bin/sh -lc 'systemctl --user is-system-running'
  # expected: "running"
  ```
- Python 3 available in the WSL2 filesystem: `/usr/bin/python3` (Ubuntu default).
- **Secret Service is not required.** The collector falls back to a `chmod 600` token file at `~/.config/AntigravityLimits/bridge.sec` if `python3-keyring` or the Secret Service daemon is unavailable.

## Installation Steps

### 1. Install the systemd service (from PowerShell or WSL terminal)

From PowerShell (hidden, no window):
```powershell
wsl.exe --distribution Ubuntu --exec bash -lc "cd '/mnt/c/Users/<username>/Documents/Limits Widget' && bash collector/collector_service_manager.sh install"
# Expected: {"install": "PASS", "python": "python3", "unit_path": "..."}
```

Or from inside WSL2:
```bash
cd '/mnt/c/Users/<username>/Documents/Limits Widget'
bash collector/collector_service_manager.sh install
```

### 2. Start the service

```bash
bash collector/collector_service_manager.sh start
# Expected: {"start": "PASS"}
```

### 3. Verify

```bash
systemctl --user is-active antigravity-limits-collector.service   # active
ss -ltn | grep 8765   # LISTEN 0 5 127.0.0.1:8765 0.0.0.0:*
```

### 4. Register Windows logon startup task (hidden, no console)

Run once from PowerShell as the Windows user:
```powershell
$action = New-ScheduledTaskAction -Execute "wsl.exe" `
    -Argument "--distribution Ubuntu --exec bash -lc 'systemctl --user start antigravity-limits-collector.service'"
$trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
$settings = New-ScheduledTaskSettingsSet -ExecutionTimeLimit (New-TimeSpan -Minutes 2) -MultipleInstances IgnoreNew -StartWhenAvailable -Hidden
$principal = New-ScheduledTaskPrincipal -UserId $env:USERNAME -LogonType Interactive -RunLevel Limited
Register-ScheduledTask -TaskName "AntigravityLimitsCollector_WSL2" -Action $action -Trigger $trigger -Settings $settings -Principal $principal -Force
```

This task runs hidden at each Windows logon. Since `systemctl --user start` is idempotent, repeated starts are safe.

## Production Unit File

The unit at `~/.config/systemd/user/antigravity-limits-collector.service` includes:
- `Restart=on-failure` — auto-recovers from unexpected exits
- `StartLimitBurst=5` / `StartLimitIntervalSec=120s` — bounded restart (stops cycling after 5 failures in 120 s)
- `ExecStart=/usr/bin/python3 "/mnt/c/.../antigravity_collector.py" --host 127.0.0.1 --port 8765`

## Service Commands

| Command | Description |
|---------|-------------|
| `install` | Idempotent: creates/updates unit, enables it |
| `start` | Starts the collector (no-op if already running) |
| `stop` | Stops the collector |
| `status` | Returns JSON `{"status": "active", "running": 1}` |
| `repair` | Stop → reinstall → start |
| `uninstall` | Disable and remove unit file |

## Credential Storage

On Linux/WSL2 the collector uses **Python keyring (Secret Service)** when available. If unavailable (no daemon, no `python3-keyring`), it falls back to a plaintext token file protected by POSIX DAC (`chmod 600`):

```
~/.config/AntigravityLimits/bridge.sec   # mode 600, owner-readable only
```

The token is never printed to logs or transmitted in plaintext over HTTP (only via the `X-Bridge-Token` request header).

## Failure Modes

| Symptom | Cause | Fix |
|---------|-------|-----|
| `Python interpreter not found` | No `python3` on PATH | `sudo apt-get install -y python3` |
| `NameError: name 'wintypes' is not defined` | Old version of collector (pre-patch) | Pull latest; verify `import sys` precedes `import ctypes` |
| Service loops, port never listens | Another error during startup | `journalctl --user -u antigravity-limits-collector.service -n 30` |
| `401` from HTTP probe | Correct — token required | Use token from `~/.config/AntigravityLimits/bridge.sec` |

## Verification Evidence (2026-09-15)

```
wsl --list --verbose  → Ubuntu Running 2
systemctl --user is-system-running  → running
python3 --version  → Python 3.14.4
service is-active  → active
ss -ltn | grep 8765  → LISTEN 0  5  127.0.0.1:8765  0.0.0.0:*
HTTP probe (with token)  → HTTP 200
idempotent start  → PASS (second start: no-op, still active)
Windows task  → AntigravityLimitsCollector_WSL2 State=Ready
```
