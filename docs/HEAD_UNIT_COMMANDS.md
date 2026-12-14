# Head-unit commands and APK installation

## Conclusion and scope

Investigation date: 2026-10-29. Target: the original My WULING 3.1.4 phone APK, SHA-256 `132c0e5069facec7f7e34008b71ffcaffadd95a3ecd49f92a3e5ecf99c643fc3`. Here “HUD” is interpreted as the Android infotainment head unit, not a separate instrument cluster. The supplied About-screen photo establishes the Android/platform identifiers below, but not the exact OEM hardware model or firmware release.

**The phone SDK has head-unit messaging capabilities, but no verified arbitrary-shell, developer-options-unlock or arbitrary-APK-install path was found in the inspected code.** That is a bounded result, not proof that the vehicle firmware lacks one. A phone APK contains client code and shared HU-role SDK classes; it is not the installed head-unit service or its security policy.

All work was static/read-only. No vehicle command, ADB-status request, broadcast, OTA operation, APK installation or settings change was sent to the head unit. No live head-unit connectivity or exploitability is claimed. The application was not changed.

### Supplied head-unit photo and user observations

The original photo is retained privately at `analysis/verification/hud-command/head-unit-about.png`. It visibly reports:

| Field | Displayed value |
|---|---|
| Model | `msm8953_32` |
| Android version | `8.1.0` |
| Android security patch | `5 Agustus 2018` (5 August 2018) |
| Build number | `OPM1.171019.026 test-keys` |
| Kernel build | `3.18.71-perf-…`, build host `NJPATEO-203`, date `Mon Aug 7 14:54:19 CST 2023` |

The user reports **no file manager** and that repeated Build-number taps **do not enable developer options**. Those are accepted observations, not steps to repeat. They rule out relying on the ordinary file-browser or Build-number-tapping workflows. The cause of the developer-options restriction (modified Settings, policy or another mechanism) is not established.

`test-keys` does not prove root, public platform signing keys, an unlocked bootloader, an engineering build or enabled ADB. `msm8953_32` suggests a 32-bit software target but is not a measured ABI list. The generic Android build ID is not a unique OEM firmware version.

### Public corroboration, not a verified unlock

An [XDA first-person SGMW investigation](https://xdaforums.com/t/hacking-wip-wuling-baojun-mg-sgmw-vehicles.4714034/) reports Android 8.1.0 on `qcom/msm8953_32`, build `OPM1.171019.026 test-keys`, and **the same failure to enable developer options by tapping Build number**. Its OEM software version is `E230R_SGMW_TICE_V02.21.RC04`; that is the forum author's unit, not an identified version of the user's unit.

The thread describes QingLink diagnostic HTTP pages on port 18080 (`/routetable`, `/connectstatus`, `/heartbeat`), consistent with the SDK categories found locally. They are not demonstrated shell or package-install endpoints. The forum's address `192.168.43.1` is not assumed to be the user's head unit, and no connection or port scan was made. The posts inspected through June 2026 did not provide a reproduced arbitrary-APK installation procedure; Autokit installation and USB-script approaches were discussed without a verified matching procedure.

The same thread warns that a recovery **Update MPU** operation formats `/data`. Recovery “Developer Mode” lists force-update operations; it is not evidence of the normal Android developer-options menu or a safe sideload route. No recovery, update, downgrade, random service password or cross-model USB script is recommended on this evidence.

This public report corroborates a platform family and symptom, not exact firmware identity or applicability of its procedures. The remaining useful targets are the actual head-unit Settings/vendor-management APKs and a matching OEM update package, inspected offline rather than flashed.

## Findings

Paths below are relative to `analysis/jadx/sources/`. JADX output approximates shipped code; the original whole-app export reported 25 decompilation errors. Focused REA method captures below returned complete Java representations without fallback, but do not recover native bodies or prove runtime behavior.

| Surface | Observed code | Meaning and boundary |
|---|---|---|
| QingLink system events | `com/qinggan/app/arielapp/capability/cast/vendor/SystemEventProxy.java:70–166` | Forwards named requests such as version queries and OTA operations to `SystemEventManager`. This is a command API, not a shell command-string executor. Factory-reset and upgrade operations also exist and were not invoked. |
| Generic broadcast relay | `com/qinggan/qinglink/api/BroadcastManager.java:187–205`; `stub/BroadcastStub.java:147–216` | Send methods enter native transport. The receiving stub turns normal messages into Android broadcasts with string extras; UUID messages go to registered listeners. Potentially useful only with a known matching receiver/action and permission policy on the actual HU. It does not itself start an activity, run a shell or install a package. |
| ADB status query | `com/qinggan/qinglink/api/md/SystemStatusManager.java:152–160`; `stub/md/SystemStatusStub.java:80–83` | `sendGetAdbConnectStatus()` forwards to native `md_systemstatus_send_get_adb_connect_status()`. No enable/disable parameter is present. The app callback in `ArielSystemManager.java:141–144` only logs the integer response. Its values were not assigned meanings in this investigation. |
| HU-role ADB status handler | `com/qinggan/qinglink/stub/hu/SystemStatusStub.java:25–133,190–192,231–234` | Starts a thread, executes `/system/bin/sh`, writes `/system/bin/testadb.sh`, reads a line, parses an integer and sends a native response. The script and actual HU service were not supplied. **Do not assume the query is side-effect-free:** the script contents/privileges are unknown. Shared HU code in a phone APK does not establish deployment or reachability on this vehicle. |
| ADB-named server helper | `com/qinggan/qinglink/QingLinkServiceBase.java:441` onward | `startADBServer()` executes the fixed local command `/system/bin/plink start-server` in a thread. It runs on the device executing that service; it is not evidence of remotely enabling the HU's `adbd`. No Java caller was found in the searched QingLink tree. The `plink` executable was not analyzed. |
| File download API | `com/qinggan/qinglink/api/FileTransferManager.java:77–99`; `stub/FileTransferStub.java:69–72` | Accepts two strings and a mode/count integer, then enters native `filetransfer_download_file`. It does not expose a Java package-install operation. The exact string semantics, transfer direction, destination restrictions and receiver permissions require native/receiver evidence. |
| Vehicle OTA transfer | `com/qinggan/app/arielapp/capability/upgrade/ota/OTAUtil.java:429–580,893–935`; `OTAManager.java:340–372` | Coordinates vendor update metadata and package transfer through system events, USB/Wi-Fi/P2P. Transport vocabulary includes `adb`, `ftp`, `local` and `socket`. The visible `adb` branch in `onUpdateInfo` returns after sending a negotiation response; it does not call `adb install`. This is not an established arbitrary-APK sideload channel. |
| Phone APK installer | `com/qinggan/app/arielapp/capability/upgrade/AppUpgradeManager.java:182–205` | `openAPKFile()` builds an `ACTION_VIEW` package-archive intent, checks the current device's install permission and starts an activity with its own context. In this phone app, that opens the phone installer, not a remote HU installer. |
| Phone app list on vehicle | `com/qinggan/app/arielapp/capability/cast/stable/StableLauncherSyncManager.java:109–167` | Synchronizes names, package names and Base64 icons. It is launcher metadata, not APK transfer or installation. |
| Install-named backend reports | `com/qinggan/mobile/tsp/manager/TspManager.java:2160–2174` | `reportAppInstallConfirmed/Rejected/Success/Failed` report OTA progress/status. Their names do not establish a package-install implementation. |

### Why the broadcast relay is a lead, not a solution

The important boundary is the receiving implementation. The bundled `BroadcastStub.onSendBroadcast()` can emit a normal Android broadcast or dispatch to registered UUID listeners. A matching vendor receiver might implement useful management functions, but this APK does not establish which such receivers exist on this HU, whether they are exported/permission-gated, or which payloads they accept. Broadcasting an install-looking action is not equivalent to launching Android's installer or obtaining package-install privileges. No action names or UUIDs were guessed or sent.

The relay is **not a remote `startActivity` API**. The HU-side `onSendBroadcast()` builds an `Intent`, sets only an action plus string extras, and calls `context.sendBroadcast(intent)` (`BroadcastStub.java:165–216`); it never calls `startActivity` and never attaches a file/content URI. The `startActivity` calls in `PateoSDKApi` target activities in the phone app itself (`PateoSDKApi.java:72–101`). `FileTransferManager` downloads files and exposes no install method. Therefore the inspected APK has no generic way to launch the HU's package installer or an arbitrary HU activity. A vendor-specific exported broadcast receiver could still exist on the HU, but it is not present in the phone APK and has not been observed.

### Mirroring touch injection (experimental)

The mirroring SDK has a phone-to-HU touch-injection API, but it is not a general remote-control channel:

- `com.qinggan.qinglink.api.md.TouchManager` exposes `sendInjectHIDClick(double,double)`, `sendInjectHIDLongClick`, `sendInjectHIDDown` and `sendInjectHIDUp`; the MD `TouchStub` passes these to native `md_touch_send_inject_hid_*` (`.../qinglink/api/md/TouchManager.java:100–178`; `.../stub/md/TouchStub.java:67–90`).
- `ArielCastTouchManager.sendInjectHIDClick` wraps the same call (`.../capability/cast/ArielCastTouchManager.java:106–113`).
- The concrete caller found is the virtual-click integration: `IntegrationCore` sends down/up when `onGetTouchPosition` fires (`.../minor/core/IntegrationCore.java:96–124`). No caller was found that navigates the HU's Settings or launches its package installer.
- The HU-role side has `hu_touch_inject_hid_click`/`down`/`up` native methods and `onInjectHIDClick` callbacks (`.../stub/hu/TouchStub.java`), showing the receiver boundary is native and unobserved. Direction and acceptance for a normal mirroring session are not proven by the phone APK.

A debug-only manual probe was added: `app/src/debug/java/dev/wuling/essentials/CastControlActivity.java`, `CastTouchProbe.java`, and `CastProbeReceiver.java`; the Account page exposes **Cast control (debug)** only in debuggable builds. It sends one tap/long/down/up/swipe per press and does not automate navigation. The activity launches and its UI was verified on the phone; with no head unit connected, a probe broadcast returned `false` without crashing (`CastTouchProbe: tap (880.0,360.0) -> false`). **Live behavior while mirroring is still unverified**: test while parked, one action at a time, and do not use it to actuate vehicle controls.

If live injection does reach the HU system UI, the useful target is **DocumentsUI/package installer** (open a USB APK and confirm Install), not Build number. The Build-number gesture has already failed on this unit; touch injection can supply input, but it cannot recreate a Developer options dashboard the OEM removed. The injection channel may also disconnect when the cast/settings surface changes, so each navigation step must be verified by observation.

### Why OTA must not be treated as APK installation

The transfer and upgrade APIs include consequential operations, including local/network upgrades and factory reset. An arbitrary APK is not demonstrated to be a valid vehicle update package. The receiver's accepted formats, signatures, authorization and recovery behavior remain unknown. No firmware/package substitution, update trigger or reset was attempted. Using those paths as an unverified installer would risk the head unit rather than answer the installation question.

### OTA acquisition attempt (2026-10-29)

This section records an actual read-only metadata query, not a firmware download. The probe ran on the phone, using the signed-in SDK session; it did not run on the Android 8.1 head unit.

The relevant app chain is `TspOtaManager` → `TspManager.checkOTAVersion`/`checkOTAUpgrade` (`analysis/jadx/sources/com/qinggan/app/arielapp/capability/upgrade/tspota/TspOtaManager.java:189–425`; `.../mobile/tsp/service/QGOTAUpgradeService.java:30–47`). Endpoints:

- `POST /fota/upgrade/queryDeviceVersion`
- `POST /fota/upgrade/softwareUpgradeVersionSearch`
- `POST /fota/upgrade/confirmUpgrade` — not called
- `POST /fota/upgrade/queryUpgradeStatus` — not called

`OTACheckUpgradeReq` sends `vin`, `deviceId`, `deviceType="4"` and `applicationType="03"` (`BleProtocol.CMD_OPEN_TRUNK`) (`.../models/ota/OTACheckUpgradeReq.java:6–15`). Authentication is the SDK's `Authorization` token; the gateway was the configured production host.

**Device-ID correction:** the OTA code prefers the IPDA (head-unit) identifier from `GET /device/ipda/findByVehicleVin/{vin}` (`OTAUtil.java:173–204`; `QGBlueKeyService.java:138–139`), not the cached T-BOX pdsn. A first query using the cached pdsn returned HTTP 200 / `statusCode 500`, “Perangkat tidak memiliki informasi perangkat lunak yang sesuai” (no matching software information). Resolving the IPDA identifier first produced `version_statusCode 0` and the current IPDA version. The corrected result is the one below.

| Observed field | Result |
|---|---|
| IPDA device name | `ipda` |
| IPDA versionSoftware / versionHardware | `1` / `1` (as returned) |
| Current IPDA version | `2.3.9.20230807143456.rc1.user.202sr_CN202SR_202305301` |
| Version query | HTTP 200, `statusCode 0`, “请求成功.” |
| Upgrade search | HTTP 200, `statusCode 500`, “Tidak ada pembaruan dari server” (no update from server) |
| Package URL / check code | None returned |

`statusCode 500` is the app's normal **no-update** branch (`TspOtaManager.checkHasNewVersion` calls `onRspNoUpgrade()` for `"500"`), not a server failure in this context. **No OTA package or installation file is available through this account/service for this vehicle at this time.** There is no legitimate request in this API that downloads the current version when the server reports no update. The newer My WULING+ 3.2.x APKs on the phone were explicitly excluded by the user as incompatible and were not analyzed.

#### Download and integrity boundary

`DownloadModule` downloads `fullProfile`/`patchProfile` `fileUrl` values over HTTPS and stages them under `<external-cache-or-app-cache>/ota` (`.../upgrade/ota/DownloadModule.java:77–121,185–265`; `OTAUtil.java:264–320`). The URL comes from the authenticated metadata response; the package itself is not downloaded by the metadata probe.

- `DownloadModule` calls `AllowX509TrustManager.allowAllSSL()` (`DownloadModule.java:221–222`; `AllowX509TrustManager.java:42–70`), which installs global accept-all trust and hostname-verification defaults. The call occurs **after** `openConnection()` for that connection, so static order alone does not prove the already-created connection or the first request uses them. Unsafe global defaults are observed; a working MITM or successful altered-firmware acceptance was **not** demonstrated.
- `OTAUtil.checkDownloaded()` compares only each cached file's length with the metadata `swSize` (`OTAUtil.java:583–622`). No phone-side digest verification of `checkCode` was found in the inspected path. `checkCode` is copied into the receiver-facing OTA message for `adb`/`ftp` files (`OTAUtil.java:504–570`). Size equality is not content integrity.
- The receiver's verification of `checkCode`, package format, signatures and version policy is not present in the phone APK and remains **unknown**. The visible `adb` transport branch in `OTAUtil.MyListener.onUpdateInfo` only returns after a negotiation message; it is not `adb install` (`OTAUtil.java:893–935`).

#### Account ownership and the no-update result

The account used for this query is a **shared-key account**, not the original owner's Google-linked account. That does **not** appear to be the demonstrated cause of the no-update response, but server-side entitlement cannot be excluded from the phone APK.

Observed facts:

- The shared account successfully resolved the IPDA device and read its current software version (`version_statusCode 0`). A completely unbound/unauthorized account would not normally receive that record.
- The upgrade search returned the app's normal no-update branch (`statusCode 500`, “Tidak ada pembaruan dari server”), not an authentication or permission error.
- The OTA request contains only `vin`, the IPDA `deviceId`, `deviceType` and `applicationType`; it does not send an owner/shared relationship. The token is the only account identity the server sees.
- The client OTA path contains no `isCarOwner()` gate. `OTAUtil.isOwner` is the **Wi-Fi P2P group-owner** flag (`OTAUtil.java:803`), not account ownership. Owner checks found elsewhere in the app protect vehicle control/location features, not this OTA query.

The stronger explanation is that the backend has **no FOTA campaign** for this IPDA build/region; the matching `CN202SR` Android 10 update is described publicly as a USB MCU/SOC dealer update, not the phone FOTA flow. A shared account could still be blocked from *confirming/installing* an update by server policy even if it can read the version; that policy is not in the phone client.

To distinguish the two without rebinding: ask the original owner to check MyWuling+ for an update notification for the same VIN, or ask Wuling/dealer support whether this VIN has an open OTA/TSB campaign. If the owner sees an update and the shared account does not, account entitlement is the differentiator. Rebinding is not justified by the current evidence alone.

#### Injection conclusion

A modified OTA package would have to pass checks on the head-unit side that this investigation has not observed. Nothing here establishes that substituting an APK into the OTA payload would install it, and the OTA service currently offers no package to modify. Recovery “Update MPU” is a different, destructive path that formats `/data` according to the corroborating public report. **No substitution, injection, upgrade or reset was attempted.** Obtaining an official package for offline analysis would still not prove acceptance; that needs the matching HU receiver/firmware.

#### Read-only probe used

The debug-only receiver `app/src/debug/java/dev/wuling/essentials/OtaProbeReceiver.java` is guarded by `android.permission.DUMP`, uses the SDK's bundled gateway trust store, and writes only URLs, versions and check codes to `files/ota-metadata.json`. Trigger with:

```text
adb shell am broadcast -a dev.wuling.essentials.action.PROBE_OTA \
  -n dev.wuling.essentials/.OtaProbeReceiver
```

The retained result is `analysis/verification/hud-command/ota-metadata.json`. It records `downloads_started=false` and `vehicle_messages_sent=false`; no OTA downloader, `confirmUpgrade`, QingLink message or install was invoked. The probe is a development diagnostic, not a vehicle update feature. Its reported IPDA version (`2.3.9.20230807143456.rc1.user.202sr_CN202SR_202305301`) is the useful firmware-matching identifier from this run; PDSN/VIN were deliberately not written into this document.

## Developer options versus ordinary installation

Android developer options/USB debugging and ordinary user-approved APK installation are different mechanisms. **Conditionally**, if this head unit exposes a file manager or browser, a package installer and an allowed unknown-source installation setting, opening an APK locally may work without developer options. That combination has not been observed on this HU. A vendor policy may block it.

If both user installation and debugging are disabled, the remaining investigation needs the actual HU firmware/service implementation or an OEM-authorized service procedure. The phone APK alone is insufficient to promise an unlock. Repackaging the phone app or changing its signature does not automatically grant the HU's system privileges.

**RCE is not the next step.** Android 8.1 and its 2018 security patch are old, but that is not a finding of a specific exploitable vulnerability. The observed hidden settings page, diagnostic ports and QingLink broadcast surface are not authorization to attack the unit. Blind or weaponized exploitation on the vehicle risks bricking the head unit, damaging vehicle functions, voiding warranty and creating a safety hazard; it is not a supported way to install an APK. No exploit was attempted. Any vulnerability research should use an isolated bench unit with explicit authorization and coordinated disclosure, not the daily vehicle. The reversible, supported order is: hidden Native Settings (if present) → USB debugging; owner/dealer OTA or USB TSB update; dealer service if those fail.

On the actual unit, **Native Settings is reachable, but repeated Build-number taps do not expose Developer options**. That indicates the OEM Settings app most likely removed or hid the development dashboard/enabler rather than the gesture being mistimed. Do not treat Native Settings access as proof that USB debugging can be enabled, and do not brute-force engineering passwords. The remaining non-exploit routes are: launch the system DocumentsUI/Files app (Native Settings → Apps → show system apps, or Storage → USB → Explore) and install from a FAT32 USB drive; use the head-unit browser to open a locally served APK; or use an already-running ADB service if one is exposed (`adb connect` to a known port, not a scan). None is confirmed on this firmware. A dealer TSB USB update remains the official firmware path, not an APK sideload.

Installing the current phone-oriented Wuling Essentials APK on the HU is also a separate compatibility question, not a validated deployment target: Android version, ABI, permissions, Google/vendor dependencies and phone-to-HU transport roles may differ. Confirm which APK is intended before attempting installation.

## Evidence and verification

The connected REA Android MCP provider still reports an unset `REA_JADX_MCP_JAR`. As in the original investigation, the supported **REA 6.8.0 CLI** was used with a process-local JDK/JADX environment; no user/MCP configuration was changed. The existing headless bridge digest was checked: `6e5eacf500b64292bfb73c49797c1958f6ee44646e43e868039ae7feb573ff75` (0.7.1).

Actual invocation form:

```text
npx --yes rea-agents@6.8.0 inspect-android-method <original-apk> <class> <method> --format json
```

Six focused method inspections ran successfully against the pinned original APK. Full individual REA Evidence records are retained privately under `analysis/verification/hud-command/`:

| Record | Method | Evidence ID |
|---|---|---|
| `adb-status-manager.json` | `SystemStatusManager.sendGetAdbConnectStatus` | `ev_884215c82349e9523adbae4bf0164f82fe8e482af157990890cf9a90e2d27696` |
| `adb-status-native-boundary.json` | MD `SystemStatusStub.sendGetAdbConnectStatus` | `ev_21919f04c93cae7bbdeaf525746e70db6d027863d82b664fd2c7bc0d0ed714e4` |
| `plink-start-server.json` | `QingLinkServiceBase.startADBServer` | `ev_a77f216b710d3ea526e1e5dc1d7bd2681f283e89257e95a9e54a095a29a0579f` |
| `broadcast-receive.json` | `BroadcastStub.onSendBroadcast` | `ev_b8fae2a17d9df3b192b656bd9e2f4816ece0533d2001f4358f6355e91b63f61e` |
| `phone-apk-installer.json` | `AppUpgradeManager.openAPKFile` | `ev_8bfc1e6b0533a329a125cf2c507334c34fc705ef8afee97f487c28d19107b476` |
| `ota-update-info.json` | `SystemEventProxy.sendUpdateInfo` | `ev_77fe6525186b4ce4c701c8aca0319ae4b32f36c3281eef502f199fd1e5f84e7f` |

Searches covered relevant QingLink API/stub/transport code, app cast/upgrade/test code, TSP install-report methods, the original host and related integration namespaces. Searched terms included APK/package installation, ADB/developer settings, shell execution and send-command APIs. They do not establish absence from every library, dynamically loaded code or native binary. Separately, the debug-only OTA probe was built and installed over the existing app (preserving its session), exercised on the phone, and recorded the no-update result above; the four packaging regression tests also passed. That runtime probe is the only live test performed and it sent no vehicle message or OTA action.

## What is needed next

1. The supplied photo establishes Android 8.1.0 and generic platform/build identifiers; the TSP version query now supplies the IPDA software string above. Use that string, together with the vehicle model/year, to distinguish firmware variants. Another generic Android About photo is not needed.
2. No file manager is available and the standard developer-options gesture already failed. Do not repeat those steps or presume unknown-source installation is reachable. A disabled menu does not by itself establish whether an OEM-authorized service/debug transport exists.
3. The phone's FOTA service currently reports **no update** for this vehicle, so it provides neither a package URL nor a package to inspect. Do not try to force an older/foreign package through it. Use the head unit's own updater or an OEM/dealer USB update if one is available; request the update files for offline analysis, not for an unverified installation.
4. Inspect an obtainable copy of the matching QingLink/system-management/Settings APKs or official firmware, especially actual broadcast receivers, install services, `/system/bin/testadb.sh`, and relevant native transport. A matching phone-side SDK is not enough to authenticate those receiver details.
5. Only after a concrete path and its side effects are known should a narrowly scoped live test be proposed, while parked. No command-sender UI or APK-install button was added on the basis of unverified assumptions. A normal `adb tcpip` workflow already needs authorized ADB; it cannot bootstrap access when none is available.
