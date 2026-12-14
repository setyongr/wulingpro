# Contributing to Wuling Essentials

Thank you for helping build an open-source, clean-room Android host and Android Auto bridge for Wuling vehicles!

Because this project currently spans a **vendor-free open-source host (`0.5.x`)** and a **locked proprietary vendor-extraction pipeline (`My WULING+ 3.1.4`)**, contributors can work in two ways depending on what part of the codebase they touch.

---

## 1. Contributor Modes

### Mode A — APK-Free Contributions (Fastest & CI-Compatible)

You **do NOT need** `mywuling_original.apk` to work on:
- Android Auto bridge protocol, protobuf framing, layout/DPI math, audio/video/mic helpers (`app/src/main/java/dev/wuling/essentials/aa/`)
- UI components, settings, unit tests (`app/src/test/...`)
- Clean-room protocol codecs toward our [Roadmap](ROADMAP.md)
- Extractor verification tests (`tools/tests/`) and documentation (`docs/`, `README.md`, `ROADMAP.md`)

Prerequisites: JDK 17+, Android SDK (`android-33` + `build-tools 36.0.0`), Python 3.10+.

Run the exact CI checks locally without any proprietary APK:

```sh
python3 -m unittest discover -s tools/tests -v
./gradlew :app:testDebugUnitTest -Pwuling.noVendorSdk=true
```

> [!NOTE]
> `-Pwuling.noVendorSdk=true` supplies empty stub names for manifest-referenced vendor styles/XML resources so compilation and JVM tests succeed. APK packaging (`assembleDebug` / `installDebug`) is intentionally blocked in this mode.

### Mode B — Full Local APK Builds (Real-Device & In-Car Testing)

If you want to build and install the full debug APK onto a physical phone/car:

1. **Supply the locked `My WULING+ 3.1.4` APK (`com.yonyou.cip.sgmw`):**
   - Rename/place the APK as `mywuling_original.apk` at the repository root (or pass `-Pwuling.sourceApk=/path/to/apk`).
   - Verify its SHA-256 matches `132c0e5069facec7f7e34008b71ffcaffadd95a3ecd49f92a3e5ecf99c643fc3`.
   - **Important:** Version `3.1.4` is strictly locked — **newer versions of My WULING+ are currently broken/incompatible** with `vendor_sdk.py` and `DexExtract.java`. Do not modify `INPUT_SHA256` unless you are submitting a thoroughly verified multi-version extractor refactor (or better yet, help replace the vendor dependency in [ROADMAP.md](ROADMAP.md)!).
2. **Add Android Auto head-unit TLS credentials locally:**
   - Follow [app/src/main/assets/aa/PROVENANCE.md](app/src/main/assets/aa/PROVENANCE.md) to place `headunit.crt` and `headunit.key` in `app/src/main/assets/aa/` (gitignored) or override them on-device.
3. **Build & run all checks:**
   ```sh
   python3 -m unittest discover -s tools/tests -v
   ./gradlew :app:testDebugUnitTest :app:assembleDebug
   ```
4. **Install to device:**
   ```sh
   adb -s <serial> install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
   adb -s <serial> shell am start -n dev.wuling.essentials/.MainActivity
   ```
   *(A local `tools/debug.keystore` is automatically generated if absent. Keep your own copy backed up so future builds preserve app data/BLE key continuity.)*

---

## 2. Clean-Room Reverse-Engineering Rules

Our long-term goal ([ROADMAP.md](ROADMAP.md)) is to replace all vendored SDK code with original open-source Kotlin/Java implementations. To keep the repository legally clean and maintainable:

- **NEVER commit** any of the following:
  - Proprietary APKs (`*.apk`), extracted vendor DEX/classes/resources/`.so` libs, or `vendor-sdk/` outputs
  - Raw JADX/decompiler dumps of proprietary classes (`analysis/` is gitignored; do not paste large decompiled functions into source files or docs)
  - Signing keys (`*.keystore`, `*.jks`) or third-party TLS key material (`headunit.crt`, `headunit.key`)
  - Personal data: VINs, Wuling passwords, OAuth/TSP/BT tokens, phone numbers, emails, Bluetooth/Wi-Fi MAC addresses, ADB serials, or unredacted `logcat` captures containing user/notification content
- **DO write clean-room specifications & original code:**
  - Document observed wire formats (headers, message IDs, state machines, byte layouts) in Markdown under `docs/` or in a **Reverse-Engineering Finding** issue.
  - Implement clean-room replacements in original Kotlin/Java with deterministic JVM unit tests (packets, state machines, edge cases).
- **Licensing:** All contributions to repository code must be compatible with **GPL-3.0** (see [LICENSE](LICENSE) and [NOTICE](NOTICE)).

---

## 3. Vehicle Safety & Security Requirements

This app interacts with real hardware in vehicles and on phones. Pull requests that violate any of these guardrails will be rejected:

1. **No fabricated permissions or consent:** Never bypass `MediaProjection`, runtime permissions, account authentication, PIN verification, or exact-VIN checks.
2. **No silent vehicle actuation:** Lock/unlock, remote start, climate control, and OTA actions require explicit, informed user confirmation at the point of action. Never automate UI clicks or trigger remote vehicle actions on startup or in background tasks.
3. **No credential logging:** Never log plaintext passwords, auth tokens, RSA private keys, or full vehicle VINs.
4. **Call out hardware risk in your PR:** Explicitly note if your change touches Bluetooth commands, USB/Wi-Fi transport, foreground services, or IOV endpoints, and state exactly which layers were tested (unit tests vs phone preview vs parked car HU).

---

## 4. Pull Request Checklist

Before opening a PR:

- [ ] `python3 -m unittest discover -s tools/tests -v` passes.
- [ ] `./gradlew :app:testDebugUnitTest -Pwuling.noVendorSdk=true` passes cleanly.
- [ ] If you built with the locked `3.1.4` APK: `./gradlew :app:testDebugUnitTest :app:assembleDebug` passes and `app/build/outputs/apk/debug/app-debug.manifest.json` shows `aa_cast_hooks=10`, `duplicates=0`, `host_classes=0`, `vendor_kotlin_classes=0`.
- [ ] `git status` contains zero `.apk`, `.keystore`, `.crt`, `.key`, `analysis/`, `local.properties`, or personal logs/VINs.
- [ ] New behavior and wire protocol changes have unit tests and matching `docs/` updates where relevant.
