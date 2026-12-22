# AGYFuel — Quota Widget for Google Antigravity and OpenAI Codex

<p align="center">
  <img src="docs/assets/agyfuel-icon.jpg" alt="AGYFuel icon" width="160" />
</p>

[![Android](https://shieldcn.dev/badge/Android-12%2B-green.svg)](https://developer.android.com)
[![Kotlin](https://shieldcn.dev/badge/Kotlin-2.0-blue.svg)](https://kotlinlang.org)
[![Glance](https://shieldcn.dev/badge/Glance-Widgets-purple.svg)](https://developer.android.com/jetpack/compose/glance)
[![License: MIT](https://shieldcn.dev/badge/License-MIT-green.svg)](LICENSE)
[![Security: Fail-Closed](https://shieldcn.dev/badge/Security-Fail--Closed-black.svg)](#architecture--security-model)

A privacy-focused, real-time Android home screen widget and companion dashboard for monitoring Google Antigravity and OpenAI Codex quota limits, rate windows, model availability, and API spend.

> 📖 **[Read the Full User Manual](docs/USER_MANUAL.md)** for complete installation, HTTPS reverse proxy configuration, pairing, and troubleshooting instructions.

---

## Overview

AGYFuel collects Antigravity account quota status on your Windows workstation and syncs it to Android Glance widgets and the dashboard. Collection is local, transport is operator-selected, and the app fails closed when a source is unavailable.

### Features
- **Glance App Widgets**: Responsive Small (2x2), Medium (4x2), and Large (4x4) widgets with live progress rings, vertical bars, refill countdowns, and active model status.
- **Live Antigravity quotas**: Uses the hidden `agy usage --json` command and maps the four active Gemini and Claude 5-hour/weekly buckets to Schema v1. Unused epoch reset values become `null`; unavailable data is never shown as `0%`.
- **Current model catalog**: Filters retired Gemini 3.8 Flash, Gemini 4 Argon, GPT-OSS 120B, Claude Sonnet 4.6, and Claude Opus 4.6 from live and cached catalog payloads. Active availability comes from upstream metadata.
- **Low-quota warnings**: Dashboard and Glance widgets highlight available buckets at or below 20%; unavailable buckets retain `available: false` and `null` values.
- **Token History (opt-in, CLI only)**: The Antigravity CLI statusline hook records forward-only usage events. Desktop IDE history and cache/thinking breakdowns remain unavailable from verified sources.
- **Rust hybrid status**: Python remains authoritative on Windows. Rust core/PyO3 normalization and shadow comparison are implemented, but sustained current production parity is not verified and the standalone Rust daemon remains held.
- **Codex**: Plan limits percentage, next reset timestamp, and optional monthly OpenAI organization API spend.
- **Fail-Closed Privacy**:
  - Zero hardcoded cloud endpoints (defaults to unconfigured fail-closed state).
  - All credentials stored in Windows DPAPI on the host and Android Keystore on mobile.
  - No remote cleartext HTTP connections allowed.
  - Strict isolation between Antigravity and Codex data channels.
- **One-Time Pairing**: 6-digit cryptographic pairing exchange without manually copying long tokens.
- **Release status**: `v1.0` (Android `versionName = "1.0"`, `versionCode = 11`).
- **Release assets & verification**: Download `antigravity-limits-app-release-signed.apk`, `antigravity-limits-collector-windows-<version>.zip`, and `SHA256SUMS.txt` from the GitHub Release, and verify checksums before installing.
  - **Windows**: Extract `antigravity-limits-collector-windows-<version>.zip` and run `collector\LimitsCollectorSetup.bat`.
  - **Android sideload**: Enable **"Install unknown apps"** for your file manager/browser to install `antigravity-limits-app-release-signed.apk` (appears in the launcher as **AGYFuel** and in the widget picker as **AGYFuel (Small)**, **AGYFuel (Medium)**, and **AGYFuel (Large)**). Keep **Google Play Protect enabled**; if Play Protect blocks the APK as unsafe, stop and seek support.

---

## Architecture & Security Model

```text
┌─────────────────────────────────────────────────────────────┐
│ Windows Workstation                                         │
│                                                             │
│ ┌──────────────────────────┐    ┌─────────────────────────┐ │
│ │ AGY CLI / local quota RPC │    │ Windows DPAPI Storage   │ │
│ └────────────┬─────────────┘    └────────────┬────────────┘ │
│              │ (local-only collection)      │              │
│ ┌────────────▼───────────────────────────────▼────────────┐ │
│ │ Antigravity Collector Bridge (127.0.0.1:8765)           │ │
│ │ - Origin rate limiter (60 req/min)                      │ │
│ │ - One-time pairing manager                              │ │
│ │ - Sanitized DTO serialization                           │ │
│ └────────────────────────────┬────────────────────────────┘ │
└──────────────────────────────┼──────────────────────────────┘
                               │
               ┌───────────────▼───────────────┐
               │ Secure HTTPS Remote Transport │
               │ (Cloudflare Tunnel, Tailscale │
               │  HTTPS, or HTTPS Rev Proxy)   │
               └───────────────┬───────────────┘
                               │
┌──────────────────────────────┼──────────────────────────────┐
│ Android Device               │                              │
│ ┌────────────────────────────▼────────────────────┐ │
│ │ QuotaRepository (OkHttp TLS)                            │ │
│ │ - Strict HTTPS enforcement (Cleartext HTTP prohibited)  │ │
│ └────────────┬───────────────────────────────┬────────────┘ │
│              │                               │              │
│ ┌────────────▼─────────────┐    ┌────────────▼────────────┐ │
│ │ Android Keystore / Prefs │    │ Glance Widgets / UI     │ │
│ └──────────────────────────┘    └─────────────────────────┘ │
└─────────────────────────────────────────────────────────────┘
```

### Security Guarantees
1. **No independent cloud telemetry upload**: The collector does not send data to a project-operated cloud service. If you choose a remote tunnel, its provider terminates HTTPS and may process traffic or connection metadata under its own terms. Tailscale Serve keeps access within your authorized tailnet; Cloudflare Tunnel uses your configured hostname.
2. **Encrypted at Rest**: Bridge tokens on Windows are protected by `CryptProtectData` (Windows DPAPI tied to your Windows user account). On Android, authentication tokens are encrypted with AES-GCM via Android Keystore.
3. **Transport Security**: The Android application strictly enforces HTTPS for all remote endpoints. Remote cleartext HTTP connections are rejected by both the application logic and Android Network Security Config. (Private network transports like WireGuard require a TLS reverse proxy terminating HTTPS).
4. **Credential Isolation**: Provider credentials stay on the workstation and are not sent to Android. Android uses its paired bridge token, encrypted at rest with Android Keystore-backed storage.

---

## Quickstart Guide

### 1. Workstation Setup (Windows)

#### Prerequisites
- Python 3.10+
- Windows 10/11
- Active Google Antigravity installation

#### Start the Collector Bridge
Run the collector bridge on your workstation:

```cmd
cd collector
run_collector.bat
```

Or run directly with Python:
```cmd
python collector/antigravity_collector.py --host 127.0.0.1 --port 8765
```

#### (Optional) Configure Codex & OpenAI Spend Tracking
```cmd
# Set OpenAI Admin Key interactively via masked prompt (stored in Windows DPAPI)
python collector/antigravity_collector.py --configure-openai-key

# Set monthly OpenAI budget limit in USD
python collector/antigravity_collector.py --set-openai-budget 50.00

# Or set manual operator snapshots
python collector/antigravity_collector.py --set-codex-snapshot --codex-remaining 85 --codex-reset-time "2026-08-18T12:00:00Z"
```

---

### 2. Remote HTTPS Endpoint Configuration

Expose the local loopback collector (`http://127.0.0.1:8765`) over a secure HTTPS endpoint using one of the following methods:

#### Option A: Cloudflare Tunnel
1. Install `cloudflared` on Windows.
2. Create and route a tunnel to your local collector:
   ```cmd
   cloudflared tunnel run --url http://127.0.0.1:8765 <tunnel-name>
   ```
3. Configure your public hostname (e.g., `https://limits.example.com`).

#### Option B: Tailscale Serve (Private Tailnet; no Funnel)
1. Install Tailscale and sign in to the same tailnet on your Windows PC and Android phone.
2. On Windows, forward the collector's loopback port through Tailscale Serve:
   ```cmd
   tailscale serve --bg 8765
   ```
3. Check `tailscale serve status` for the generated machine URL, then enter `https://<machine>.<tailnet>.ts.net/quota` in the app. Leave Tailscale Funnel off. The collector remains bound to `127.0.0.1:8765` and its pairing/token authentication remains enabled.

#### Option C: WireGuard / Private Network with HTTPS Reverse Proxy
If connecting over a VPN such as WireGuard, you must run a local TLS reverse proxy (e.g., Caddy or Nginx with a local CA/certificate) to terminate HTTPS, as cleartext HTTP across remote interfaces is strictly rejected:
```caddyfile
# Caddyfile example
limits.internal.example.com {
    reverse_proxy 127.0.0.1:8765
}
```

---

### 3. Pair Android App with Collector Bridge

1. On your Windows workstation, generate a one-time 6-digit pairing code:
   ```cmd
   python collector/antigravity_collector.py --pair
   ```
   ```text
   =======================================================
     ONE-TIME PAIRING CODE : 849201
     Valid for 5 minutes (single-use, max 3 attempts)
   =======================================================
   ```
2. Open the **Limits** Android application.
3. Tap **Settings** (gear icon) in the top-right corner.
4. Enter your secure Bridge URL (e.g., `https://limits.example.com/quota`).
5. Enter the 6-digit **Pairing Code** and tap **Pair**.
6. Once paired, the authentication token is encrypted in Android Keystore and live metrics will synchronize automatically.

---

## Android Widget Setup

1. Long-press on your Android home screen and select **Widgets**.
2. Locate **Limits** in the widget picker.
3. Choose from three available sizes:
   - **Small (2x2)**: Active model, primary quota ring, and 5-hour reset countdown.
   - **Medium (4x2)**: Dual quota breakdown for Gemini and Claude categories.
   - **Large (4x4)**: Complete overview including Antigravity categories, Codex plan status, and OpenAI API spend.
4. Drag and place the widget on your home screen.

---

## Building and Testing

### Collector Bridge Tests (Python)
Run the unit test suite:
```cmd
python -m unittest discover -s collector -p "test_*.py"
```

### Android Unit Tests
Run Android unit tests:
```cmd
.\gradlew.bat testDebugUnitTest --rerun-tasks
```

### Build Android Debug APK
Build the debug APK:
```cmd
.\gradlew.bat assembleDebug
```
The output APK will be generated at `app/build/outputs/apk/debug/app-debug.apk`.

---

## Configuration Reference

### Collector CLI Options
| Option | Description |
|---|---|
| `--host` | Host address to bind HTTP bridge (default: `127.0.0.1`) |
| `--port` | Port to bind HTTP bridge (default: `8765`) |
| `--interval` | Polling interval in seconds (default: `60`) |
| `--dry-run` | Fetch once and output normalized JSON without starting HTTP server |
| `--pair` | Generate single-use pairing code for Android app |
| `--rotate-token` | Rotate DPAPI bridge token |
| `--show-config` | Show bridge endpoints and DPAPI status (no secret disclosure) |
| `--configure-openai-key` | Interactively set DPAPI-encrypted OpenAI Admin Key |
| `--clear-openai-admin-key` | Clear stored OpenAI Admin Key |
| `--set-openai-budget` | Set monthly OpenAI budget limit in USD |
| `--set-codex-snapshot` | Set operator snapshot for Codex plan limits |
| `--set-openai-spend-snapshot` | Set operator snapshot for OpenAI API spend |

---

## License

This project is licensed under the [MIT License](LICENSE).

> AGYFuel is an independent open-source project and is not affiliated with or endorsed by Google or OpenAI.


