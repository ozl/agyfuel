# Antigravity Limits — Quick Start Guide

Set up real-time Google Antigravity quota tracking on Android with verified local workstation collection and secure pairing.

---

## 1. Windows Collector Setup

1. **Extract Release Archive**:
   - Extract `antigravity-limits-collector-windows-*.zip` to a permanent folder on your workstation.
2. **Run Installer**:
   - Double-click `LimitsCollectorSetup.bat`.
   - Setup automatically detects the bundled Python runtime (or validates system Python 3.10+ in PATH), installs a silent auto-start shortcut in Windows Startup, starts the bridge in the background on `127.0.0.1:8765`, and opens the pairing prompt.
3. **Manage Anytime**:
   - Setup uses the included Windows runtime. You do not need to install Python, enable VBScript, or change PowerShell settings.
   - Double-click `LimitsCollectorControl.bat` to check bridge status, generate pairing codes, restart/repair, or safely uninstall.

---

## 2. Secure Phone Connectivity

Because the bridge strictly binds to localhost (`127.0.0.1:8765`), choose your connectivity route:

- **Cloudflare Tunnel (Recommended for Remote/LTE)**:
  - Requires custom domain (~$10/yr) and free Cloudflare Zero Trust account.
  - Route public hostname `https://limits.your-domain.example` to `http://127.0.0.1:8765`.
  - See [docs/CONNECTIVITY_PREREQUISITES.md](CONNECTIVITY_PREREQUISITES.md) for full walkthrough.
- **Tailscale Mesh (Zero-Cost / Private)**:
  - Install Tailscale on Windows and Android.
  - Expose collector via `tailscale serve --bg https / http://127.0.0.1:8765`.
  - Endpoint: `https://<workstation-name>.<tailnet>.ts.net/quota`.
- **USB Tethering (Local / Offline)**:
  - Forward port via ADB: `adb reverse tcp:8765 tcp:8765`.
  - Endpoint: `http://127.0.0.1:8765/quota`.

---

## 3. Android App & Phone Pairing

1. **Install Android App**:
   - Install `antigravity-limits-app-release-signed.apk` (recommended for everyday public use). Debug builds (`antigravity-limits-app-debug.apk`) are intended only for developers and testing environments.
   - **Supported OS Range**: Android 8.0+ (API 26) declared minimum (`minSdk 26`). Target/compile SDK is API 36 (`targetSdk 36`, `compileSdk 36`), which does not cap the maximum supported Android version. Physical hardware verification was conducted on a Google Pixel 10 Pro XL running Android 17 (API 37).
2. **Open App**:
   - Follow the first-run onboarding screen.
3. **Generate Pairing Code**:
   - On Windows, open `LimitsCollectorControl.bat` and choose **Connect a phone**.
   - A 6-digit one-time code is displayed (valid for 5 minutes).
4. **Complete Pairing**:
   - Enter your bridge HTTPS URL and the 6-digit code in the app.
   - The app securely completes the cryptographic exchange: the master encryption key is generated and stored in `AndroidKeyStore`, while the encrypted token ciphertext and IV are securely persisted in Jetpack DataStore.

---

## 4. Add Android Home Screen Widget

1. Long-press your home screen and tap **Widgets**.
2. Scroll to **Antigravity Limits**.
3. Choose your preferred size:
   - **Small (2x2)**: Quick status, primary percentage ring/bar.
   - **Medium (4x2)**: Side-by-side Gemini & Claude quota with countdown timers.
   - **Large (4x4)**: Full telemetry view including Codex plans and OpenAI spend.
4. **Widget Controls & Interactions**:
   - **Tap Widget Body**: Toggles graph visualization style between **Bars** and **Circles (Rings)**.
   - **Tap dedicated `↻ SYNC` control**: Triggers an immediate network quota refresh from the bridge.
   - **Tap Header or Footer**: Opens Dashboard or Settings in the app.

---

## Troubleshooting & Maintenance

- **Collector Offline**: Run `LimitsCollectorControl.bat` and select **Start or repair collector**.
- **Safe Upgrade**: Run `LimitsCollectorSetup.bat` from a new release. Existing paired tokens are preserved.
- **Clean Removal**: Run `LimitsCollectorControl.bat` and select **Remove collector and erase data**.
