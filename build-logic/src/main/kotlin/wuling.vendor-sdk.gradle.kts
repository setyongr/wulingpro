import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.ApplicationVariant
import dev.wuling.buildlogic.EnsureDebugKeystoreTask
import dev.wuling.buildlogic.GenerateVendorStubResTask
import dev.wuling.buildlogic.PackageVendorSdkTask
import dev.wuling.buildlogic.PrepareVendorSdkTask
import dev.wuling.buildlogic.RejectVendorBundleTask
import dev.wuling.buildlogic.VendorSdkExtension
import java.io.File
import org.gradle.api.GradleException
import org.gradle.api.tasks.TaskProvider

plugins {
    id("com.android.application")
}

/**
 * Wires the retained PATEO/QingLink vendor SDK into a normal AGP application build.
 *
 * - In full build mode (default), `prepareVendorSdk` materializes the locked My WULING+ 3.1.4 APK
 *   into generated res/assets/jniLibs and pre-dexed vendor classes, and `packageVendorSdkDebug`
 *   appends the vendor DEX, aligns, and signs the final APK.
 * - With `-Pwuling.noVendorSdk=true` (used by CI and APK-free contributors), minimal resource
 *   stubs are generated so `:app:testDebugUnitTest` compiles and runs without the proprietary APK,
 *   while APK/bundle packaging tasks fail fast with instructions.
 */
val vendorSdk = extensions.create<VendorSdkExtension>("wulingVendorSdk")

val customSourceApk = providers.gradleProperty("wuling.sourceApk").map { raw ->
    val candidate = File(raw)
    if (candidate.isAbsolute) candidate else rootProject.layout.projectDirectory.asFile.resolve(raw)
}
vendorSdk.sourceApk.convention(
    layout.file(customSourceApk)
        .orElse(rootProject.layout.projectDirectory.file("mywuling_original.apk")),
)
vendorSdk.preparedDir.convention(
    rootProject.layout.projectDirectory.dir("vendor-sdk/build/prepared"),
)
vendorSdk.javaHome.convention(
    layout.dir(
        providers.environmentVariable("JAVA_HOME").map { File(it) }
            .orElse(providers.systemProperty("java.home").map { File(it) }),
    ),
)
vendorSdk.keystore.convention(
    rootProject.layout.projectDirectory.file("tools/debug.keystore"),
)
vendorSdk.pythonExecutable.convention(
    providers.environmentVariable("PYTHON").orElse("python3"),
)

val noVendorSdk = providers.gradleProperty("wuling.noVendorSdk")
    .map { it.equals("true", ignoreCase = true) }
    .getOrElse(false)

val androidComponents = extensions.getByType<ApplicationAndroidComponentsExtension>()
vendorSdk.androidSdk.convention(androidComponents.sdkComponents.sdkDirectory)

val vendorSdkCli = rootProject.layout.projectDirectory.file("tools/vendor_sdk.py")
val vendorSdkToolFiles = rootProject.fileTree(
    rootProject.layout.projectDirectory.dir("tools").asFile,
) {
    include("java/**/*.java")
}

if (noVendorSdk) {
    val generateVendorStubRes = tasks.register<GenerateVendorStubResTask>("generateVendorStubRes") {
        group = "vendor sdk"
        description = "Generates minimal resource stubs for APK-free host unit tests."
        resDir.set(layout.buildDirectory.dir("generated/vendor-stub-res"))
    }

    androidComponents.onVariants { variant: ApplicationVariant ->
        configurations.named("${variant.name}RuntimeClasspath") {
            exclude(group = "org.jetbrains", module = "annotations")
        }
        variant.sources.res?.addGeneratedSourceDirectory(
            generateVendorStubRes,
            GenerateVendorStubResTask::resDir,
        )
        val variantSuffix = variant.name.replaceFirstChar { it.uppercase() }
        val blockedNames = setOf(
            "assemble$variantSuffix",
            "install$variantSuffix",
            "package$variantSuffix",
            "bundle$variantSuffix",
        )
        tasks.matching { it.name in blockedNames }.configureEach {
            doFirst {
                throw GradleException(
                    "Cannot assemble or install an APK with -Pwuling.noVendorSdk=true.\n" +
                        "Place the locked My WULING+ 3.1.4 APK (SHA-256 " +
                        "132c0e5069facec7f7e34008b71ffcaffadd95a3ecd49f92a3e5ecf99c643fc3) at " +
                        "mywuling_original.apk (or pass -Pwuling.sourceApk=...) and run " +
                        "without -Pwuling.noVendorSdk.\n" +
                        "Newer versions of My WULING+ are currently broken/incompatible.",
                )
            }
        }
    }
} else {
    val verifyVendorInputs = tasks.register("verifyVendorInputs") {
        group = "vendor sdk"
        description = "Verifies that the locked My WULING+ 3.1.4 source APK is present."
        val sourceApkProp = vendorSdk.sourceApk
        val aaAssetsDir = layout.projectDirectory.dir("src/main/assets/aa").asFile
        doLast {
            val apkFile = sourceApkProp.get().asFile
            if (!apkFile.isFile) {
                throw GradleException(
                    """
                    |Missing locked vendor APK: ${apkFile.absolutePath}
                    |
                    |Wuling Essentials embeds the PATEO/QingLink SDK from My WULING+ 3.1.4 (com.yonyou.cip.sgmw).
                    |Version 3.1.4 is strictly locked — newer versions of My WULING+ are currently broken/incompatible.
                    |
                    |To build the full app APK:
                    |  1. Place mywuling_original.apk (SHA-256 132c0e5069facec7f7e34008b71ffcaffadd95a3ecd49f92a3e5ecf99c643fc3)
                    |     at the repository root, or pass -Pwuling.sourceApk=/path/to/mywuling_original.apk.
                    |  2. Place Android Auto headunit.crt and headunit.key in app/src/main/assets/aa/
                    |     (see app/src/main/assets/aa/PROVENANCE.md).
                    |
                    |To run host unit tests without the proprietary APK (for CI or APK-free contributions):
                    |  ./gradlew :app:testDebugUnitTest -Pwuling.noVendorSdk=true
                    """.trimMargin(),
                )
            }
            val crt = File(aaAssetsDir, "headunit.crt")
            val key = File(aaAssetsDir, "headunit.key")
            if (!crt.isFile || !key.isFile) {
                logger.warn(
                    "headunit.crt / headunit.key missing under ${aaAssetsDir.path}; " +
                        "Android Auto head-unit TLS will require external override in " +
                        "Android/data/dev.wuling.essentials/files/aa/ (see app/src/main/assets/aa/PROVENANCE.md).",
                )
            }
        }
    }

    val ensureDebugKeystore = tasks.register<EnsureDebugKeystoreTask>("ensureDebugKeystore") {
        group = "vendor sdk"
        description = "Creates the local gitignored debug keystore if missing."
        keystore.set(vendorSdk.keystore)
        vendorSdkScript.set(vendorSdkCli)
        javaHomePath.set(vendorSdk.javaHome.map { it.asFile.absolutePath })
        pythonExecutable.set(vendorSdk.pythonExecutable)
    }

    val prepareVendorSdk = tasks.register<PrepareVendorSdkTask>("prepareVendorSdk") {
        group = "vendor sdk"
        description = "Extracts the retained vendor SDK from the pinned source APK."
        dependsOn(verifyVendorInputs)
        sourceApk.set(vendorSdk.sourceApk)
        vendorSdkScript.set(vendorSdkCli)
        vendorSdkTools.from(vendorSdkToolFiles)
        androidSdkPath.set(vendorSdk.androidSdk.map { it.asFile.absolutePath })
        javaHomePath.set(vendorSdk.javaHome.map { it.asFile.absolutePath })
        pythonExecutable.set(vendorSdk.pythonExecutable)
        offline.set(gradle.startParameter.isOffline)
        preparedDir.set(vendorSdk.preparedDir)
        resDir.set(vendorSdk.preparedDir.dir("res"))
        assetsDir.set(vendorSdk.preparedDir.dir("assets"))
        jniLibsDir.set(vendorSdk.preparedDir.dir("jniLibs"))
    }

    // --stable-ids is a plain aapt2 argument rather than a task-backed file property.
    // Make its producer an explicit Android build prerequisite as well.
    tasks.named("preBuild") { dependsOn(prepareVendorSdk) }

    androidComponents.onVariants { variant: ApplicationVariant ->
        // These annotation classes already exist in the retained SDK DEX. Keep the
        // Kotlin dependency on the compile classpath, but give the SDK sole runtime
        // ownership until that binary dependency is replaced.
        configurations.named("${variant.name}RuntimeClasspath") {
            exclude(group = "org.jetbrains", module = "annotations")
        }

        // These generated directories are part of AGP's resource, asset and JNI pipelines. The
        // directory properties are views of prepareVendorSdk.preparedDir and therefore carry the
        // prepare task dependency into merge/link/package tasks.
        variant.sources.res?.addGeneratedSourceDirectory(
            prepareVendorSdk,
            PrepareVendorSdkTask::resDir,
        )
        variant.sources.assets?.addGeneratedSourceDirectory(
            prepareVendorSdk,
            PrepareVendorSdkTask::assetsDir,
        )
        variant.sources.jniLibs?.addGeneratedSourceDirectory(
            prepareVendorSdk,
            PrepareVendorSdkTask::jniLibsDir,
        )

        // The generated res wiring guarantees prepareVendorSdk completes before resource linking.
        // aapt2 receives this as part of its public link arguments; its name/ID mappings then keep
        // every retained vendor resource at the original ID instead of reassigning them.
        val stableIds = vendorSdk.preparedDir.file("stable-ids.txt").get().asFile.absolutePath
        variant.androidResources.aaptAdditionalParameters.addAll("--stable-ids", stableIds)

        val variantSuffix = variant.name.replaceFirstChar { it.uppercase() }
        val packageTask: TaskProvider<PackageVendorSdkTask> =
            tasks.register<PackageVendorSdkTask>(
                "packageVendorSdk$variantSuffix",
            ) {
                group = "vendor sdk"
                description =
                    "Appends the retained vendor SDK DEX and signs the ${variant.name} APK."
                dependsOn(ensureDebugKeystore)
                buildType.set(variant.buildType ?: "unknown")
                preparedDir.set(prepareVendorSdk.flatMap { it.preparedDir })
                keystore.set(vendorSdk.keystore)
                vendorSdkScript.set(vendorSdkCli)
                vendorSdkTools.from(vendorSdkToolFiles)
                androidSdkPath.set(vendorSdk.androidSdk.map { it.asFile.absolutePath })
                javaHomePath.set(vendorSdk.javaHome.map { it.asFile.absolutePath })
                pythonExecutable.set(vendorSdk.pythonExecutable)
            }

        tasks.matching { it.name == "validateSigning$variantSuffix" }.configureEach {
            dependsOn(ensureDebugKeystore)
        }

        // SingleArtifact.APK is a ContainsMany Directory artifact. toTransformMany + submit is the
        // supported BuiltArtifacts form of toTransform: AGP rewrites output-metadata.json for the
        // transformed APKs itself, preserving variant/filters/version information and output names.
        val request = variant.artifacts.use(packageTask)
            .wiredWithDirectories(
                PackageVendorSdkTask::inputApks,
                PackageVendorSdkTask::outputApks,
            )
            .toTransformMany(SingleArtifact.APK)

        packageTask.configure {
            transformationRequest.set(request)
        }

        // AGP publishes the last APK transform at outputs/apk/<variant>; its own
        // pre-transform package is relocated to intermediates automatically.
        tasks.matching { it.name == "assemble$variantSuffix" }.configureEach {
            dependsOn(packageTask)
        }
        // Relocate the unintegrated AAB into intermediates and block the final
        // artifact, rather than leaving a signed-but-incomplete public bundle.
        val rejectBundle = tasks.register<RejectVendorBundleTask>("rejectVendorBundle$variantSuffix")
        variant.artifacts.use(rejectBundle)
            .wiredWithFiles(RejectVendorBundleTask::inputBundle, RejectVendorBundleTask::outputBundle)
            .toTransform(SingleArtifact.BUNDLE)
        tasks.matching { it.name == "bundle$variantSuffix" }.configureEach {
            dependsOn(rejectBundle)
        }
    }
}
