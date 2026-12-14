# Verification and remaining real-device requirements

## Deliverable

`app/build/outputs/apk/debug/app-debug.apk` is the complete Gradle-built, signed and installed **independent host** for the extracted SDK. The latest initialization correction was installed with explicit approval and its installed bytes were independently matched to the final artifact. This is not a claim of a vehicle-tested replacement or vendor-authorized production release.

| Field | Final artifact |
|---|---|
| Package | `dev.wuling.essentials` |
| Application / launcher | `EssentialsApplication` / `MainActivity` |
| Version | `0.4.0-debug` / code 4 |
| Minimum / target API | 24 / 33 |
| Native ABIs | arm64-v8a, armeabi-v7a |
| Size | 186,664,504 bytes |
| SHA-256 | `1807558f1dcf7dd6d8f73f6a75ea8ff5d3d180f1a16274a8ad490d84a00a36ec` |
| Signing | Local development certificate; APK v2 verification and ZIP alignment passed |

The current machine-readable report is `app/build/outputs/apk/debug/app-debug.manifest.json`; AGP's adjacent `output-metadata.json` points at that complete transformed APK. It records actual hashes, signer, retained numeric resource IDs, resource-name conversions, DEX/class checks and asset/native preservation. The private debug keystore is `tools/debug.keystore`; retain it for compatible updates. It is not Wuling's signing key.

The APK remains large because the SDK's original assets and native-library closure are retained rather than guessed away. Original Wuling executable host classes are removed; optional SDK/dependency code and resources are still present.

## 0.4.0 independent-display integration

- `./gradlew :app:assembleDebug` succeeded: 49 actionable tasks, 19 executed / 30 up to date. This includes AIDL/Kotlin compilation and the final vendor-integrated APK transform.
- `python3 -m unittest discover -s tools/tests -v`: all four existing packaging regression tests passed.
- Current report: eleven independent-cast hooks after the USB phone-lock and independent initialization corrections; no duplicate classes, no original host executable classes, minSdk-compatible DEX, resource IDs/assets/native bytes retained, existing development signer preserved.
- REA decompiled the **built** `CastScreenController.start` and observed the opt-in host source guard followed by the original MediaProjection implementation: Evidence `ev_1cf2e5e9c6da0c0630646f7f8e7466b41c3b8effa1900a45dc76be1d6bf00dcb`, saved as `analysis/verification/mirroring-display/patched-screen-controller.json`.
- The initial MCP install exceeded the client's 30-second deadline. Package state remained version 3 and no active install session remained. REA CLI installation with `--replace` and a longer host deadline then completed: Evidence `ev_a40984fbbc249302ab53dff2722d8e1d2bd26f3d1c6e468a76a0c8241c991166`.
- The initial code-4 installation's actual `base.apk` SHA-256 matched its then-current build (`47c222…`). The subsequent USB-fix build (`d89e075bc008d1b71730e167773fea0b1602b80684c0190c261428bfa1cca7af`) was installed through REA CLI (`ev_0048de1c8764bad7b52ce5181a5183ddbadc8a18c9cfed3b7fda4bae40ed943e`) and exercised on the phone. The current table identifies the later initialization correction; its approved REA installation is `ev_c2db35e5dac8b261050aefa2749f04509144c4d00985ab1aeee24572117ce667`, and a separate read-only hash of installed `base.apk` exactly matched that table. No app-data clear or account/key reset was requested.
- The new Connect-page controls and explicit permission rationale were exercised on the physical SM-S948B (API 37 / Android 17).
- With explicit setup approval, official Shizuku manager 13.6.0 was installed and started in ADB mode. Its APK SHA-256 is `6e273ab0e991c4e79bc8b1bbb9b9dd739ccac1a8712a541a214078886b7b790f`; `apksigner verify` succeeded, certificate SHA-256 `268b5590e868fb08bae7e0ac413564cd1ff88f5ccff74af9dbd0dc918e30db30`.
- The user manually approved **Allow all the time** for Wuling Essentials. The real service bound and its authenticated status call succeeded; the UI showed **Independent apps ready · Shizuku**. Screenshot Evidence `ev_572d87792ba279dfdba0df1f90a3ee95e86ae977cbbb53cacf454efe698d85cc` is saved privately under `analysis/verification/mirroring-display/helper-ready/`.
- Live USB inspection showed ACCESSORY mode, connected/configured true, manufacturer `pateo`, model `QingLink`. The SDK showed **Connected — Almaz RS**, but reopening the dashboard immediately returned to `CastLockActivity`; before-fix UI/activity captures are in `analysis/verification/mirroring-display/hu-before-lock-fix-*`.
- The source-identified cause was `ALifecycler.onActivityResumed` calling `AppManager.openCastLockActivity`. A tenth mode-gated hook now leaves the phone UI usable in independent mode, without disabling USB transport or changing normal sharing. The alternate-entry precondition also now accepts the SDK's negotiated stable-connected state, matching its own permission-entry gate rather than requiring a main video stream already running.
- The correction built successfully (49 tasks, 6 executed / 43 up to date) and was installed. Afterward MainActivity and Connect remained visible during USB attachment, reproducing-before/passing-after the phone-lock issue. Screenshot/AX inspection also later showed **Independent apps ready · Shizuku** with the connected user-authorized setup.
- After device UI control stopped at the user's request, the user selected Maps and reported a blank HU. Read-only phone evidence showed no helper-created display, no Maps activity on a secondary display, and no encoder-start/display-create log. Helper readiness alone was misleadingly still displayed.
- REA inspected the original `CastStub.init` and confirmed stream 1 rejects a null capture Intent before queuing initialization (`ev_b20338d1370ac3790846fb20922d3d58a9f6a6fe3ca2f1accf8310c2acea0180`). The independent source has no MediaProjection Intent. A new mode-gated adapter queues the original initialization message on the existing SDK Handler; it does not fabricate consent. Pending/error state is now visible on Connect.
- The correction assembled successfully in 38 seconds (49 tasks, 7 executed / 42 up to date), passed all four existing packaging regression tests, and retained signing/alignment/resource/native checks. Final-APK REA evidence `ev_4deacb6d828dea856b8de80dbe2ba969144eb0a852b7104b107571c4c3b939ff` shows the new guard and unchanged normal null-Intent rejection. Installation and byte identity were verified without launching or controlling the UI. Runtime source initialization and actual HU output remain unverified pending the user's manual retest.

The separate scrcpy phone-only proof ran Settings and Calculator on independent displays while display 0 remained usable, with observed cleanup. It establishes Samsung display capability, **not** the new service's actual encoder-fed rendering or HU transport. USB-to-HU video/audio, touch scaling/routing (including any USB HID path), navigation keys, rotation and thermal/latency performance remain unverified. No vehicle lock/start/update command was sent. See [MIRRORING.md](MIRRORING.md).

## 0.3.0 Gradle migration

The application now builds through the standard `app` module with Gradle 8.13, AGP 8.13.2 and Kotlin 2.3.10. Source paths moved to `app/src/main`; package, min/target SDK, development signer and control behavior are preserved. The obsolete standalone application compiler was deleted. See [GRADLE.md](GRADLE.md) for ownership and supported build surfaces.

### Exercised build and install commands

| Command/scenario | Observed result |
|---|---|
| `./gradlew --version` | Checksum-pinned wrapper ran Gradle 8.13 on JDK 21.0.7 |
| `./gradlew clean :app:assembleDebug` | Clean AGP resource/Kotlin/Java/D8 build and final SDK APK transformation succeeded |
| `./gradlew --offline clean :app:assembleDebug` | Succeeded with cached dependencies; vendor preparation received `--offline` |
| Unchanged offline `assembleDebug` | 48 tasks up to date; build completed in 791 ms (1.03 s command wall time) |
| `ANDROID_SERIAL=emulator-5580 ./gradlew :app:installDebug` | Installed on the selected Android 9 ARM emulator only |
| `ANDROID_SERIAL=<verified-phone> ./gradlew --offline :app:installDebug` | Installed on the Samsung SM-S948B only; no app-data clear |
| Installed APK identity | Phone and emulator `base.apk` SHA-256 matched the current final artifact above |
| `python3 -m unittest discover -s tools/tests -v` | Four regression cases passed; descriptor/host/Kotlin cases failed before the verifier fix |
| `./gradlew --offline :app:bundleDebug` | Expected refusal at `rejectVendorBundleDebug`; no public `outputs/bundle/debug/app-debug.aab` exists |

AGP moved its initial package under `app/build/intermediates/apk/debug/packageDebug/` and published the final vendor-integrated transform at the **normal** `outputs/apk/debug/` location. Its final `output-metadata.json` identifies version code 3 and `app-debug.apk`. `installDebug` consumed this transformed artifact, not the input package. Android Studio's APK-listing redirect task is present; the GUI Run action itself was not driven.

After the final bundle-guard change, offline APK assembly succeeded again and its SHA-256 remained byte-identical to both installed copies. The intentionally unsupported bundle command then failed at the public artifact guard, rather than leaving an incomplete AAB beside the supported deliverables.

### Runtime observations

- The actual Gradle APK launched on both devices. Native dashboard, tab navigation, SDK-off key disabling, mirroring's opt-in gate and the normal-login opt-in gate were exercised in the isolated emulator with Wi-Fi/data disabled.
- The user's existing signed-in session loaded after the phone update. No password was entered or credentialed login submitted by the assistant.
- The SDK-owned `com.qinggan.app.arielapp.ui.main.MainActivity` vehicle page was opened on the phone and observed resumed. No control was pressed. Back returned to the independent dashboard. The SDK telemetry screen was not captured.
- Own-dashboard screenshots were inspected on the Samsung and emulator; their known-layout appearance remained intact. The phone screenshot shows the SDK searching for the vehicle, not a claimed successful new BLE handshake.
- The bounded emulator crash buffer was empty and the bounded app-scoped phone observation contained no fatal crash.
- No lock/unlock, engine, key-replacement or provisioning command was submitted. This verifies build/deployment/resource integration, not every vendor operation or resolution of the SDK's intermittent bugs.

### Integration checks and corrections

The final report records **10,168 retained vendor numeric resource IDs plus one app-owned string**, 52 byte-identical native files and 260 byte-identical assets. Fourteen historical drawable entry names required aapt2-compatible renaming while keeping their IDs. DEX class uniqueness, removal of the original host/old Kotlin runtime, minSdk-compatible DEX and the existing development certificate were checked.

The first integration builds exposed and corrected actual problems rather than bypassing checks: generated-source dependency declarations, a Kotlin DSL configuration-lambda receiver, shared runtime annotation ownership, and seven differing Kotlin builtins metadata resources. The new DEX reader also needed to skip each string's ULEB128 UTF-16 length before reading its descriptor; otherwise package-prefix rejection was ineffective. The retained regression cases cover the parser and host/Kotlin/duplicate-class rejection.

The current Kotlin runtime/metadata are supplied by Gradle. Annotation classes already supplied in vendor DEX are excluded only from the app's runtime Maven configuration, not its compilation classpath. Final 16 KiB ZIP placement is verified, **but vendor ELF compatibility remains unfixed** because those native bytes are unchanged.

### Durable records

- Final package provenance and checks: `app/build/outputs/apk/debug/app-debug.manifest.json`.
- Per-device installed digests and runtime outcomes: `analysis/verification/gradle/phone-checks.json` and `emulator-checks.json`.
- Final phone dashboard: `analysis/verification/gradle/phone-dashboard/screen.png`, REA `ev_537cbd038ef8997be939dd5aeab7efaaa8f2fb685e51620490c1460604ccb101`.
- Final emulator dashboard: `analysis/verification/gradle/emulator-dashboard/screen.png`, REA `ev_a9d9a4722d7d2bdd480d5d524819850668b9a68486550a7d1a0b934e716dddbd`.
- Canonical screenshot ledger: `analysis/evidence/rea-gradle-migration-bundle.json`. The extra capture named `emulator-account` shows the launcher after installation, not app UI, and is not used as dashboard proof.
- The previous 0.2 APK/report were archived under `analysis/verification/pre-gradle-baseline/`; the obsolete `dist/` output location and `newapp/` source layout were removed.

Images and local device evidence remain ignored/private; the phone image contains the VIN suffix. Earlier 0.1/0.2 evidence below describes those earlier artifacts, not the current Gradle fingerprint.

## Historical standalone builds: 0.1.0–0.2.0

```sh
# Historical command; tools/build.py was removed during the Gradle migration.
python3 tools/build.py --offline
```

Those pre-Gradle builds used JDK 21.0.7, Android build-tools 36.0.0, platform android-33 and Android Studio's standalone Kotlin compiler 2.3.10 (JVM target 1.8). Four Kotlin and two Java application files were compiled. Their checks included:

- All 2,614 original `com.yonyou.cip.sgmw` class definitions were removed from 39,120 input definitions. The SDK/dependency set retains 35,608 definitions; 898 old Kotlin runtime definitions were replaced with the compiler-matched runtime.
- No remaining typed reference to the removed host classes was found by the extractor's bounded DEX scan. Reflection/native string lookups are not proved complete by this check.
- All 10,168 original resource IDs/names stayed stable.
- All 52 native libraries and 260 assets matched their input bytes.
- Filtered SDK DEX kept version 037; final DEX versions are compatible with the declared minimum API's DEX limit. Android 7 itself was not run.
- The actual APK declares minSdk 24, targetSdk 33, the new package and the new launcher.
- APK signing and alignment verification passed. This verifies the development signature, not Wuling authenticity or backend acceptance.

Early integration builds found a Java-lambda/Android-stub `LambdaMetafactory` incompatibility; the Java bridge uses an explicit `InvocationHandler`. No source-decompiler error was hidden or replaced with a fake implementation.

## 0.2.0 dashboard update and exercised results

### Changes

- Replaced the long setup-first page with **Vehicle**, **Connect** and **Account** destinations. Bluetooth actions are on the vehicle dashboard; mirroring and key setup have a dedicated connection page.
- Added native system light/dark palettes, one consistent vector-icon family, a decorative generic vehicle illustration, explicit disabled states, and platform-sized touch controls. The illustration is not a claim about the selected model; no battery, range, lock or cloud-online values are invented.
- Kept the SDK's mirroring, IOV and model-aware engine/climate screens. **Engine & climate** still calls the guarded `IovClient.remoteStart` entrypoint; opening the SDK panel is not an engine-start command.
- Corrected Bluetooth translation to **Lock → `setDoor(0)`; Unlock → `setDoor(1)`**, following the user's physical observation rather than the original demo labels. Authentication, account, VIN/key matching and explicit confirmation are retained.
- Removed the non-working Google sign-in entry/helper/HTTP exchange. Normal Wuling login remains; its password request and response contract were not changed.
- Updated in place with the same package/certificate. No app-data clear, logout, key replacement, account linking or new credential entry was performed.

### Final artifact checks

The final APK above was installed on both the isolated Android 9 emulator and the user's Samsung SM-S948B. The initial streamed phone transfer failed when wireless ADB dropped; a verified direct transport subsequently succeeded with:

```sh
adb -s <verified-phone-transport> install --no-streaming -r dist/wuling-essentials-debug.apk
```

ADB confirmed version code 2 / `0.2.0-debug`. The installed phone's `base.apk` matched its then-current 0.2.0 artifact, SHA-256 `eeb88c30d35e2ecbff0e5c9ec6b0422d1f6d2b95b62afa98c446b8a9dfcba2e9`, not the later Gradle artifact above. The local development certificate is unchanged.

| Scenario | Observed result |
|---|---|
| Phone upgrade | Installation succeeded without clearing data; existing Wuling account session loaded |
| Normal-login entry | **Switch account** opened the normal form; cancellation retained the signed-in session; no credentials entered or request submitted |
| Google entry | No Google sign-in button in the current account interface |
| Phone dashboard | New dark dashboard rendered with selected vehicle identity and masked VIN; SDK reported an authenticated Bluetooth key |
| Fresh emulator | SDK remains dormant; lock/unlock disabled; sign-out disabled when no session is loaded |
| Navigation | Tab selection and Back-to-Vehicle worked; content can scroll independently of the persistent navigation bar |
| SDK-off actions | Engine/climate, IOV and mirroring rejected before SDK access rather than sending commands |
| Typography/layout | Light/dark layouts inspected; 1.5× font scaling, small 360 dp logical width, and landscape scrolling/navigation exercised in an integration build |
| Compiled door boundary | `javap` disassembly confirms boolean Lock selects integer 0, Unlock selects 1; this is static compiled-code evidence, not vehicle-actuation proof |
| Crash observations | Final emulator crash buffer empty; no fatal crash in the bounded app-scoped phone crash observation |

The user's report of normal login working and most functionality working is recorded as user evidence, not replaced by another credentialed login. The assistant did not send lock/unlock, engine or key-provisioning commands to reproduce or confirm those reports. The physical effect of the corrected door translation still needs the user's safe retest.

### Current screenshots and records

- Final phone dashboard: `analysis/verification/redesign/phone-vehicle/screen.png`, REA `ev_2de398841d46c7fe4af8fb522c592d674604d5c3c7de79b34adcae23158226fd`. It contains the final six VIN characters; keep it private.
- Final connection page: `analysis/verification/redesign/final-connect/screen.png`, REA `ev_9e60aacf89f739f0f090915cb94a1e2a34f5ef909558ce024322fe3267d87a0f`.
- Integration-build layout exploration: `emulator-light/`, `emulator-dark/`, `emulator-large-text/` and `emulator-landscape/` under `analysis/verification/redesign/`. These precede the final sign-out-state and metadata refinements; they are not all captures of the final APK hash.
- Final checks: `analysis/verification/redesign/phone-checks.json`, `smoke-summary.json`, `final-account-sdk-off.xml`; compiled translation: `door-boundary-bytecode.txt`.
- Canonical REA screenshot ledger for this pass: `analysis/evidence/rea-redesign-bundle.json`. Earlier investigation ledgers remain separate.

The native libraries are unchanged. This redesign **does not fix the known 16 KiB compatibility failures**. General Google Play-services resolution is retained for SDK dependencies; Google Sign-In is not a current feature.

## Initial 0.1.0 runtime environment

An owned, **read-only ARM64 Android 9/API 28 emulator** was launched from the installed `Android_9` AVD with no snapshot saving. Wi-Fi and mobile data were disabled for those application smoke scenarios. During that emulator verification, no physical Android phone, Bluetooth controller, Wuling head unit, account session or vehicle was connected. The subsequent physical-phone installation and compatibility warning are recorded below.

The app was installed and launched through REA's ADB tools. UI interaction/semantic dumps used Android's `uiautomator` and input facilities; screenshots, activity focus, install identities and crash-buffer checks were captured by REA. The read-only emulator was stopped after verification; its temporary installation/permissions/test keys do not modify the base AVD.

One separate host-side, credential-free HTTPS GET to the recovered normal-login route returned:

```json
{"success":false,"errMsg":"#[sgmw_i18n_Usernameorpasswordisincorrectpleasereenter]#","resultCode":900,"elapsedMilliseconds":0}
```

This proves a rejected anonymous request is served at the selected route. It does **not** prove successful password authentication, token issuance, Android trust-store acceptance, or a live IOV session. No credentials or tokens were submitted.

## Initial 0.1.0 exercised scenarios

| Scenario | Observed result |
|---|---|
| Fresh install and launcher | New Kotlin essentials surface rendered; SDK initially dormant; lock/unlock disabled |
| SDK-disabled mirroring / remote start | Explicit request to enable the SDK; no vehicle command |
| First enable + runtime permissions | Four Android runtime-permission prompts handled in the owned emulator; SDK initialized without a crash |
| BLE lifecycle/binding | Main and `:ble` processes started; service returned Bluetooth-off/no-key states rather than a missing binder; emulator has no BLE radio |
| Actual projection entry | `PateoSDKApi.startWifiCast` opened `CastWifiP2pActivity`; the real SDK's wireless-projection sheet displayed Wi-Fi-off status |
| Projection navigation | Downward swipe from the sheet handle dismissed it; the SDK intentionally ignores Android Back on this sheet |
| IOV without login | Rejected with “Sign in to your Wuling account first.” |
| Remote start without login | Rejected with the same account requirement; no command constructed or sent by the host |
| Normal-login form | Account/password fields rendered; empty submission rejected locally |
| Real Google entry | Google Play services UI opened after the manifest metadata fix; it reported no network |
| Google cancellation → fallback | Cancelling returned to “Use normal login”; that action opened the normal Wuling form |
| Account response contract | 11 cases passed in the Android runtime against `AccountClient` from that installed 0.1.0 APK |
| Captured diagnostics | Observed private-key dump and Authorization-header markers absent from final main/BLE process logs |
| Crash buffer | REA's bounded final crash-buffer observation was empty |

No screenshot or UI state asserts a successful account login, authenticated BLE handshake, video stream, IOV fetch or engine start.

### Account contract probe

A throwaway Android `app_process` probe invoked the actual installed `AccountClient` response mapper. No network or real credentials were used. It checked:

1. Valid identity and both tokens map to the SDK's field names.
2. The source-declared `status` alias is accepted.
3. Missing outer result is rejected.
4. Outer failure is rejected even with inner success.
5. Missing `data` is rejected.
6. Missing `rData` is rejected.
7. Inner result other than 200 is rejected.
8. Non-numeric UID is rejected.
9. UID integer overflow is rejected.
10. Missing access token is rejected.
11. Missing refresh token is rejected.

Output: `analysis/evidence/account-contract-probe.txt`. This proves the source-derived response boundary, not that the live vendor emits a successful response for your account. No permanent mock or fake backend is packaged.

## Runtime corrections grounded in observation

- **Late SDK enable:** registering the SDK after the activity had already started missed its initial foreground event. The new host synchronizes the already-entered lifecycle states once, preserving normal Android callbacks afterwards.
- **BLE permission relocation:** changing the manifest permission alone was insufficient. `BlueKeyService.onBind` checks the permission literal in code. Both the literal/definition and manifest now use this app's signature namespace; the check is retained, not bypassed.
- **Provider identity:** the original fixed FileProvider authority would collide with the original installed app. The manifest and one SDK caller use the new authority consistently.
- **Google metadata:** `android:resource` supplied the integer resource ID instead of its value and produced `GooglePlayServicesIncorrectManifestValueException`. The manifest now uses `android:value="@integer/google_play_services_version"`; the real Google UI subsequently opened.
- **SDK secret diagnostics:** the SDK printed an emulator-generated RSA private key and request headers. A non-empty rejecting PLogger adapter avoids its empty-list fallback; direct diagnostic Log calls in the BLE/TSP packages are removed, and the existing HTTP interceptor is configured with logging level NONE. Network/authentication/crypto operations are not disabled. Broader native/cloud SDK logging is still not comprehensively audited.

Earlier diagnostic captures containing generated, unprovisioned test-key material were redacted. No such key was bound to a vehicle. Do not publish real-device logcat captures containing account/key information.

## Initial 0.1.0 evidence and screenshots

- `analysis/evidence/rea-artifact-bundle.json`: exported REA ledger, including original archive/signature evidence and ADB runtime observations. CLI Android decompilation records are separate JSON files in the same directory.
- Initial 0.1.0 install: REA `ev_1684ddffb5799adfa36f578173cb5c7593e7c6c403e310dc2f39d34f2c5bc4b5`, bound to SHA-256 `f4560aa4dbd0cc18014f9c626079c9819711e3396947e13035c3179282e3b40b`, not the current APK above.
- Initial launch: REA `ev_bc8ecfff0a22a7bbcc4ab0db70f9097e0efac0a4646000d8df655abdfd02c2b5`.
- Initial home: `analysis/verification/release-home/screen.png`, REA `ev_c353b5924beab5d63c58d0f776b72a5be1d343531e9e3f78d24f04179b797b9f`.
- Actual SDK projection UI: `analysis/verification/projection/screen.png`, REA `ev_2ebe45b69979678cbae3a54b6205de829b7e8b86b1030161afef58c8dd03be09`.
- Projection activity focus: REA `ev_50f816291ce99f81f67764eb87fa84b223560fa448b7e91a118cdb667e678a3a`.
- UI dumps include `release-home.xml`, `projection-sdk-screen.xml`, `google-metadata-fixed.xml`, `google-offline-return.xml`, `final-normal-fallback.xml`, `release-iov-unauthenticated.xml`, `release-remote-unauthenticated.xml`, and `release-login-empty.xml` under `analysis/verification/`.
- Final bounded crash-buffer observation: REA `ev_e20abff03f2b27e25f28891ef2ed8117fff275631d52b0e348cf380280a0f802`.

These observations have different scopes: install evidence identifies bytes; focus/screenshots identify UI state; code decompilation establishes static behavior; none alone proves vehicle interoperability.

## Exact prerequisites for end-to-end vehicle validation

1. An authorized ARM Android phone with BLE and Wi-Fi Direct/compatible USB, plus a supported Wuling head unit. The emulator cannot exercise the actual radio or video transport.
2. Your legitimate Wuling account with a password, entered locally in the app—not shared in chat. A Google-only account needs an official account/password recovery/linking flow for this normal-login-only build.
3. A bound vehicle with working T-Box/IOV service, the required account/owner or delegated remote-control rights, and any active service entitlement the backend requires.
4. New-installation Bluetooth-key provisioning. A new package has its own RSA identity; tokens/ciphertexts do not migrate the old app's private key. Follow owner-authorized SDK prompts and keep your physical key available.
5. **Only for a future Google restoration:** the OAuth owner would need to register `dev.wuling.essentials` and this certificate, and the backend would need to accept the token audience. The native flow/backend adapter would also need restoring and real-account validation. This is not required for the current normal-login path.
6. A parked vehicle in a safe, well-ventilated location for any later engine-start validation, with explicit point-of-action approval. No engine start, lock/unlock or key replacement was performed during development.

The user reports normal login and most functionality working. The assistant observed the existing signed-in session and SDK-reported key authentication on the phone after the update, but did not perform fresh key provisioning, independently validate a mirrored stream/IOV engine outcome, or actuate the corrected door commands. Google sign-in is removed from 0.2. Native 16 KiB compatibility has confirmed alignment failures, detailed below. This development-signed APK should not yet be treated as a sole vehicle key or a production-ready replacement.

## Initial Samsung installation and 16 KB warning

At the user's request, the same APK was installed on the connected Samsung SM-S948B. REA's installation request exceeded its client deadline; installation subsequently completed without a duplicate attempt. ADB confirmed `dev.wuling.essentials` version `0.1.0-debug`, and `am start -W` returned `Status: ok` with `MainActivity` resumed. No SDK enable, account sign-in or vehicle command was performed on the phone.

The user then reported a compatibility dialog. A REA screenshot confirms **“This app isn't 16 KB compatible. ELF alignment check failed.”** It names `librsjni_androidx.so` with a LOAD-segment alignment failure and lists multiple other libraries with “Unknown error.”

Read-only investigation found:

- `adb shell getconf PAGE_SIZE` returned **4096**. This phone is currently running with 4 KiB memory pages; the warning does not establish that it is running in 16 KiB mode.
- Inspection of the APK's ARM64 ELF program headers found three libraries whose `PT_LOAD.p_align` is 4096: `libmmkv.so`, `librsjni_androidx.so`, and `libbarhopper_v2.so`. These fail the documented minimum 16384 segment-alignment requirement.
- The other 23 ARM64 libraries advertise 65536 alignment. That passes this single header criterion; it does not prove full 16 KiB compatibility, RELRO correctness or absence of hard-coded 4 KiB assumptions. The dialog's “Unknown error” entries are not independently established alignment failures.
- The libraries were retained byte-for-byte from the input APK. This is a native dependency issue, not a Kotlin source-language issue.

**Impact:** testing on this phone's current 4 KiB kernel can continue, but the APK must not be declared compatible with real 16 KiB devices. Native loading or affected features can fail there; any available OS compatibility mode is not a permanent fix. Ordinary APK ZIP alignment and a non-debuggable build do not fix internal ELF segment alignment. Proper remediation requires compatible prebuilt dependencies or rebuilding the affected libraries from matching source, followed by testing in a real 16 KiB environment. Blindly replacing SDK binaries or just editing their alignment headers is not a validated repair.

Evidence:

- Screenshot: `analysis/verification/phone-16kb/screen.png`.
- ELF-header and page-size results: `analysis/verification/phone-16kb/elf-alignment.json`.
- Separate canonical REA ledger for this later session: `analysis/evidence/rea-phone-warning-bundle.json`, screenshot record `ev_3a4efb419954af3f82523ea293c0f7cefe791cc3ee2f2f077bc52c453a22a264`. The earlier investigation ledger is retained separately.
- [Official Android guidance: support 16 KB page sizes](https://developer.android.com/guide/practices/page-sizes).
