# IOV, vehicle state and remote start

Status: source-derived integration. No live Wuling account, vehicle or production
request was used, and no remote command was sent during development. The target is
`mywuling_original.apk` (My WULING+ `3.1.4`)
(SHA-256 `132c0e5069facec7f7e34008b71ffcaffadd95a3ecd49f92a3e5ecf99c643fc3`).
Source references are relative to `analysis/jadx/sources/` unless noted otherwise.

## 1. Decision

IOV remains **SDK-owned**. The new host does not reconstruct the remote-control
protocol or call any `TspManager` vehicle-control method or control HTTP endpoint.
It opens the shipped SDK IOV screens and uses the SDK's own authentication,
capability checks, model branching, command callbacks and result display. The only
TSP-adjacent read is the static `TspManager.getmPdsn()` binding check; the only
status query is the SDK's `IovStatusManager.fetchVehicles()` read-only vehicle list
when the cached binding is not loaded yet.

`app/src/main/java/dev/wuling/essentials/IovClient.kt` exposes only:

```kotlin
object IovClient {
    fun open(activity: Activity)
    fun remoteStart(activity: Activity)
}
```

- `open(activity)` calls `PateoSDKApi.startVehiclePage(Context)` reflectively. That
  opens the SDK `MainActivity`, which replaces its content with `IovHomePage`
  (`com/qinggan/app/arielapp/ui/main/MainActivity.java:123-130`). This is the full
  authenticated IOV page: vehicle state, range/battery, doors, trunk, windows,
  climate, seat heating, charging reservations and supported remote controls.
- `remoteStart(activity)` mirrors the observable SDK preconditions, asks the user to
  confirm the **exact VIN** with a ventilation/parking warning, and then opens the
  SDK's `AirControlActivity` with the selected vehicle's `CarInfo`. It does **not**
  call `engineCtrl`, any TSP vehicle-control method, or any control endpoint from
  the new host. It only reads `TspManager.getmPdsn()` to confirm that a T-Box
  binding exists. The SDK's own engine control is the positive action that sends a
  command.
- The confirmation dialog re-checks the selected VIN and every guard when the user
  presses the positive button. If the selected vehicle changed while the dialog was
  open, the action is rejected; it is never silently retargeted.
- If the vehicle's `CarInfo`/T-Box binding has not been cached yet, the client asks
  `IovStatusManager.fetchVehicles()` for the read-only vehicle list and waits a
  bounded time. This is a status/vehicle-list query, not a remote-control command.
  If the binding still is not ready, it fails closed and offers the SDK IOV page
  instead of guessing a model or opening a screen that would exit.

No SDK activity is auto-driven and no engine function is auto-executed. The user
must press the SDK engine control after the confirmation. That preserves the SDK's
actual send/result semantics and prevents this host from claiming a start that was
never requested.

## 2. Observed remote-start call chain

```
original host ServiceFragment_v2
  -> PateoSDKApi.startVehiclePage(activity)
  -> com.qinggan.app.arielapp.ui.main.MainActivity
  -> IovHomePage + IovControlUI
  -> AirControlActivity (climate/engine screen, CarInfo extra)
  -> AirControlActivity.engineCtrl()
  -> IovControlManager.engineCtrl / engineCtrlLegacy / warmEngineCtrl /
     startAndWarmEngineCtrl
  -> GlobalVCtrlCallback -> RemoteIovControlProcessor.onProcessControl()
  -> TspManager.vhlCtrlEngine / vhlCtrlWarmCar / vhlCtrlWarmEngine /
     vhlCtrlStartAndWarmEngine
  -> VhlCtl payload -> sendVehicleCtrl()
```

Key anchors:

| Step | Source |
|---|---|
| Public SDK vehicle-page entry | `com/qinggan/app/sdk/api/PateoSDKApi.java:72-85` |
| SDK page loads IOV home | `com/qinggan/app/arielapp/ui/main/MainActivity.java:123-130` |
| IOV UI opens climate/engine screen for a `CarInfo` | `.../ui/slice/IovControlUI.java:1232-1246` |
| Engine button and model dispatch | `.../ui/iov/AirControlActivity.java:731-755` |
| Engine command registration and result UI | `.../ui/iov/AirControlActivity.java:105-166`, `:562-585`, `:801-828` |
| IOV manager construction and processors | `.../capability/iov/IovControlManager.java:55-63` |
| IOV command acceptance/access checks | `.../capability/iov/IovControlManager.java:263-310` |
| Remote processor preconditions | `.../capability/iov/RemoteIovControlProcessor.java:29-79` |
| Remote processor engine dispatch | `.../capability/iov/RemoteIovControlProcessor.java:83-125` |
| Engine TSP payloads | `com/qinggan/mobile/tsp/manager/TspManager.java:1451-1506` |
| IOV manager started by the SDK application | `com/qinggan/app/arielapp/ArielApplication.java:405` |
| SDK activity declarations | `analysis/jadx/resources/AndroidManifest.xml:691-706`, `:887-890` |

`IovControlManager.engineCtrl` etc. create an `IovControlCommand` (`cmd` values 3,
4, 17 or 18) and post it through the processor pipeline. The remote processor maps
the command to the TSP method; it does not expose a second public protocol.

## 3. Model-dependent engine modes

`AirControlActivity.engineCtrl()` is the authoritative model switch. The recovered
vehicle types and commands are:

| Vehicle condition | Branch | SDK command | Remote processor operation |
|---|---|---|---|
| `vehicleType == 79` or `119` (legacy warm car) | `engineCtrlLegacy(1, status)` | `CMD_CONTROL_ENGINE_LEGACY` (4) | start (`status=1`) -> `TspManager.vhlCtrlWarmCar`; off (`0`) -> `vhlCtrlEngine(false)` |
| `vehicleType == 120` or `146` (warm-engine support) and AC/seat heating active | `warmEngineCtrl(1, status)` | `CMD_CONTROL_WARM_ENGINE` (17) | `vhlCtrlWarmEngine(status==1)` |
| `vehicleType == 120` or `146` and no AC/seat heating active | `startAndWarmEngineCtrl(1, status)` | `CMD_CONTROL_START_AND_WARM_ENGINE` (18) | `vhlCtrlStartAndWarmEngine(status==1)` |
| Other vehicle types | `engineCtrl(1, status)` | `CMD_CONTROL_ENGINE` (3) | `vhlCtrlEngine(status==1)` |

`status` is `1` to start/enable and `0` to stop/disable. The engine button is an
on/off control, not a one-way start button. If the engine is already reported as
active, `AirControlActivity` computes `status=0`; a user can therefore stop as well
as start. It also handles some active-combination cases separately (for example,
engine plus seat heating turns seat heating off first) at
`.../ui/iov/AirControlActivity.java:731-742`.

The TSP methods construct `VhlCtl` payloads with control objective `17` for the
engine and `19` for warm-engine mode. `vhlCtrlWarmCar` combines objectives `12`
(remote AC mode `5`) and `17`. These details explain the recovered implementation;
the new host does not recreate those payloads.

“Supported” here means the SDK's recovered switch, not proof that every model,
firmware, market or account can use remote start. Backend vehicle configuration and
the SDK's vehicle/account checks remain authoritative. Unknown vehicle types fall
through to the SDK's default engine command; this is not a claim that all unknown
models support it.

## 4. Preconditions actually enforced by the SDK

`RemoteIovControlProcessor.checkStatus(cmd)` returns the following codes
(`.../RemoteIovControlProcessor.java:29-50`; labels in
`.../capability/iov/api/RemoteControlContract.java:5-24`):

| Code | Meaning | Condition |
|---|---|---|
| `0` | `STATUS_OK` | All checks passed |
| `1` | `STATUS_NO_NETWORK` | SDK `NetUtil.isNetworkConnected(context)` is false |
| `2` | `STATUS_NEED_LOGIN` | `ArielApplication.getUserInfo()` is null |
| `3` | `STATUS_NOT_SUPPORTED` | Not car owner, current vehicle exists, and `isHasRemote()` is false |
| `4` | `STATUS_NO_CAR` | `IovStatusManager.isIovUnavailable()` is true |
| `5` | `STATUS_CHECK_PIN` | Command is `0`, `1` or `2` and `BindTBoxInfo.needCheckPinAgain()` |
| `6` | `STATUS_REJECT` | Any IOV command is already processing |
| `7` | `STATUS_MUTEX_STATUS` | Window command while a status query is in progress |

`isIovUnavailable()` requires a current vehicle and a non-empty T-Box PDSN
(`.../capability/iov/IovStatusManager.java:401-407`). `AirControlActivity` separately
refuses to initialize without a user and a non-empty `TspManager.getmPdsn()`
(`.../ui/iov/AirControlActivity.java:360-380`).

`IovClient` reproduces the visible parts of these guards before offering the
confirmation: SDK ready, signed in, exact VIN present, network, no in-flight IOV
command, authorized current vehicle, and owner/delegated remote permission. It also
requires the cached `CarInfo` and PDSN before launching the engine screen. The SDK
repeats its checks when the engine control is pressed; the host cannot suppress or
replace them.

### PIN semantics

The recovered PIN gate is **not universal**:

- `RemoteIovControlProcessor.isNeedPin(cmd)` returns true only for commands `0`,
  `1`, `2` (door, trunk, window).
- Engine command `3`, legacy engine `4`, warm engine `17` and start-and-warm `18`
  are **not** in that PIN set.
- `IovControlUI.onProcessIovCtrl` also sends engine `cmd == 3` directly to
  `carAirCtrl()` and only records a pending control view for door/trunk/window
  (`.../ui/slice/IovControlUI.java:554-560`).
- The 30-minute `BindTBoxInfo.needCheckPinAgain()` window and
  `VerifyPinActivity`/`AddPinActivity` flow apply to that door/trunk/window path
  (`.../model/iov/BindTBoxInfo.java:140-143`, `.../ui/pin/VerifyPinActivity.java:100-109`).

Therefore this app does **not** claim that an engine start requires a PIN and does
not add a fake PIN prompt. Door/trunk/window controls inside the SDK retain their
real PIN behavior. No PIN, OAuth identity, account token or vehicle binding is
bypassed.

## 5. Credentials and prerequisites

Remote start needs all of the following, and the SDK may impose additional
vehicle-side conditions:

1. The embedded SDK initialized in this application (`PateoApplicationApi.onCreate`).
2. A genuine Wuling account session with PATEO access/refresh tokens accepted by
   `PateoUserInfoApi.setUserInfo`. See [AUTHENTICATION.md](AUTHENTICATION.md).
   Normal email/password login is the fallback when Google sign-in cannot complete;
   no identity is fabricated.
3. An authorized current vehicle and either owner status or delegated remote
   permission (`isHasRemote`).
4. A loaded T-Box binding/PDSN and an IOV service the SDK considers available.
5. Network connectivity and no other IOV command in flight.
6. A vehicle/model/configuration that supports the selected operation. The SDK's
   UI may show controls that the backend later rejects; that rejection is an
   outcome, not a successful start.

A new package and signing identity is a new installation. It does not inherit the
original app's private key, PIN state, account session or cached vehicle binding.
The user must sign in and provision/select the vehicle legitimately.

## 6. Results: submitted is not started

The SDK's `VCtrlCallback` reports distinct phases
(`.../capability/iov/VCtrlCallback.java`):

- `onAccept`: the SDK accepted the command for processing.
- `onSendSuccess(CarCtrlRespBean)`: the request was sent. `AirControlActivity`
  displays the “command sent” toast (`.../ui/iov/AirControlActivity.java:118-122`).
- `onSendFail(RestError)`: send failed.
- `onResult(VhlCtlResult)`: the backend returned a control result.
  `AirControlActivity.onEngineCtrlResult` interprets it and only then marks the
  engine state active if the result passes (`.../ui/iov/AirControlActivity.java:562-585`).
- `onTimeout`: no result arrived before the SDK timeout.
- `onCmdOver`: processing finished and the button loading state is cleared.

A separate EventBus `VehicleControlExitPushBean` with `exitReason == 60` triggers
`onRemoteCtrlComplete()` in `AirControlActivity` (`.../ui/iov/AirControlActivity.java:312-320`,
`:801-811`). The completion toast is based on the SDK's cached remote mode. It is a
backend/push completion indication, not a direct CAN-bus or physical-engine
measurement.

The SDK reads remote state from `RemoteVhlInfo.remoteStartStatus` and related fields
(`.../model/iov/RemoteVhlInfo.java:90-170`). This is service-reported state and may
lag, be cached, or disagree with the physical vehicle. Do not label a request as a
successful engine start merely because:
- `engineCtrl` returned,
- `onSendSuccess` displayed “command sent”,
- the loading indicator stopped, or
- the cloud last reported `remoteStartStatus == "1"`.

Verify physically: engine sound, instrument cluster, and fresh SDK state. If the
result is a timeout, failure, or contradictory state, treat the engine state as
unknown and check the vehicle directly. `IovClient` itself shows no “started”
message; it only opens the SDK screen after confirmation.

## 7. Other IOV functions preserved

The SDK page owns the general IOV feature set, including:

- vehicle status, battery/remaining charge, remaining and total mileage;
- door lock/unlock, trunk, windows/sunroof where the model supports them;
- remote climate cooling/warming, seat heating, engine/warm-engine control;
- charging reservation and power-supplement actions;
- Bluetooth near-control versus remote-control selection, chosen by the SDK from
  blue-key state (`IovControlManager.getIovControlType()`).

The new app does not replace those with local BLE implementations. Model and
configuration differences remain in the SDK. Unsupported original-host content
(dealer directory, manuals, web reports, charging maps) is outside this IOV client
and is reported by the host bridge rather than pretended to work.

## 8. Safety requirements and testing boundary

Remote engine start can start an engine while nobody is beside the vehicle:

- Use it only for a vehicle parked in a safe, well-ventilated area, away from
  enclosed garages, buildings, people, animals and flammable material. Engine exhaust
  can cause carbon-monoxide poisoning.
- Confirm the vehicle is securely parked, in the intended gear/park state, and that
  starting cannot move it or injure anyone. Keep the physical key available.
- Do not use remote start as an emergency, recovery or “vehicle is safe” signal.
  A failed or timed-out request leaves the engine state unknown.
- Do not switch vehicles while the SDK engine screen is open; the SDK command path
  uses the account's current PDSN. Confirm the VIN again before pressing the engine
  control.
- Follow local law and the vehicle owner's instructions. Do not leave children or
  animals unattended in a vehicle relying on remote climate/engine behavior.

Development and verification boundary:

- No live account, phone, vehicle or production API was used. The isolated
  `emulator-5580` ARM Android 9 image had networking disabled.
- No engine start, lock, unlock or other actuation was performed, and no result in
  this document is a runtime success claim.
- Static analysis cannot prove changed-package/certificate compatibility, T-Box
  acceptance, model support, PIN behavior on a specific vehicle, or head-unit
  behavior. Those require an authorized real-device test.

## 9. Integration requirements and residual unknowns

The packaging build must preserve the SDK activity declarations, themes and
resources used by:

- `com.qinggan.app.arielapp.ui.main.MainActivity`;
- `com.qinggan.app.arielapp.ui.iov.AirControlActivity`.

If `AirControlActivity` is missing from the merged manifest, `IovClient` reports an
explicit “engine screen is not registered” error instead of pretending to start.
The SDK must be initialized and signed in before either entry point is used. The
SDK's own activity lifecycle must also be marked loaded
(`PateoMainInApi.onActivityCreate` sets `ArielApplication.isLoaded`); otherwise
`BaseActivity` redirects the SDK screens to its splash and finishes. `IovClient`
checks this and reports “SDK screen lifecycle is not ready” rather than opening a
screen that would immediately exit. Reflection/linkage failures while loading the
binding or cached vehicle record are reported immediately with the failing stage;
the client does not retry an SDK exception or disguise it as a slow network load.

Residual unknowns:

- exact vehicle types, firmware and market combinations that expose remote start;
- whether the Wuling backend accepts a session created by the new package/certificate;
- whether the T-Box/vehicle binding can be provisioned for this installation;
- actual PIN prompts and their timing on a physical vehicle;
- exact cloud/CAN propagation delays and disagreement between `remoteStartStatus`
  and the physical engine;
- the complete TSP/native protocol (deliberately not reconstructed here).

## 10. Source index

- `com/qinggan/app/sdk/api/PateoSDKApi.java:72-85` — SDK vehicle page.
- `com/qinggan/app/arielapp/ui/main/MainActivity.java:79-130` — IOV home page.
- `com/qinggan/app/arielapp/ui/slice/IovControlUI.java:554-560,636-655,1232-1246` — IOV controls, PIN handoff, climate/engine launch.
- `com/qinggan/app/arielapp/ui/iov/AirControlActivity.java:105-166,312-320,360-380,562-585,731-755,801-828` — engine UI, guards, callbacks, model dispatch, completion.
- `com/qinggan/app/arielapp/capability/iov/IovControlManager.java:55-63,151-188,263-310` — processors, command creation, access checks.
- `com/qinggan/app/arielapp/capability/iov/RemoteIovControlProcessor.java:20-50,83-125` — PIN set, precondition codes, TSP dispatch.
- `com/qinggan/app/arielapp/capability/iov/VCtrlCallback.java` — result contract.
- `com/qinggan/app/arielapp/capability/iov/GlobalVCtrlCallback.java` — callback fan-out.
- `com/qinggan/app/arielapp/capability/iov/IovStatusManager.java:401-407,488-500` — availability and cached `CarInfo`.
- `com/qinggan/app/arielapp/model/iov/BindTBoxInfo.java:140-143,183-202` — PIN window and PIN query.
- `com/qinggan/app/arielapp/capability/iov/contract/IovCtrlConfig.java:8-14` — legacy/warm vehicle types.
- `com/qinggan/mobile/tsp/manager/TspManager.java:1051-1072,1451-1506` — observed TSP engine payloads.
- `com/qinggan/mobile/tsp/models/device/WlynRemoteCtlStatusBean.java` and
  `com/qinggan/app/arielapp/model/iov/RemoteVhlInfo.java` — remote status fields.
- `analysis/jadx/resources/AndroidManifest.xml:691-706,887-890` — SDK activity declarations.
