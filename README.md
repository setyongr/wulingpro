# Wuling Essentials (`dev.wuling.essentials`)

An independent, open-source Kotlin Android host for supported Wuling vehicles (PATEO / QingLink ecosystem), adding **Android Auto over QingLink Stream 0** without Shizuku, root, or `MediaProjection` prompts — alongside Bluetooth digital key, IOV controls, and direct Wuling account login.

> [!IMPORTANT]
> **Locked vendor input (My WULING+ 3.1.4):** Building an installable APK requires supplying your own copy of **My WULING+ 3.1.4** (`com.yonyou.cip.sgmw`, SHA-256 `132c0e5069facec7f7e34008b71ffcaffadd95a3ecd49f92a3e5ecf99c643fc3`). **Newer versions of My WULING+ are currently broken/incompatible** with the extractor and runtime hooks and will be rejected. Our [Roadmap](ROADMAP.md) tracks the clean-room reverse engineering work to remove the vendored APK dependency completely.

---

## Key Features & Verification Status

| Feature | Implementation | Verified Status |
|---|---|---|
| **Android Auto on Car Screen (Stream 0)** | `dev.wuling.essentials.aa.*` (adapted from `AA-Bridge`) wired into QingLink Stream 0 via 10 opt-in hooks | **Verified parked on Almaz RS (`960×1280` portrait)** — crisp `1080×1920` scaled viewport clearing HU top/bottom bars, responsive multi-touch, phone screen stays free |
| **Maps Search & Projected Keyboard** | Unbacked `SENSOR_LOCATION` omitted; `DRIVING_UNRESTRICTED` / `PARKING_BRAKE` / `GEAR_PARK` sent; `>= 808 dp` portrait DPI clamp | **Verified** — Google Maps GPS/search and projected keyboard (`140`–`230 DPI`, auto `180 DPI`) open reliably |
| **Audio Routing** | `PHONE_DIRECT` default (phone BT A2DP direct to car), plus `BT_PREFERRED` / `DEVICE_ONLY` modes | **Verified** on Almaz RS Bluetooth after opening the HU Music / Bluetooth audio app once; voice mic in-car & moving-vehicle checks pending |
| **Phone Screen Sharing Fallback** | Toggleable in **Connect** tab; falls through to original SDK mirroring when AA mode is off | Retained SDK path |
| **Bluetooth Digital Key** | SDK key provisioning, state view, explicit lock/unlock confirmation (`0 = lock`, `1 = unlock`) | Prior-build verified; keep physical key on hand |
| **IOV & Engine / Climate Control** | Authenticated SDK IOV screen + VIN-confirmed safety prompt before opening remote-start controls | SDK-owned control screens; never start inside enclosed spaces |
| **Wuling Account Login** | Independent native HTTP adapter (`AccountClient.java`) with no password persistence/logging | Legacy Wuling email/password login verified |
| **On-Phone AA Preview Simulator** | `AaPreviewActivity` (Almaz RS safe-area simulator + full-phone preview, live DPI switcher) | **Verified** on Android 17 test phone (`SM-S948B`) |

---

## Getting Started (Local Build)

### Prerequisites

- **JDK 17+** (verified with JDK 21)
- **Android SDK** platform `android-33` and `build-tools` `36.0.0` (configure `ANDROID_HOME` or `local.properties`)
- **Python 3.10+** (runs `tools/vendor_sdk.py` during APK extraction/packaging)
- Supported **Google Android Auto** on the phone for AA mode (tested with Android Auto 18.1)

No global Gradle or standalone Kotlin installation is required — use `./gradlew`.

### 1. Supply the Locked Original APK (`My WULING+ 3.1.4`)

This repository contains **zero proprietary binaries, DEX code, or Wuling assets**. Before building a full APK, obtain **My WULING+ version `3.1.4`** (`com.yonyou.cip.sgmw`) from your own backup/trusted source and save it at the repository root as:

```text
mywuling_original.apk
```

*(Alternatively, keep it elsewhere on disk and pass `-Pwuling.sourceApk=/path/to/mywuling_original.apk`.)*

Verify the **strictly locked SHA-256** before building:

```sh
# macOS
shasum -a 256 mywuling_original.apk

# Linux
sha256sum mywuling_original.apk
```

Expected digest:

```text
132c0e5069facec7f7e34008b71ffcaffadd95a3ecd49f92a3e5ecf99c643fc3
```

> [!WARNING]
> **Do not use newer versions of My WULING+ (e.g., 3.2.x / 4.x).** Newer APK releases changed internal SDK packaging, DEX layout, and class signatures and are **broken** with this integration. Both `vendor_sdk.py` and the Gradle build enforce the `3.1.4` SHA-256 above and reject any mismatched APK.

### 2. Provide Android Auto Head-Unit Credentials

Android Auto's local head-unit TLS handshake requires `headunit.crt` and `headunit.key` (gitignored so third-party private key material is never checked into Git). See [app/src/main/assets/aa/PROVENANCE.md](app/src/main/assets/aa/PROVENANCE.md) for upstream source, expected leaf SHA-256 fingerprint, and placement:

- Put both files under `app/src/main/assets/aa/headunit.{crt,key}` before building, **or**
- Place them on phone storage at `Android/data/dev.wuling.essentials/files/aa/headunit.{crt,key}` (loaded dynamically without rebuilding).

### 3. Build, Test, and Install

```sh
# Build the complete vendor-integrated debug APK
./gradlew :app:assembleDebug

# Run packaging & host unit tests (with the 3.1.4 APK present)
python3 -m unittest discover -s tools/tests -v
./gradlew :app:testDebugUnitTest
```

Output APK & verification report:

- `app/build/outputs/apk/debug/app-debug.apk`
- `app/build/outputs/apk/debug/app-debug.manifest.json`

On a fresh clone, the build automatically creates a local development signing key at `tools/debug.keystore` (gitignored, alias `wuling-debug`). If you are upgrading an existing installation, keep/back up that same `tools/debug.keystore` so installs stay signature-compatible without losing BLE key or account state.

Install to your connected phone (note `--no-streaming` avoids drops over wireless ADB for the ~186 MB APK):

```sh
adb -s <serial> install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> shell am start -n dev.wuling.essentials/.MainActivity
```

### APK-Free Testing (No Proprietary APK Needed)

Contributors working on the Android Auto engine, host UI, tests, or clean-room protocol modules can compile the app sources and run the full test suite **without** `mywuling_original.apk`:

```sh
python3 -m unittest discover -s tools/tests -v
./gradlew :app:testDebugUnitTest -Pwuling.noVendorSdk=true
```

---

## First-Time Car Setup (Android Auto over QingLink)

1. On your phone, open **Google Android Auto** settings, tap **Version** 10 times to enable **Developer mode**, then tap `⋮` → **Start head unit server** *(you only need to restart the server after a phone reboot).*
2. Open **Wuling Essentials → Account → Enable vehicle services** if setting up account/IOV/BLE key features, or jump straight to **Connect → Preview on phone** to verify AA renders cleanly on your phone first.
3. Connect to your Wuling head unit via USB (or Wi-Fi P2P), open Phone Link / Projection on the car screen, and wait for Android Auto to launch on Stream 0.
4. **Tips:**
   - **DPI / Keyboard:** Default `Auto` uses `180 DPI` on 1080p (`140`–`230 DPI` selectable in **Display & audio**). Portrait viewports are automatically clamped at `>= 808 dp` logical height (`<= 237 DPI` on Almaz RS 1080p) because Gearhead 18.1 suppresses the on-screen keyboard (`ShortPortraitIM`) below `800 dp`.
   - **Bluetooth Audio:** Default `Phone / Car Bluetooth direct` streams audio over car Bluetooth A2DP. If car audio starts silent on Almaz RS, open the head unit's built-in **Music / Bluetooth audio** app once so the car switches its audio source to Bluetooth.

---

## Roadmap: Full Clean-Room Reverse Engineering

Long term, this project is moving **away from vendoring any binary code from `My WULING+`**. Our goal is a 100% open-source, standalone Kotlin implementation built purely from clean-room reverse-engineering specs:

1. **Phase 1 — Clean-Room QingLink Stream 0 & Multi-Touch Transport:** Replace `QingLinkService` / `MainChannel` / `TcpPacker` / `TouchStream` so Android Auto runs with zero vendor SDK.
2. **Phase 2 — Native Wuling IOV / Account / MQTT Client:** Replace vendor IOV WebView & remote-start UI with native Kotlin protocol clients.
3. **Phase 3 — Native BLE Digital Key:** Reimplement `com.qinggan.bluekey` GATT/crypto session management without vendor DEX or `libmmkv.so`.
4. **Phase 4 — Remove Vendor Extractor & Legacy 4 KiB `.so` Libs:** Drop `tools/vendor_sdk.py` & `DexExtract.java`, ship standard Gradle release/AAB builds, and achieve full Android 15+ **16 KiB page-size** compatibility.

Read the full technical plan and open research areas in **[ROADMAP.md](ROADMAP.md)**.

---

## Contributing & Community

Contributions are very welcome — whether you want to test on other Wuling models, improve the AA bridge UI, or help reverse engineer QingLink / BLE / IOV protocols cleanly:

- **[CONTRIBUTING.md](CONTRIBUTING.md)** — APK-free & full-build setup, clean-room reverse-engineering rules, and PR checklist.
- **[ROADMAP.md](ROADMAP.md)** — Phased plan to eliminate the vendored APK and how to claim tasks.
- **[SECURITY.md](SECURITY.md)** — Vulnerability reporting, privacy redaction rules, and physical vehicle safety disclaimers.

### Technical Documentation

- [Handoff & current snapshot](docs/HANDOFF.md)
- [Mirroring & Android Auto Stream-0 architecture](docs/MIRRORING.md)
- [Gradle plugin & vendor SDK architecture](docs/GRADLE.md)
- [Reverse-engineering findings](docs/FINDINGS.md)
- [Authentication protocol](docs/AUTHENTICATION.md) & [Google login analysis](docs/GOOGLE_LOGIN.md)
- [IOV & remote start](docs/IOV.md) · [Head unit commands](docs/HEAD_UNIT_COMMANDS.md) · [Verification log](docs/VERIFICATION.md)

---

## License & Legal Notice

- The source code in this repository is licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) and [NOTICE](NOTICE).
- The `dev.wuling.essentials.aa` Android Auto engine is adapted from [`alimorgaan/AA-Bridge`](https://github.com/alimorgaan/AA-Bridge) (GPL-3.0) and [`opencardev/aasdk`](https://github.com/opencardev/aasdk).
- **No proprietary files or keys are distributed in this repo.** Combining GPL-3.0 host code with your own user-supplied `mywuling_original.apk` creates a combined APK strictly for **personal local builds only** — **do not redistribute combined APKs**.
- Provided "as is", without warranty. Always use while parked, keep your physical key available, and never start an engine inside an enclosed area.
