# Authentication: original My Wuling flows and independent `AccountClient`

Current app: **0.3.0, normal Wuling login only**. The user reports normal login
working and Google login failing. No real credentials or authenticated login
requests were handled by the assistant. The initial anonymous GET returned a
rejected request (`resultCode: 900`). See [VERIFICATION.md](VERIFICATION.md) for
the separate source-derived, user-reported and exercised observations.
The recovered protocol below is traced from the JADX output of
`mywuling_original.apk` (My WULING+ `3.1.4`)
(SHA-256 `132c0e5069facec7f7e34008b71ffcaffadd95a3ecd49f92a3e5ecf99c643fc3`).

## 1. Decision

The new app uses the original host's **password** exchange, not the embedded
PATEO SDK's native account call:

```
GET https://app.wuling.co.id/api/dearccCustomer/v1/appUserLogin
    ?email=<account>
    &password=<password>
    &deviceId=<uuid>
    &deviceType=0
```

The password response contains the PATEO `btAccessToken` / `btRefreshToken` pair.
The new app maps them to the eight fields read by
`PateoUserInfoApi.setUserInfo(String)` and hands the JSON to the SDK bridge.
The original Google exchange is retained as a forensic finding in §3.7, but is
not exposed or implemented in the 0.2 host.

This was chosen because the SDK's native account API is a different authentication
product, described in §6. It is not a drop-in replacement for the host's
email/password account login, and its password path has a credential-logging defect.

`app/src/main/java/dev/wuling/essentials/AccountClient.java` implements the password
exchange with `HttpsURLConnection` and platform `org.json`. It does not call or
modify the SDK. `SdkBridge.acceptAccount(json)` calls
`PateoUserInfoApi.setUserInfo(json)` reflectively after SDK startup.

## 2. Evidence map

| Finding | Source |
|---|---|
| Login endpoint, GET, query map | `analysis/jadx/sources/com/yonyou/cip/sgmw/newapp/ui/login/LoginService.java:18` |
| Third-party endpoint, GET, query map | `LoginService.java:32-34` |
| Retrofit type `BaseResponse<LoginInfoBean>` | `LoginService.java:19`; `LoginRepository.java:31-34` |
| Query parameter names and values | `.../ui/login/LoginActivity.java:266-275` |
| Google query parameter names and values | `LoginActivity.java:284-292, 363-374` |
| Trimming of account/password | `LoginActivity.java:270-271` |
| Response model `jwt` + `rData` | `.../ui/login/model/LoginInfoBean.java:11-23`, `:24-259` |
| Outer envelope success codes 1/200 | `.../common/utils/ErrorHandlerObserver.java:44-65` |
| Header construction | `.../common/factory/RetrofitFactory.java:52-62` |
| Empty JWT default | `com/blankj/utilcode/util/SPUtils.java:67-70`; `SPStaticUtils.java:25-27` |
| Base URL, timeouts, trust-all TLS | `RetrofitFactory.java:38, 88`; `.../common/ssl/SSLSocketClient.java:24-47` |
| Device ID derivation | `.../app/utils/Util.java:248-278` |
| PATEO user JSON construction | `LoginActivity.java:151-174`; `PateoUserInfo.java` |
| PATEO user JSON consumption | `com/qinggan/app/sdk/api/PateoUserInfoApi.java:30-80` |
| SDK native login / project key / logging | `com/qinggan/mobile/tsp/manager/TspManager.java:279, 435-466`; `QGAuthService.java:112-116`; `TspUtils.java:127-144` |
| SDK token logging | `com/qinggan/mobile/tsp/manager/TokenManager.java:290-304, 410` |
| Original password persisted in SharedPreferences | `LoginActivity.java:157-159` |

JADX reported 25 decompilation errors elsewhere in the APK. The login classes above
decompiled cleanly enough to read the wire contract; no live response was observed.

## 3. Original host login, step by step

### 3.1 Entry point

`com.yonyou.cip.sgmw.newapp.ui.login.LoginActivity` is the Wuling app login screen
(the embedded `com.qinggan...ui.login.LoginActivity` is the separate PATEO SDK SMS
screen). On the login button, it checks the privacy checkbox and non-empty fields,
then calls `signIn()` (`LoginActivity.java:220-226`, `:266-275`).

`signIn()` builds a `HashMap` and calls `LoginPresenter.getLogin(map)`. There is no
pre-hash, no encryption, and no request signature.

### 3.2 Request

```
GET https://app.wuling.co.id/api/dearccCustomer/v1/appUserLogin
```

Query parameters, in source order:

| Name | Value | Notes |
|---|---|---|
| `email` | `EditText` account, `.trim()` | Despite the name, the UI calls it email/account. |
| `password` | `EditText` password, `.trim()` | Plaintext in the query string. |
| `deviceId` | `Util.getDeviceID()` | UUID string, see §4. |
| `deviceType` | `"0"` | `"1"` is used only by the Google/Facebook third-party flow. |

The original uses OkHttp/Retrofit `@GET` with `@QueryMap`; values are URL-encoded
by Retrofit. `AccountClient` uses `URLEncoder.encode(..., "UTF-8")`, which encodes
the same reserved characters and uses `+` for spaces. The server must parse
`application/x-www-form-urlencoded` query semantics for that to be equivalent.

### 3.3 Headers

`RetrofitFactory.getInterceptorHeader()` adds these to every request
(`RetrofitFactory.java:52-62`):

| Header | Original value | New client |
|---|---|---|
| `Authorization` | `SPStaticUtils.getString("jwt")`; `SPUtils.getString(key)` defaults to `""`, so a fresh install sends an empty value. | Sends `Authorization: ` with an empty value. Never reuses a removed host's JWT. |
| `app_version` | `Util.getAppName()`; despite the name, this returns `PackageInfo.versionName`. | `PackageManager.getPackageInfo(...).versionName`, empty on failure. |
| `language` | Original selected language: `1 -> zh`, `3 -> en`, `5 -> id`, otherwise `""`. | Device `Locale` language when it is `zh`, `en`, or `id`, otherwise `""`. |
| `WindowsMessage` | `"2"` | `"2"`. |
| `Accept` | Not set explicitly. | `application/json`. |
| `Accept-Encoding` | OkHttp default (gzip, transparently decompressed). | `identity`, so the platform does not hand compressed bytes to the JSON parser. |

The new client deliberately does not send a package name, signature, or host
token. The original sent none of those beyond the empty `Authorization` value, but
the server may still enforce package identity outside the visible source. That is
listed as an unknown in §9.

### 3.4 Response envelope

Retrofit declares `Observable<BaseResponse<LoginInfoBean>>`
(`LoginService.java:19`). `ErrorHandlerObserver` unwraps `BaseResponse` and only
calls the presenter's success callback for outer `resultCode` `1` or `200`
(`ErrorHandlerObserver.java:44-65`). The presenter then receives `LoginInfoBean`,
whose `rData.resultCode` is checked again (`LoginActivity.java:147-151`).

Source-derived shape:

```json
{
  "resultCode": 200,
  "errMsg": "",
  "data": {
    "jwt": "<host account JWT>",
    "rData": {
      "resultCode": 200,
      "errMsg": "",
      "uid": "12345",
      "mobilePhone": "...",
      "avatar": "...",
      "userName": "...",
      "userSeq": "...",
      "nickName": "...",
      "userId": "...",
      "dealerCode": "...",
      "dealerName": "...",
      "btAccessToken": "<PATEO access token>",
      "btRefreshToken": "<PATEO refresh token>"
    }
  }
}
```

`LoginInfoBean.RDataBean` also contains `activationStatus`, `aid`, `email`, `isQC`,
`kickOut`, `name`, `passWord`, `quartersId`, `registerDate`, `telPhone`, `token`,
`userCode`, `username`. The PATEO mapping uses only the fields listed in §3.5.

The actual live JSON was not observed. The source proves the expected model and the
two result-code checks; it does not prove that the server currently emits every
field, that `uid` is numeric, or that tokens are always present. Gson also declares
`status` as an alternate name for outer `resultCode` and `errorMsg` as an alternate
for outer `errMsg` (`BaseResponse.java:13-20`), so `AccountClient` accepts those
spellings.

### 3.5 Success and failure rules

Source behavior:

1. HTTP transport success and outer `resultCode` in `{1, 200}` (`ErrorHandlerObserver`).
2. Outer envelope must contain non-null `data`; the original Retrofit type is
   `BaseResponse<LoginInfoBean>`, so a direct root object is not accepted.
3. Outer `data` must parse as `LoginInfoBean`.
4. Inner `rData` must exist.
5. Inner `rData.resultCode` must be `200` (`LoginActivity.java:150`).
6. On inner failure, `rData.errMsg` is shown (the host passes it through its
   internationalization helper, so it may be an `sgmw_i18n_*` key).
7. On outer failure, `BaseResponse.errMsg` is used.

`AccountClient` applies the same checks. It additionally rejects a response whose
`uid` is missing or not a valid Java `int`, because
`PateoUserInfoApi.setUserInfo` calls `Integer.parseInt(uid)` without a guard
(`PateoUserInfoApi.java:46-51`). It also rejects a successful account response when
either PATEO token is missing; see §7.

### 3.6 Password transformation

There is none beyond `.trim()`:

- No MD5/SHA/HMAC.
- No RSA/AES.
- No per-request signature.
- No body wrapping; the value is a query parameter.

The host's SDK has a separate signing scheme for PATEO TSP requests, but the Wuling
account endpoint does not use it. Do not confuse the two. The PATEO exchange in §5
is the only token exchange the account login performs.

### 3.7 Google third-party login

The host's Google flow is a sibling endpoint, not the password endpoint:

1. `signInGoogle()` requests a Google ID token:
   `GoogleSignInOptions.Builder(DEFAULT_SIGN_IN).requestEmail().requestId()
   .requestIdToken(Constants.googleLoginIdToken).requestProfile()`
   (`LoginActivity.java:132-134`).
2. On success, it reads `GoogleSignInAccount.getId()`, `.getEmail()`, and
   `.getIdToken()` (`LoginActivity.java:284-292`).
3. It calls `loginThird("0", email, googleId, idToken)`
   (`LoginActivity.java:291`).
4. `loginThird` builds
   (`LoginActivity.java:363-374`):

```
GET https://app.wuling.co.id/api/dearccCustomer/v1/thirdPartyLogin
    ?deviceId=<googleId>
    &deviceType=1
    &loginType=0
    &email=<googleEmail>
    &token=<googleIdToken>
    &version=<appVersionName>
```

The same empty `Authorization`, `app_version`, `language`, and
`WindowsMessage: 2` headers apply. Here `deviceId` is the Google account id, not
the hardware device UUID; `version` is the app's `versionName`. The response is the
same `BaseResponse<LoginInfoBean>` shape, and the same `rData.resultCode == 200`
and `btAccessToken`/`btRefreshToken` mapping apply. Facebook uses the same endpoint
with `loginType=1`, an empty email, and the Facebook access token as `token`
(`LoginActivity.java:359`); Facebook is out of scope here.

The Google ID token is a bearer credential sent in the original protocol's query
string. The earlier host implementation required a genuine non-empty token.
After the user reported Google login failing, its entrypoint and unused adapter
were removed in 0.2. Normal Wuling password login is the approved current path.
See [GOOGLE_LOGIN.md](GOOGLE_LOGIN.md) for historical evidence and OAuth limits.

## 4. Device ID

`Util.getDeviceID()` (`Util.java:248-278`):

1. Read `device_id` from the host's common SharedPreferences.
2. If present, parse it as a `UUID`.
3. Else read `Settings.Secure.ANDROID_ID`.
4. If non-empty and not the old broken value `9774d56d682e549c`, compute
   `UUID.nameUUIDFromBytes(androidId.getBytes(UTF_8))` (a name-based UUID, not a
   hash exposed directly).
5. Else, if `READ_PHONE_STATE` is granted, derive a UUID from `TelephonyManager`
   device ID; otherwise a random UUID.
6. Persist the resulting string under `device_id` with `apply()`.

`AccountClient.deviceId()` reproduces steps 1-4 and 6 without requesting
telephony permission: stored value, otherwise ANDROID_ID-derived UUID, otherwise
random UUID, persisted in `wuling_essentials_account` / `device_id`.

Consequences for migration:

- Android 8+ scopes `ANDROID_ID` to the app signing key, user, and device. A new
  package/signing key normally sees a different `ANDROID_ID`, so the new app's
  `deviceId` will not equal the old host's `deviceId` even on the same phone.
- The old host's `device_id` preference is in another package and is not readable
  without shared UID/root. Do not attempt to import it.
- The server may use `deviceId` for device binding, session limits, or risk
  checks. A changed value is an authentication-migration risk, not just telemetry.

## 5. PATEO exchange

After either account endpoint succeeds, the host builds
`com.yonyou...PateoUserInfo`:

```
uid          <- rData.uid
nickName     <- rData.nickName
userName     <- rData.userName
mobilePhone  <- rData.mobilePhone
avatar       <- rData.avatar
userSeq      <- rData.userSeq
accessToken  <- rData.btAccessToken
refreshToken <- rData.btRefreshToken
```

It serializes that object with Gson and calls
`PateoUserInfoApi.setUserInfo(json)` (`LoginActivity.java:165-174`). Gson omits
null fields by default, which matters for the token check in the SDK.

`PateoUserInfoApi.setUserInfo(String)` (`PateoUserInfoApi.java:30-86`):

1. Only runs when `ProcessUtil.isMatchedProcess(ArielApplication.getApp(), ...)`
   is true. The SDK must be initialized in the same process as the call.
2. Parses the JSON and requires `uid`; `Integer.parseInt(uid)` is unguarded.
3. Reads `mobilePhone`, `avatar`, `userName`, `userSeq`, `nickName` with
   `optString`.
4. If both `accessToken` and `refreshToken` keys are present, builds an
   `AuthLoginResponseItem` and calls
   `TokenManager.getInstance(app).setAndNotifyUpdateUserToken(...)`.
5. If the token keys are absent but `TokenManager` already has a token, it reuses
   the existing token instead.
6. Creates/updates `ArielApplication`'s `UserInfo` and posts
   `EventBusBean(Constants.LOGIN_EVENT, "1")`.
7. Logs the whole JSON at debug level via `PLogger.logD(TAG, "setUserInfo()
   userString=" + userString, ...)` (`PateoUserInfoApi.java:33`). That includes
   both tokens. The parent's plan to clear SDK log adapters before auth is
   required. `TokenManager` also logs access and refresh tokens
   (`TokenManager.java:293, 304, 410`).

The new split of responsibility is deliberate:

- `AccountClient` performs only the account HTTP exchange and returns the JSON.
- `SdkBridge.acceptAccount(json)` owns the reflective
  `PateoUserInfoApi.setUserInfo(json)` call and the SDK session.

`AccountClient` never calls `setUserInfo`, never stores the JSON, and never logs it.

## 6. Why the SDK's native account API was not used

The SDK contains a different account stack:

- `com.qinggan.mobile.tsp.manager.TspManager.requestUserLoginByVerificationCode`
  (`TspManager.java:435-442`) sends `loginType=3`, `loginId`, password/code,
  `deviceId`, `deviceType=0`, timestamp and SHA-256 sign to `/auth/userLogin`.
- `TspManager.requestUserLogin` (`TspManager.java:449-456`) sends `loginType=2`,
  `loginId`, password, timestamp and SHA-256 sign.
- The sign inputs are:
  - SMS: `loginId + code + "3" + deviceId + "0" + ts + PROJECTKEY`;
  - password: `loginId + password + "2" + ts + PROJECTKEY`;
  - WeChat variant: `openId + ... + "0" + ts + PROJECTKEY`.
  `TspUtils.sha` is plain SHA-256 hex, not HMAC (`TspUtils.java:127-144`).
- `PROJECTKEY` is a hardcoded shared secret in `TspManager.java:279` (value
  deliberately not reproduced here). The new code does not copy it.

Why this is not a drop-in replacement:

1. **Different credential type.** The production SDK login screen calls
   `requestUserLoginByVerificationCode` with a phone number and SMS code
   (`com/qinggan/app/arielapp/ui/login/LoginActivity.java:154`). The parent/user
   contract is account email + password, no OTP. Implementing the SDK SMS path
   would require a send-code flow that is not part of the traced host account
   endpoint.
2. **Different identity source.** The Wuling account endpoint returns both the
   host `jwt`/`userId` and the PATEO `btAccessToken`/`btRefreshToken`; the SDK
   native call returns only `AuthLoginResponseItem`. Replacing the exchange would
   change which system authenticates the user.
3. **Secret handling.** Reimplementing the SDK sign would require copying
   `PROJECTKEY` into new source. The task forbids hardcoding private keys. Calling
   the SDK reflectively hides the key but keeps the same coupling and still does
   not match the host account contract.
4. **Credential leakage in the SDK.** `TspManager` logs the full sign input for
   both password and SMS paths (`TspManager.java:451-456, 435-442`). For the
   password path that string contains the plaintext password; for the SMS path it
   contains the OTP. This is a real defect, not a decompiler artifact.
5. **Initialization and trust coupling.** `TspManager` needs the SDK's
   Retrofit/OkHttp stack and `ServiceManager`. `ServiceManager` selects its
   client from `MqttClientConfig.iNetwork` and has a trust-all client for the
   non-TLS-auth configuration (`ServiceManager.java:97-121`). That is more
   coupling and more attack surface than the host account exchanges.

Therefore the host account endpoints are the matching real path. If the product
later wants native SDK SMS login, that is a separate `sendCode` + `loginCode`
feature with its own endpoint/contract; it is not implemented here and must not be
faked with the password path.

## 7. `AccountClient` contract

```java
public interface Callback {
    void success(String userInfoJson);
    void failure(String message);
}

public static void login(Context context, String account, String password, Callback callback);
public static void login(Executor executor, Context context, String account,
                         String password, Callback callback);
```

- Both password-login overloads are asynchronous. The default path uses one private daemon
  single-thread executor, so two logins do not interleave. The overload lets the
  caller supply an executor (it must not be the main thread).
- `success`/`failure` are posted to the main `Looper`.
- Both overloads emit the same `success` JSON, with exactly:
  `uid`, `mobilePhone`, `avatar`, `userName`, `userSeq`, `nickName`,
  `accessToken`, `refreshToken`.
- `accessToken` is `rData.btAccessToken`; `refreshToken` is
  `rData.btRefreshToken`.
- `failure` messages are user-facing. Server `errMsg` is passed through; the host's
  `sgmw_i18n_*` keys are not resolved because the new app owns its resources.
  Network failures are generic and never include the request URL.
- The client performs:
  - 30 s connect timeout and 30 s read timeout (matching the host);
  - redirects disabled (a redirect would replay the password query elsewhere);
  - a 1 MiB response limit;
  - no request/response logging;
  - no credential persistence.
- The only persisted value is the device UUID in a private
  `SharedPreferences` file. It is an identifier, not a credential. The Google
  path does not persist the Google ID token.

Strictness choices:

- Missing/non-numeric `uid` is a failure; otherwise the SDK would throw
  `NumberFormatException`.
- Missing PATEO tokens is a failure. The new app has no prior SDK token to reuse,
  and `PateoUserInfoApi.setUserInfo` would either set empty tokens (if the keys
  were present) or leave the user without a PATEO session (if absent). A
  "success" callback that cannot establish the SDK session would be misleading.
  If a profile-only session is ever required, that needs an explicit contract
  change, not a silent fallback.
- A direct `LoginInfoBean` without the outer `BaseResponse` is rejected. The outer
  `resultCode`/`status` must be present and `1` or `200`, `data` must be a non-null
  object, and `rData` must be present. This prevents an undocumented auth success
  from being accepted. Unit tests should cover missing `resultCode`, missing
  `data`, and missing `rData` rejection.

## 8. Security, storage, and migration

### 8.1 Password and Google ID-token exposure

The original protocol puts the plaintext password in the URL query string. The
Google flow puts the Google ID token in the query string as `token`. HTTPS protects
the bytes in transit, but the URL can still appear in:

- server and reverse-proxy access logs;
- TLS-terminating load balancers;
- crash/network diagnostic captures;
- any debug proxy.

The original host makes this worse: it installs body-level logging interceptors
(`RetrofitFactory.java:91-103`) and `InterceptorBody` logs
`--> GET <full URL>` (`InterceptorBody.java:83-85`). That writes the password and
Google ID token to logcat. The Google success handler itself logs the ID token
(`LoginActivity.java:288`). The original also stores the email and password in
plaintext SharedPreferences (`LoginActivity.java:157-159`).

`AccountClient` does not log the URL, parameters, body, tokens, or Google ID token,
and does not persist the password. The protocol itself still exposes those query
values to the server-side logging surface. This is recorded as a residual risk; only
a server/protocol change (POST body or token exchange) removes it.

### 8.2 TLS

The original host disables certificate and hostname validation:
`SSLSocketClient.checkServerTrusted` is empty, `checkClientTrusted` is empty, and
the hostname verifier only compares the requested host string with the peer host
(`SSLSocketClient.java:24-47`). That accepts any certificate chain for the named
host. The SDK's `ServiceManager` also has a trust-all client for one network
configuration (`ServiceManager.java:97-121`).

`AccountClient` uses the platform default `HttpsURLConnection` trust store and
hostname verification. It does not install an `SSLSocketFactory`, `TrustManager`,
or `HostnameVerifier`. If `app.wuling.co.id` has an incomplete chain that the old
trust-all client masked, the new app will correctly fail until the chain is fixed.
That is an unknown live constraint, not a reason to weaken TLS.

### 8.3 What the new app should persist

- Do not store the account password. The parent's prefs are stated to contain only
  an SDK enable flag.
- Do not store the success JSON in plain prefs. It contains bearer/refresh tokens.
- Prefer keeping tokens in the SDK's `TokenManager`/in-memory session. If a
  persistent copy is unavoidable, use Android Keystore-backed AES-GCM (or an
  equivalent keystore-wrapped secret) and exclude it from auto-backup.
- Treat the `jwt`/`userId` in the response as host-account credentials too. The
  current `AccountClient` does not return them; they are not needed for the
  `PateoUserInfoApi` exchange. If a later feature needs Wuling account REST calls,
  add an explicit, separately documented contract rather than stuffing them into
  the user-info JSON.
- Disable or constrain `android:allowBackup` for token stores; auto-backup can
  move credentials to another device.

### 8.4 Migration

- A new package cannot read the old host's SharedPreferences (`email`, `password`,
  `jwt`, `btAccessToken`, `pateo_user`) without shared UID/root. Do not try.
- There is no safe credential migration: the old app stored a plaintext password,
  and the new app must not import it. Existing users sign in once.
- Device identity will normally change (see §4), so server-side device binding may
  treat the new app as a new device. This needs product/server confirmation if the
  account has device limits.
- PATEO tokens are issued per login. Do not copy old `btAccessToken` values into
  the new package; request fresh tokens through this exchange.
- The host's logout action clears the SDK user/token state through
  `PateoUserInfoApi.logout`. `AccountClient` holds no session state.

## 9. Live constraints that remain unknown

These cannot be resolved from the APK alone. The assistant was not given real
credentials or an authorized production login session. The user separately
confirmed normal login works on their phone; this does not establish every
account, device, server version or future policy:

1. Normal login is user-confirmed for their account, but a successful raw response
   was not captured. Other response variants remain unverified. `/thirdPartyLogin`
   was not contacted during development.
2. Trust-store acceptance on other Android versions/devices; the new client uses
   default platform trust, while the original host masked chain errors.
3. Future backend policy or version validation beyond the recovered headers.
   The source sends an empty `Authorization`, app version and language, with no
   package/attestation field. The user's successful normal login is evidence
   for the tested account/build, not a permanent server-side contract.
4. Whether `email` accepts only email addresses or also phone/usernames.
5. Whether `rData.uid` is always a decimal `int`, and whether
   `btAccessToken`/`btRefreshToken` are always present for every account state
   (unverified, no vehicle, expired password, newly linked Google account, etc.).
6. Exact error envelope for HTTP 4xx/5xx, WAF blocks, rate limits, captchas, and
   account lockout. `AccountClient` handles JSON `errMsg`/`message`/`error` and
   falls back to an HTTP status message.
7. Whether the server follows/strips redirects, and whether it accepts the
   `URLEncoder` `+` space convention for query values.
8. Whether the server's PATEO token refresh endpoint
   (`/auth/token` via SDK `TokenManager`) remains valid after this login, and what
   refresh lifetime applies. `AccountClient` does not implement refresh.
9. Whether server-side access logs retain the password or Google ID-token query
   parameters, and what retention/access controls apply. This is a protocol-level
   risk that the client cannot remove.
10. Whether the new app's package/signing identity triggers anti-abuse checks that
    the original host package did not.
11. Whether the live server accepts the Google ID token audience produced by the
    new app's Google client ID, and whether that client ID is registered for the
    server's expected audience. The APK contains the original
    `Constants.googleLoginIdToken` request configuration but not the Google Cloud
    project's current client registration.
12. Whether Google accounts that were never linked to a Wuling account are
    auto-created, rejected, or require an additional linking step. The host's
    `loginSuccess(..., isThird=true)` skips dealer fields and goes straight to the
    main screen, which suggests server-side handling, but that is not proof.
13. Whether `thirdPartyLogin` requires `email` for Google specifically, and
    whether an empty Google `email` is ever acceptable. `AccountClient` requires
    it; the original sends whatever Google returns, possibly null/empty.

## 10. Out of scope / not implemented

- No OTP/SMS `sendCode` + `loginCode` flow. The chosen contract is account
  password; the SDK's SMS flow is a separate product path (§6).
- No Google or Facebook third-party login in the current app. Their original
  `/thirdPartyLogin` protocol remains documented in §3.7; the non-working Google
  host implementation was removed after the user's physical-phone feedback.
- No password reset / proofreading code calls
  (`/api/customer/v1/proofreadingVerificationCode`, `/resetPassword`,
  `/resetPasswordLinks`).
- AccountClient does not independently implement token refresh, logout UI, or
  credential persistence; the SDK owns token refresh and the host provides logout.
- No authenticated login, credential-bearing probe or real credential use was performed.

## 11. Implementation file

`app/src/main/java/dev/wuling/essentials/AccountClient.java`

It compiles against `android.jar` plus platform `org.json`; it has no Gradle
library dependency and no reference to SDK classes. Kotlin `MainActivity` calls
the static Java methods directly, and `SdkBridge` owns the reflective SDK session
handoff. The current client implements password login only; the original Google
protocol and historical implementation observations remain in `GOOGLE_LOGIN.md`.
