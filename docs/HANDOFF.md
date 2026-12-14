# Handoff: Wuling Essentials

Operational handoff for continuing this work in another agent session. Read this
first. It records what is built, what is proven, what is **not** proven, and
the exact next verification steps. Deeper evidence remains in the linked
documents.

## 1. Snapshot

| Field | Current state |
|---|---|
| Project | Independent Android host for the PATEO/QingLink SDK from **My WULING+ 3.1.4** + local **Android Auto over QingLink Stream 0** bridge |
| Package | `dev.wuling.essentials` |
| Version | `0.5.0-debug` / code **5** |
| Build | `app/build/outputs/apk/debug/app-debug.apk` |
| Size / SHA-256 | `186,746,704` bytes / `f4d7590dabbf078e117110174f86881038cec598767a2708021cdcfdc90370f5` |
| Installed on test phone | Yes — Samsung **SM-S948B**, Android **17 / API 37** (verified on-device `base.apk` SHA-256 match) |
| Test phone | Samsung **SM-S948B**, Android **17 / API 37** |
| Head unit | PATEO **QingLink**, USB accessory; SDK reports vehicle **Almaz RS** (`960×1280` portrait Stream 0) |
| Shizuku | **Removed** (no longer required for independent car display) |
| Build status | `./gradlew :app:testDebugUnitTest :app:assembleDebug` succeeds; 37 JVM unit tests + 4 packaging tests pass |
| Active task | Android Auto over QingLink Stream 0 implemented and verified in on-phone preview (`AaPreviewActivity`) and parked Almaz RS HU (display, safe-area layout, multi-touch, Maps search + keyboard, phone-free multitasking, BT A2DP audio); work remains uncommitted on `main` |
| Git | On `main`; `0.5.0` work is **uncommitted** (`analysis/`, `tools/debug.keystore`, APKs, build outputs, and `app/src/main/assets/aa/headunit.{crt,key}` are gitignored) |

## 2. Non-negotiable boundaries

1. **No fabricated authorization.** Never synthesize a MediaProjection consent
   `Intent`, mark capture permission granted, or bypass account/key/PIN checks.
   Android Auto mode uses QingLink's existing app-owned Stream 0 `VirtualDisplay`
   with `flags = 0`, not a capture grant or Shizuku.
2. **No vehicle actuation without explicit point-of-action approval.** Lock,
   unlock, engine start, key provisioning and OTA are real-world actions. Opening
   an SDK panel is not a command; do not press the final control on the user's
   behalf.
3. **No credential or key handling.** Never ask for or log the Wuling password,
   private RSA material, tokens or VIN beyond what already exists in private
   evidence. Do not publish real-device logcat captures.
4. **Proprietary & license boundary.** The PATEO/Wuling SDK is extracted from
   the user-supplied APK and retained as binary reuse; the Android Auto engine
   under `dev.wuling.essentials.aa` is adapted from `alimorgaan/AA-Bridge`
   (**GPL-3.0**). Combining GPL-3.0 code with proprietary vendor binaries is for
   **personal local builds only** — do not redistribute combined APKs. Third-party
   head-unit credentials (`app/src/main/assets/aa/headunit.{crt,key}`) are
   gitignored and must never be committed.
5. **No silent input substitution.** `tools/vendor_sdk.py` pins the source APK
   SHA-256. A different package/version needs a new investigation, not a hash
   update.
6. **Do not claim success from compilation.** Verification must identify which
   layer was exercised: unit tests, APK packaging, on-phone AA server handshake,
   HU Stream 0 display creation, HU rendering, multi-touch, Bluetooth audio,
   mic input, and phone usability.

## 3. Read order

1. This file.
2. [MIRRORING.md](MIRRORING.md) — pivot from Shizuku Stream-1 to Android Auto
   over QingLink Stream 0, hook map, and resolution/audio design.
3. [VERIFICATION.md](VERIFICATION.md) — earlier exercised scenarios and limits.
4. [GRADLE.md](GRADLE.md) — build ownership and vendor integration.
5. [FINDINGS.md](FINDINGS.md) — SDK boundaries, BLE, mirroring path.
6. Feature-specific: [AUTHENTICATION.md](AUTHENTICATION.md),
   [IOV.md](IOV.md), [GOOGLE_LOGIN.md](GOOGLE_LOGIN.md),
   [HEAD_UNIT_COMMANDS.md](HEAD_UNIT_COMMANDS.md).

## 4. Repository map

```
.
├── mywuling_original.apk          pinned 3.1.4 input (gitignored, 178 MB)
├── app/
│   ├── build.gradle.kts           app id, SDK 24/33, junit test dep, signing
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml  host + retained SDK components + AaPreviewActivity + AaBridgeService
│       │   ├── assets/aa/
│       │   │   ├── PROVENANCE.md    upstream cert/key provenance & override docs
│       │   │   ├── headunit.crt     gitignored local AA leaf+CA cert
│       │   │   └── headunit.key     gitignored local AA PKCS#8 RSA key
│       │   ├── java/dev/wuling/essentials/
│       │   │   ├── MainActivity.kt          3-tab UI, AA Connect controls/settings
│       │   │   ├── EssentialsApplication.kt app init, AaCastBridge init, prefs
│       │   │   ├── SdkBridge.java           reflection boundary
│       │   │   ├── AaCastBridge.kt          Stream 0 lifecycle + AaBridgeService coordinator
│       │   │   ├── AaCastHooks.kt           10 opt-in SDK entry hooks
│       │   │   ├── IovClient.kt             SDK IOV + remote-start entry
│       │   │   ├── AccountClient.java       normal Wuling HTTPS login
│       │   │   ├── DashboardArt.kt          native dashboard drawing
│       │   │   └── aa/                      Android Auto receiver engine (adapted from AA-Bridge, GPL-3.0)
│       │   │       ├── AaSettings.kt
│       │   │       ├── AaFraming.kt
│       │   │       ├── AaProtobuf.kt
│       │   │       ├── AaIdentity.kt
│       │   │       ├── AaTlsChannel.kt
│       │   │       ├── NightMode.kt
│       │   │       ├── AaServiceDiscovery.kt
│       │   │       ├── AaVideoDecoder.kt
│       │   │       ├── AaAudioPlayer.kt
│       │   │       ├── AaMicCapture.kt
│       │   │       ├── AaSession.kt
│       │   │       ├── AndroidAutoServer.kt
│       │   │       ├── AaCarPresentation.kt
│       │   │       ├── AaStatusPresentation.kt
│       │   │       ├── AaCarDisplay.kt
│       │   │       ├── AaBridgeService.kt
│       │   │       └── AaPreviewActivity.kt
│       │   └── res/
│       │       ├── drawable/ic_aa_bridge.xml
│       │       └── values/strings.xml
│       ├── test/java/dev/wuling/essentials/aa/
│       │   ├── AaCarLayoutTest.kt
│       │   ├── AaFramingTest.kt
│       │   ├── AaProtobufTest.kt
│       │   ├── AaServiceDiscoveryTest.kt
│       │   ├── AndroidAutoServerTest.kt
│       │   └── NightModeTest.kt
│       └── debug/                           DUMP-protected manual probes
├── build-logic/                  vendor prepare/package Gradle plugin
├── tools/
│   ├── vendor_sdk.py             extract vendor SDK / package final APK
│   ├── java/DexExtract.java      SDK DEX filtering + 10 AA hook insertions
│   ├── tests/test_vendor_sdk.py  4 regression tests
│   ├── debug.keystore            private, gitignored
│   └── cache/                    pinned apktool/dexlib2 (gitignored)
├── docs/                         design, findings, verification, this handoff
└── analysis/                     private REA/JADX/device evidence (gitignored)
```

## 5. Build, test, install

### Prerequisites

- JDK 17+; exercised with **JDK 21.0.7**.
- Android SDK platform **33**, build-tools **36.0.0**; `ANDROID_HOME` or
  `local.properties`.
- Python 3.10+ for vendor extraction.
- Local pinned APK at the project root.
- Private `tools/debug.keystore` for update-compatible signing.
- Local gitignored `app/src/main/assets/aa/headunit.crt` and `headunit.key`
  (see [PROVENANCE.md](../app/src/main/assets/aa/PROVENANCE.md)).

### Commands

```sh
python3 -m unittest discover -s tools/tests -v
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Install:

```sh
adb -s <serial> install --no-streaming -r app/build/outputs/apk/debug/app-debug.apk
adb -s <serial> shell am start -n dev.wuling.essentials/.MainActivity
```

### Packaging invariants

`app-debug.manifest.json` for `0.5.0-debug` verified:

- `package=dev.wuling.essentials`, launcher `MainActivity`, `versionCode=5`,
  min 24 / target 33.
- `36,930` total classes across 9 DEX files: `duplicates=0`,
  `host_classes=0`, `vendor_kotlin_classes=0`.
- `10,168` original numeric resource IDs retained (`10,170` total including new
  `ic_aa_bridge` drawable/metadata); `assets_preserved=true`,
  `native_libs_preserved=true`.
- `aa_cast_hooks=10`, `ble_permission_edits=2`, `aggregator_patches=1`,
  `provider_patches=1`, `http_logging_edits=1`.
- APK v2/v3 signature and 16 KiB ZIP alignment verified (**ELF 4 KiB alignment
  is still unchanged**, see §9).
- `app/src/main/assets/aa/headunit.{crt,key}` and `PROVENANCE.md` are verified
  present in `app-debug.apk` while remaining untracked/ignored in Git.

## 6. Architecture and SDK integration (10 AA Stream-0 hooks)

In Android Auto mode (`AaSettings.isEnabled(ctx) == true`, default), the app
intercepts QingLink's **Stream 0** presentation display instead of using Shizuku
or MediaProjection. When switched to phone-screen sharing (`AaSettings.setEnabled(ctx, false)`),
every hook falls through cleanly to the original SDK behavior.

| SDK entry | Purpose |
|---|---|
| `ArielCastManager$1.onConnect(Z)V` | Tracks QingLink connection state; cleans up Stream 0 on disconnect |
| `ArielCastManager$1.onEncoderInit(III)V` | Captures Stream 0 width/height (aligned to 8px) for aspect/margin math |
| `ArielCastManager$1.onPresentationManagerCreate(...)` | Intercepts Stream 0 creation, starts `AaBridgeService` + private `AaCarDisplay`, notifies `onDisplayReady()` |
| `AbstractCastViewManager.updateSurface(ILandroid/view/Surface;)V` | Attaches/detaches QingLink's Stream 0 encoder `Surface` on `AaCarDisplay` |
| `AbstractCastViewManager.onDestory(I)V` | Tears down `AaBridgeService`/`AaCarDisplay` when Stream 0 stops |
| `AbstractCastViewManager.containsLauncherPresentation()Z` | Returns `true` when Stream 0 is AA-owned so SDK resume doesn't recreate `ContainerPresentaion` |
| `StablePresentationManager.showCastContentView()V` | Skips `backQingCastDisplay()` / SDK launcher so AA stays on the HU |
| `CastTouchMultiFingerDispatch.doMotionEvent(MotionEvent)Z` | Routes full multi-touch HU events directly to `AaCarDisplay` before SDK single-pointer collapse |
| `AppManager.openCastLockActivity(Z)V` | Keeps the phone dashboard usable instead of forcing the SDK lock screen |
| `HomeWatcherReceiver.onReceive(Context, Intent)V` | Keeps active AA session running when phone presses Home |

## 7. Feature status

| Area | State | Evidence / limit |
|---|---|---|
| Build, resource/native integration, signing | **Verified** | `./gradlew :app:assembleDebug` + `app-debug.manifest.json` + on-device `base.apk` SHA-256 match |
| AA framing, protobuf, discovery, layout, night-mode unit tests | **Verified** | 37/37 `:app:testDebugUnitTest` + 4/4 `tools/tests` pass |
| App launch, Wuling login, SDK enable, IOV, BLE key | **Retained from prior builds** | Not re-run on device in 0.5.0 yet |
| BLE lock/unlock | **Mapping 0=lock, 1=unlock** | Physical vehicle retest still user-owned |
| On-phone AA preview (`AaPreviewActivity`) | **Verified on SM-S948B** | Tested WYSIWYG Almaz RS simulator at 140/180/220/240/280 DPI; confirmed Gearhead switches to `ShortPortraitIM` (`layoutType=16`, no keyboard) below `800 dp` height and verified keyboard-safe DPI cap |
| AA over QingLink Stream 0 on HU | **Verified parked on Almaz RS (`960×1280`)** | Stream 0 video, safe-bar insets (`76`/`140` px), multi-touch, Google Maps search + on-screen keyboard, phone independence, and BT A2DP audio (`Almaz-XXXXXX` after opening HU Music app once) all verified in car; microphone voice input and moving-vehicle test pending |
| 16 KiB native compatibility | **Known failure** | Three vendor `.so` libs remain 4 KiB `PT_LOAD` aligned |

## 8. Two-stage verification procedure (user)

### Stage 1 — On-phone preview (no car needed)

1. Install `app/build/outputs/apk/debug/app-debug.apk`.
2. Open **Google Android Auto** settings on the phone:
   - Scroll to **Version**, tap **10 times** to enable Developer Mode (one-time).
   - Tap `⋮` (top right) → **Start head unit server**.
3. Open **Wuling Essentials** → **Connect**:
   - Confirm status shows `Head unit server: running`.
   - Tap **Preview Android Auto on phone**.
4. Verify Android Auto renders inside `AaPreviewActivity`, responds to touch/pinch,
   and can be interacted with cleanly before moving to the car.

### Stage 2 — Parked car head-unit test

1. Ensure the phone is paired with the car over Bluetooth (for A2DP media/nav audio)
   and Android Auto's head unit server is running.
2. Start log capture before connecting:
   ```sh
   adb logcat -v threadtime WulingAA:I AndroidRuntime:E '*:S'
   ```
3. Connect the phone to the Almaz RS over USB (or tap **Start mirroring** over Wi-Fi P2P),
   and tap **Launch Android Auto on car** (or open phone-link on the HU).
4. Observe and record:
   - Stream 0 encoder dimensions logged under `WulingAA` (`Stream 0 encoder init WxH`)
   - Whether `AaCarDisplay` (`WulingAA`) renders on the HU
   - Aspect ratio / cropping (tune **Android Auto display & audio** -> Orientation / Screen fit / Resolution if needed)
   - Multi-touch responsiveness on the HU screen
   - Audio routing (car BT A2DP vs phone speaker)
   - Phone display 0 remaining freely usable (and surviving Home button / screen off)

## 9. Known issues, car quirks, and risks

- **Android Auto developer server requirement:** Requires Android Auto Developer Mode
  and **Start head unit server** after a phone reboot (far more reliable than Shizuku's
  ADB broker, and `AaBridgeService` / `MainActivity` detect when it is stopped and provide
  a 1-tap shortcut to AA settings). Relies on Google's head-unit server interface on
  `127.0.0.1:5277`.
- **Almaz RS Bluetooth audio source selection:** Under the default `PHONE_DIRECT` audio
  route, the phone streams A2DP audio directly to `Almaz-XXXXXX` while keeping video on
  Stream 0. If the HU starts silent, open the **Music / Bluetooth audio** app on the HU once
  so the HU switches its active audio source to Bluetooth.
- **Portrait on-screen keyboard threshold (`>= 800 dp`):** On Gearhead 18.1, portrait
  viewports narrower/shorter than `800 dp` in logical height fall back to `ShortPortraitIM`
  (`layoutType=16`), where Maps refuses to expand the search area or open
  `TouchInputMethodService`. `AaSettings.maxPortraitKeyboardSafeDpi` caps portrait car
  density at `<= 237 DPI` on Almaz RS 1080p (`1080×1198`) and `<= 158 DPI` on 720p
  (`720×798`), and the DPI picker exposes keyboard-safe presets (`140`–`230 DPI`, default
  `Auto` = `180 DPI` on 1080p).
- **16 KiB page-size incompatibility:** `libmmkv.so`, `librsjni_androidx.so` and
  `libbarhopper_v2.so` still have `PT_LOAD.p_align=4096`.
- **Head-unit cert/key:** `headunit.crt` / `headunit.key` present the public JVC Kenwood
  / Google Automotive Link identity; could be revoked by Google in future AA releases.
- **Uncommitted work:** `0.5.0` changes are uncommitted on `main`.
