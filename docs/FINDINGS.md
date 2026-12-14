# My WULING+ reconstruction findings

## Scope and status

Target: the user-supplied `mywuling_original.apk` (My WULING+ `3.1.4`, `com.yonyou.cip.sgmw`). The requested features began as mirroring and Bluetooth key, then expanded to **IOV, Google sign-in and remote vehicle start**. The user explicitly permits **normal Wuling login if Google is not possible**. The user chose an **independent application from scratch, with SDK reuse permitted**, and prefers Kotlin for new application code. This is not a renamed original host application. The new host is `dev.wuling.essentials`; the original Wuling host executable classes are excluded by the extraction pipeline. The SDK is proprietary binary reuse, not independently implemented vehicle protocols or recovered original source.

The source APK and evidence identify a shipped artifact, not an authenticated publisher. Static analysis is not runtime proof. Physical phone/head-unit compatibility, account login acceptance, key provisioning and vehicle actuation require separate real-device validation. Do not replace your physical key based on an emulator test.

**User feedback after physical use:** normal login and most functionality work; Google login fails; Bluetooth lock/unlock behaved opposite to their labels. Version 0.2.0 uses normal login only and a redesigned Kotlin dashboard. The SDK command translation is corrected below using the vehicle observation rather than the demo UI's names. No vehicle actuation was performed by the assistant to reproduce or retest this report.

Version 0.3.0 migrates the application to a normal AGP/Kotlin Gradle module without rewriting the SDK core. Application sources are in `app/src/main/java`; extracted binaries and resource-ID constraints are isolated by `build-logic` and `tools/vendor_sdk.py`. See [GRADLE.md](GRADLE.md) for actual build ownership, dependency/resource integration constraints and a staged future core replacement. Vendor bugs are not claimed fixed by the build migration.

Version 0.4.0 adds an opt-in Kotlin/AIDL Shizuku independent-display adapter while preserving the original sharing mode. The physical phone supports independent app rendering, and the installed app's authorized helper connection is verified. Direct encoder-to-HU video/audio/input remains pending a real parked USB test; see [MIRRORING.md](MIRRORING.md).

## Artifact identity

| Field | Observation |
|---|---|
| APK SHA-256 | `132c0e5069facec7f7e34008b71ffcaffadd95a3ecd49f92a3e5ecf99c643fc3` |
| Bytes | 186,418,373 |
| Package | `com.yonyou.cip.sgmw` |
| Version | 3.1.4 / code 273 |
| Minimum / target SDK | 24 / 33 |
| Native ABIs | arm64-v8a, armeabi-v7a |
| Launcher | `com.yonyou.cip.sgmw.newapp.ui.main.splash.SplashActivity` |
| Application | `com.yonyou.cip.sgmw.application.MyApplication` |
| Signing declarations | v2 and v3; same declared signer; no rotation lineage |
| Declared certificate SHA-256 | `0c594a71cd0b0189560c63e6100a62f44df29c0f27a20ed5a2d7e30a8e6ed706` |
| Source stamp certificate | `3257d599a49d2c961a471ca9843f59d341a405884583fc087df4237b733bbd6d` |

REA found self-consistent declared content digests. It **did not cryptographically verify signatures**, certificate trust, source-stamp signatures, or producer authenticity. Four trailing signing bytes were not interpreted. The archive inventory covered all 3,718 regular central-directory entries (3,559 content nodes); container coverage does not include signing-block semantics or prove runtime loading.

## Tools, evidence, and limitations

- REA 6.8.0 performed archive inventory, safe extraction, signing inspection, Android-package inspection, and focused method decompilation.
- The connected REA MCP Android provider initially lacked `REA_JADX_MCP_JAR`. The supported bridge was acquired from the upstream [0.7.1 release](https://github.com/1013503897/jadx-headless-mcp/releases/tag/v0.7.1), digest verified, and supplied to **REA CLI commands only**; no MCP/user configuration was modified.
- Bridge SHA-256: `6e5eacf500b64292bfb73c49797c1958f6ee44646e43e868039ae7feb573ff75`; JDK 21.0.7. REA’s Android engine reported 20,643 raw classes.
- The existing local JADX 1.5.5 also exported browsable Java/resources to `analysis/jadx`. It completed processing but exited with 25 decompilation errors. Those sources are approximations, not a compilable upstream project. Decompiled aliases, synthetic methods and native boundaries may differ from source intent.
- An initial focused lookup used an incorrect method name; that lookup did not establish key behavior. The retained `key-decode.json` is the corrected successful `decodeBlueKeysBean` capture.
- Native libraries were inventoried but not deeply decompiled: the connected server had neither a configured Ghidra installation nor Hopper. Protocol claims below are bounded to recovered Java and literal declarations.
- No live Wuling account, account secret, vehicle or packet capture was supplied. A credential-free HTTPS GET to the recovered login route returned `resultCode: 900` (rejected anonymous request), saved in `anonymous-login-endpoint.json`. No authenticated login, lock/unlock, engine start, key change or vehicle binding was executed.

### Durable evidence

`analysis/evidence/rea-artifact-bundle.json` is the exported canonical REA MCP bundle containing inventory, extraction and signer records. The CLI captures are complete individual REA Evidence records alongside it (CLI and MCP have separate ledgers).

| Capture | Evidence ID / purpose |
|---|---|
| `android-package.json` | `ev_538b353fc1fc3fc78f194278f6a52fdb2e797852df63254504f42b572f8ca59d`; manifest, SDK/permission/component declarations, class counts |
| `mirroring-entry.json` | `ev_51c4ff3369465654673c0b2098d582ca92a83d076dcd9b9bf3fa37fe3179cfdd`; `PateoSDKApi.startWifiCast` |
| `key-decode.json` | `ev_0d0219b43ee3b2149b15f252f60fceed8de9f2537d1e83cd999512ed6c0f1677`; `BleKeyHelper.decodeBlueKeysBean` |
| `account-bridge.json` | `ev_bcfe87305e392aad5160f118d442a3cff3c7b7329a7079326b7b084e1e81a325`; `PateoUserInfoApi.setUserInfo` |
| Bundle signing record | `ev_014719ebbdb6c0dc2d93316db30a16c5fa17a0af8d0e435d85542b6fa862569e` |
| Bundle artifact inspection | `ev_6c0312e4e975aeda2dd92c6f38481a64bc506feb2ad31e0bcdddeb23fee22a39` |
| Bundle extraction | `ev_e256f9b913bcc9ce33fd77440bd53494963eda8f59191c842d77cdde6973665d` |

Source references below are relative to `analysis/jadx/sources/`, unless a manifest/resource path is specified. Line numbers describe the initial export; exact method names and binary digest are the stable anchors.

## Application and SDK boundary

Original `com/yonyou/cip/sgmw/application/MyApplication.java:47–75,113–170` calls `PateoApplicationApi.attachBaseContext/onCreate`, sets a host callback, then separately initializes JPush, Facebook, crash reporting and media-player configuration. The new application does not use that original `Application` or its login/navigation classes.

The actual SDK boundary is `com/qinggan/app/sdk/api/`:

- `PateoApplicationApi.onCreate(Application,IHostInterface)` configures the host and starts `ArielApplication`.
- `IHostInterface` supplies login/logout navigation, main/splash classes, optional original-host IOV actions and a USB notification hook.
- `PateoMainInApi` marks the host loaded and integrates SDK activity lifecycle; `PateoSplashInApi` sets splash-open state and broadcast integration.
- `PateoUserInfoApi.setUserInfo(String)` accepts account JSON and installs both user identity and access/refresh tokens with `TokenManager`; it posts the SDK login event.
- `PateoSDKApi.startWifiCast(Activity)` enters the SDK projection flow. `startVehiclePage(Context)` owns authenticated vehicle selection/provisioning.

`ArielApplication.java:267–315` installs event bus, preferences, cast lifecycle, the BLE listener and TSP context; registers activity callbacks; and has a separate `:ble` process path. `ALifecycler.java:94–109` starts the key service when the first activity enters the foreground. Starting only `BlueKeyService` without those dependencies is insufficient.

Runtime integration found that enabling the SDK inside an already-started activity misses `ALifecycler`'s initial foreground transition. The new host delivers the activity's already-entered create/start/resume states once when enabling, then leaves later transitions to Android. This fixed first-enable BLE-service startup; both the main and `:ble` processes and the service's Bluetooth-off/no-key states were observed.

**Inference:** retaining original SDK methods, resource IDs, native libraries and their dependency classes is safer than recompiling decompiler output or inventing a new vehicle protocol. This does not prove that all SDK code tolerates a changed application package/certificate. New package authorities and fresh signing identity remain compatibility risks.

The SDK's authentication and vehicle-control protocols are retained. Integration-only bytecode changes redirect the generated DataBinding aggregator to the SDK mapper and the hard-coded FileProvider authority to `dev.wuling.essentials.fileprovider`. The BLE binding permission's definition/use literals are relocated to `dev.wuling.essentials.permission.BIND_BLE_SERVICE`, matching the manifest: the original `onBind` permission check still executes, now checking the new app's signature permission. Original PATEO permission names are requested but not redeclared; internal BLE/projection services remain non-exported and signature-protected. Sensitive diagnostic calls are removed as described below. No authentication, Google certificate check, PIN, vehicle capability or safety condition is removed.

The SDK also asks its host to open dealer, manual, charging and report pages (`BaseActivity.onPateoJumpEvent`, original host lines 334–402). Those are outside the requested essentials; the independent host reports their exclusion rather than pretending to implement them.

## Mirroring

For the investigation and later opt-in implementation that keep the phone independently usable, see [MIRRORING.md](MIRRORING.md). The original SDK already renders its own car UI to an own-content virtual display; third-party-app capture is a separate MediaProjection path. Arbitrary installed apps on an independent display need a privileged source adapter, not a flag change. Version 0.4.0 has that Shizuku adapter and eleven guarded SDK entry hooks. Helper binding and phone dashboard usability are verified. The user's Maps test produced a blank HU; investigation found an unadapted encoder initializer that rejects the independent source's null capture Intent before display creation. The initialization adapter and pending-status correction were rebuilt and installed with approval; installed bytes match the final artifact. They await a manual HU retest; no end-to-end success is claimed.

### Observed path

`PateoSDKApi.startWifiCast` → `AppManager.startWifiP2pCast` → `CastWifiP2pActivity` → `CastLinkControlManager` → QingLink `LinkControlManager` / `ConnectManager` → `ArielCastManager` / `AppCastCoreManager` → `ChannelFactory` and native media/transport.

Key anchors:

- `com/qinggan/app/sdk/api/PateoSDKApi.java:54–70`: compatibility/Wi-Fi preconditions and public cast entry.
- `com/qinggan/app/arielapp/helper/AppManager.java:454–458`: explicit P2P activity launch.
- `.../ui/cast/p2p/CastWifiP2pActivity.java:97–117,192–201,251–262,334–430`: permission outcomes, device choice, refresh, Wi-Fi state, `connectP2P(1,device,true)`.
- `.../ui/cast/p2p/WifiConnectActivity.java:55–58,124–127,212–223`: Bluetooth-name extra, discovery and connection timeout. QR scanning routes here through `ScanFunction`.
- `.../capability/cast/CastLinkControlManager.java:165–205,389–435,485–575,890–958,1024–1125`: connection managers, Wi-Fi/USB callbacks, filtering by Bluetooth name/VIN/MAC, discovery/connect methods and pull-up requests.
- `.../capability/cast/ArielCastManager.java:110–210,225–321`: encoder/surface/lifecycle callbacks and projection-consent delegation.
- `com/qinggan/castcore/app/AppCastCoreManager.java:60–218`: video, QingLink requests, channels and callback routing.
- `.../ui/main/IovActivity.java:498–550`: Android `MediaProjectionManager.createScreenCaptureIntent` and result handling.
- `.../capability/cast/vendor/MediaProjectionDealer.java:1–27`, `ArielRecordingService.java:1–70`: explicit media-projection foreground service, notification, result handoff and cleanup.
- `analysis/jadx/resources/AndroidManifest.xml:720–730,860–900,1082–1090`: USB accessory receiver, projection service and QingLink service declarations.
- `ALifecycler.java:137–149`: passes a pending accessory to `USBProxy.connect`; the host USB hook itself need not implement transport.

### Roles and dependencies

Wi-Fi Direct discovers/connects projection peers. USB accessory handling is a separate SDK transport entry. Bluetooth can match/trigger projection and is also used independently for the vehicle key. This is not evidence that Bluetooth carries the video stream.

The shipped ARM libraries include `libqinglink_md.so`, `libtransportcore_md.so`, `libpateowb_crypto_tool.so`, IJK/FFmpeg libraries, codecs, and `libc++_shared.so`. `libigo_jni.so` and navigation content are also bundled. File names alone do not establish each library’s exact function/dependency closure. Binary resource IDs and SDK metadata matter because the SDK was compiled against this resource table.

**Unknown:** complete discovery/negotiation wire format, native packetization, codec negotiation, head-unit firmware compatibility, changed-package/certificate acceptance, and modern Android screen-capture restrictions beyond the original target-33 profile. The independent app uses the real SDK instead of a generic cast substitute. It does not bypass Android projection consent or protected-content restrictions.

### Head-unit commands and APK installation

See [HEAD_UNIT_COMMANDS.md](HEAD_UNIT_COMMANDS.md) for the 2026-10-29 follow-up. QingLink exposes named system events and a generic broadcast relay, but no arbitrary-shell, developer-options unlock or arbitrary-APK installation path was verified. The apparent APK installer runs on the phone; vehicle OTA is a separate mechanism. A bundled HU-role status handler invokes `/system/bin/testadb.sh`, whose contents and effects require the actual HU firmware. A read-only TSP query resolved the IPDA (head-unit) device and its current software version, but the upgrade search returned **no update** and no package URL. Six focused REA method records and the OTA probe result were retained; no commands, OTA download, confirmation or install were sent.

## Bluetooth key

### Provisioning and trust

`ArielApplication` / `ALifecycler` → `BleKeyManager` binds `BlueKeyService` in `:ble` → `AppBlueKeyListener` loads vehicle key state → `BleKeyHelper` constructs `BleCarKey` → service performs BLE authentication and dispatches state/results.

- `com/qinggan/bluekey/api/BleKeyManager.java:44–76,900–1017`: local AIDL/binder connection, event listener and service lifecycle.
- `.../capability/bluekey/AppBlueKeyListener.java:44–131`: refreshes/applies the current provisioned key at service connect.
- `.../capability/bluekey/BleKeyHelper.java:35–48`: `userPubKey` must match the locally generated RSA public key before encrypted key-info decoding. The REA capture covers this exact method.
- `BleKeyHelper.java:51–166`: decodes access-key data, sets BLE name/connection key/VIN/user/key type, supports owner/lent/temporary paths and applies key state.
- `com/qinggan/bluekey/service/BleCarKey.java:12–58`: key record includes access/password/connection/auth/vehicle fields.
- `.../capability/iov/IovStatusManager.java:1037–1099,1388–1420`: vehicle-key ingestion and switching.
- `.../capability/bluekey/BlueVehicleApi.java:55–86,344–363`: vehicle bind/unbind flow.
- `com/qinggan/bluekey/encrypt/KeyStoreHelper.java`: local RSA generation/storage and use. Moving only a token or a ciphertext does not recreate the original installation’s private key.

A new package is a **new installation identity**. The original app’s sandbox/private RSA key is not read, copied or bypassed. The owner must sign in and use legitimate vehicle/key provisioning for the new app. The SDK/backend may restrict concurrent keys or require an owner-authorized replacement; this is unverified.

### Transport observations

`com/qinggan/bluekey/protocol/Constants.java:6–12` declares service UUID `0000b81d-0000-1000-8000-00805f9b34fb`, control service `0000ff00-0000-1000-8000-00805f9b34fb`, and characteristic suffixes `ff01` / `ff02` / `fff2` for notification/write/read paths. These literals are discovery evidence, not sufficient to authorize a key.

`BleProtocol.java:61–127` assembles a 20-byte command and encrypts bytes 8–19 (12 bytes); `Encryptor.java:14–54,90–103` uses `AES/CFB/NoPadding`. `BlueKeyService` performs the handshake/session-state transitions and sets crypto parameters. **The complete interoperable handshake is not independently reconstructed.** No brute-force, replay, credential fabrication or authentication bypass is part of the app.

`BlueKeyService.java:108–125` exposes state constants; in particular `5` is connected, **`6` is authenticated**, `0` is no key, `2` scanning and `15` authentication pending. Merely being connected does not authorize vehicle control.

`TestActivity.java:883–899` labels `setDoor(1)` as lock and `setDoor(0)` as unlock, both gated by state 6. **These demo labels did not match the user's actual vehicle:** the 0.1 host followed them and the user observed the opposite actions. The 0.2 boundary now sends **`0` for Lock and `1` for Unlock**. The UI still requires a signed-in/current vehicle, an authenticated key, exact VIN/key matching and a VIN-labelled confirmation. It reports only command submission, not an unobserved physical outcome. Updated physical direction has not been actuated/retested by the assistant.

### Component boundary

The original BLE service is `exported=false`, process `:ble`, with `com.pateo.app.permission.BIND_BLE_SERVICE`. The declared permission is normal protection, but a non-exported service still cannot be bound by an unrelated external package. The independent app therefore embeds the SDK service instead of trying to drive the original installed app cross-package. SDK helpers bind within the app.

## IOV, Google sign-in, and remote start

The expanded request preserves the full SDK vehicle page rather than substituting local BLE for cloud IOV. Vehicle state, supported remote controls, key provisioning and model-dependent capabilities remain SDK-owned. See [IOV.md](IOV.md) for the exact remote-start entrypoint, capability/ownership checks and result interpretation.

`RemoteIovControlProcessor.java:20–49` checks for an in-flight operation, command mutual exclusion, connectivity, account, owner/delegated remote permission and available IOV binding. Its **PIN gate applies to door/trunk/window commands (`0`, `1`, `2`), not engine command `3`**. The independent app must preserve those actual checks, not assert a universal engine PIN requirement or bypass any SDK-required authorization.

`RemoteIovControlProcessor.java:101–112` maps engine, legacy engine, warm-engine and start-and-warm commands to different TSP operations. `TspManager.vhlCtrlEngine` constructs the remote engine control payload; model selection and vehicle configuration determine what is actually supported. A command submission is not evidence that the engine started. No remote-start request was sent during development.

The original Google flow is `LoginActivity.intiGoogleLogin` / `onSignInGoogleSuccess` (`com/yonyou/cip/sgmw/newapp/ui/login/LoginActivity.java:133–135,277–295`). It asks Google Play Services for an ID token for the server OAuth audience, then sends Google ID/email/token to the host’s third-party exchange. An OAuth client ID is public configuration, not an app signing key. Reusing the server audience does not authorize a new Android package/certificate. Native sign-in may require the OAuth project owner to register the new identity; no certificate check or token verification is bypassed. [GOOGLE_LOGIN.md](GOOGLE_LOGIN.md) records this boundary and the user-approved normal-login fallback.

The user subsequently reported Google login failing while normal login worked. The exact Google error was not captured; OAuth registration is a known prerequisite, not a confirmed diagnosis of that failure. The 0.2 host removes the non-working Google entry/helper/backend adapter and uses the explicitly approved normal-login path. Generic Google Play-services resolution remains available for retained SDK dependencies.

Additional REA method captures are `google-init.json`, `remote-start-guards.json`, and `remote-engine.json` in `analysis/evidence/`. Each capture contains its own artifact-bound Evidence ID and representation/coverage metadata.

## Authentication and privacy

The independent account adapter and the recovered response mapping are documented in [AUTHENTICATION.md](AUTHENTICATION.md). The SDK must receive a genuine identity plus PATEO tokens; arbitrary VIN/token fields are not a substitute.

Notable source observations:

- `PateoUserInfoApi.setUserInfo` and `BleKeyHelper` log sensitive values. Clearing PLogger adapters is **not sufficient**: `LoggerPrinter.log` falls back to `Log.println` when the list is empty. The host claims PLogger's one-time setup without a disk destination, clears its adapters and adds a rejecting `LogAdapter` before SDK workers start.
- Runtime inspection also found direct `android.util.Log` calls dumping **an emulator-generated RSA private key** in `KeyStoreHelper`, and HTTP BODY/header logging in the TSP layer. The extractor removes diagnostic Android Log calls from `com.qinggan.bluekey` and `com.qinggan.mobile.tsp`, preserving instruction widths and all real crypto/permission/network operations. It selects the existing HTTP interceptor's `NONE` logging level rather than BODY. Final main/BLE logs were checked for the observed key-dump and Authorization-header markers; none appeared. Earlier saved test logs were redacted, and no test key was provisioned to a vehicle. Native/cloud/other SDK logs are not comprehensively audited.
- The SDK contains its own persistence, telemetry/networking, and broad legacy permissions. Removing original-host analytics initialization does not establish a telemetry-free SDK.
- New account code does not store passwords or log request URLs/tokens. Login fields opt out of autofill and the login dialog sets `FLAG_SECURE`.
- The app disables backup and does not import the original installation’s secrets. Preserve local build signing material privately; do not distribute keys or extracted credential stores.
- Use only your APK/account/authorized vehicle. SDK redistribution rights are not established by possession of the artifact. The reproducible build consumes the local APK; proprietary SDK binaries are not published as a standalone dependency.

## Verification boundary

Build and emulator results, exact commands, screenshots, and any remaining runtime blockers are recorded in [VERIFICATION.md](VERIFICATION.md). A passing compile, emulator launch or SDK screen is not proof of a working Bluetooth key or a mirrored head-unit session. Those require an authorized physical ARM Android device and compatible Wuling head unit.
