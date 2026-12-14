package dev.wuling.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import javax.inject.Inject

/**
 * Creates the local gitignored `tools/debug.keystore` on first build while preserving any
 * existing keystore so device updates keep the same signing identity.
 */
abstract class EnsureDebugKeystoreTask : DefaultTask() {

    @get:OutputFile
    abstract val keystore: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val vendorSdkScript: RegularFileProperty

    @get:Input
    abstract val javaHomePath: Property<String>

    @get:Input
    abstract val pythonExecutable: Property<String>

    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun ensure() {
        val target = keystore.get().asFile
        if (target.isFile) {
            logger.lifecycle("Using existing debug keystore at ${target.path}")
            return
        }
        val command = listOf(
            pythonExecutable.get(),
            vendorSdkScript.get().asFile.absolutePath,
            "init-keystore",
            "--keystore",
            target.absolutePath,
            "--java-home",
            javaHomePath.get(),
        )
        logger.lifecycle("vendor_sdk.py init-keystore: ${command.joinToString(" ")}")
        val result = execOperations.exec {
            commandLine(command)
            isIgnoreExitValue = true
        }
        if (result.exitValue != 0 || !target.isFile) {
            throw GradleException("vendor_sdk.py init-keystore failed (exit=${result.exitValue})")
        }
    }
}
