# Google login: recovered protocol and current normal-login decision

## Current app: 0.3.0-debug

The user reports that **normal Wuling login works but Google login does not**. The exact Google error/status was not captured, so an OAuth-registration problem must not be presented as a confirmed diagnosis.

The redesigned app therefore uses the already-approved **normal Wuling account login only**:

- The non-working Google button, `GoogleLogin.kt` helper and unused `AccountClient.loginGoogle` exchanges were removed.
- Google Sign-In's `SignInHubActivity` and `RevocationBoundService` declarations were removed from the new manifest.
- Generic Google Play-services metadata and `GoogleApiActivity` remain because the retained SDK's other dependencies may use them. This is not a Google sign-in entrypoint.
- The account HTTP adapter, response mapping and SDK session handoff for normal login are unchanged.
- No global Google account, Google Play-services setting, account linkage or existing Wuling session was reset.

The normal-login form was opened and cancelled on the user's Samsung after installing 0.2.0, without entering credentials or submitting a request. The existing signed-in session remained loaded. See [VERIFICATION.md](VERIFICATION.md).

## Original APK findings retained for reference

Source: `mywuling_original.apk` (My WULING+ `3.1.4`), SHA-256
`132c0e5069facec7f7e34008b71ffcaffadd95a3ecd49f92a3e5ecf99c643fc3`.

Relevant original source:

- `analysis/jadx/sources/com/yonyou/cip/sgmw/newapp/ui/login/LoginActivity.java:133–135`: Google options are built with `DEFAULT_SIGN_IN`, `requestEmail()`, `requestId()`, `requestIdToken(...)` and `requestProfile()`.
- `LoginActivity.java:277–295`: the host starts the native Google flow using request code 17, extracts Google ID/email/ID token, and submits them to `loginThird`.
- `LoginActivity.java:363–374`: constructs the third-party backend exchange.
- `analysis/jadx/sources/com/yonyou/cip/sgmw/app/utils/Constants.java:111`: recovered public server/Web client ID.

The original public token audience is:

```text
59866726421-i9v548t3fkb6rjto832d0lj170egd9l2.apps.googleusercontent.com
```

This is **public OAuth configuration**, not a secret, signing key or permission to impersonate the original application.

The original backend request is:

```text
GET https://app.wuling.co.id/api/dearccCustomer/v1/thirdPartyLogin
    ?deviceId=<Google account ID>
    &deviceType=1
    &loginType=0
    &email=<Google email>
    &token=<genuine Google ID token>
    &version=<host app version>
```

It uses the same original version/language/WindowsMessage headers and nested response envelope as password login. Successful responses carry `btAccessToken` and `btRefreshToken`; these are mapped to the SDK's `accessToken` and `refreshToken` fields. See [AUTHENTICATION.md](AUTHENTICATION.md#37-google-third-party-login) for the original trace and envelope.

The original service puts the ID token in the HTTPS query string. It is a bearer credential and must not appear in logs, screenshots, analytics, exception messages or copied example URLs. No live Google ID token was acquired or exchanged during development.

## Why copying the client ID is insufficient

A new Android package and development certificate do not inherit the original app's Android OAuth registration. A working Google flow may require the OAuth owner to register the replacement's package/certificate and the backend to accept the token audience:

- Package: `dev.wuling.essentials`.
- Development certificate SHA-1: `<local-debug-keystore-sha1>`.
- The Android client registration and server/Web token audience are different pieces of OAuth configuration.

The Google Cloud project's actual client registrations are not present in the APK. Error 10 (`DEVELOPER_ERROR`) can indicate configuration issues, but **that code was not observed on the user's phone**. Other failures, backend policy and account linking remain possible. An OEM-controlled registration cannot be repaired by substituting an arbitrary client ID or reusing a public audience alone.

Any future restoration must obtain a genuine Google token through the supported Google flow and submit it to the real backend. No forged token, certificate bypass, borrowed application identity or empty-token fallback is acceptable. Normal login is the chosen current solution, not a simulated Google success.

## Historical 0.1.0 emulator observations

The earlier build compiled a genuine native Google flow and backend adapter. Its initial manifest used `android:resource` for `com.google.android.gms.version`, passing the resource ID instead of its integer value and causing `GooglePlayServicesIncorrectManifestValueException`. Changing it to:

```xml
<meta-data android:name="com.google.android.gms.version"
    android:value="@integer/google_play_services_version" />
```

allowed the native Google UI to open in the offline ARM Android 9 emulator. Google reported no network. Cancellation returned to the host's normal-login option, and that option opened the normal form. This proved entry/cancellation behavior, **not successful OAuth token issuance or backend acceptance**.

Historical UI evidence is retained under `analysis/verification/` (`google-metadata-fixed.xml`, `google-offline-return.xml`, `final-normal-fallback.xml`). Focused original-method evidence is `analysis/evidence/google-init.json`; the initial REA bundle is `analysis/evidence/rea-artifact-bundle.json`. Those observations describe the earlier build, not a Google feature in 0.2.0.
