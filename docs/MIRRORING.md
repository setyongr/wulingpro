# Car Display Mirroring Investigation & Android Auto Bridge

## Scope and evolution

Target: `mywuling_original.apk` (My WULING+ `3.1.4`, `com.yonyou.cip.sgmw`) integrated into independent host `dev.wuling.essentials`.

1. **0.1.0–0.3.0 (Original SDK capture):** Phone-screen sharing via `MediaProjection`
   on alternate stream 1 mirrors the phone screen (or Android 14+ single app window),
   forcing the phone out of independent multitasking.
2. **0.4.0 (Shizuku Stream-1 prototype, removed):** Attempted to feed a shell-owned
   `VirtualDisplay` directly into `CastScreenController` (stream 1) via Shizuku. On real
   hardware this failed to produce HU video and Shizuku's ADB broker proved unreliable across
   reboots/disconnects.
3. **0.5.0 (Current: Android Auto over QingLink Stream 0):** Pivoted away from Shizuku
   and Stream 1 entirely. Adapted the open-source **AA-Bridge** (`alimorgaan/AA-Bridge`,
   GPL-3.0) AAP receiver engine into `dev.wuling.essentials.aa` and wired it directly
   into QingLink's **Stream 0** presentation path.

## Why QingLink Stream 0 works without Shizuku or MediaProjection

Inspection of `MainChannel.java`, `PresentationVideoController` (`com.qinggan.qinglink.cast.source.a.a.e`),
`ScreenRecordEncoder` (`com.qinggan.qinglink.cast.source.d.e`), `TcpPacker`, and
`AbstractCastViewManager.java` established:

- Stream **0** is QingLink's native **app-owned presentation stream** — it never requests
  `MediaProjection` consent and never needs shell/Shizuku privileges.
- `PresentationVideoController` creates a persistent `MediaCodec` input `Surface`
  (`getSurfaceWithStreamID(0)`), which `MainChannel.onCastInit` supplies to
  `AppCoreEventInterface.onPresentationManagerCreate(...)`.
- Normally, `StablePresentationManager` creates a private `VirtualDisplay` (`flags = 10`:
  `PRESENTATION | OWN_CONTENT_ONLY`) on that `Surface` and shows PATEO's launcher
  (`ContainerPresentaion` + `StableTranslateLauncherPresentation`).
- When the HU starts streaming (`CAST_EVENT_REQUEST_CAST_START` + `IDisplayStateInterface.onDisplayReady()`),
  `MainChannel.startCast()` starts `ScreenRecordEncoder` and delivers the active encoder
  `Surface` through `onCastStartUpdateSurface(0, surface)` → `AbstractCastViewManager.updateSurface(0, surface)`.
- Multi-touch events from the HU arrive in `TouchStreamStub` (already supporting up to 32
  pointers in HU video coordinates `0..VEHICLE_SCREEN_W × 0..VEHICLE_SCREEN_H`) and pass
  first through `CastTouchMultiFingerDispatch.doMotionEvent(MotionEvent)` before reaching
  the single-pointer `CastTouchDispatcher`.

## 0.5.0 Architecture (`dev.wuling.essentials.aa` + Stream 0)

1. **`AaSession` (`127.0.0.1:5277`):** Connects to Google Android Auto's local Developer
   Head Unit Server using the AAP protocol (`AaFraming`, `AaProtobuf`, `AaIdentity` TLSv1.2
   leaf-only handshake, `AaServiceDiscovery`).
2. **`AaBridgeService` + `AaCarDisplay`:** Foreground service (`mediaPlayback|microphone`,
   partial wake lock) owning an app-private `VirtualDisplay` (`flags = 0`, invisible to DeX)
   backed by QingLink's Stream 0 encoder `Surface`.
3. **`AaCarPresentation` / `AaStatusPresentation`:**
   - Shows `AaStatusPresentation` (`STARTING`, `WAITING`, `NOT_RESPONDING`, `CLOSED`) when
     the AA server isn't active or the user exited AA.
   - Shows `AaCarPresentation` (`TextureView` + `AaVideoDecoder` hardware H.264 decoder)
     when AA is streaming, scaling/cropping into the Almaz RS portrait safe viewport
     (`960×1280` Stream 0 minus top 6% = `76 px` and bottom 11% = `140 px` HU bars ->
     `960×1064`, or `1080×1198` on `1080×1920` with `heightMargin = 722`) and forwarding
     multi-touch pointers into AA's input channel.
   - Default `Auto` DPI uses `AaSettings.computeAutoDpi` (`180 DPI` on 1080p, `140 DPI`
     on 720p). Portrait car sessions clamp density via `AaSettings.maxPortraitKeyboardSafeDpi`
     (`<= 237 DPI` on `1080×1198`, `<= 158 DPI` on `720×798`) so logical height stays
     `>= 808 dp` and avoids Gearhead 18.1's `ShortPortraitIM` (`layoutType=16`, `< 800 dp`),
     which suppresses the on-screen keyboard (`TouchInputMethodService`).
4. **Sensors (`AaServiceDiscovery`, `AaSession`):**
   - Advertises `DRIVING_STATUS_DATA` (`13`), `PARKING_BRAKE` (`7`), `GEAR` (`8`), and
     `NIGHT_MODE` (`10`), intentionally omitting `SENSOR_LOCATION` (`1`) because the bridge
     does not feed NMEA location packets and Google Maps falls back cleanly to the phone's
     fused/GPS location when `SENSOR_LOCATION` is not claimed.
   - Responds to sensor start requests with `DRIVING_UNRESTRICTED`, `PARKING_BRAKE_ENGAGED`,
     `GEAR_PARK`, and current `NightMode`.
5. **Audio & Microphone (`AaAudioPlayer`, `AaMicCapture`):**
   - `PHONE_DIRECT` (default): advertises only the 16 kHz mono system PCM sink and acks
     buffers so AA leaves media/guidance on the phone's normal Bluetooth A2DP pipeline to the
     car (`Almaz-XXXXXX`). Real-car verification showed the Almaz RS HU requires opening its
     built-in Music / Bluetooth audio app once to switch HU speaker output to Bluetooth.
   - `BT_PREFERRED`: decodes 48 kHz stereo AAC-LC and explicitly routes `AudioTrack` to a
     connected `TYPE_BLUETOOTH_A2DP` car device (or `TYPE_BUILTIN_SPEAKER` fallback so audio
     never silently routes into the USB accessory link).
   - `DEVICE_ONLY`: routes AA media/guidance through `TYPE_BUILTIN_SPEAKER`.
6. **10 guarded DEX hooks (`tools/java/DexExtract.java` → `AaCastHooks`):**
   - Mode-gated by `AaSettings.isEnabled(context)` and `AaCastBridge.isSessionOwned()`.
   - Switching to **Phone-screen sharing** disables the hooks at runtime so original SDK
     mirroring remains reachable.

## Licensing and third-party credentials

- `dev.wuling.essentials.aa.*` is adapted from [`alimorgaan/AA-Bridge`](https://github.com/alimorgaan/AA-Bridge)
  (GPL-3.0) and [`opencardev/aasdk`](https://github.com/opencardev/aasdk).
- `app/src/main/assets/aa/headunit.crt` and `headunit.key` are the publicly circulated
  JVC Kenwood / Google Automotive Link credentials from `aasdk`/`AA-Bridge`; they are
  gitignored and documented in [PROVENANCE.md](../app/src/main/assets/aa/PROVENANCE.md).
- Because the app also packages proprietary binaries extracted from `mywuling_original.apk`,
  combined builds are strictly for **personal local use** and must not be redistributed.

## Verification status

- **Proven locally:**
  - `python3 -m unittest discover -s tools/tests -v`: 4/4 packaging tests pass.
  - `./gradlew :app:testDebugUnitTest`: 37/37 JVM unit tests pass (`AaCarLayoutTest`,
    `AaFramingTest`, `AaProtobufTest`, `AaServiceDiscoveryTest`, `AndroidAutoServerTest`,
    `NightModeTest`).
  - `./gradlew :app:assembleDebug`: succeeds; `app-debug.manifest.json` confirms
    `versionCode=5`, `aa_cast_hooks=10`, `36,930` classes with `0` duplicates/host/old-Kotlin
    classes, `10,168` original / `10,170` total resources, `assets_preserved=true`,
    `native_libs_preserved=true`, v2 signing and 16 KiB ZIP alignment verified, and
    `assets/aa/headunit.{crt,key}` packaged in APK while ignored in Git.
- **Verified on real phone (`SM_S948B`) & parked Almaz RS HU (`960×1280`):**
  - Installed `0.5.0-debug` APK verified by on-device `base.apk` SHA-256 match
    (`f4d7590dabbf078e117110174f86881038cec598767a2708021cdcfdc90370f5`).
  - On-phone `AaPreviewActivity` (Almaz RS safe-area simulator) verified across `140`,
    `180`, `220`, `240`, and `280 DPI` before adding the portrait `>= 808 dp` clamp; confirmed
    keyboard renders at `140`–`220 DPI` and fails in `ShortPortraitIM` (`layoutType=16`) at
    `240`–`280 DPI`.
  - Parked USB Stream 0 test on Almaz RS verified safe-inset framing (no HU bar overlap),
    multi-touch responsiveness, Google Maps location search & on-screen keyboard, phone display-0
    independence, and Bluetooth A2DP playback after switching the HU Music source to Bluetooth.
- **Pending real-car checks:**
  - Confirm capped `237 DPI` on-device behavior if upgrading from an older `240`/`280 DPI` pref,
    voice microphone input in car, and in-motion behavior.
