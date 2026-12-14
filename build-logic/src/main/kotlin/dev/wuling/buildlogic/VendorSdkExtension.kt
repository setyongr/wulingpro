package dev.wuling.buildlogic

import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property

/**
 * Configuration for the retained PATEO/QingLink vendor SDK.
 *
 * The convention plugin has usable defaults for every property, so an app only needs to apply
 * `wuling.vendor-sdk`. All paths are resolved lazily; overriding a property after applying the
 * plugin is supported.
 */
abstract class VendorSdkExtension {
    /**
     * The pinned, user-supplied Wuling APK. The prepare CLI verifies its SHA-256; a different APK
     * is a hard failure rather than a silent input substitution.
     */
    abstract val sourceApk: RegularFileProperty

    /**
     * Root produced by `prepareVendorSdk`. The CLI writes
     * `{res,assets,jniLibs,dex,stable-ids.txt,report.json}` below it.
     */
    abstract val preparedDir: DirectoryProperty

    /** Android SDK root passed to `tools/vendor_sdk.py`. Defaults to AGP's SDK. */
    abstract val androidSdk: DirectoryProperty

    /** JDK home passed to `tools/vendor_sdk.py`. Defaults to `JAVA_HOME` or the Gradle JVM. */
    abstract val javaHome: DirectoryProperty

    /** Local development signing key used for the final transformed APK. */
    abstract val keystore: RegularFileProperty

    /** Python 3 executable used to run `tools/vendor_sdk.py`. */
    abstract val pythonExecutable: Property<String>
}
