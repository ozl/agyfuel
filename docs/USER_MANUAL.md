---
title: "Antigravity Limits Widget — User & Operator Manual"
version: "2.10.0"
summary: "Comprehensive guide for Antigravity Limits Widget on Android and Windows: setup, pairing, widget gestures, telemetry boundaries, alerts, and security."
tags: ["antigravity", "android", "widget", "quota-monitoring", "windows-collector"]
---

# Antigravity Limits Widget — User & Operator Manual

Comprehensive operator and user guide for setting up, configuring, and maintaining the **Antigravity Limits Widget** ecosystem on Windows and Android.

> ℹ️ **Documentation Note**: Version `2.10.0` denotes the user and operator manual revision (read by the in-app manual viewer). The current Android application package release is version `1.0` (`versionName = "1.0"`, `versionCode = 11`).

---

## Table of Contents

1. [Overview & Capabilities](#1-overview--capabilities)
2. [Architecture & Security Principles](#2-architecture--security-principles)
3. [Prerequisites & System Requirements](#3-prerequisites--system-requirements)
4. [Workstation Setup (Windows)](#4-workstation-setup-windows)
   - [One-Click Setup & Service Control](#one-click-setup--service-control-limitscollectorsetupbat)
   - [Windows Control Panel](#windows-control-panel-limitscollectorcontrolvbs)
   - [Verifying Background Process & Port Status](#verifying-background-process--port-status)
5. [Remote Connectivity & Network Transport](#5-remote-connectivity--network-transport)
   - [Option A: Cloudflare Tunnel (Recommended)](#option-a-cloudflare-tunnel-recommended)
   - [Option B: Tailscale HTTPS Funnel / Serve](#option-b-tailscale-https-funnel--serve)
   - [Option C: Private VPN with TLS Reverse Proxy (Caddy / Nginx)](#option-c-private-vpn-with-tls-reverse-proxy-caddy--nginx)
   - [Option D: USB Direct Debugging (adb reverse)](#option-d-usb-direct-debugging-adb-reverse)
6. [Android Application Setup & Pairing](#6-android-application-setup--pairing)
   - [Installation & Production Artifacts](#installation--production-artifacts)
   - [First-Run Setup Wizard](#first-run-setup-wizard)
   - [Canonical Onboarding & Connection States](#canonical-onboarding--connection-states)
   - [One-Time Cryptographic Pairing Flow](#one-time-cryptographic-pairing-flow)
   - [Dashboard Controls & Verification](#dashboard-controls--verification)
7. [Android Home Screen Widgets](#7-android-home-screen-widgets)
   - [Widget Sizes & Layouts](#widget-sizes--layouts)
   - [Interactive Tap Gestures & Interaction Split](#interactive-tap-gestures--interaction-split)
   - [Visual Modes: Vertical Bars vs Donut Circles](#visual-modes-vertical-bars-vs-donut-circles)
   - [Theme & Display Customization](#theme--display-customization)
8. [Telemetry Sources & Data Boundaries](#8-telemetry-sources--data-boundaries)
   - [Antigravity Live Language Server Telemetry](#antigravity-live-language-server-telemetry)
   - [OpenAI Organization Spend Tracking](#openai-organization-spend-tracking)
   - [OpenAI Codex Plan Tracking (Operator Snapshots)](#openai-codex-plan-tracking-operator-snapshots)
   - [Data Source Isolation Rules](#data-source-isolation-rules)
9. [Alerts & Notifications](#9-alerts--notifications)
   - [5-Hour Low Quota Alerts](#5-hour-low-quota-alerts)
   - [Weekly Reset Notifications](#weekly-reset-notifications)
10. [CLI Command Reference](#10-cli-command-reference)
11. [Maintenance, Credential Rotation & Troubleshooting](#11-maintenance-credential-rotation--troubleshooting)
    - [Credential Rotation](#credential-rotation)
    - [Common Issues & Resolutions](#common-issues--resolutions)
    - [Uninstallation & Clean Removal](#uninstallation--clean-removal)
12. [Upgrade, Migration & Reconnection Guide](#12-upgrade-migration--reconnection-guide)

---

## 1. Overview & Capabilities

**Antigravity Limits Widget** is a privacy-first, fail-closed monitoring solution designed to bring real-time Google Antigravity quota status, Codex plan tracking, and OpenAI spend telemetry directly to Android home screen widgets.

### Key Capabilities
- **Real-Time Quota Gauges**: Monitors Antigravity Gemini and Claude quota percentages, 5-hour refill countdown timers, weekly reset timestamps, and active model state.
- **Glance App Widgets**: Responsive Jetpack Glance widgets in Small (2x2), Medium (4x2), and Large (4x4) form factors.
- **Dual Visual Modes**: Seamless continuous toggling between **Vertical Bars** (7 vertical columns) and **Donut Circles** (thick rings with centered percentages).
- **Dedicated Settings Entrypoints**: Top header (`AGY / NEXUS`) and bottom footer (`💡 Next Move: ...`) launch companion app settings directly.
- **Fail-Closed Security**: Windows DPAPI encryption on the host, Android Keystore encryption on the client device, and mandatory HTTPS transport for all remote networks.
- **Zero-Secret Enrollment**: 6-digit cryptographic pairing exchange gated on verified collector readiness.

---

## 2. Architecture & Security Principles

The system is designed with a strict **fail-closed security architecture**. The Windows collector runs exclusively on your local workstation and never independently uploads data to external analytics or telemetry services.

```text
┌─────────────────────────────────────────────────────────────┐
│ Windows Workstation                                         │
│                                                             │
│ ┌──────────────────────────┐    ┌─────────────────────────┐ │
│ │ Antigravity Language Svr │    │ Windows DPAPI Storage   │ │
│ └────────────┬─────────────┘    └────────────┬────────────┘ │
│              │ (Local IPC / CSRF)            │              │
│ ┌────────────▼───────────────────────────────▼────────────┐ │
│ │ Antigravity Collector Bridge (127.0.0.1:8765)           │ │
│ │ - Native Win32 TCP table inspection (0 subprocesses)    │ │
│ │ - Origin rate limiter (60 req/min token bucket)         │ │
│ │ - Single-instance mutex & verified readiness gate       │ │
│ │ - Cryptographic one-time pairing manager                │ │
│ │ - Sanitized DTO serialization (No token disclosure)     │ │
│ └────────────────────────────┬────────────────────────────┘ │
└──────────────────────────────┼──────────────────────────────┘
                               │
               ┌───────────────▼───────────────┐
               │ Remote Encrypted Transport    │
               │ (Cloudflare Tunnel, Tailscale │
               │  HTTPS, or HTTPS Rev Proxy)   │
               │               OR              │
               │ USB: adb reverse tcp:8765     │
               └───────────────┬───────────────┘
                               │
┌──────────────────────────────┼──────────────────────────────┐
│ Android Device               │                              │
│ ┌────────────────────────────▼────────────────────────────┐ │
│ │ QuotaRepository (OkHttp TLS 1.2/1.3)                    │ │
│ │ - Cleartext HTTP strictly rejected                      │ │
│ └────────────┬───────────────────────────────┬────────────┘ │
│              │                               │              │
│ ┌────────────▼─────────────┐    ┌────────────▼────────────┐ │
│ │ Android Keystore (AES-GCM│    │ Glance Widgets / UI     │ │
│ └──────────────────────────┘    └─────────────────────────┘ │
└─────────────────────────────────────────────────────────────┘
```

### Core Security & Privacy Guarantees
1. **Local Workstation Collection & Transport Privacy**: The Windows collector runs entirely on your local machine and does not independently harvest or upload telemetry to external cloud services. Remote mobile synchronization relies on HTTPS in transit; operator-selected reverse proxies or tunnel providers (e.g. Cloudflare Tunnel, Tailscale HTTPS, or self-hosted TLS proxies) terminate and manage TLS according to operator configuration and may process traffic or connection metadata under their respective terms.
2. **Encrypted at Rest**:
   - **Windows Host**: All secrets (bridge bearer tokens, OpenAI admin API keys) are encrypted using `CryptProtectData` (Windows Data Protection API / DPAPI) tied directly to your Windows user logon profile.
   - **Android Client**: Authentication tokens are encrypted using `EncryptedBridgeStorage` (256-bit AES-GCM via `AndroidKeyStore`), with ciphertext and IV stored in Preferences DataStore (`LimitsPreferences`). Hardware isolation depends on the device's Keystore implementation (the application does not explicitly request StrongBox or verify a hardware security level).
3. **Transport Security & Physical Phone Connectivity**:
   - The Android client strictly enforces HTTPS connections for remote endpoints. Plaintext HTTP over LAN is intentionally prohibited.
   - For physical device connectivity over USB, forward the port via `adb reverse tcp:8765 tcp:8765` and enter `http://127.0.0.1:8765/quota` (loopback communication over USB).
   - An Android phone connected over Wi-Fi cannot reach the PC via `127.0.0.1` directly.
4. **Credential Isolation**:
   - Internal language server CSRF tokens, process IDs, and OpenAI Organization Admin keys never leave the workstation.
5. **Gated Pairing**:
   - One-time pairing codes cannot be generated unless a verified collector instance is actively running and listening on the expected port. Codes use a 5-minute TTL and 3-attempt limit with salted SHA-256 storage.

---

## 3. Prerequisites & System Requirements

### Workstation (Windows)
- **OS**: Windows 10 or Windows 11 (64-bit).
- **Python**: Bundled in standalone collector package (`runtime\pythonw.exe`); or Python 3.10+ installed and accessible in PATH for source execution.
- **Environment**: Active Google Antigravity IDE installation.

### Mobile Device (Android)
- **OS**: Android 8.0 (API level 26) or higher. Physical acceptance has been performed on a Pixel 10 Pro XL running Android 16; other supported versions remain covered by build and unit-test compatibility rather than device-matrix testing.
- **Launcher**: Standard Android launcher supporting Jetpack Glance App Widgets (Google Pixel Launcher, Samsung One UI, Nova Launcher, etc.).

---

## 4. Workstation Setup (Windows)

### One-Click Setup & Service Control (`LimitsCollectorSetup.bat`)

Download `antigravity-limits-collector-windows-<version>.zip` and `SHA256SUMS.txt` from the GitHub Release, verify the ZIP SHA-256 checksum, and extract the archive.

Double-click **`LimitsCollectorSetup.bat`** in the `collector/` folder:
1. Detects bundled Python runtime (`python/` or `runtime/`) or validates Python 3.10+ requirement from PATH (`python -c "import sys; sys.exit(0 if sys.version_info >= (3, 10) else 1)"`).
2. Invokes `--repair` to register the `\AntigravityLimitsCollector_Windows` scheduled task (removing any legacy `AntigravityLimitsBridge.vbs` Startup shortcut), initialize DPAPI credentials, and start a verified background instance with `pythonw.exe`.
3. Prompts the operator via a setup-complete dialog offering to generate a pairing code for immediate phone enrollment.

### Windows Control Panel (`LimitsCollectorControl.bat`)

Manage the background bridge at any time by double-clicking **`LimitsCollectorControl.bat`**:
- **Connect a phone**: Enter the HTTPS address your phone can reach. The panel checks the address, then opens a QR code and six-digit PIN.
- **Check collector status**: See whether the collector is running and verified.
- **Start or repair collector** / **Stop collector**: Manage the background collector.
- **Remove collector (keep pairing)**: Remove the startup task and keep credentials for a future reinstall.
- **Remove collector and erase data**: Remove the startup task and permanently delete saved credentials after confirmation.
- **Advanced: pair over USB**: Use only with USB forwarding via `adb reverse tcp:8765 tcp:8765`.

### Command-Line Execution (Advanced / Testing)

To run the collector manually in a console:

```cmd
cd collector
run_collector.bat
```

Or execute directly via Python:

```cmd
python collector/antigravity_collector.py --host 127.0.0.1 --port 8765
```

### Verifying Background Process & Port Status

Check that the collector is listening on loopback port 8765:

```powershell
Get-NetTCPConnection -LocalPort 8765 | Select-Object LocalAddress, LocalPort, OwningProcess, State
```

Inspect collector logs:
```powershell
Get-Content "$env:LOCALAPPDATA\AntigravityLimits\collector.log" -Tail 20
```

---

## 5. Remote Connectivity & Network Transport

Because the collector binds strictly to loopback (`127.0.0.1:8765`), expose it over a secure HTTPS endpoint or USB reverse forwarding to reach it from your mobile device.

### Option A: Cloudflare Tunnel (Recommended)

1. Download and install `cloudflared` on Windows.
2. Log in and create a tunnel:
   ```cmd
   cloudflared tunnel login
   cloudflared tunnel create antigravity-bridge
   ```
3. Create a configuration file `config.yml`:
   ```yaml
   tunnel: <TUNNEL_UUID>
   credentials-file: C:\path\to\cloudflared\<TUNNEL_UUID>.json

   ingress:
     - hostname: your-domain.example
       service: http://127.0.0.1:8765
     - service: http_status:404
   ```
4. Install and start as an automatic Windows Service:
   ```cmd
   cloudflared service install
   ```

### Option B: Tailscale HTTPS Funnel / Serve

If both workstation and Android phone are on the same Tailnet:

1. Enable Tailscale on Windows and Android.
2. Enable Tailscale HTTPS serve:
   ```cmd
   tailscale serve --bg https / http://127.0.0.1:8765
   ```
3. Use the generated Tailscale HTTPS address (e.g., `https://your-host.tailnet.ts.net`).

### Option C: Private VPN with TLS Reverse Proxy (Caddy / Nginx)

When connecting across WireGuard or an internal network, a TLS reverse proxy terminates HTTPS:

**Caddyfile Example:**
```caddyfile
limits.example.com {
    reverse_proxy 127.0.0.1:8765
}
```

### Option D: USB Direct Debugging (`adb reverse`)

For direct tethered debugging without external network tunnels:
```cmd
adb reverse tcp:8765 tcp:8765
```
In the Android application, configure the endpoint address as `http://127.0.0.1:8765/quota`.

---

## 6. Android Application Setup & Pairing

### Installation & Production Artifacts

- **Production / Prerelease Installation**: Download `antigravity-limits-app-release-signed.apk` and `SHA256SUMS.txt` from **GitHub Releases**, and verify the APK SHA-256 checksum before installing.
- **Android Sideload & Play Protect**: When installing outside Google Play, Android prompts you to allow **"Install unknown apps"** for your browser or file manager. Keep **Google Play Protect enabled** at all times; if Play Protect flags or blocks the APK as unsafe, stop immediately and seek support rather than disabling Play Protect.
- **Staging / Inspection**: Unsigned APK artifacts produced during CI `workflow_dispatch` runs are intended for staging validation only and must not be used as production releases.
- **Development**: Debug builds (`antigravity-limits-app-debug.apk`) are intended for local development and debugging.

### First-Run Setup Wizard

Open **AGYFuel** on Android. The First-Run Setup Wizard guides you through 4 steps:
- **Step 1: Pre-Flight Health Checks**: Verifies local bridge link, notification permission, and quota readiness.
- **Step 2: Collector Setup & Pairing**: Enter your secure collector address, tap **Test Collector Address** to verify reachability, and enter the 6-digit pairing code from Windows.
- **Step 3: Widget Selection & Pinning**: Previews Small (2×2), Medium (4×2), or Large (4×4) widgets and provides one-tap *Add to Home Screen* buttons.
- **Step 4: Live Confirmation**: Verifies live telemetry synchronization (status displays `Connected · LIVE`) and completes onboarding.

### Canonical Onboarding & Connection States

The onboarding flow and connection checks report these canonical states (note that contextual widgets or developer diagnostics may display specialized telemetry states such as LIVE, CACHED, STALE, or ERROR):
- **`Connected · LIVE`**: Real-time language server telemetry active and fresh.
- **`Cached`**: Collector bridge reachable, serving cached snapshot within validity window.
- **`Stale`**: Telemetry data older than configured stale threshold (default: 30 minutes).
- **`Unavailable`**: Workstation collector offline, unreachable, or unconfigured (also displayed for unconfigured optional metrics).
- **`Simulation Mode`**: Built-in mock preview mode for design and widget testing without an active bridge.
- **`Authentication Required`**: Collector is reachable but lacks valid pairing credentials.
- **`Setup Required`**: First-run onboarding flow has not yet completed.

### One-Time Cryptographic Pairing Flow

```text
┌────────────────────────┐                    ┌────────────────────────┐
│ Windows Workstation    │                    │ Android Device         │
│                        │                    │                        │
│ 1. LimitsCollectorCtrl │                    │                        │
│    Code: 849201        │                    │                        │
│    (Salted SHA-256)    │                    │                        │
│                        │                    │ 2. Enter URL & Code    │
│                        │ ◄── POST /pair ─── │    (https://... 849201)│
│ 3. Validate & Consume  │                    │                        │
│    Return Bearer Token │ ─── HTTP 200 ────► │ 4. Save to Keystore    │
│                        │   {"token": "..."} │    (AES-256-GCM)       │
└────────────────────────┘                    └────────────────────────┘
```

1. Ensure the Windows collector is active and listening. Generate a pairing code via `LimitsCollectorControl.bat`, `python collector/antigravity_collector.py --gui-pair`, or `python collector/antigravity_collector.py --qr-pair`.
2. In the Antigravity Limits app, tap **Scan pairing QR** to invoke the integrated Google Code Scanner.
   - Requires Google Play services on Android.
   - If Play services is unavailable, camera access is denied, or the module download is pending, entered fields remain intact and the app provides standard manual address and 6-digit PIN fields directly on the setup screen.
   - Scanning populates the form; it does not initiate network calls automatically.
3. Review the populated workstation address and 6-digit code, then tap **Pair**. The device sends the ephemeral code to `/pair`, receives the DPAPI bearer token over HTTPS, and stores it in encrypted local storage.

### Dashboard Controls & Verification

Once paired, the dashboard displays:
- **Source Status**: `Connected · LIVE` (Green indicator when language server telemetry is fresh).
- **Active Model & Tier**: Detected Antigravity subscription tier and current active model prominently displayed.
- **Standby Models Dropdown**: Collapsible read-only inventory showing remaining verified models (`Standby models (N)`), expanding on tap and collapsing when finished.
- **Quota Cards**: Gemini, Claude, Codex plan status, and optional OpenAI API spend cards.
- **Quick-Pin Section**: Direct buttons to pin Small, Medium, or Large widgets.

---

## 7. Android Home Screen Widgets

The application includes three Jetpack Glance App Widgets.

```text
Small (2x2)              Medium (4x2)                       Large (4x4)
┌─────────────────┐      ┌───────────────────────────┐      ┌───────────────────────────────────┐
│ AGY / NEXUS     │      │ AGY / NEXUS · LIVE • 2m   │      │ AGY / NEXUS             ↺ SYNC    │
│ 5H          89% │      │ 5H                    89% │      │ 5-HOUR WINDOW   -2%/h  WEEKLY 87% │
│  ▂▃▅▆▇█         │      │  ▂▃▅▆▇█                   │      │   ▂▃▅▆▇█                 ▂▃▅▆▇█   │
│ 1h 38m (2:08am) │      │ 1h 38m (2:08am)           │      │ Refill in 1h 38m   Reset in 5d 12h│
│                 │      │                           │      │ Codex: 75%   OpenAI: Unavailable  │
│ WEEKLY      87% │      │ WEEKLY                87% │      │ 💡 Next Move: All compute healthy │
│  ▂▃▅▆▇█         │      │  ▂▃▅▆▇█                   │      │ Active: Gemini 3.7 Flash          │
└─────────────────┘      └───────────────────────────┘      └───────────────────────────────────┘
```

### Widget Sizes & Layouts

| Widget Size | Form Factor | Recommended Use |
|---|---|---|
| **Small** | 2 × 2 | Compact vertical card displaying 5H and Weekly gauges, refill countdowns, and reset clock times. |
| **Medium** | 4 × 2 | Compact wide card displaying 5H and Weekly gauges side-by-side or stacked with full status. |
| **Large** | 4 × 4 | Comprehensive overview with 5H/Weekly primary cards, Codex plan, OpenAI spend, actionable guidance, and reset/source panel. |

### Interactive Tap Gestures & Interaction Split

Widgets use a strict interaction split:

1. **Header Tap (`AGY / NEXUS`)**:
   - **Action**: Tap on the top header title text.
   - **Result**: Opens the companion app settings and dashboard (`MainActivity`).
2. **Footer Tap (`💡 Next Move: ...` or `RESET & SOURCE`)**:
   - **Action**: Tap on the bottom actionable recommendation or source card.
   - **Result**: Opens the companion app settings (`MainActivity`).
3. **Main Body / Card Tap**:
   - **Action**: Tap anywhere on the widget body or primary quota cards.
   - **Result**: Continuously toggles all widget cards between **Vertical Bars** and **Donut Circles** back and forth on every tap.

### Visual Modes: Vertical Bars vs Donut Circles

| Mode | Visual Representation | Key Details |
|---|---|---|
| **Vertical Bars** | 7 vertical columns of graded heights sharing a bottom baseline | Displays exact percentage above bars, with active fill proportionate to quota remaining. |
| **Donut Circles** | Thick circular progress ring with centered percentage text | High-visibility donut gauge with colored track background and countdown beneath. |

### Theme & Display Customization

Inside companion app settings:
- **Theme Mode**:
  - `Automatic`: Adapts dynamically to Android system Light/Dark mode and Material You dynamic color.
  - `Dark`: High-contrast OLED dark background.
  - `Light`: Clean light background.

---

## 8. Telemetry Sources & Data Boundaries

### Antigravity Live Language Server Telemetry
- **Detection**: Discovered via local process and port inspection.
- **Normalization**: Standardized to `0% - 100%` remaining, extracting exact refill timestamps.
- **Fail-Safe**: If Antigravity IDE is closed, the bridge serves the last observed snapshot marked as `Stale` or `Unavailable`.

### OpenAI Organization Spend Tracking
To track live OpenAI Organization API costs:
1. Configure Organization Admin key via masked prompt (encrypted in Windows DPAPI):
   ```cmd
   python collector/antigravity_collector.py --configure-openai-key
   ```
2. Set monthly budget limit:
   ```cmd
   python collector/antigravity_collector.py --set-openai-budget 50.00
   ```

### OpenAI Codex Plan Tracking (Operator Snapshots)
For weekly ChatGPT Plus / Team plan usage:
```cmd
python collector/antigravity_collector.py --set-codex-snapshot --codex-remaining 85 --codex-reset-time "2026-08-25T12:00:00Z"
```

To clear a manual snapshot:
```cmd
python collector/antigravity_collector.py --clear-codex-snapshot
```

### Data Source Isolation Rules
- **Live Quota Telemetry**: Model inventory, active model, 5-hour and weekly compute quotas, and reset timers sync exclusively through the local collector bridge (`127.0.0.1:8765`).
- **Codex Plan Status**: Separate operator-backed plan status; never merged with Antigravity quotas.
- **OpenAI API Usage**: Organization API credit spend; never mixed with subscription quotas.
- **Unavailable Values**: Unconfigured or disconnected sources explicitly show `Unavailable` rather than fabricating placeholder numbers.

---

## 9. Alerts & Notifications

### 5-Hour Low Quota Alerts
- Triggers a notification when 5-hour quota drops below 15%.
- Displays actionable refill countdown to guide model switching.

### Weekly Reset Notifications
- Triggers when weekly compute quota resets to 100%.

### Agent decision and completion notifications
- When a published agent session begins waiting for a decision, fails, or stops,
  the app can show one deduplicated notification for that transition.
- Tapping the notification opens an in-app session review screen. The app never
  approves or resumes a session automatically.
- If the status publisher supplies a validated HTTPS or `antigravity://` resume
  link, use **Open session** on the review screen to continue explicitly.
- Android 13 and later require notification permission; disabling it leaves quota
  synchronization unaffected and simply suppresses these alerts.

### Remote agent credentials
- The phone is a notification and review surface, not a key broker. Provider
  subscriptions, API keys, DPAPI secrets, Keystore material, pairing codes, prompts,
  and model responses remain on the configured agent host.
- Remote approval/resume requires a future authenticated, short-lived host grant;
  until that protocol is available, notifications only open a review screen or a
  validated session link after an explicit tap.

### Optional agent alerts
Each agent/task alert can be enabled or disabled independently in **Settings → Agent
alerts**. Available switches cover needs-input questions, approvals, completion,
failure, plan reviews, build/CI, Git activity, device/evidence status, automation
heartbeats, task chat messages, and widget event cards. Turning off one switch does
not disable quota synchronization or the other alert types.

---

## 10. CLI Command Reference

| Command / Flag | Argument | Description |
|---|---|---|
| `--host` | `<ip>` | Loopback interface to bind (default: `127.0.0.1`). |
| `--port` | `<port>` | Port to bind (default: `8765`). |
| `--interval` | `<sec>` | Language server polling interval in seconds (default: `60`). |
| `--dry-run` | — | Executes a single probe and outputs normalized JSON without starting HTTP server. |
| `--pair` | — | Generates a 6-digit one-time pairing code (requires active verified collector). |
| `--gui-pair` | — | Generates pairing code and displays in native Windows GUI dialog. |
| `--status-json` | — | Outputs running status, verified PID, and port ownership in JSON format. |
| `--status-file` | `<path>` | Writes status JSON directly to specified file path. |
| `--repair` | — | Executes fail-closed clean recovery and restarts hidden background instance. |
| `--stop` | — | Stops running verified collector instance. |
| `--rotate-token` | — | Generates and saves a new DPAPI bridge bearer token. |
| `--show-config` | — | Displays configured endpoints and DPAPI protection status (no secret disclosure). |
| `--install-startup` | — | Installs hidden auto-start script into Windows Startup folder. |
| `--uninstall-startup` | — | Removes auto-start script from Windows Startup folder. |
| `--configure-openai-key` | — | Interactively prompts for and DPAPI-encrypts OpenAI Admin Key. |
| `--clear-openai-admin-key`| — | Deletes stored OpenAI Admin Key from DPAPI. |
| `--set-openai-budget` | `<usd>` | Sets monthly budget limit for OpenAI spend tracking. |
| `--clear-openai-budget` | — | Clears configured monthly OpenAI budget limit. |
| `--set-openai-spend-snapshot` | — | Saves operator snapshot for OpenAI API spend. |
| `--clear-openai-spend-snapshot` | — | Clears saved operator OpenAI API spend snapshot. |
| `--set-codex-snapshot` | — | Saves operator snapshot for Codex plan limits. |
| `--clear-codex-snapshot` | — | Clears saved operator Codex snapshot. |

---

## 11. Maintenance, Credential Rotation & Troubleshooting

### Credential Rotation

If your bridge authentication token is ever compromised:

1. On your Windows PC, rotate the token:
   ```cmd
   python collector/antigravity_collector.py --rotate-token
   ```
2. Restart the background collector or reboot.
3. Generate a new pairing code:
   ```cmd
   python collector/antigravity_collector.py --pair
   ```
4. Re-pair your Android device via **Settings -> Pair**.

### Common Issues & Resolutions

#### 1. "CMD / PowerShell window pops up every 60 seconds"
- **Cause**: An older collector version spawned visible console processes during polling.
- **Resolution**: Verify you are running the latest collector with Win32 `CREATE_NO_WINDOW` and native `iphlpapi.dll` table inspection. Ensure the collector is launched via `pythonw.exe`.

#### 2. "HTTP 401 Unauthorized"
- **Cause**: Android device stored token does not match workstation DPAPI token.
- **Resolution**: Generate a new pairing code with `--pair` and re-pair the app.

#### 3. "HTTP 429 Too Many Requests"
- **Cause**: Origin rate limiter threshold reached (>60 requests per 60 seconds).
- **Resolution**: Android client automatically backs off based on `Retry-After` header. Standard widget sync runs every 15–30 minutes.

#### 4. "HTTP 502 Bad Gateway"
- **Cause**: Cloudflare Tunnel or reverse proxy is running, but local collector on `127.0.0.1:8765` is stopped.
- **Resolution**: Start the collector or verify `Get-NetTCPConnection -LocalPort 8765`.

#### 5. "Widget displays Unavailable / Stale"
- **Cause**: Workstation is in sleep mode, language server is closed, or network tunnel is unreachable.
- **Resolution**: Ensure workstation is awake, Antigravity IDE is running, and HTTPS reverse proxy is online.

### Uninstallation & Clean Removal

 1. **Via Windows Control Panel (Recommended)**:
    - Run `LimitsCollectorControl.bat`.
    - Choose **Remove collector (keep pairing)** to stop the collector and unregister `\AntigravityLimitsCollector_Windows` (removing any legacy Startup shortcut) while preserving DPAPI credentials for upgrades.
    - Choose **Remove collector and erase data** to stop the collector, unregister `\AntigravityLimitsCollector_Windows` (removing any legacy Startup shortcut), and permanently purge `%LOCALAPPDATA%\AntigravityLimits\`.
 2. **Via Command Line**:
    - Remove scheduled task / legacy startup entry: `python collector/antigravity_collector.py --uninstall-startup`
    - Terminate background collector: `python collector/antigravity_collector.py --stop`
    - Purge credentials: Delete `%LOCALAPPDATA%\AntigravityLimits\`.
 3. **Uninstall Android App**:
    - Uninstall **AGYFuel** from Android device (all Keystore keys and preferences deleted automatically).

---

## 12. Upgrade, Migration & Reconnection Guide

### In-Place Application Upgrades
- Installing or upgrading the signed **Antigravity Limits** APK over an existing installation signed with the same key normally preserves all preferences, Keystore encryption keys, paired bridge authentication tokens, custom notification thresholds, and widget layouts. Note that signing-key changes, storage clearance, uninstallation, or database migration errors may require re-entering settings and pairing.

### Blank Bridge URL Migration & Reconnection Flow
If upgrading from an older development build or migrating to a new workstation endpoint:
1. Open the application or tap the header/footer on the home screen widget to access **Settings**.
2. If the **Bridge URL** field is blank, enter your workstation HTTPS bridge endpoint (e.g., `https://your-domain.example/quota`).
3. If paired status is inactive or your workstation token was rotated:
   - Ensure the collector is active and run `python collector/antigravity_collector.py --gui-pair` or select Connect a phone in `LimitsCollectorControl.bat`.
   - Enter the 6-digit one-time code in the app pairing prompt.
4. Tap **Save Settings**. The application executes an atomic save transaction and triggers an immediate background refresh to restore live telemetry.
