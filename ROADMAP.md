# Wuling Essentials Roadmap

Our vision for **Wuling Essentials** is to transition from a **BYO locked-APK hybrid (`0.5.x`)** into a **100% open-source, clean-room reverse-engineered Android application** with zero vendored proprietary DEX, resources, or native `.so` binaries.

Eliminating the `My WULING+ 3.1.4` binary dependency solves three major pain points at once:
1. **No brittle APK lock:** Contributors and users will no longer depend on an aging `3.1.4` APK (newer official releases broke compatibility with binary hooks).
2. **Android 15+ 16 KiB page-size compliance & clean distribution:** Three vendored native libraries (`libmmkv.so`, `librsjni_androidx.so`, `libbarhopper_v2.so`) are stuck on 4 KiB `PT_LOAD` alignment and prevent standard release/Play-style packaging and distribution.
3. **Full auditability & extensibility:** Clean Kotlin protocol implementations are inspectable, unit-testable, bug-fixable, and portable across head-unit resolutions and vehicle models.

---

## Phase Overview

| Phase | Target Version | Goal | Status |
|---|---|---|---|
| **Phase 0** | `0.5.0` | Independent Kotlin host + Android Auto over QingLink Stream 0 + CI/contributor readiness | **Complete** |
| **Phase 1** | `0.6.0` | Clean-room QingLink Stream 0 projection & multi-touch transport (zero vendor SDK needed for AA) | **Next** |
| **Phase 2** | `0.7.0` | Native Wuling Account, IOV state, MQTT, and safety-gated remote control clients | Planned |
| **Phase 3** | `0.8.0` | Native Bluetooth Low Energy (BLE) digital key protocol | Planned |
| **Phase 4** | `1.0.0` | Remove `tools/vendor_sdk.py`, `DexExtract.java`, and vendor DEX/`.so` completely | Planned |

---

## Phase 0 — Independent Host & Android Auto Stream-0 Bridge (`0.5.0`) ✅

- [x] Gradle Kotlin DSL + AGP 8.13 build isolating binary extraction in `build-logic` + `tools/vendor_sdk.py`.
- [x] Native Kotlin 3-tab UI (`MainActivity.kt`) and direct account login adapter (`AccountClient.java`).
- [x] Integrated **Android Auto receiver engine** (`dev.wuling.essentials.aa.*`, adapted from `AA-Bridge`).
- [x] Wired AA directly into QingLink Stream 0 (`AaCastHooks.kt`, `AaCastBridge.kt`) without Shizuku or `MediaProjection`.
- [x] Added portrait safe-viewport math (`AaSettings`, `AaServiceDiscovery`, `AaCarPresentation`), WYSIWYG Almaz RS preview (`AaPreviewActivity`), and `>= 808 dp` keyboard-safe portrait DPI clamp.
- [x] Added APK-free CI & unit-test mode (`-Pwuling.noVendorSdk=true`), GPL-3.0 licensing, and contributor docs.

---

## Phase 1 — Clean-Room QingLink Projection Transport (`0.6.0`) 🎯 **Next Major Milestone**

**Objective:** Allow Wuling Essentials to project Android Auto (and optional standalone displays) to PATEO/QingLink head units **purely in Kotlin**, with **zero dependency on `com.qinggan.qinglink` DEX or native libs**.

### Technical Work Packages

1. **USB AOA Handshake & Transport Framing:**
   - Clean-room protocol specification of PATEO's USB Accessory (`ACCESSORY_ATTACHED`, string descriptors, AOA endpoint bulk reads/writes) and `TcpPacker` framing headers/heartbeats.
2. **Wi-Fi P2P / Wireless QingLink Discovery:**
   - Clean-room spec for HU SoftAP / Wi-Fi Direct negotiation, SSDP/mDNS/TCP control channel setup, and display dimension exchange (`VEHICLE_SCREEN_W`, `VEHICLE_SCREEN_H`, FPS, bitrate).
3. **Stream 0 H.264 Hardware Encoder Pipeline:**
   - Pure Kotlin `MediaCodec` + `MediaFormat` + `VirtualDisplay` encoder feeding Stream 0 packets directly into the USB/TCP transport with clean pause/resume on HU app switching.
4. **Multi-Touch & HU Keycode Demuxing:**
   - Pure Kotlin parser for HU `TouchStream` packets (multi-pointer coordinates + hardware button events such as Home/Back/Voice/Seek) mapped directly to `AaSession.sendTouch(...)` / key events.
5. **Decoupled Feature Gate:**
   - Allow building an **"AA-only pure FOSS"** variant/mode with zero vendor SDK before Phases 2–3 complete.

### Exit Criteria

- A phone running pure open-source code (no `mywuling_original.apk`) connects over USB and Wi-Fi to the Almaz RS head unit and runs Android Auto Stream 0 end-to-end with multi-touch, safe-area sizing, and unit-tested packet codecs.

---

## Phase 2 — Native Wuling Account, Vehicle State & IOV / TSP Client (`0.7.0`)

**Objective:** Replace vendor `com.qinggan.mobile.tsp` and WebView/SDK UI screens with native Kotlin REST/MQTT clients and native vehicle dashboards.

### Technical Work Packages

1. **Authentication & Token Lifecycle:**
   - Expand [AccountClient.java](app/src/main/java/dev/wuling/essentials/AccountClient.java) / Kotlin replacement using documented endpoints in [docs/AUTHENTICATION.md](docs/AUTHENTICATION.md) (encrypted token storage via Android Keystore / Jetpack Security or EncryptedSharedPreferences replacement, avoiding plaintext password storage).
2. **IOV Telemetry & MQTT Client:**
   - Clean-room documentation and Kotlin implementation of TSP HTTP signing (`SHA-256` request signing — see [docs/IOV.md](docs/IOV.md)), vehicle status polling, and `QGMqttService` message schemas (door status, battery/EV range, cabin temp, lock state).
3. **Native Remote Commands (Strict Safety Gates):**
   - Preserve explicit VIN verification, PIN confirmation, server capability checks, and non-actuating confirmation dialogs before any remote lock/unlock/AC/engine command.

### Exit Criteria

- Account login, vehicle selection, live telemetry display, and IOV controls work without vendor TSP DEX or WebViews, covered by mocked HTTP/MQTT protocol unit tests.

---

## Phase 3 — Native Bluetooth Digital Key (`0.8.0`)

**Objective:** Replace `com.qinggan.bluekey` and its native MMKV dependency with a documented, auditable Kotlin BLE digital key stack.

### Technical Work Packages

1. **BLE Advertising & GATT Service Map:**
   - Document scan filters, service UUIDs, TX/RX notify characteristics, MTU negotiation, and chunking framing used between the phone and BCM/PEPS module.
2. **Session Cryptography & Key Provisioning:**
   - Document certificate/key-pair provisioning flow from TSP, local key storage (migrating cleanly from legacy storage without breaking existing keys where documented, or clear re-provisioning instructions), and challenge-response mutual authentication.
3. **Lock/Unlock State Machine & Ranging Diagnostics:**
   - Implement verified mapping (**`0 = lock`**, **`1 = unlock`**) with explicit user confirmation, connection watchdog, and clean diagnostics without background wake-lock abuse.

### Exit Criteria

- Authenticated BLE connection, lock, unlock, and key state transitions run purely in open-source Kotlin/Android BLE APIs with deterministic state-machine unit tests.

---

## Phase 4 — Complete Vendor SDK Removal & `1.0.0` Release

**Objective:** Delete the binary extraction pipeline completely and establish Wuling Essentials as a standalone open-source Android project.

### Checklist

- [ ] Remove `tools/vendor_sdk.py`, `tools/java/DexExtract.java`, and `build-logic` vendor extraction/repackaging tasks.
- [ ] Remove `mywuling_original.apk` prerequisite from builds and CI.
- [ ] Eliminate all 4 KiB-aligned vendor native `.so` files (`libmmkv.so`, `librsjni_androidx.so`, `libbarhopper_v2.so`) -> full **16 KiB ELF page-size** compatibility on Android 15+.
- [ ] Re-enable standard Gradle `release` builds and AAB packaging under clean GPL-3.0 terms (minus third-party `headunit.{crt,key}` override policy unless a compliant identity workflow is established).

---

## How Contributors Can Help Right Now

If you want to pick up part of the roadmap:

1. **Android Auto UX & Multi-Vehicle Testing (`0.5.x`):**
   - Test `AaBridgeService` / `AaCarPresentation` / `AaSettings` across additional Wuling / Baojun head units (Air EV, Binguo, Cloud EV, Alvez, Cortez, non-Almaz RS resolutions) and report exact `Stream 0 encoder init WxH` dimensions and safe-bar ratios.
   - Verify car microphone input (`AaMicCapture`) and in-motion behavior while safely parked vs driving with a passenger.
2. **Protocol Reverse Engineering (Phase 1+):**
   - Capture clean-room USB AOA / QingLink TCP packet traces (with VINs/credentials/serials redacted) and open a **Reverse-Engineering Finding** issue documenting packet offsets, message IDs, and framing checksums.
   - Write standalone Kotlin parsers/serializers with JVM unit tests (testable right away via `-Pwuling.noVendorSdk=true` without needing the proprietary APK!).
3. **Code Hygiene & Kotlin Modularization:**
   - Help separate UI state from SDK numeric codes in `MainActivity.kt` into clean domain interfaces (`ProjectionTransport`, `VehicleTelemetryRepository`, `DigitalKeyController`) so each Phase 1–3 backend swaps in seamlessly behind existing tests.

Check existing findings in [`docs/FINDINGS.md`](docs/FINDINGS.md) and [`docs/MIRRORING.md`](docs/MIRRORING.md), and follow the rules in [`CONTRIBUTING.md`](CONTRIBUTING.md) before starting!
