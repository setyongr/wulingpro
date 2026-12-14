package dev.wuling.buildlogic

import com.android.build.api.artifact.ArtifactTransformationRequest
import com.android.build.api.variant.BuiltArtifact
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import java.io.File
import javax.inject.Inject

/**
 * Replaces every APK produced by AGP with the complete vendor-merged APK.
 *
 * The artifact layer supplies the APKs through [inputApks] and collects the renamed/output files
 * through [outputApks]. [ArtifactTransformationRequest.submit] copies the BuiltArtifacts metadata
 * (application id, variant, filters, output file names, version information) to the transformed
 * output, so IDE Run/install resolves the packaged APK rather than AGP's pre-transform APK.
 */
abstract class PackageVendorSdkTask : DefaultTask() {

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val inputApks: DirectoryProperty

    @get:OutputDirectory
    abstract val outputApks: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val preparedDir: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val keystore: RegularFileProperty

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
    abstract val buildType: Property<String>

    @get:Internal
    abstract val transformationRequest: Property<ArtifactTransformationRequest<PackageVendorSdkTask>>

    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun packageApks() {
        if (buildType.get() != "debug") {
            throw GradleException(
                "Vendor SDK packaging signs with the local development key and is only supported " +
                    "for debug builds; build type '${buildType.get()}' must stay disabled.",
            )
        }

        val inputRoot = inputApks.get().asFile
        val outputRoot = outputApks.get().asFile
        outputRoot.deleteRecursively()
        outputRoot.mkdirs()

        transformationRequest.get().submit(this) { builtArtifact: BuiltArtifact ->
            val input = builtArtifact.path.toFile().let { path ->
                if (path.isAbsolute) path else File(inputRoot, path.path)
            }
            if (!input.isFile) {
                throw GradleException(
                    "APK transform input ${input.path} referenced by the BuiltArtifacts metadata " +
                        "does not exist",
                )
            }

            val output = File(outputRoot, outputRelativePath(inputRoot, input))
            output.parentFile?.mkdirs()
            output.delete()

            executePackage(input, output)

            if (!output.isFile) {
                throw GradleException(
                    "vendor_sdk.py package reported success but did not write ${output.path}",
                )
            }
            output
        }
    }

    private fun outputRelativePath(inputRoot: File, input: File): String {
        val root = inputRoot.toPath().toAbsolutePath().normalize()
        val file = input.toPath().toAbsolutePath().normalize()
        if (file.startsWith(root)) {
            val relative = root.relativize(file).toString()
            if (relative.isNotEmpty()) return relative
        }
        // BuiltArtifacts output files are flat names in practice; never escape the output dir.
        return file.fileName.toString()
    }

    private fun executePackage(input: File, output: File) {
        val command = listOf(
            pythonExecutable.get(),
            vendorSdkScript.get().asFile.absolutePath,
            "package",
            "--prepared",
            preparedDir.get().asFile.absolutePath,
            "--input",
            input.absolutePath,
            "--output",
            output.absolutePath,
            "--android-sdk",
            androidSdkPath.get(),
            "--java-home",
            javaHomePath.get(),
            "--keystore",
            keystore.get().asFile.absolutePath,
        )
        logger.lifecycle("vendor_sdk.py package: ${command.joinToString(" ")}")
        val result = execOperations.exec {
            commandLine(command)
            isIgnoreExitValue = true
        }
        if (result.exitValue != 0) {
            throw GradleException(
                "vendor_sdk.py package failed with exit code ${result.exitValue} for ${input.name}",
            )
        }
    }
}
