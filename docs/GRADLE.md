# Gradle migration and future core replacement

## What is standard now

This is an Android application project, not a Gradle task that delegates the application build to the old Python script.

| Component | Owner |
|---|---|
| Project/module model, source sets, variants | Gradle Kotlin DSL + Android Gradle Plugin |
| Kotlin/Java app compilation and debugger information | Kotlin Android plugin / AGP |
| App manifest merging, resource merging/linking, generated R classes | AGP |
| Kotlin runtime resolution and application D8 | Gradle dependencies / AGP |
| Exceptional binary SDK preparation and APK integration | Included `build-logic` convention plugin + `tools/vendor_sdk.py` |
| Final APK location, variant metadata and installation | AGP artifact pipeline / `installDebug` |

Pinned versions: Gradle **8.13**, AGP **8.13.2**, Kotlin **2.3.10**. JDK 17+ is required; verification used JDK 21.0.7. The app preserves minSdk 24, targetSdk/compileSdk 33 and JVM bytecode target 1.8. Build-tools 36.0.0 are configured explicitly.

`tools/build.py` was removed. No standalone Kotlin compiler is used to build the app. Python remains necessary for the local, pinned vendor extraction/verification step.

## Project layout

```text
settings.gradle.kts
build.gradle.kts
gradle.properties
gradlew / gradlew.bat / gradle/wrapper/
app/
  build.gradle.kts
  src/main/AndroidManifest.xml
  src/main/java/dev/wuling/essentials/
  src/main/java/dev/wuling/essentials/aa/
  src/main/res/drawable/ic_aa_bridge.xml
  src/main/res/values/strings.xml
build-logic/
  src/main/kotlin/wuling.vendor-sdk.gradle.kts
  src/main/kotlin/dev/wuling/buildlogic/
tools/
  vendor_sdk.py
  java/DexExtract.java
  tests/test_vendor_sdk.py
vendor-sdk/build/prepared/   # generated, private, ignored
```

The manifest no longer owns package/version/minSdk/debuggable/native-extraction settings. The namespace, application ID, versions, SDK levels, build type and JNI packaging are configured in the app DSL. The label is a real app-owned `essentials_app_name` resource, independently added without reallocating vendor IDs.

Open the repository root in Android Studio, sync, select **app / debug**, and build/run normally. SDK resources are generated on the first build; an initial sync alone does not extract the private SDK. The app's source is available to normal IDE tooling; the retained vendor DEX is not a source/JAR dependency and is still investigated using the existing JADX/REA evidence.

The public final APK artifact and AGP APK-listing redirect are wired for IDE deployment. Gradle `installDebug` was exercised directly; the Android Studio GUI Run action itself was not driven during verification.

## Local prerequisites

Keep these local and out of Git:

1. **Locked** `mywuling_original.apk` (My WULING+ `3.1.4`, `com.yonyou.cip.sgmw`), SHA-256 `132c0e5069facec7f7e34008b71ffcaffadd95a3ecd49f92a3e5ecf99c643fc3` (or pass `-Pwuling.sourceApk=/path/to/apk`). **Version `3.1.4` is strictly locked — newer versions of My WULING+ are currently broken/incompatible.** Not needed if running APK-free unit tests with `-Pwuling.noVendorSdk=true`.
2. `tools/debug.keystore`, alias `wuling-debug` (conventional debug password `android`). On a fresh clone, the build automatically generates a new local debug keystore via `tools/vendor_sdk.py init-keystore`; if upgrading an already-installed phone build, restore your existing private `tools/debug.keystore` instead so the signing identity stays compatible.
3. Optional Android Auto TLS assets in `app/src/main/assets/aa/headunit.{crt,key}` (see [PROVENANCE.md](../app/src/main/assets/aa/PROVENANCE.md)).
4. Android SDK platform 33/build-tools 36.0.0. Configure `ANDROID_HOME`, or use the ignored `local.properties` produced by Android Studio.
5. Python 3.10+ and a JDK. A global Gradle or standalone Kotlin installation is unnecessary.

The standard generated wrapper has the official Gradle distribution SHA-256 pinned. Maven dependencies and the separately hash-pinned Apktool/dexlib2 tools are downloaded on the first online build. Caches are ignored. Gradle's `--offline` flag is forwarded to the vendor preparation CLI, so missing extraction tools fail instead of triggering an independent download.

## Build and install

```sh
./gradlew :app:assembleDebug
./gradlew --offline :app:assembleDebug
./gradlew :app:testDebugUnitTest -Pwuling.noVendorSdk=true   # CI / APK-free unit tests
./gradlew :app:assembleDebug -Pwuling.sourceApk=/path/to/mywuling_original.apk
ANDROID_SERIAL=<your-adb-serial> ./gradlew :app:installDebug
python3 -m unittest discover -s tools/tests -v
```

Use `ANDROID_SERIAL` when multiple devices or duplicate wireless transports are connected. Without selection, AGP may install on multiple compatible devices.

The complete deliverable is at the normal location:

```text
app/build/outputs/apk/debug/app-debug.apk
app/build/outputs/apk/debug/app-debug.manifest.json
app/build/outputs/apk/debug/output-metadata.json
```

**That APK includes the vendor DEX.** AGP automatically relocates its pre-transform package to `app/build/intermediates/apk/debug/packageDebug/`. There is no extra canonical-copy/export task and no manual post-build command required.

The prepared SDK has declared APK/tool inputs and generated resource/asset/JNI outputs. Android consumers depend on the generator, with an explicit `preBuild` dependency for the stable-ID file passed as an aapt2 argument. Ordinary app-source changes do not invalidate SDK extraction. `clean` removes generated app/root/vendor outputs, not the source APK, signing key or tool downloads.

## Why the vendor exception still exists

The supplied artifact is a shipped APK, not a published SDK AAR. Its retained classes already contain DEX instructions referencing concrete resource IDs and its own dependency classes. Treating those bytes as a conventional library without addressing their IDs/dependencies would be incorrect.

The convention plugin performs two bounded operations:

1. **`prepareVendorSdk`** verifies the input hash, decodes resources, filters the original host and old Kotlin runtime, retains assets/JNI/classloader resources, and writes `stable-ids.txt` plus a provenance report. It compiles the small Java DEX-extraction helper and independently validates the prepared resource map with aapt2; it does not compile application sources or produce the final app resource package.
2. **`packageVendorSdkDebug`** is a public `SingleArtifact.APK` transformation using `toTransformMany` / `ArtifactTransformationRequest.submit`. It consumes AGP's real APK, appends the retained vendor DEX after the application DEX, preserves root resources with explicit conflict policies, aligns/signs with the existing development key, verifies the final APK and emits a sidecar report. AGP retains the output filenames and variant/install metadata.

`assembleDebug` depends on that final transformation. `installDebug` and the final APK provider consume the same transformed artifact. This is not an `assemble.finalizedBy` repack that leaves the IDE deploying an incomplete APK.

### Resource and dependency constraints

- All **10,168 vendor numeric IDs** are retained. Two new app resources (`ic_aa_bridge`, `essentials_app_name`) are present in the `0.5.0` build.
- Modern aapt2 rejects 14 historical generated drawable names containing `$`. Preparation renames them and their XML references while retaining numeric IDs; exact changes are recorded. This is a known integration constraint, not a claim that resource entry names are byte-identical.
- The SDK's 52 native files and 260 assets are verified byte-for-byte. Its APK-root resources (properties, public-suffix data, service descriptors and similar classloader inputs) are also retained with explicit ownership decisions.
- Current Gradle/Kotlin metadata wins over obsolete Kotlin metadata, including seven differing `.kotlin_builtins` resources. Service-provider files are merged rather than discarding a provider list.
- Version 0.5.0 removed Shizuku and AIDL generation (`androidx.annotation:annotation:1.7.1` is `compileOnly`, avoiding duplicate annotation definitions at runtime).
- `DexExtract` additionally installs exactly **ten** mode-gated Android Auto Stream-0 hooks (`aa_cast_hooks=10`) into the pinned SDK and fails preparation if the count differs; original method bodies remain reachable when phone-screen sharing mode is selected. New AA/display logic lives cleanly in `dev.wuling.essentials.aa.*` Kotlin classes, not in DEX instruction bodies.
- When `-Pwuling.noVendorSdk=true` is passed (used by GitHub Actions CI and APK-free host contributors), `GenerateVendorStubResTask` supplies empty stub names for the vendor styles/XML files referenced in `AndroidManifest.xml` so `:app:testDebugUnitTest` runs cleanly without the proprietary APK, while `assembleDebug`/`installDebug`/`packageDebug`/`bundleDebug` fail fast.
- The binary SDK already supplies JetBrains/IntelliJ annotation classes. The convention plugin excludes `org.jetbrains:annotations` only from the app variant's runtime configuration, keeping it available for normal compilation. The SDK owns those runtime definitions for now; duplicate classes are rejected instead of arbitrarily dropped.
- Other SDK-bundled AndroidX/dependency classes remain opaque to Gradle's ordinary dependency graph. Adding a conflicting Jetpack dependency can fail the final class-uniqueness check. Resolve ownership/version compatibility deliberately; do not exclude new libraries blindly or silently keep whichever definition appears first.
- No fake compile-only SDK, decompiler-output recompilation, certificate impersonation or protocol bypass was introduced.

### Supported build surface

This migration preserves the existing **development-signed debug APK**. Release variants are deliberately disabled. A public `SingleArtifact.BUNDLE` guard relocates the unintegrated bundle to intermediates and rejects the final artifact, so no signed-but-incomplete public AAB is offered as a deliverable. Do not publish a debug-key-signed release or a bundle missing vendor code. Publishing needs production signing, appropriate rights and verified code integration for the chosen format. A source/AAR core is the recommended eventual simplification; a separately implemented and verified bundle integration is another technical possibility, not implemented in this APK-only migration.

Native ZIP placement is now checked at 16 KiB alignment. **This does not change ELF LOAD/RELRO alignment or hard-coded native page assumptions.** The known vendor-library 16 KiB compatibility problem remains. Existing Java-8/platform-API deprecation warnings are visible; the migration does not suppress them or opportunistically rewrite working UI behavior.

## Preparing to replace the vendor core (clean-room roadmap)

See [ROADMAP.md](../ROADMAP.md) for the phased plan to replace all remaining vendored binary SDK components (Phase 1: clean-room QingLink Stream 0 projection transport; Phase 2: native Wuling IOV/TSP client; Phase 3: native BLE digital key protocol; Phase 4: complete vendor SDK removal & 16 KiB compliance).

Currently, host boundaries remain cleanly isolated:

- `SdkBridge.java`: vendor initialization, host/lifecycle callbacks, account handoff, mirroring, key state and guarded BLE commands.
- `IovClient.kt`: account/vehicle/capability guards and the SDK-owned IOV/engine entrypoints.
- `AccountClient.java`: already-independent normal Wuling HTTPS login and token-envelope mapping.
- `MainActivity.kt`: native UI. It still interprets SDK state numbers; it is **not yet a fully vendor-neutral domain layer**.
- `tools/java/DexExtract.java`: the isolated binary extraction/compatibility transformations, not the future home of new application logic.

A sensible later cutover is feature-by-feature:

1. Choose a concrete intermittent bug and capture its actual state transition/protocol evidence. Do not replace a symptom with a fabricated success, an unbounded retry or weakened authentication.
2. Introduce the typed domain contract for that feature, separating UI state from SDK numeric codes. Kotlin is the default for the replacement code; use Java only where interoperability makes it simpler.
3. Implement the real transport/service behind that contract, with behavioral tests for timeouts, transitions, identity, errors and authorization. Remove the corresponding vendor implementation only when the new path is exercised end-to-end; the duplicate-class guard should stay strict.
4. Preserve the installed package/signer and understand key/keystore migration before changing provisioning. A fresh RSA identity is not interchangeable with an already provisioned vehicle key.
5. Once the last dependent feature is replaced, remove the binary SDK, its resource-ID constraints and APK transform entirely. The app module and normal AGP build remain.

The currently corrected BLE mapping is **0 = lock / 1 = unlock**, grounded in the user's vehicle observation, not the original demo labels. Keep exact vehicle/key matching and authenticated-state checks. IOV remote ownership/capability/binding checks and actual SDK-required PIN gates must not be weakened. The complete independent BLE handshake and mirroring/native core are not yet reconstructed; existing [findings](FINDINGS.md) bound what is known. Any real vehicle actuation requires explicit point-of-action approval; migration verification sends no vehicle commands.
