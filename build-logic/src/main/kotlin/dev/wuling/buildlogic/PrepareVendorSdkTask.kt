package dev.wuling.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.File
import javax.inject.Inject

/**
 * Materializes the retained vendor SDK from the pinned source APK into a directory consumed as
 * generated Android resources, assets, JNI libraries and pre-dexed vendor code.
 */
abstract class PrepareVendorSdkTask : DefaultTask() {

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceApk: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val vendorSdkScript: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val vendorSdkTools: ConfigurableFileCollection

    @get:Input
    abstract val androidSdkPath: Property<String>

    @get:Input
    abstract val javaHomePath: Property<String>

    @get:Input
    abstract val pythonExecutable: Property<String>

    @get:Input
    abstract val offline: Property<Boolean>

    /** Complete payload, including the DEX, root resources and stable-ID manifest. */
    @get:OutputDirectory
    abstract val preparedDir: DirectoryProperty

    // AGP needs output-producing properties, not @Internal directory views, to
    // retain the generator dependency for its resource/asset/JNI consumers.
    @get:OutputDirectory
    abstract val resDir: DirectoryProperty

    @get:OutputDirectory
    abstract val assetsDir: DirectoryProperty

    @get:OutputDirectory
    abstract val jniLibsDir: DirectoryProperty

    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun prepare() {
        val output = preparedDir.get().asFile
        // A clean regeneration avoids stale resources silently surviving a changed input APK or
        // a changed sanitizer.
        output.deleteRecursively()
        output.mkdirs()

        execute(
            buildList {
                add(pythonExecutable.get())
                add(vendorSdkScript.get().asFile.absolutePath)
                add("prepare")
                add("--output")
                add(output.absolutePath)
                add("--apk")
                add(sourceApk.get().asFile.absolutePath)
                add("--android-sdk")
                add(androidSdkPath.get())
                add("--java-home")
                add(javaHomePath.get())
                if (offline.get()) add("--offline")
            },
            "vendor_sdk.py prepare",
        )

        val requiredDirectories = listOf("res", "assets", "jniLibs", "dex", "root")
        requiredDirectories.forEach { name ->
            val directory = File(output, name)
            if (!directory.isDirectory) {
                throw GradleException(
                    "vendor_sdk.py prepare did not produce ${directory.path}; " +
                        "the vendor SDK pipeline is incomplete",
                )
            }
        }
        listOf("stable-ids.txt", "report.json").forEach { name ->
            val file = File(output, name)
            if (!file.isFile) {
                throw GradleException(
                    "vendor_sdk.py prepare did not produce ${file.path}; " +
                        "refusing to package against an incomplete vendor SDK",
                )
            }
        }
    }

    private fun execute(command: List<String>, operation: String) {
        logger.lifecycle("$operation: ${command.joinToString(" ")}")
        val result = execOperations.exec {
            commandLine(command)
            isIgnoreExitValue = true
        }
        if (result.exitValue != 0) {
            throw GradleException("$operation failed with exit code ${result.exitValue}")
        }
    }
}
