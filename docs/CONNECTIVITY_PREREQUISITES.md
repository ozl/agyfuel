# Antigravity Limits — Secure Phone Connectivity & Prerequisites Guide
**Date**: 2026-09-04  
**Classification**: Public Deployment & Operator Reference

---

## 1. Architectural Architecture & Threat Model

The Antigravity Limits Bridge connects an Android device (phone/tablet) to a workstation running Antigravity IDE and `antigravity_collector.py`.

### Boundaries:
1. **Loopback Binding (`127.0.0.1:8765`)**:
   - The workstation collector strictly binds to localhost. It **never** listens on `0.0.0.0` or exposes an unauthenticated raw socket to LAN.
2. **Reverse Tunnel Termination**:
   - To bridge phone traffic to localhost without port-forwarding or exposing home IP addresses, traffic terminates through an authenticated reverse tunnel (e.g. Cloudflare Zero Trust Tunnel).
3. **Application Layer Pairing & Tokens**:
   - Every request to `/quota` and `/codex` requires `Authorization: Bearer <token>`.
   - The token is 128-bit cryptographically secure random (`secrets.token_hex(16)`), stored on disk encrypted via Windows DPAPI (`bridge.sec`).
   - Phone pairing uses an ephemeral 6-digit PIN (`global_pairing_manager`) with a 5-minute TTL, single-use burn, and maximum 3 attempts.

---

## 2. Recommended Supported Route: Cloudflare Zero Trust Tunnel

### Prerequisites & Ownership:
- **Cloudflare Account**: Free tier supported.
- **Custom Domain Name**: Required to configure a public hostname (e.g. `limits.your-domain.example`). Cloudflare Tunnels do not provide arbitrary free third-level domains on cloudflare.com.
- **Cost**:
  - Cloudflare Zero Trust: Free plan ($0/mo for up to 50 users).
  - Domain Name: ~$10/year (retail registrar cost).
- **Service Responsibility**: Operator-managed. Antigravity Limits does **not** auto-provision domains or third-party cloud services.

### Workstation Setup Steps:
1. Install `cloudflared` on Windows:
   ```cmd
   winget install Cloudflare.cloudflared
   ```
2. Authenticate and create a named tunnel:
   ```cmd
   cloudflared tunnel login
   cloudflared tunnel create antigravity-limits
   ```
3. Route the hostname to the local collector:
   ```yaml
   # ~/.cloudflared/config.yml
   tunnel: <TUNNEL-UUID>
   credentials-file: C:\Users\<USERNAME>\.cloudflared\<TUNNEL-UUID>.json
   ingress:
     - hostname: limits.your-domain.example
       service: http://127.0.0.1:8765
     - service: http_status:404
   ```
4. Run tunnel service:
   ```cmd
   cloudflared tunnel run antigravity-limits
   ```

---

## 3. Alternative Supported Routes (Zero-Cost / LAN-Only)

### Option B: Tailscale / WireGuard Mesh (No Custom Domain Required)
- **Prerequisites**: Tailscale account (Free for personal use).
- **Operation**:
  - Install Tailscale on workstation and Android phone.
  - Collector binds to `127.0.0.1`. A lightweight local reverse proxy (Caddy / Tailscale Serve) exposes HTTPS via `https://<workstation-name>.<tailnet>.ts.net/quota`.
- **Cost**: $0.
- **Privacy**: High (traffic never leaves private Tailnet mesh).

---

## 4. Pairing Flow (Manual & Ephemeral QR Code)
 
 1. **Workstation Controller**:
    - Operator generates a short-lived 6-digit one-time pairing code via `LimitsCollectorControl.bat` (Connect a phone), `python collector/antigravity_collector.py --gui-pair`, or `python collector/antigravity_collector.py --qr-pair`.
    - Controller verifies that an active collector is listening before issuing the PIN.
 2. **Standard Pairing (Manual Entry)**:
    - In the Android application setup wizard or settings, enter the bridge URL:
      - Remote: `https://your-domain.example/quota` (Cloudflare Tunnel / Tailscale HTTPS / reverse proxy).
      - Local USB: `http://127.0.0.1:8765/quota` (with `adb reverse tcp:8765 tcp:8765`).
    - Enter the 6-digit numeric pairing code and tap **Pair**.
 3. **Ephemeral QR Code Flow (Scan-to-Form)**:
    - Generated via `python collector/antigravity_collector.py --qr-pair [--endpoint <url>]`.
    - The ephemeral QR code payload contains:
      ```json
      {
        "endpoint": "https://limits.your-domain.example/quota",
        "code": "123456",
        "exp": 1725453600
      }
      ```
    - In Android onboarding, tap **Scan pairing QR**. The app invokes the official Google Code Scanner API (`com.google.android.gms:play-services-code-scanner`).
    - **Google Code Scanner Availability & Requirements**:
      - Supported on Android devices with Google Play services installed.
      - Scanning UI is managed by Google Play services and does not require runtime camera permission in the application manifest.
      - First-time scanner use may require an automated background barcode-scanning module download via Google Play services (`com.google.mlkit.vision.DEPENDENCIES`). Scanning is therefore **not** universally offline out-of-the-box before the Play Services module is loaded.
      - In environments without Google Play services (AOSP/de-Googled ROMs), when camera permissions are denied, or if module download fails, camera scanning becomes unavailable.
    - **Failure & Recovery Path**:
      - When scanning is unavailable or canceled, entered collector address and code fields remain completely intact.
      - The recovery path is ordinary manual entry: enter the workstation URL and the 6-digit PIN displayed on the workstation screen or terminal. Users do not need to parse, edit, or paste raw JSON.
    - **Crucial Privacy Boundary**: The QR code NEVER contains the long-lived DPAPI bridge token. The token is only exchanged over the secure HTTPS link during the one-time `/pair` handshake.
