package dev.wuling.buildlogic

import java.nio.file.Files
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

/** APK-only integration must never publish an AAB missing the retained vendor DEX. */
abstract class RejectVendorBundleTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val inputBundle: RegularFileProperty

    @get:OutputFile
    abstract val outputBundle: RegularFileProperty

    @TaskAction
    fun reject() {
        Files.deleteIfExists(outputBundle.get().asFile.toPath())
        throw GradleException(
            "The retained vendor DEX integration supports APKs, not Android App Bundles. " +
                "Use assembleDebug; AAB publishing needs a separately verified vendor integration.",
        )
    }
}
